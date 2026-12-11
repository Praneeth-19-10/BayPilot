package com.parksmart.app.notifications

import com.parksmart.app.notifications.NotificationDeliveryEvaluator.DeliveryDecision
import com.parksmart.app.notifications.NotificationDeliveryEvaluator.ServerReservationState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure Evaluator Tests verifying the 8-point server-authoritative boundary,
 * fail-closed mandatory backend validation, and useful-delivery timing policies.
 */
class NotificationDeliveryEvaluatorTest {

    private val userA = 101
    private val userB = 102
    private val reservationId = 25
    private val standardExpiry = 1_700_000_600_000L // arbitrary fixed epoch millis
    private val standardNow = 1_700_000_000_000L    // 600s before expiry (in 10m window)

    // --- 1. Session & Identity Validation ---

    @Test
    fun testSuppressWhenNoActiveSession() {
        val decision = NotificationDeliveryEvaluator.evaluateHoldReminder(
            scheduledUserId = userA,
            currentUserId = null,
            hasActiveSession = false,
            reservationId = reservationId,
            expiryMillis = standardExpiry,
            currentTimeMillis = standardNow,
            leadMinutes = 10,
            categoryEnabled = true,
            isAlreadyDelivered = false,
            serverReservation = ServerReservationState(reservationId, userA, "PENDING_PAYMENT", false)
        )
        assertTrue(decision is DeliveryDecision.Suppress)
        assertTrue((decision as DeliveryDecision.Suppress).reason.contains("No active authenticated session"))
    }

    @Test
    fun testSuppressOnAccountMismatch() {
        val decision = NotificationDeliveryEvaluator.evaluateHoldReminder(
            scheduledUserId = userA,
            currentUserId = userB,
            hasActiveSession = true,
            reservationId = reservationId,
            expiryMillis = standardExpiry,
            currentTimeMillis = standardNow,
            leadMinutes = 10,
            categoryEnabled = true,
            isAlreadyDelivered = false,
            serverReservation = ServerReservationState(reservationId, userA, "PENDING_PAYMENT", false)
        )
        assertTrue(decision is DeliveryDecision.Suppress)
        assertTrue((decision as DeliveryDecision.Suppress).reason.contains("Account mismatch"))
    }

    // --- 2. Fail-Closed Backend Validation ---

    @Test
    fun testFailClosedWhenServerReservationIsNull() {
        val decision = NotificationDeliveryEvaluator.evaluateHoldReminder(
            scheduledUserId = userA,
            currentUserId = userA,
            hasActiveSession = true,
            reservationId = reservationId,
            expiryMillis = standardExpiry,
            currentTimeMillis = standardNow,
            leadMinutes = 10,
            categoryEnabled = true,
            isAlreadyDelivered = false,
            serverReservation = null // Missing backend data
        )
        assertTrue("Must fail closed and suppress when server reservation is null", decision is DeliveryDecision.Suppress)
        assertTrue((decision as DeliveryDecision.Suppress).reason.contains("Mandatory backend validation failed"))
    }

    @Test
    fun testCancelWorkOnOwnerMismatch() {
        val decision = NotificationDeliveryEvaluator.evaluateHoldReminder(
            scheduledUserId = userA,
            currentUserId = userA,
            hasActiveSession = true,
            reservationId = reservationId,
            expiryMillis = standardExpiry,
            currentTimeMillis = standardNow,
            leadMinutes = 10,
            categoryEnabled = true,
            isAlreadyDelivered = false,
            serverReservation = ServerReservationState(reservationId, userB, "PENDING_PAYMENT", false)
        )
        assertTrue(decision is DeliveryDecision.CancelStaleWork)
        assertEquals(reservationId, (decision as DeliveryDecision.CancelStaleWork).reservationId)
    }

