package com.parksmart.app.notifications

import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Pure evaluation engine for verifying scheduled notifications prior to dispatch.
 * Enforces the strict server-authoritative verification boundary and useful-timing policies:
 * 1. Active authenticated session exists.
 * 2. Currently logged-in user matches scheduled job user ID.
 * 3. Mandatory verified server reservation state present (FAILS CLOSED on null).
 * 4. Reservation belongs to that user (suppresses and cancels work on mismatch).
 * 5. Reservation is an eligible pending hold (PENDING_PAYMENT or PENDING).
 * 6. Reservation has not reached terminal state (CONFIRMED, CHECKED_IN, CANCELLED, COMPLETED, EXPIRED).
 * 7. Server expiry timestamp has not passed (rejects late/delayed execution).
 * 8. Timing is within the explicit useful-delivery window for the specific lead-time tier.
 * 9. Account-scoped category notification preference is enabled.
 * 10. Notification deduplication key has not already been marked as sent for this account.
 */
object NotificationDeliveryEvaluator {

    sealed class DeliveryDecision {
        object Deliver : DeliveryDecision()
        data class Suppress(val reason: String) : DeliveryDecision()
        data class CancelStaleWork(
            val reservationId: Int,
            val reason: String,
            val leadMinutes: Int? = null,
            val cancelAllForReservation: Boolean = false
        ) : DeliveryDecision()
        data class NotYetDue(
            val reservationId: Int,
            val remainingSeconds: Long,
            val leadMinutes: Int,
            val delaySeconds: Long,
            val reason: String
        ) : DeliveryDecision()
        data class Retry(val reason: String) : DeliveryDecision()
    }

    data class ServerReservationState(
        val reservationId: Int,
        val userId: Int? = null,
        val status: String,
        val isExpired: Boolean,
        val serverExpiryMillis: Long? = null,
        val slotCode: String? = null
    )

