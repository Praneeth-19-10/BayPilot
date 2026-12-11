package com.parksmart.app.notifications

import android.content.Context
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.repository.ApiException
import com.parksmart.app.data.repository.ParkSmartRepository
import com.parksmart.app.notifications.NotificationDeliveryEvaluator.DeliveryDecision
import com.parksmart.app.notifications.NotificationDeliveryEvaluator.ServerReservationState
import java.io.IOException

class NotificationWorker(
    private val context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    @VisibleForTesting
    internal var repositoryOverride: ParkSmartRepository? = null
    @VisibleForTesting
    internal var tokenManagerOverride: AuthTokenManager? = null
    @VisibleForTesting
    internal var prefsOverride: NotificationPreferences? = null
    @VisibleForTesting
    internal var schedulerOverride: NotificationScheduler? = null

    override suspend fun doWork(): Result {
        val scheduledUserId = inputData.getInt(KEY_USER_ID, -1)
        val reservationId = inputData.getInt(KEY_RESERVATION_ID, -1)
        val expiryMillis = inputData.getLong(KEY_EXPIRY_MILLIS, -1L)
        val leadMinutes = inputData.getInt(KEY_LEAD_MINUTES, 0)
        val title = inputData.getString(KEY_TITLE) ?: return Result.failure()
        val message = inputData.getString(KEY_MESSAGE) ?: return Result.failure()
        val channelId = inputData.getString(KEY_CHANNEL_ID) ?: NotificationHelper.CHANNEL_REMINDERS
        val notificationId = inputData.getInt(KEY_NOTIFICATION_ID, 1001)
        val dedupeKey = inputData.getString(KEY_DEDUPE_KEY) ?: ""
        val category = inputData.getString(KEY_CATEGORY) ?: "reminders"

        val tokenManager = tokenManagerOverride ?: AuthTokenManager.getInstance(context)
        val prefs = prefsOverride ?: NotificationPreferences.getInstance(context)
        val scheduler = schedulerOverride ?: NotificationScheduler.getInstance(context)
        val repository = repositoryOverride ?: ParkSmartRepository.getInstance(context)

        val hasSession = tokenManager.hasValidSession()
        val currentUser = tokenManager.currentUser.value
        val currentUserId = currentUser?.id

        // 1. Session and identity boundary checks (fail closed on missing session or invalid/zero user ID)
        if (!hasSession || currentUserId == null || currentUserId <= 0 || scheduledUserId <= 0) {
            Log.i(TAG, "No valid active session or scheduled user ID; suppressing reminder.")
            return Result.success()
        }

        if (currentUserId != scheduledUserId) {
            Log.i(TAG, "Account mismatch: logged-in user ($currentUserId) != scheduled ($scheduledUserId); suppressing.")
            return Result.success()
        }

        val now = System.currentTimeMillis()

        // 2. Pre-network timing freshness validation (only for non-reservation notifications where backend is absent)
        if (reservationId <= 0 && expiryMillis > 0) {
            val remainingSec = (expiryMillis - now) / 1000
            val timingState = NotificationDeliveryEvaluator.getTimingState(remainingSec, leadMinutes)
            when (timingState) {
                NotificationDeliveryEvaluator.TimingState.EXPIRED -> {
                    Log.i(TAG, "Hold already expired (now=$now, expiry=$expiryMillis); cancelling all reminders for reservation $reservationId.")
                    scheduler.cancelBookingReminders(reservationId)
                    return Result.success()
                }
                NotificationDeliveryEvaluator.TimingState.STALE -> {
                    Log.i(TAG, "Reminder execution delayed beyond useful window for ${leadMinutes}m (remaining: ${remainingSec}s); cancelling this reminder.")
                    scheduler.cancelSpecificReminder(scheduledUserId, reservationId, leadMinutes)
                    return Result.success()
                }
                NotificationDeliveryEvaluator.TimingState.NOT_YET_DUE -> {
                    val targetSeconds = leadMinutes * 60L
                    val delaySec = maxOf(1L, remainingSec - targetSeconds)
                    Log.i(TAG, "Reminder execution premature for ${leadMinutes}m (remaining: ${remainingSec}s); rescheduling with ${delaySec}s delay.")
                    scheduler.rescheduleReminder(
                        userId = scheduledUserId,
                        bookingId = reservationId,
                        leadMinutes = leadMinutes,
                        delaySeconds = delaySec,
                        inputData = inputData
                    )
                    return Result.success()
                }
                NotificationDeliveryEvaluator.TimingState.DELIVER -> {
                    // Timing is in useful window; proceed to preferences, dedupe, and backend validation
                }
            }
        }

        // 3. Account-scoped category preference and deduplication check
        val categoryEnabled = prefs.isNotificationCategoryEnabled(category, scheduledUserId)
        if (!categoryEnabled) {
            Log.i(TAG, "Category '$category' disabled in preferences for user $scheduledUserId; suppressing.")
            return Result.success()
        }

        val isAlreadyDelivered = prefs.isNotificationSent(scheduledUserId, dedupeKey)
        if (isAlreadyDelivered) {
            Log.i(TAG, "Notification for key '$dedupeKey' already delivered to user $scheduledUserId; suppressing.")
            return Result.success()
        }

        // 4. Mandatory authoritative backend reservation validation (FAIL CLOSED!)
        var serverReservationState: ServerReservationState? = null

        if (reservationId > 0) {
            val fetchResult = repository.getReservationDetail(reservationId)

            if (fetchResult.isSuccess) {
                val booking = fetchResult.getOrNull()
                if (booking != null) {
                    val bookingUserId = booking.userId
                    if (bookingUserId == null || bookingUserId <= 0) {
                        Log.w(TAG, "Backend reservation missing valid user ID ($bookingUserId); failing closed.")
                        scheduler.cancelBookingReminders(reservationId)
                        return Result.success()
                    }
                    if (bookingUserId != scheduledUserId) {
                        Log.w(TAG, "Backend reservation owner ($bookingUserId) does not match scheduled user ($scheduledUserId); cancelling stale work.")
                        scheduler.cancelBookingReminders(reservationId)
                        return Result.success()
                    }

                    val serverExpiry = NotificationDeliveryEvaluator.parseIsoToUtcMillis(booking.expiresAt)
                    if (serverExpiry == null) {
                        Log.w(TAG, "Backend returned reservation without valid expiresAt ('${booking.expiresAt}'); failing closed — local expiry never authorizes delivery.")
                        scheduler.cancelSpecificReminder(scheduledUserId, reservationId, leadMinutes)
                        return Result.success()
                    }
                    serverReservationState = ServerReservationState(
                        reservationId = booking.id,
                        userId = bookingUserId,
                        status = booking.status,
                        isExpired = booking.isExpired,
                        serverExpiryMillis = serverExpiry,
                        slotCode = booking.slotCode
                    )
                } else {
                    Log.w(TAG, "Backend returned null reservation detail; failing closed.")
                    scheduler.cancelBookingReminders(reservationId)
                    return Result.success()
                }
            } else {
                val exception = fetchResult.exceptionOrNull()
                Log.w(TAG, "Failed to fetch authoritative reservation state: ${exception?.message}")

                // Differentiate error types:
                if (exception is ApiException && (exception.code == 403 || exception.code == 404)) {
                    // Permanent suppression: reservation missing or forbidden
                    Log.w(TAG, "HTTP ${exception.code} for reservation $reservationId; cancelling stale work.")
                    scheduler.cancelBookingReminders(reservationId)
                    return Result.success()
                } else if (exception is IOException || exception?.cause is IOException || (exception is ApiException && exception.code >= 500)) {
                    // Temporary network or 5xx server failure: evaluate timing state conservatively using local expiry
                    val remainingMillis = expiryMillis - System.currentTimeMillis()
                    val remainingSeconds = remainingMillis / 1000
                    val timingState = NotificationDeliveryEvaluator.getTimingState(remainingSeconds, leadMinutes)
                    when (timingState) {
                        NotificationDeliveryEvaluator.TimingState.NOT_YET_DUE -> {
                            val targetSeconds = leadMinutes * 60L
                            val delaySec = maxOf(1L, remainingSeconds - targetSeconds)
                            Log.i(TAG, "Network failure (${exception.message}) and reminder not yet due (${remainingSeconds}s remaining); rescheduling with ${delaySec}s delay.")
                            scheduler.rescheduleReminder(
                                userId = scheduledUserId,
                                bookingId = reservationId,
                                leadMinutes = leadMinutes,
                                delaySeconds = delaySec,
                                inputData = inputData
                            )
                            return Result.success()
                        }
                        NotificationDeliveryEvaluator.TimingState.DELIVER -> {
                            Log.i(TAG, "Network/server error (${exception.message}); reminder still in useful window, retrying.")
                            return Result.retry()
                        }
                        NotificationDeliveryEvaluator.TimingState.STALE -> {
                            Log.w(TAG, "Network/server error and reminder no longer useful (${remainingSeconds}s remaining); cancelling specific work.")
                            scheduler.cancelSpecificReminder(scheduledUserId, reservationId, leadMinutes)
                            return Result.success()
                        }
                        NotificationDeliveryEvaluator.TimingState.EXPIRED -> {
                            Log.w(TAG, "Network/server error and hold already expired (${remainingSeconds}s remaining); cancelling all reminders for reservation $reservationId.")
                            scheduler.cancelBookingReminders(reservationId)
                            return Result.success()
                        }
                    }
                } else {
                    // Unknown or malformed error: fail closed!
                    Log.e(TAG, "Unknown backend error: ${exception?.message}; cancelling specific work.")
                    scheduler.cancelSpecificReminder(scheduledUserId, reservationId, leadMinutes)
                    return Result.success()
                }
            }
        }

        // 5. Final evaluation engine execution using authoritative backend timestamp & recalculated now
        // For reservation-backed reminders, serverExpiryMillis is guaranteed non-null here (fail-closed above).
        // For non-reservation notifications (reservationId <= 0), fall back to local expiry.
        val authoritativeExpiryMillis: Long = if (reservationId > 0) {
            serverReservationState?.serverExpiryMillis
                ?: run {
                    Log.e(TAG, "INVARIANT VIOLATION: reservation-backed reminder reached evaluation without server expiry; suppressing.")
                    return Result.success()
                }
        } else {
            expiryMillis
        }
        val deliveryTimeMillis = System.currentTimeMillis()

        val decision = NotificationDeliveryEvaluator.evaluateHoldReminder(
            scheduledUserId = scheduledUserId,
            currentUserId = currentUserId,
            hasActiveSession = hasSession,
            reservationId = reservationId,
            expiryMillis = authoritativeExpiryMillis,
            currentTimeMillis = deliveryTimeMillis,
            leadMinutes = leadMinutes,
            categoryEnabled = categoryEnabled,
            isAlreadyDelivered = isAlreadyDelivered,
            serverReservation = serverReservationState
        )

        return when (decision) {
            is DeliveryDecision.Deliver -> {
                val effectiveRemainingSeconds = maxOf(0L, (authoritativeExpiryMillis - deliveryTimeMillis) / 1000)
                val effectiveSlotCode = serverReservationState?.slotCode ?: inputData.getString(KEY_SLOT_CODE)
                val (deliveryTitle, deliveryMessage) = NotificationDeliveryEvaluator.buildReminderContent(
                    leadMinutes = leadMinutes,
                    remainingSeconds = effectiveRemainingSeconds,
                    slotCode = effectiveSlotCode
                )

                NotificationHelper.postNotification(
                    context = context,
                    notificationId = notificationId,
                    channelId = channelId,
                    title = deliveryTitle,
                    message = deliveryMessage
                )
                if (dedupeKey.isNotBlank()) {
                    prefs.markNotificationSent(scheduledUserId, dedupeKey)
                    prefs.recordPostedNotification(scheduledUserId, notificationId)
                }
                Log.i(TAG, "Delivered hold reminder for user $scheduledUserId, reservation $reservationId")
                Result.success()
            }
            is DeliveryDecision.NotYetDue -> {
                Log.i(TAG, "Reminder for ${decision.leadMinutes}m is not yet due (${decision.remainingSeconds}s remaining). Preserving and rescheduling with ${decision.delaySeconds}s delay: ${decision.reason}")
                scheduler.rescheduleReminder(
                    userId = scheduledUserId,
                    bookingId = decision.reservationId,
                    leadMinutes = decision.leadMinutes,
                    delaySeconds = decision.delaySeconds,
                    inputData = inputData
                )
                Result.success()
            }
            is DeliveryDecision.CancelStaleWork -> {
                Log.i(TAG, "Cancelling stale work: ${decision.reason}")
                if (decision.cancelAllForReservation || decision.leadMinutes == null) {
                    scheduler.cancelBookingReminders(decision.reservationId)
                } else {
                    scheduler.cancelSpecificReminder(scheduledUserId, decision.reservationId, decision.leadMinutes)
                }
                Result.success()
            }
            is DeliveryDecision.Suppress -> {
                Log.i(TAG, "Suppressed reminder: ${decision.reason}")
                Result.success()
            }
            is DeliveryDecision.Retry -> {
                Log.i(TAG, "Retrying reminder: ${decision.reason}")
                Result.retry()
            }
        }
    }

    companion object {
        private const val TAG = "NotificationWorker"
        const val KEY_USER_ID = "key_user_id"
        const val KEY_RESERVATION_ID = "key_reservation_id"
        const val KEY_EXPIRY_MILLIS = "key_expiry_millis"
        const val KEY_LEAD_MINUTES = "key_lead_minutes"
        const val KEY_TITLE = "key_title"
        const val KEY_MESSAGE = "key_message"
        const val KEY_CHANNEL_ID = "key_channel_id"
        const val KEY_NOTIFICATION_ID = "key_notification_id"
        const val KEY_DEDUPE_KEY = "key_dedupe_key"
        const val KEY_CATEGORY = "key_category"
        const val KEY_SLOT_CODE = "key_slot_code"
    }
}