    @Test
    fun testCancelWorkOnNullOwner() {
        val decision = NotificationDeliveryEvaluator.evaluateHoldReminder(
            scheduledUserId = userA,
            currentUserId = userA,
            hasActiveSession = true,
            reservationId = reservationId,
            expiryMillis = standardExpiry,
            currentTimeMillis = standardNow,
            leadMinutes = 10,
            categoryEnabled = true,
            isAlreadyDelivered = false,
            serverReservation = ServerReservationState(reservationId, null, "PENDING_PAYMENT", false)
        )
        assertTrue(decision is DeliveryDecision.CancelStaleWork)
        assertEquals(reservationId, (decision as DeliveryDecision.CancelStaleWork).reservationId)
    }

    @Test
    fun testCancelWorkOnZeroOwner() {
        val decision = NotificationDeliveryEvaluator.evaluateHoldReminder(
            scheduledUserId = userA,
            currentUserId = userA,
            hasActiveSession = true,
            reservationId = reservationId,
            expiryMillis = standardExpiry,
            currentTimeMillis = standardNow,
            leadMinutes = 10,
            categoryEnabled = true,
            isAlreadyDelivered = false,
            serverReservation = ServerReservationState(reservationId, 0, "PENDING_PAYMENT", false)
        )
        assertTrue(decision is DeliveryDecision.CancelStaleWork)
        assertEquals(reservationId, (decision as DeliveryDecision.CancelStaleWork).reservationId)
    }

    // --- 3. Terminal State Invalidation ---

    @Test
    fun testCancelWorkOnConfirmedReservation() {
        val decision = NotificationDeliveryEvaluator.evaluateHoldReminder(
            scheduledUserId = userA,
            currentUserId = userA,
            hasActiveSession = true,
            reservationId = reservationId,
            expiryMillis = standardExpiry,
            currentTimeMillis = standardNow,
            leadMinutes = 10,
            categoryEnabled = true,
            isAlreadyDelivered = false,
            serverReservation = ServerReservationState(reservationId, userA, "CONFIRMED", false)
        )
        assertTrue(decision is DeliveryDecision.CancelStaleWork)
    }

    @Test
    fun testCancelWorkOnCheckedInReservation() {
        val decision = NotificationDeliveryEvaluator.evaluateHoldReminder(
            scheduledUserId = userA,
            currentUserId = userA,
            hasActiveSession = true,
            reservationId = reservationId,
            expiryMillis = standardExpiry,
            currentTimeMillis = standardNow,
            leadMinutes = 10,
            categoryEnabled = true,
            isAlreadyDelivered = false,
            serverReservation = ServerReservationState(reservationId, userA, "CHECKED_IN", false)
        )
        assertTrue(decision is DeliveryDecision.CancelStaleWork)
    }

    @Test
    fun testCancelWorkOnCancelledReservation() {
        val decision = NotificationDeliveryEvaluator.evaluateHoldReminder(
            scheduledUserId = userA,
            currentUserId = userA,
            hasActiveSession = true,
            reservationId = reservationId,
            expiryMillis = standardExpiry,
            currentTimeMillis = standardNow,
            leadMinutes = 10,
            categoryEnabled = true,
            isAlreadyDelivered = false,
            serverReservation = ServerReservationState(reservationId, userA, "CANCELLED", false)
        )
        assertTrue(decision is DeliveryDecision.CancelStaleWork)
    }

    // --- 4. Useful-Delivery Timing Policy ---

    @Test
    fun testDeliverWithinUsefulWindow10m() {
        // 600s remaining: within [301..660]
        val decision = NotificationDeliveryEvaluator.evaluateHoldReminder(
            scheduledUserId = userA,
            currentUserId = userA,
            hasActiveSession = true,
            reservationId = reservationId,
            expiryMillis = standardExpiry,
            currentTimeMillis = standardExpiry - 500_000L, // 500s remaining
            leadMinutes = 10,
            categoryEnabled = true,
            isAlreadyDelivered = false,
            serverReservation = ServerReservationState(reservationId, userA, "PENDING_PAYMENT", false)
        )
        assertEquals(DeliveryDecision.Deliver, decision)
    }

