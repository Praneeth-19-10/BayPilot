package com.parksmart.app.notifications

import android.content.Context
import android.util.Log
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.model.ActiveSessionDetail
import com.parksmart.app.data.model.Booking
import java.util.concurrent.TimeUnit

class NotificationScheduler private constructor(private val context: Context) {

    private val workManager get() = WorkManager.getInstance(context)
    private val prefs = NotificationPreferences.getInstance(context)
    private val tokenManager = AuthTokenManager.getInstance(context)

    fun scheduleHoldReminders(booking: Booking, userId: Int? = null) {
        val effectiveUserId = userId ?: tokenManager.currentUser.value?.id?.takeIf { tokenManager.hasValidSession() }
        if (effectiveUserId == null || effectiveUserId <= 0) {
            Log.w(TAG, "Cannot schedule hold reminder without valid authenticated user ID.")
            return
        }
        if (booking.userId != null && (booking.userId <= 0 || booking.userId != effectiveUserId)) {
            Log.w(TAG, "Cannot schedule hold reminder for booking ${booking.id}: owner mismatch (${booking.userId} vs $effectiveUserId).")
            return
        }

        val expiresAtIso = booking.expiresAt ?: return
        val expiryMillis = parseIsoToUtcMillis(expiresAtIso) ?: return
        val nowMillis = System.currentTimeMillis()

        val totalRemainingSeconds = (expiryMillis - nowMillis) / 1000
        if (totalRemainingSeconds <= 0) {
            Log.d(TAG, "Hold already expired for booking ${booking.id}; skipping scheduling.")
            return
        }

        Log.d(
            TAG,
            "Scheduling expiry reminders for user $effectiveUserId, booking ${booking.id} (${booking.reservationCode}). Remaining: ${totalRemainingSeconds}s"
        )

        // 10 minutes, 5 minutes, 1 minute
        val reminderPoints = listOf(
            Triple(10, 600, "10-Minute Hold Expiry Warning"),
            Triple(5, 300, "5-Minute Hold Expiry Alert"),
            Triple(1, 60, "Final Minute: Hold Expiring Soon")
        )

        for ((leadMinutes, leadSeconds, alertTitle) in reminderPoints) {
            val dedupeKey = "hold_${booking.id}_${leadMinutes}m"
            val uniqueWorkName = "user_${effectiveUserId}_hold_${booking.id}_${leadMinutes}m"
            val delaySeconds = totalRemainingSeconds - leadSeconds
            val notifId = 2000 + booking.id * 10 + leadMinutes

            val message = if (leadMinutes == 1) {
                "Your temporary hold for bay ${booking.slotCode} at ${booking.mallName} expires in 1 minute. Complete confirmation before release."
            } else {
                "Your temporary hold for bay ${booking.slotCode} expires in $leadMinutes minutes. Ensure booking is confirmed."
            }

            if (delaySeconds > 0) {
                val inputData = Data.Builder()
                    .putInt(NotificationWorker.KEY_USER_ID, effectiveUserId)
                    .putInt(NotificationWorker.KEY_RESERVATION_ID, booking.id)
                    .putLong(NotificationWorker.KEY_EXPIRY_MILLIS, expiryMillis)
                    .putInt(NotificationWorker.KEY_LEAD_MINUTES, leadMinutes)
                    .putString(NotificationWorker.KEY_TITLE, alertTitle)
                    .putString(NotificationWorker.KEY_MESSAGE, message)
                    .putString(NotificationWorker.KEY_CHANNEL_ID, NotificationHelper.CHANNEL_REMINDERS)
                    .putInt(NotificationWorker.KEY_NOTIFICATION_ID, notifId)
                    .putString(NotificationWorker.KEY_DEDUPE_KEY, dedupeKey)
                    .putString(NotificationWorker.KEY_CATEGORY, "reminders")
                    .putString(NotificationWorker.KEY_SLOT_CODE, booking.slotCode)
                    .build()

                val workRequest = OneTimeWorkRequestBuilder<NotificationWorker>()
                    .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
                    .setInputData(inputData)
                    .addTag("user_$effectiveUserId")
                    .addTag("booking_${booking.id}")
                    .addTag("reminder_${effectiveUserId}_${booking.id}_${leadMinutes}m")
                    .build()

                workManager.enqueueUniqueWork(
                    uniqueWorkName,
                    ExistingWorkPolicy.REPLACE,
                    workRequest
                )
            } else if (NotificationDeliveryEvaluator.isReminderTimingUseful(totalRemainingSeconds, leadMinutes)) {
                // If already inside the mutually exclusive threshold window upon launch/reconciliation, deliver immediately if not already sent
                val isCurrentlyLoggedIn = tokenManager.hasValidSession() && tokenManager.currentUser.value?.id == effectiveUserId
                val isCategoryEnabled = prefs.isNotificationCategoryEnabled("reminders", effectiveUserId)
                val isEligible = isCurrentlyLoggedIn && isCategoryEnabled && !prefs.isNotificationSent(effectiveUserId, dedupeKey)

                if (isEligible && nowMillis < expiryMillis) {
                    val (dynamicTitle, dynamicMessage) = NotificationDeliveryEvaluator.buildReminderContent(
                        leadMinutes = leadMinutes,
                        remainingSeconds = totalRemainingSeconds,
                        slotCode = booking.slotCode
                    )
                    NotificationHelper.postNotification(
                        context = context,
                        notificationId = notifId,
                        channelId = NotificationHelper.CHANNEL_REMINDERS,
                        title = dynamicTitle,
                        message = dynamicMessage
                    )
                    prefs.markNotificationSent(effectiveUserId, dedupeKey)
                    prefs.recordPostedNotification(effectiveUserId, notifId)
                }
            }
        }
    }