    fun parseIsoToUtcMillis(iso: String?): Long? {
        if (iso.isNullOrBlank()) return null
        val trimmed = iso.trim()
        val spaceNormalized = if (trimmed.length > 10 && trimmed[10] == ' ') {
            trimmed.substring(0, 10) + 'T' + trimmed.substring(11)
        } else {
            trimmed
        }
        return try {
            OffsetDateTime.parse(spaceNormalized, DateTimeFormatter.ISO_OFFSET_DATE_TIME)
                .toInstant()
                .toEpochMilli()
        } catch (_: Exception) {
            try {
                // Backend contract: naive timestamps without explicit offset represent UTC.
                LocalDateTime.parse(spaceNormalized, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                    .toInstant(ZoneOffset.UTC)
                    .toEpochMilli()
            } catch (_: Exception) {
                null
            }
        }
    }

    /**
     * Builds truthful notification title and body based on remaining time and tier.
     * Ensures displayed wording never promises more time than the actual expiry allows.
     */
    fun buildReminderContent(
        leadMinutes: Int,
        remainingSeconds: Long,
        slotCode: String? = null
    ): Pair<String, String> {
        val title = when (leadMinutes) {
            10 -> "Hold Expiry Warning"
            5 -> "Hold Expiry Alert"
            1 -> "Final Warning: Hold Expiring Soon"
            else -> "Parking Hold Expiry Warning"
        }

        val bayPrefix = if (!slotCode.isNullOrBlank() && slotCode != "N/A") " for bay $slotCode" else ""
        val remainingMinutes = remainingSeconds / 60

        val message = when {
            remainingMinutes > 1 -> "Your parking hold$bayPrefix expires in approximately $remainingMinutes minutes."
            remainingMinutes == 1L -> "Your parking hold$bayPrefix expires in approximately 1 minute."
            remainingSeconds in 1..59 -> "Your parking hold$bayPrefix expires in less than 1 minute."
            else -> "Your parking hold$bayPrefix is expiring soon."
        }

        return Pair(title, message)
    }

    enum class TimingState {
        NOT_YET_DUE,
        DELIVER,
        STALE,
        EXPIRED
    }

    /**
     * Determines the timing state of a reminder tier based on remaining seconds.
     *
     * Window specifications:
     * - 10-minute alert: [301 .. 660] seconds.
     *   > 660s: NOT_YET_DUE (future work preserved)
     *   301..660s: DELIVER
     *   1..300s: STALE (5m / 1m tiers take precedence)
     * - 5-minute alert: [61 .. 300] seconds.
     *   > 300s: NOT_YET_DUE (future work preserved)
     *   61..300s: DELIVER
     *   1..60s: STALE (1m tier takes precedence)
     * - 1-minute alert: [1 .. 60] seconds.
     *   > 60s: NOT_YET_DUE (future work preserved)
     *   1..60s: DELIVER
     * - Expired (<= 0 seconds): EXPIRED across all tiers.
     */
    fun getTimingState(remainingSeconds: Long, leadMinutes: Int): TimingState {
        if (remainingSeconds <= 0) return TimingState.EXPIRED
        return when (leadMinutes) {
            10 -> when {
                remainingSeconds > 660 -> TimingState.NOT_YET_DUE
                remainingSeconds in 301..660 -> TimingState.DELIVER
                else -> TimingState.STALE
            }
            5 -> when {
                remainingSeconds > 300 -> TimingState.NOT_YET_DUE
                remainingSeconds in 61..300 -> TimingState.DELIVER
                else -> TimingState.STALE
            }
            1 -> when {
                remainingSeconds > 60 -> TimingState.NOT_YET_DUE
                remainingSeconds in 1..60 -> TimingState.DELIVER
                else -> TimingState.STALE
            }
            else -> TimingState.STALE
        }
    }

    /**
     * Determines whether a reminder is within its mutually exclusive useful-delivery window based on remaining seconds.
     */
    fun isReminderTimingUseful(remainingSeconds: Long, leadMinutes: Int): Boolean {
        return getTimingState(remainingSeconds, leadMinutes) == TimingState.DELIVER
    }

    fun evaluateHoldReminder(
        scheduledUserId: Int,
        currentUserId: Int?,
        hasActiveSession: Boolean,
        reservationId: Int,
        expiryMillis: Long,
        currentTimeMillis: Long,
        leadMinutes: Int,
        categoryEnabled: Boolean,
        isAlreadyDelivered: Boolean,
        serverReservation: ServerReservationState?
    ): DeliveryDecision {
        // 1. Authenticated session and positive user identity exist (fail closed on 0 or negative IDs)
        if (!hasActiveSession || currentUserId == null || currentUserId <= 0 || scheduledUserId <= 0) {
            return DeliveryDecision.Suppress("No active authenticated session")
        }

        // 2. Currently logged-in user matches scheduled user ID
        if (currentUserId != scheduledUserId) {
            return DeliveryDecision.Suppress(
                "Account mismatch: logged-in user ($currentUserId) does not match scheduled reminder user ($scheduledUserId)"
            )
        }

        // 3. Relevant account-scoped notification preference enabled
        if (!categoryEnabled) {
            return DeliveryDecision.Suppress("Notification category is disabled in user preferences")
        }

        // 4. Deduplication check for this specific account and event
        if (isAlreadyDelivered) {
            return DeliveryDecision.Suppress("Notification has already been delivered for this account and event")
        }

        // 5. Mandatory authoritative backend reservation validation (FAIL CLOSED!)
        if (serverReservation == null) {
            return DeliveryDecision.Suppress(
                "Mandatory backend validation failed: missing verified server reservation response"
            )
        }

        // 6. Ownership verification (must have valid non-default user ID matching scheduled user)
        if (serverReservation.userId == null || serverReservation.userId <= 0 || serverReservation.userId != scheduledUserId) {
            return DeliveryDecision.CancelStaleWork(
                reservationId = reservationId,
                reason = "Reservation ${serverReservation.reservationId} has invalid or mismatched owner (${serverReservation.userId}), scheduled for $scheduledUserId",
                cancelAllForReservation = true
            )
        }

        // 7. Status verification (active hold only)
        val statusUpper = serverReservation.status.uppercase()
        if (statusUpper in listOf("CONFIRMED", "CHECKED_IN", "CANCELLED", "COMPLETED", "EXPIRED") || serverReservation.isExpired) {
            return DeliveryDecision.CancelStaleWork(
                reservationId = reservationId,
                reason = "Reservation $reservationId is no longer an active hold (status: $statusUpper, expired: ${serverReservation.isExpired})",
                cancelAllForReservation = true
            )
        }

        if (statusUpper !in listOf("PENDING_PAYMENT", "PENDING")) {
            return DeliveryDecision.CancelStaleWork(
                reservationId = reservationId,
                reason = "Reservation $reservationId has invalid hold status: $statusUpper",
                cancelAllForReservation = true
            )
        }

        // 8. Server-authoritative hold expiry & useful-window timing check
        val remainingSeconds = (expiryMillis - currentTimeMillis) / 1000
        val timingState = getTimingState(remainingSeconds, leadMinutes)

        return when (timingState) {
            TimingState.EXPIRED -> {
                DeliveryDecision.CancelStaleWork(
                    reservationId = reservationId,
                    reason = "Hold expiry timestamp has already passed (now=$currentTimeMillis, expiry=$expiryMillis)",
                    leadMinutes = leadMinutes,
                    cancelAllForReservation = true
                )
            }
            TimingState.NOT_YET_DUE -> {
                val targetSeconds = leadMinutes * 60L
                val delaySeconds = maxOf(1L, remainingSeconds - targetSeconds)
                DeliveryDecision.NotYetDue(
                    reservationId = reservationId,
                    remainingSeconds = remainingSeconds,
                    leadMinutes = leadMinutes,
                    delaySeconds = delaySeconds,
                    reason = "Reminder for ${leadMinutes}m is not yet due (${remainingSeconds}s remaining, target: ${targetSeconds}s)"
                )
            }
            TimingState.STALE -> {
                DeliveryDecision.CancelStaleWork(
                    reservationId = reservationId,
                    reason = "Reminder for ${leadMinutes}m is stale / too late to be useful (remaining: ${remainingSeconds}s)",
                    leadMinutes = leadMinutes,
                    cancelAllForReservation = false
                )
            }
            TimingState.DELIVER -> {
                DeliveryDecision.Deliver
            }
        }
    }
}