    @Test
    fun testSuppressDelayed10mReminderWhenRemainingTimeTooShort() {
        // Doze delayed execution to only 120 seconds remaining (<= 300s): too late for 10m warning!
        val decision = NotificationDeliveryEvaluator.evaluateHoldReminder(
            scheduledUserId = userA,
            currentUserId = userA,
            hasActiveSession = true,
            reservationId = reservationId,
            expiryMillis = standardExpiry,
            currentTimeMillis = standardExpiry - 120_000L, // 120s remaining
            leadMinutes = 10,
            categoryEnabled = true,
            isAlreadyDelivered = false,
            serverReservation = ServerReservationState(reservationId, userA, "PENDING_PAYMENT", false)
        )
        assertTrue("Delayed 10m reminder must be cancelled as stale", decision is DeliveryDecision.CancelStaleWork)
        assertTrue((decision as DeliveryDecision.CancelStaleWork).reason.contains("too late to be useful"))
    }

    @Test
    fun testDeliverWithinUsefulWindow5m() {
        // 5m alert with 200s remaining: within [61..360]
        val decision = NotificationDeliveryEvaluator.evaluateHoldReminder(
            scheduledUserId = userA,
            currentUserId = userA,
            hasActiveSession = true,
            reservationId = reservationId,
            expiryMillis = standardExpiry,
            currentTimeMillis = standardExpiry - 200_000L,
            leadMinutes = 5,
            categoryEnabled = true,
            isAlreadyDelivered = false,
            serverReservation = ServerReservationState(reservationId, userA, "PENDING_PAYMENT", false)
        )
        assertEquals(DeliveryDecision.Deliver, decision)
    }

    @Test
    fun testSuppressDelayed5mReminderWhenRemainingTimeTooShort() {
        // 5m alert delayed to 30s remaining (<= 60s): stale, 1m tier takes precedence
        val decision = NotificationDeliveryEvaluator.evaluateHoldReminder(
            scheduledUserId = userA,
            currentUserId = userA,
            hasActiveSession = true,
            reservationId = reservationId,
            expiryMillis = standardExpiry,
            currentTimeMillis = standardExpiry - 30_000L,
            leadMinutes = 5,
            categoryEnabled = true,
            isAlreadyDelivered = false,
            serverReservation = ServerReservationState(reservationId, userA, "PENDING_PAYMENT", false)
        )
        assertTrue(decision is DeliveryDecision.CancelStaleWork)
    }

    @Test
    fun testDeliverWithinUsefulWindow1m() {
        // 1m alert with 45s remaining: within [1..90]
        val decision = NotificationDeliveryEvaluator.evaluateHoldReminder(
            scheduledUserId = userA,
            currentUserId = userA,
            hasActiveSession = true,
            reservationId = reservationId,
            expiryMillis = standardExpiry,
            currentTimeMillis = standardExpiry - 45_000L,
            leadMinutes = 1,
            categoryEnabled = true,
            isAlreadyDelivered = false,
            serverReservation = ServerReservationState(reservationId, userA, "PENDING_PAYMENT", false)
        )
        assertEquals(DeliveryDecision.Deliver, decision)
    }

    @Test
    fun testCancelWorkWhenHoldAlreadyExpired() {
        // Current time is 10s past expiry
        val decision = NotificationDeliveryEvaluator.evaluateHoldReminder(
            scheduledUserId = userA,
            currentUserId = userA,
            hasActiveSession = true,
            reservationId = reservationId,
            expiryMillis = standardExpiry,
            currentTimeMillis = standardExpiry + 10_000L,
            leadMinutes = 1,
            categoryEnabled = true,
            isAlreadyDelivered = false,
            serverReservation = ServerReservationState(reservationId, userA, "PENDING_PAYMENT", true)
        )
        assertTrue(decision is DeliveryDecision.CancelStaleWork)
        val reason = (decision as DeliveryDecision.CancelStaleWork).reason
        assertTrue("Reason must mention expiry: $reason", reason.contains("expired") || reason.contains("already passed"))
    }

    // --- 5. User Preferences & Deduplication ---