    fun cancelBookingReminders(bookingId: Int) {
        Log.d(TAG, "Cancelling scheduled reminders for booking $bookingId")
        workManager.cancelAllWorkByTag("booking_$bookingId")
    }

    fun cancelSpecificReminder(userId: Int, bookingId: Int, leadMinutes: Int) {
        if (userId <= 0) {
            Log.w(TAG, "Ignoring cancelSpecificReminder for invalid userId ($userId).")
            return
        }
        Log.d(TAG, "Cancelling ${leadMinutes}m reminder for user $userId, booking $bookingId")
        workManager.cancelUniqueWork("user_${userId}_hold_${bookingId}_${leadMinutes}m")
        workManager.cancelAllWorkByTag("reminder_${userId}_${bookingId}_${leadMinutes}m")
    }

    fun rescheduleReminder(
        userId: Int,
        bookingId: Int,
        leadMinutes: Int,
        delaySeconds: Long,
        inputData: Data
    ) {
        if (userId <= 0) {
            Log.w(TAG, "Refusing to reschedule reminder without valid userId ($userId).")
            return
        }
        val uniqueWorkName = "user_${userId}_hold_${bookingId}_${leadMinutes}m"
        val workRequest = OneTimeWorkRequestBuilder<NotificationWorker>()
            .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
            .setInputData(inputData)
            .addTag("user_$userId")
            .addTag("booking_$bookingId")
            .addTag("reminder_${userId}_${bookingId}_${leadMinutes}m")
            .build()

        workManager.enqueueUniqueWork(
            uniqueWorkName,
            ExistingWorkPolicy.REPLACE,
            workRequest
        )
        Log.i(TAG, "Rescheduled ${leadMinutes}m reminder for user $userId, booking $bookingId with ${delaySeconds}s delay")
    }

    fun cancelAllWorkForUser(userId: Int) {
        if (userId <= 0) return
        Log.d(TAG, "Cancelling all scheduled reminders for user $userId")
        workManager.cancelAllWorkByTag("user_$userId")
    }

    fun onUserLogout(userId: Int) {
        if (userId <= 0) return
        Log.i(TAG, "Executing logout cleanup for user $userId")
        // 1. Cancel pending background work for this user
        cancelAllWorkForUser(userId)

        // 2. Dismiss already-posted notifications for this user from system status bar
        val postedIds = prefs.getPostedNotificationIds(userId)
        NotificationHelper.cancelNotificationsForUser(context, postedIds)
        prefs.clearPostedNotifications(userId)

        // 3. Preserve delivered-reminder history: DO NOT wipe u_${userId}_sent_* keys!
        // Preserving delivered history guarantees that subsequent logins by the same user
        // will not duplicate already-delivered reminders, while User B remains fully isolated.
    }

    fun reconcileReservations(allBookings: List<Booking>, userId: Int) {
        if (userId <= 0) {
            Log.w(TAG, "Refusing reservation reconciliation without valid userId ($userId).")
            return
        }
        Log.d(TAG, "Reconciling ${allBookings.size} reservations for user $userId")
        val ownedBookings = allBookings.filter { it.userId == null || it.userId == userId }
        val activeHolds = ownedBookings.filter { it.isHold && !it.isExpired }
        val staleOrCompleted = ownedBookings.filter { !it.isHold || it.isExpired }

        // 1. Cancel reminders and prune terminal reservation deduplication
        for (booking in staleOrCompleted) {
            cancelBookingReminders(booking.id)
            prefs.pruneReservationDeduplication(userId, booking.id)
        }

        // 2. Prune old historical entries exceeding 48 hours TTL
        prefs.pruneExpiredDeduplicationKeys(userId)

        // 3. Schedule reminders for all current valid holds
        for (hold in activeHolds) {
            scheduleHoldReminders(hold, userId)
        }
    }

