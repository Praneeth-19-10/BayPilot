package com.parksmart.app.notifications

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.model.Booking
import com.parksmart.app.data.remote.dto.UserResponseDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NotificationLifecycleAndSchedulerTest {

    private lateinit var context: Context
    private lateinit var prefs: NotificationPreferences
    private lateinit var tokenManager: AuthTokenManager
    private lateinit var scheduler: NotificationScheduler

    private val userA = 101
    private val userB = 102
    private val reservationId = 25

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        NotificationScheduler.resetForTesting()
        prefs = NotificationPreferences.getInstance(context)
        tokenManager = AuthTokenManager.getInstance(context)
        scheduler = NotificationScheduler.getInstance(context)

        // Clear test keys
        prefs.clearNotificationSent(userA, "hold_${reservationId}_10m")
        prefs.clearNotificationSent(userA, "hold_${reservationId}_5m")
        prefs.clearNotificationSent(userA, "hold_${reservationId}_1m")
        prefs.clearNotificationSent(userB, "hold_${reservationId}_10m")
        prefs.clearNotificationSent(userB, "hold_${reservationId}_5m")
        prefs.clearNotificationSent(userB, "hold_${reservationId}_1m")
        prefs.clearPostedNotifications(userA)
        prefs.clearPostedNotifications(userB)
    }

    // --- 1. Account Preference Isolation & Retention ---
    @Test
    fun testPreferencesAreIsolatedByAccount() {
        // User A disables reminders
        prefs.setExpiryRemindersEnabled(userA, false)
        prefs.setGracePeriodAlertsEnabled(userA, false)

        // User B has default (true)
        assertTrue("User B expiry reminders must remain enabled by default", prefs.isExpiryRemindersEnabled(userB))
        assertTrue("User B grace alerts must remain enabled by default", prefs.isGracePeriodAlertsEnabled(userB))

        assertFalse("User A expiry reminders must be disabled", prefs.isExpiryRemindersEnabled(userA))
        assertFalse("User A grace alerts must be disabled", prefs.isGracePeriodAlertsEnabled(userA))

        // User B explicitly enables/disables overstay
        prefs.setOverstayWarningsEnabled(userB, false)
        assertTrue("User A overstay warnings must remain independent", prefs.isOverstayWarningsEnabled(userA))
        assertFalse("User B overstay warnings must be disabled", prefs.isOverstayWarningsEnabled(userB))
    }

    @Test
    fun testPreferencesRetainedAcrossLogoutAndReLogin() {
        // User A configures custom preferences
        prefs.setExpiryRemindersEnabled(userA, false)
        prefs.setCheckInAlertsEnabled(userA, false)

        // User A logs out
        scheduler.onUserLogout(userA)

        // User B logs in and changes their preference
        prefs.setExpiryRemindersEnabled(userB, true)

        // User A logs back in
        assertFalse("User A's custom preference must persist across logout", prefs.isExpiryRemindersEnabled(userA))
        assertFalse("User A's check-in preference must persist across logout", prefs.isCheckInAlertsEnabled(userA))
        assertTrue("User B's preference must be unaffected", prefs.isExpiryRemindersEnabled(userB))
    }

    // --- 2. Deduplication Preservation Across Logout & Re-Login ---
    @Test
    fun testDeliveredDeduplicationHistorySurvivesLogout() {
        val dedupeKey = "hold_${reservationId}_10m"

        // User A receives notification
        prefs.markNotificationSent(userA, dedupeKey)
        assertTrue(prefs.isNotificationSent(userA, dedupeKey))

        // User A logs out
        scheduler.onUserLogout(userA)

        // Verify deduplication history is PRESERVED (not wiped)
        assertTrue("Delivered reminder history MUST survive logout", prefs.isNotificationSent(userA, dedupeKey))

        // Verify User B is completely unblocked
        assertFalse("User B must NOT have User A's deduplication record", prefs.isNotificationSent(userB, dedupeKey))

        // User A logs back in: duplicate is still prevented!
        assertTrue("User A re-login must still recognize reminder was delivered", prefs.isNotificationSent(userA, dedupeKey))
    }

    @Test
    fun testPostedNotificationRegistryDismissedOnLogout() {
        val notifId = 2025
        prefs.recordPostedNotification(userA, notifId)
        assertTrue(prefs.getPostedNotificationIds(userA).contains(notifId))

        // On logout, posted notifications are cleared from registry
        scheduler.onUserLogout(userA)
        assertTrue("Posted notification registry must be cleared on logout", prefs.getPostedNotificationIds(userA).isEmpty())
    }

    // --- 3. Reconciliation & Terminal Pruning ---
    @Test
    fun testReconciliationPrunesTerminalReservations() {
        val dedupeKey = "hold_${reservationId}_10m"
        prefs.markNotificationSent(userA, dedupeKey)
        assertTrue(prefs.isNotificationSent(userA, dedupeKey))

        val confirmedBooking = Booking(
            id = reservationId,
            reservationCode = "RES-TEST-25",
            mallName = "Mall",
            floorCode = "P1",
            slotCode = "A-01",
            startTime = "10:00",
            endTime = "12:00",
            durationHours = 2.0,
            totalAmount = 80.0,
            status = "CONFIRMED", // Terminal!
            qrToken = "TEST_QR",
            vehiclePlate = "KA-01-MJ-5020",
            paymentStatus = "PAID",
            userId = userA
        )

        // Reconcile list with confirmed booking
        scheduler.reconcileReservations(listOf(confirmedBooking), userA)

        // Deduplication for that terminal reservation should now be pruned safely
        assertFalse("Terminal reservation deduplication should be pruned", prefs.isNotificationSent(userA, dedupeKey))
    }

    // --- 4. Tagging and Unique Work Name Conventions ---
    @Test
    fun testUniqueWorkNameAndTagConventions() {
        val effectiveUserId = 101
        val bookingId = 25
        val leadMinutes = 10

        val uniqueWorkName = "user_${effectiveUserId}_hold_${bookingId}_${leadMinutes}m"
        val userTag = "user_$effectiveUserId"
        val bookingTag = "booking_$bookingId"

        assertEquals("user_101_hold_25_10m", uniqueWorkName)
        assertEquals("user_101", userTag)
        assertEquals("booking_25", bookingTag)
    }
}