    @Test
    fun testSuppressWhenCategoryDisabled() {
        val decision = NotificationDeliveryEvaluator.evaluateHoldReminder(
            scheduledUserId = userA,
            currentUserId = userA,
            hasActiveSession = true,
            reservationId = reservationId,
            expiryMillis = standardExpiry,
            currentTimeMillis = standardNow,
            leadMinutes = 10,
            categoryEnabled = false,
            isAlreadyDelivered = false,
            serverReservation = ServerReservationState(reservationId, userA, "PENDING_PAYMENT", false)
        )
        assertTrue(decision is DeliveryDecision.Suppress)
        assertTrue((decision as DeliveryDecision.Suppress).reason.contains("category is disabled"))
    }

    @Test
    fun testSuppressWhenAlreadyDelivered() {
        val decision = NotificationDeliveryEvaluator.evaluateHoldReminder(
            scheduledUserId = userA,
            currentUserId = userA,
            hasActiveSession = true,
            reservationId = reservationId,
            expiryMillis = standardExpiry,
            currentTimeMillis = standardNow,
            leadMinutes = 10,
            categoryEnabled = true,
            isAlreadyDelivered = true,
            serverReservation = ServerReservationState(reservationId, userA, "PENDING_PAYMENT", false)
        )
        assertTrue(decision is DeliveryDecision.Suppress)
        assertTrue((decision as DeliveryDecision.Suppress).reason.contains("already been delivered"))
    }

    // --- 6. Mutually Exclusive Boundary Tests & Distinct Timing Outcomes ---

    @Test
    fun testMutuallyExclusiveWindowsAt330Seconds() {
        val remainingSeconds = 330L
        val now = standardExpiry - remainingSeconds * 1000L
        val serverState = ServerReservationState(reservationId, userA, "PENDING_PAYMENT", false)

        // Only 10m tier is useful at 330s
        assertTrue("10m reminder must be useful at 330s", NotificationDeliveryEvaluator.isReminderTimingUseful(remainingSeconds, 10))
        assertFalse("5m reminder must NOT be useful at 330s", NotificationDeliveryEvaluator.isReminderTimingUseful(remainingSeconds, 5))
        assertFalse("1m reminder must NOT be useful at 330s", NotificationDeliveryEvaluator.isReminderTimingUseful(remainingSeconds, 1))

        assertEquals(NotificationDeliveryEvaluator.TimingState.DELIVER, NotificationDeliveryEvaluator.getTimingState(remainingSeconds, 10))
        assertEquals(NotificationDeliveryEvaluator.TimingState.NOT_YET_DUE, NotificationDeliveryEvaluator.getTimingState(remainingSeconds, 5))
        assertEquals(NotificationDeliveryEvaluator.TimingState.NOT_YET_DUE, NotificationDeliveryEvaluator.getTimingState(remainingSeconds, 1))

        val decision10m = NotificationDeliveryEvaluator.evaluateHoldReminder(
            userA, userA, true, reservationId, standardExpiry, now, 10, true, false, serverState
        )
        val decision5m = NotificationDeliveryEvaluator.evaluateHoldReminder(
            userA, userA, true, reservationId, standardExpiry, now, 5, true, false, serverState
        )
        val decision1m = NotificationDeliveryEvaluator.evaluateHoldReminder(
            userA, userA, true, reservationId, standardExpiry, now, 1, true, false, serverState
        )

        assertEquals("10m reminder must deliver at 330s", DeliveryDecision.Deliver, decision10m)
        assertTrue("5m reminder must be NOT_YET_DUE at 330s (preserved)", decision5m is DeliveryDecision.NotYetDue)
        assertEquals(30L, (decision5m as DeliveryDecision.NotYetDue).delaySeconds)
        assertTrue("1m reminder must be NOT_YET_DUE at 330s (preserved)", decision1m is DeliveryDecision.NotYetDue)
        assertEquals(270L, (decision1m as DeliveryDecision.NotYetDue).delaySeconds)
    }