    fun checkSessionAlerts(session: ActiveSessionDetail) {
        val currentUserId = tokenManager.currentUser.value?.id
        if (!tokenManager.hasValidSession() || currentUserId == null || currentUserId <= 0) {
            Log.w(TAG, "Skipping session alerts: no active authenticated customer session.")
            return
        }
        if (session.userId <= 0 || session.userId != currentUserId) {
            Log.w(TAG, "Skipping session alerts: session owner (${session.userId}) does not match active user ($currentUserId).")
            return
        }
        val bookedEndMillis = parseIsoToUtcMillis(session.bookedEndTimeIso)
        val parsedServerNow = parseIsoToUtcMillis(session.serverCurrentTimeIso)
        if (session.serverCurrentTimeIso.isNotBlank() && parsedServerNow == null) {
            Log.w(TAG, "Skipping session alerts: invalid serverCurrentTimeIso ('${session.serverCurrentTimeIso}').")
            return
        }
        val nowMillis = parsedServerNow ?: System.currentTimeMillis()

        if (bookedEndMillis != null) {
            val diffMinutes = (bookedEndMillis - nowMillis) / (60 * 1000)

            // 1. Departure Reminder (5m before booked end time) respects Expiry Reminders preference
            if (diffMinutes in 1..5 && !session.isOverstay && !session.isWithinGrace) {
                val dedupeKey = "session_${session.id}_departure_5m"
                if (prefs.isExpiryRemindersEnabled(currentUserId) && !prefs.isNotificationSent(currentUserId, dedupeKey)) {
                    val notifId = 3000 + session.id * 10 + 1
                    NotificationHelper.postNotification(
                        context = context,
                        notificationId = notifId,
                        channelId = NotificationHelper.CHANNEL_REMINDERS,
                        title = "Scheduled Departure Reminder",
                        message = "Your booked parking for bay ${session.slotCode} at ${session.mallName} concludes in $diffMinutes minutes. Please prepare for exit."
                    )
                    prefs.markNotificationSent(currentUserId, dedupeKey)
                    prefs.recordPostedNotification(currentUserId, notifId)
                }
            }
        }

        // 2. Grace Period Started
        if (session.isWithinGrace) {
            val dedupeKey = "session_${session.id}_grace_started"
            if (prefs.isGracePeriodAlertsEnabled(currentUserId) && !prefs.isNotificationSent(currentUserId, dedupeKey)) {
                val notifId = 3000 + session.id * 10 + 2
                NotificationHelper.postNotification(
                    context = context,
                    notificationId = notifId,
                    channelId = NotificationHelper.CHANNEL_OVERSTAY,
                    title = "Grace Period Active",
                    message = "Your scheduled parking period has concluded. You are currently in the ${session.gracePeriodMinutes}-minute mall grace period without penalty."
                )
                prefs.markNotificationSent(currentUserId, dedupeKey)
                prefs.recordPostedNotification(currentUserId, notifId)
            }

            // 3. Grace Period Ending Soon (5 minutes before grace ends)
            val graceRemaining = session.gracePeriodMinutes - session.overstayRawMinutes
            if (graceRemaining in 1..5) {
                val dedupeEndingKey = "session_${session.id}_grace_ending"
                if (prefs.isGracePeriodAlertsEnabled(currentUserId) && !prefs.isNotificationSent(currentUserId, dedupeEndingKey)) {
                    val notifId = 3000 + session.id * 10 + 3
                    NotificationHelper.postNotification(
                        context = context,
                        notificationId = notifId,
                        channelId = NotificationHelper.CHANNEL_OVERSTAY,
                        title = "Grace Period Ending Soon",
                        message = "Grace period expires in $graceRemaining min. Exit now to avoid overstay penalty of ₹${session.overstayPenaltyRate} per ${session.overstayIntervalMinutes} min."
                    )
                    prefs.markNotificationSent(currentUserId, dedupeEndingKey)
                    prefs.recordPostedNotification(currentUserId, notifId)
                }
            }
        }

        // 4. Overstay Penalty Applied
        if (session.isOverstay && session.chargeableOverstayMinutes > 0) {
            val dedupePenaltyKey = "session_${session.id}_penalty_${session.chargeableOverstayMinutes}"
            if (prefs.isOverstayWarningsEnabled(currentUserId) && !prefs.isNotificationSent(currentUserId, dedupePenaltyKey)) {
                val notifId = 3000 + session.id * 10 + 4
                NotificationHelper.postNotification(
                    context = context,
                    notificationId = notifId,
                    channelId = NotificationHelper.CHANNEL_OVERSTAY,
                    title = "Overstay Penalty Applied",
                    message = "You have exceeded the grace window for bay ${session.slotCode}. Overstay: ${session.chargeableOverstayMinutes}m. Current fee: ₹${session.overstayPenaltyFee}."
                )
                prefs.markNotificationSent(currentUserId, dedupePenaltyKey)
                prefs.recordPostedNotification(currentUserId, notifId)
            }
        }
    }

    private fun parseIsoToUtcMillis(iso: String?): Long? {
        return NotificationDeliveryEvaluator.parseIsoToUtcMillis(iso)
    }

    companion object {
        private const val TAG = "NotificationScheduler"

        @Volatile
        private var instance: NotificationScheduler? = null

        fun getInstance(context: Context): NotificationScheduler {
            return instance ?: synchronized(this) {
                instance ?: NotificationScheduler(context.applicationContext).also { instance = it }
            }
        }

        @androidx.annotation.VisibleForTesting
        fun resetForTesting() {
            instance = null
        }
    }
}