    @Test
    fun testMutuallyExclusiveWindowsAt200Seconds() {
        val remainingSeconds = 200L
        val now = standardExpiry - remainingSeconds * 1000L
        val serverState = ServerReservationState(reservationId, userA, "PENDING_PAYMENT", false)

        assertEquals(NotificationDeliveryEvaluator.TimingState.STALE, NotificationDeliveryEvaluator.getTimingState(remainingSeconds, 10))
        assertEquals(NotificationDeliveryEvaluator.TimingState.DELIVER, NotificationDeliveryEvaluator.getTimingState(remainingSeconds, 5))
        assertEquals(NotificationDeliveryEvaluator.TimingState.NOT_YET_DUE, NotificationDeliveryEvaluator.getTimingState(remainingSeconds, 1))

        val decision10m = NotificationDeliveryEvaluator.evaluateHoldReminder(
            userA, userA, true, reservationId, standardExpiry, now, 10, true, false, serverState
        )
        val decision5m = NotificationDeliveryEvaluator.evaluateHoldReminder(
            userA, userA, true, reservationId, standardExpiry, now, 5, true, false, serverState
        )
        val decision1m = NotificationDeliveryEvaluator.evaluateHoldReminder(
            userA, userA, true, reservationId, standardExpiry, now, 1, true, false, serverState
        )

        assertTrue("10m reminder must be cancelled as stale at 200s", decision10m is DeliveryDecision.CancelStaleWork)
        assertEquals("5m reminder must deliver at 200s", DeliveryDecision.Deliver, decision5m)
        assertTrue("1m reminder must be NOT_YET_DUE at 200s (preserved)", decision1m is DeliveryDecision.NotYetDue)
        assertEquals(140L, (decision1m as DeliveryDecision.NotYetDue).delaySeconds)
    }

    @Test
    fun testMutuallyExclusiveWindowsAt75Seconds() {
        val remainingSeconds = 75L
        val now = standardExpiry - remainingSeconds * 1000L
        val serverState = ServerReservationState(reservationId, userA, "PENDING_PAYMENT", false)

        // Only 5m tier is useful at 75s
        assertFalse("10m reminder must NOT be useful at 75s", NotificationDeliveryEvaluator.isReminderTimingUseful(remainingSeconds, 10))
        assertTrue("5m reminder must be useful at 75s", NotificationDeliveryEvaluator.isReminderTimingUseful(remainingSeconds, 5))
        assertFalse("1m reminder must NOT be useful at 75s", NotificationDeliveryEvaluator.isReminderTimingUseful(remainingSeconds, 1))

        assertEquals(NotificationDeliveryEvaluator.TimingState.STALE, NotificationDeliveryEvaluator.getTimingState(remainingSeconds, 10))
        assertEquals(NotificationDeliveryEvaluator.TimingState.DELIVER, NotificationDeliveryEvaluator.getTimingState(remainingSeconds, 5))
        assertEquals(NotificationDeliveryEvaluator.TimingState.NOT_YET_DUE, NotificationDeliveryEvaluator.getTimingState(remainingSeconds, 1))

        val decision10m = NotificationDeliveryEvaluator.evaluateHoldReminder(
            userA, userA, true, reservationId, standardExpiry, now, 10, true, false, serverState
        )
        val decision5m = NotificationDeliveryEvaluator.evaluateHoldReminder(
            userA, userA, true, reservationId, standardExpiry, now, 5, true, false, serverState
        )
        val decision1m = NotificationDeliveryEvaluator.evaluateHoldReminder(
            userA, userA, true, reservationId, standardExpiry, now, 1, true, false, serverState
        )

        assertTrue("10m reminder must be cancelled as stale at 75s", decision10m is DeliveryDecision.CancelStaleWork)
        assertEquals("5m reminder must deliver at 75s", DeliveryDecision.Deliver, decision5m)
        assertTrue("1m reminder must be NOT_YET_DUE at 75s (preserved)", decision1m is DeliveryDecision.NotYetDue)
        assertEquals(15L, (decision1m as DeliveryDecision.NotYetDue).delaySeconds)
    }

    @Test
    fun testMutuallyExclusiveWindowsAt45Seconds() {
        val remainingSeconds = 45L
        val now = standardExpiry - remainingSeconds * 1000L
        val serverState = ServerReservationState(reservationId, userA, "PENDING_PAYMENT", false)

        assertEquals(NotificationDeliveryEvaluator.TimingState.STALE, NotificationDeliveryEvaluator.getTimingState(remainingSeconds, 10))
        assertEquals(NotificationDeliveryEvaluator.TimingState.STALE, NotificationDeliveryEvaluator.getTimingState(remainingSeconds, 5))
        assertEquals(NotificationDeliveryEvaluator.TimingState.DELIVER, NotificationDeliveryEvaluator.getTimingState(remainingSeconds, 1))

        val decision10m = NotificationDeliveryEvaluator.evaluateHoldReminder(
            userA, userA, true, reservationId, standardExpiry, now, 10, true, false, serverState
        )
        val decision5m = NotificationDeliveryEvaluator.evaluateHoldReminder(
            userA, userA, true, reservationId, standardExpiry, now, 5, true, false, serverState
        )
        val decision1m = NotificationDeliveryEvaluator.evaluateHoldReminder(
            userA, userA, true, reservationId, standardExpiry, now, 1, true, false, serverState
        )

        assertTrue("10m reminder must be cancelled as stale at 45s", decision10m is DeliveryDecision.CancelStaleWork)
        assertTrue("5m reminder must be cancelled as stale at 45s", decision5m is DeliveryDecision.CancelStaleWork)
        assertEquals("1m reminder must deliver at 45s", DeliveryDecision.Deliver, decision1m)
    }

    @Test
    fun testExactBoundaryValuesDoNotOverlap() {
        // 10m Tier: window [301..660]
        assertEquals(NotificationDeliveryEvaluator.TimingState.NOT_YET_DUE, NotificationDeliveryEvaluator.getTimingState(661L, 10))
        assertEquals(NotificationDeliveryEvaluator.TimingState.DELIVER, NotificationDeliveryEvaluator.getTimingState(660L, 10))
        assertEquals(NotificationDeliveryEvaluator.TimingState.DELIVER, NotificationDeliveryEvaluator.getTimingState(301L, 10))
        assertEquals(NotificationDeliveryEvaluator.TimingState.STALE, NotificationDeliveryEvaluator.getTimingState(300L, 10))

        // 5m Tier: window [61..300]
        assertEquals(NotificationDeliveryEvaluator.TimingState.NOT_YET_DUE, NotificationDeliveryEvaluator.getTimingState(301L, 5))
        assertEquals(NotificationDeliveryEvaluator.TimingState.DELIVER, NotificationDeliveryEvaluator.getTimingState(300L, 5))
        assertEquals(NotificationDeliveryEvaluator.TimingState.DELIVER, NotificationDeliveryEvaluator.getTimingState(61L, 5))
        assertEquals(NotificationDeliveryEvaluator.TimingState.STALE, NotificationDeliveryEvaluator.getTimingState(60L, 5))

        // 1m Tier: window [1..60]
        assertEquals(NotificationDeliveryEvaluator.TimingState.NOT_YET_DUE, NotificationDeliveryEvaluator.getTimingState(61L, 1))
        assertEquals(NotificationDeliveryEvaluator.TimingState.DELIVER, NotificationDeliveryEvaluator.getTimingState(60L, 1))
        assertEquals(NotificationDeliveryEvaluator.TimingState.DELIVER, NotificationDeliveryEvaluator.getTimingState(1L, 1))
        assertEquals(NotificationDeliveryEvaluator.TimingState.EXPIRED, NotificationDeliveryEvaluator.getTimingState(0L, 1))
        assertEquals(NotificationDeliveryEvaluator.TimingState.EXPIRED, NotificationDeliveryEvaluator.getTimingState(-1L, 1))
    }

    @Test
    fun testDelayedLowerPriorityReminderIsSuppressed() {
        // 10m reminder executes when remaining time is 250s (inside 5m window)
        val now = standardExpiry - 250_000L
        val serverState = ServerReservationState(reservationId, userA, "PENDING_PAYMENT", false)

        val decision10m = NotificationDeliveryEvaluator.evaluateHoldReminder(
            userA, userA, true, reservationId, standardExpiry, now, 10, true, false, serverState
        )
        assertTrue("Delayed 10m reminder must be cancelled as stale", decision10m is DeliveryDecision.CancelStaleWork)
        assertTrue((decision10m as DeliveryDecision.CancelStaleWork).reason.contains("too late to be useful"))

        // 5m reminder executes when remaining time is 45s (inside 1m window)
        val now1m = standardExpiry - 45_000L
        val decision5m = NotificationDeliveryEvaluator.evaluateHoldReminder(
            userA, userA, true, reservationId, standardExpiry, now1m, 5, true, false, serverState
        )
        assertTrue("Delayed 5m reminder must be cancelled as stale", decision5m is DeliveryDecision.CancelStaleWork)
        assertTrue((decision5m as DeliveryDecision.CancelStaleWork).reason.contains("too late to be useful"))
    }

    @Test
    fun testExpiredHoldsRemainSuppressedAcrossAllTiers() {
        val nowExpired = standardExpiry + 5_000L
        val serverState = ServerReservationState(reservationId, userA, "PENDING_PAYMENT", true)

        for (tier in listOf(10, 5, 1)) {
            val decision = NotificationDeliveryEvaluator.evaluateHoldReminder(
                userA, userA, true, reservationId, standardExpiry, nowExpired, tier, true, false, serverState
            )
            assertTrue("Expired hold in tier $tier must cancel stale work", decision is DeliveryDecision.CancelStaleWork)
        }
    }

    // --- 7. Truthful Notification Content Generation Tests ---

    @Test
    fun testTruthfulNotificationContentAtSpecificRemainingSeconds() {
        // Scenario 1: 330 seconds remaining (~5.5 minutes)
        val (title330, msg330WithBay) = NotificationDeliveryEvaluator.buildReminderContent(10, 330L, "A-01")
        val (_, msg330Generic) = NotificationDeliveryEvaluator.buildReminderContent(10, 330L, null)
        assertEquals("Hold Expiry Warning", title330)
        assertEquals("Your parking hold for bay A-01 expires in approximately 5 minutes.", msg330WithBay)
        assertEquals("Your parking hold expires in approximately 5 minutes.", msg330Generic)
        // 5 minutes (300s) <= 330s: never promises more time!

        // Scenario 2: 200 seconds remaining (~3.3 minutes)
        val (title200, msg200WithBay) = NotificationDeliveryEvaluator.buildReminderContent(5, 200L, "A-01")
        val (_, msg200Generic) = NotificationDeliveryEvaluator.buildReminderContent(5, 200L, null)
        assertEquals("Hold Expiry Alert", title200)
        assertEquals("Your parking hold for bay A-01 expires in approximately 3 minutes.", msg200WithBay)
        assertEquals("Your parking hold expires in approximately 3 minutes.", msg200Generic)
        // 3 minutes (180s) <= 200s: never promises more time!

        // Scenario 3: 75 seconds remaining (1.25 minutes)
        val (title75, msg75WithBay) = NotificationDeliveryEvaluator.buildReminderContent(5, 75L, "A-01")
        val (_, msg75Generic) = NotificationDeliveryEvaluator.buildReminderContent(5, 75L, null)
        assertEquals("Hold Expiry Alert", title75)
        assertEquals("Your parking hold for bay A-01 expires in approximately 1 minute.", msg75WithBay)
        assertEquals("Your parking hold expires in approximately 1 minute.", msg75Generic)
        // 1 minute (60s) <= 75s: never promises more time!

        // Scenario 4: 45 seconds remaining (< 1 minute)
        val (title45, msg45WithBay) = NotificationDeliveryEvaluator.buildReminderContent(1, 45L, "A-01")
        val (_, msg45Generic) = NotificationDeliveryEvaluator.buildReminderContent(1, 45L, null)
        assertEquals("Final Warning: Hold Expiring Soon", title45)
        assertEquals("Your parking hold for bay A-01 expires in less than 1 minute.", msg45WithBay)
        assertEquals("Your parking hold expires in less than 1 minute.", msg45Generic)
    }
}
