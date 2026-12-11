package com.parksmart.app.notifications

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.model.ActiveSessionDetail
import com.parksmart.app.data.model.Booking
import com.parksmart.app.data.model.NotificationCategory
import com.parksmart.app.data.model.NotificationItem
import com.parksmart.app.data.remote.dto.NotificationDto
import com.parksmart.app.data.remote.dto.UserResponseDto
import com.parksmart.app.data.repository.ApiException
import com.parksmart.app.data.repository.ParkSmartRepository
import com.parksmart.app.notifications.NotificationDeliveryEvaluator.DeliveryDecision
import com.parksmart.app.notifications.NotificationDeliveryEvaluator.ServerReservationState
import com.parksmart.app.notifications.NotificationDeliveryEvaluator.TimingState
import com.parksmart.app.ui.auth.FakeBaseApiService
import com.parksmart.app.ui.viewmodel.NotificationNavigationTarget
import com.parksmart.app.ui.viewmodel.NotificationViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import retrofit2.Response
import java.time.Instant
import java.util.TimeZone

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class NotificationReliabilityRemediationTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var tokenManager: AuthTokenManager
    private lateinit var prefs: NotificationPreferences
    private lateinit var scheduler: NotificationScheduler

    private val userA = UserResponseDto(
        id = 101,
        email = "alpha@baypilot.io",
        fullName = "User Alpha",
        role = "customer"
    )
    private val userB = UserResponseDto(
        id = 202,
        email = "beta@baypilot.io",
        fullName = "User Beta",
        role = "customer"
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        try {
            WorkManagerTestInitHelper.initializeTestWorkManager(context)
        } catch (_: IllegalStateException) {
            // WorkManager already initialized in test process
        }
        context.getSharedPreferences("parksmart_notification_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("parksmart_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
        NotificationHelper.clearDeliveredNotifications()
        tokenManager = AuthTokenManager.getInstance(context)
        prefs = NotificationPreferences.getInstance(context)
        scheduler = NotificationScheduler.getInstance(context)
        ShadowLooper.idleMainLooper()
    }

    @After
    fun tearDown() {
        ShadowLooper.idleMainLooper()
        NotificationHelper.clearDeliveredNotifications()
        tokenManager.clearSession()
        context.getSharedPreferences("parksmart_notification_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("parksmart_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
        Dispatchers.resetMain()
    }

    private fun buildSession(
        id: Int = 50,
        userId: Int = userA.id,
        bookedEndIso: String? = "2026-11-26T10:04:00Z",
        serverNowIso: String = "2026-11-26T10:00:00Z",
        isWithinGrace: Boolean = false,
        isOverstay: Boolean = false,
        graceMinutes: Int = 15,
        overstayRawMinutes: Int = 0,
        chargeableOverstayMinutes: Int = 0
    ) = ActiveSessionDetail(
        id = id,
        sessionCode = "SES-$id",
        reservationId = 77,
        slotId = 10,
        slotCode = "B1-A01",
        floorCode = "B1",
        mallName = "Nexus Grand Mall",
        userId = userId,
        entryTimeIso = "2026-11-26T08:00:00Z",
        entryTimeFormatted = "08:00 AM",
        status = "ACTIVE",
        bookedEndTimeIso = bookedEndIso,
        bookedEndTimeFormatted = "10:04 AM",
        serverCurrentTimeIso = serverNowIso,
        gracePeriodMinutes = graceMinutes,
        overstayRawMinutes = overstayRawMinutes,
        isWithinGrace = isWithinGrace,
        isOverstay = isOverstay,
        chargeableOverstayMinutes = chargeableOverstayMinutes,
        overstayPenaltyFee = chargeableOverstayMinutes * 2.0
    )

    // --- 1 & 2. Missing authenticated user fails closed; userId = 0 never used as fallback ---

    @Test
    fun missingAuthenticatedUserFailsClosedAcrossSchedulerPrefsRepoAndViewModel() = runTest(testDispatcher) {
        tokenManager.clearSession()

        // Session alerts must not deliver or record dedupe keys when signed out
        val session = buildSession(
            userId = userA.id,
            isWithinGrace = true,
            isOverstay = true,
            overstayRawMinutes = 12,
            chargeableOverstayMinutes = 15
        )
        scheduler.checkSessionAlerts(session)
        assertTrue(NotificationHelper.lastDeliveredNotifications.isEmpty())
        assertFalse(prefs.isNotificationSent(0, "session_${session.id}_departure_5m"))
        assertFalse(prefs.isNotificationSent(0, "session_${session.id}_grace_started"))
        assertFalse(prefs.isNotificationSent(0, "session_${session.id}_penalty_15"))

        // Explicit userId = 0 or null fails closed on preferences and evaluator
        assertFalse(prefs.isExpiryRemindersEnabled(null))
        assertFalse(prefs.isOverstayWarningsEnabled(0))
        assertFalse(prefs.isNotificationCategoryEnabled("reminders", 0))
        assertFalse(prefs.isNotificationCategoryEnabled("overstay", null))

        val zeroEval = NotificationDeliveryEvaluator.evaluateHoldReminder(
            scheduledUserId = 0,
            currentUserId = 0,
            hasActiveSession = true,
            reservationId = 12,
            expiryMillis = 2_000_000_000_000L,
            currentTimeMillis = 1_999_999_700_000L,
            leadMinutes = 5,
            categoryEnabled = true,
            isAlreadyDelivered = false,
            serverReservation = ServerReservationState(12, 0, "PENDING_PAYMENT", false)
        )
        assertTrue(zeroEval is DeliveryDecision.Suppress)

        // Hold scheduling without authenticated user or with userId = 0 does not enqueue WorkManager jobs
        val holdBooking = Booking(
            id = 91,
            reservationCode = "RES-91",
            mallName = "Nexus",
            floorCode = "B1",
            slotCode = "B1-A09",
            startTime = "10:00",
            endTime = "12:00",
            durationHours = 2.0,
            totalAmount = 80.0,
            status = "PENDING_PAYMENT",
            qrToken = "",
            vehiclePlate = "KA-01-AB-1234",
            paymentStatus = "PENDING",
            expiresAt = Instant.now().plusSeconds(500).toString(),
            userId = userA.id
        )
        scheduler.scheduleHoldReminders(holdBooking, userId = null)
        scheduler.scheduleHoldReminders(holdBooking.copy(userId = 0), userId = 0)
        val workInfos = WorkManager.getInstance(context).getWorkInfosByTag("booking_91").get()
        assertTrue(workInfos.isEmpty())

        // Repository & NotificationViewModel fail closed when unauthenticated (never passing unscoped items)
        var apiCalled = false
        val api = object : FakeBaseApiService() {
            override suspend fun getNotifications(): Response<List<NotificationDto>> {
                apiCalled = true
                return Response.success(
                    listOf(
                        NotificationDto(id = 1, userId = userA.id, title = "Secret", message = "Private")
                    )
                )
            }
        }
        val repo = ParkSmartRepository(context, api = api, tokenManager = tokenManager)
        val repoRes = repo.getNotifications()
        assertTrue(repoRes.isFailure)
        assertTrue(repoRes.exceptionOrNull() is ApiException)
        assertFalse("Unauthenticated repository call must fail closed before network", apiCalled)

        val vm = NotificationViewModel(repo)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.notifications.isEmpty())
        assertNull(vm.uiState.value.ownerUserId)
        assertNotNull(vm.uiState.value.errorMessage)

        var navTarget: NotificationNavigationTarget? = null
        vm.onNotificationClicked(
            NotificationItem(
                id = 1,
                userId = userA.id,
                title = "Booking",
                message = "RES-91",
                type = NotificationCategory.RESERVATION
            )
        ) { navTarget = it }
        assertTrue(navTarget is NotificationNavigationTarget.DetailOnly)
    }

    // --- 3. User A notifications cannot be delivered to User B ---

    @Test
    fun userANotificationsAndSessionAlertsCannotLeakToUserB() = runTest(testDispatcher) {
        tokenManager.saveSession("jwt_b", userB)

        // Session belongs to User A, active user is User B -> must suppress
        val userASession = buildSession(
            id = 51,
            userId = userA.id,
            bookedEndIso = "2026-11-26T10:03:00Z",
            serverNowIso = "2026-11-26T10:00:00Z"
        )
        scheduler.checkSessionAlerts(userASession)
        assertTrue(NotificationHelper.lastDeliveredNotifications.isEmpty())

        // Cross-user hold scheduling suppressed
        val userAHold = Booking(
            id = 92,
            reservationCode = "RES-92",
            mallName = "Nexus",
            floorCode = "B1",
            slotCode = "B1-A02",
            startTime = "10:00",
            endTime = "12:00",
            durationHours = 2.0,
            totalAmount = 80.0,
            status = "PENDING_PAYMENT",
            qrToken = "",
            vehiclePlate = "KA-01-AB-1234",
            paymentStatus = "PENDING",
            expiresAt = Instant.now().plusSeconds(400).toString(),
            userId = userA.id
        )
        scheduler.scheduleHoldReminders(userAHold, userB.id)
        assertTrue(WorkManager.getInstance(context).getWorkInfosByTag("booking_92").get().isEmpty())

        // Repository filters strictly to User B even if backend payload mixes User A + User B
        val api = object : FakeBaseApiService() {
            override suspend fun getNotifications(): Response<List<NotificationDto>> = Response.success(
                listOf(
                    NotificationDto(id = 10, userId = userA.id, title = "User A alert", message = "Private A"),
                    NotificationDto(id = 11, userId = userB.id, title = "User B alert", message = "Own B")
                )
            )
        }
        val repo = ParkSmartRepository(context, api = api, tokenManager = tokenManager)
        val fetched = repo.getNotifications().getOrThrow()
        assertEquals(listOf(11), fetched.map { it.id })
    }

    // --- 4, 5, 6. Separate preference enforcement for 5m departure vs overstay vs grace ---

    @Test
    fun fiveMinuteDepartureReminderRespectsExpiryPreferenceIndependentlyFromOverstay() {
        tokenManager.saveSession("jwt_a", userA)

        // Disable expiry reminders, keep overstay warnings ENABLED
        prefs.setExpiryRemindersEnabled(userA.id, false)
        prefs.setOverstayWarningsEnabled(userA.id, true)
        prefs.setGracePeriodAlertsEnabled(userA.id, true)

        val departureSession = buildSession(
            id = 60,
            userId = userA.id,
            bookedEndIso = "2026-11-26T10:04:00Z",
            serverNowIso = "2026-11-26T10:00:00Z"
        )
        scheduler.checkSessionAlerts(departureSession)
        assertTrue(
            "5m departure reminder must be suppressed when expiry reminders are disabled even if overstay warnings are enabled",
            NotificationHelper.lastDeliveredNotifications.isEmpty()
        )

        // Overstay penalty still delivers while expiry reminders are disabled
        val overstaySession = buildSession(
            id = 61,
            userId = userA.id,
            bookedEndIso = "2026-11-26T09:00:00Z",
            serverNowIso = "2026-11-26T10:00:00Z",
            isOverstay = true,
            chargeableOverstayMinutes = 10
        )
        scheduler.checkSessionAlerts(overstaySession)
        assertNotNull(NotificationHelper.lastDeliveredNotifications[3000 + 61 * 10 + 4])

        // Flip preferences: enable expiry reminders, disable overstay warnings
        NotificationHelper.clearDeliveredNotifications()
        prefs.setExpiryRemindersEnabled(userA.id, true)
        prefs.setOverstayWarningsEnabled(userA.id, false)

        scheduler.checkSessionAlerts(departureSession)
        val departureNotif = NotificationHelper.lastDeliveredNotifications[3000 + 60 * 10 + 1]
        assertNotNull(
            "5m departure reminder must deliver when expiry reminders are enabled even if overstay warnings are disabled",
            departureNotif
        )

        val blockedOverstaySession = overstaySession.copy(id = 62)
        scheduler.checkSessionAlerts(blockedOverstaySession)
        assertNull(
            "Overstay penalty must be suppressed when overstay warnings are disabled",
            NotificationHelper.lastDeliveredNotifications[3000 + 62 * 10 + 4]
        )

        // Grace period respects its own toggle without suppressing expiry reminders
        prefs.setGracePeriodAlertsEnabled(userA.id, false)
        val graceSession = buildSession(
            id = 63,
            userId = userA.id,
            isWithinGrace = true,
            overstayRawMinutes = 12
        )
        scheduler.checkSessionAlerts(graceSession)
        assertNull(NotificationHelper.lastDeliveredNotifications[3000 + 63 * 10 + 2])
        assertNull(NotificationHelper.lastDeliveredNotifications[3000 + 63 * 10 + 3])
    }

    // --- 7, 8, 9, 10. Timestamp parsing (UTC Z, +/- offsets, naive UTC, invalid rejection) ---

    @Test
    fun parseIsoToUtcMillisHandlesUtcOffsetsNaiveAndInvalidSafely() {
        val originalTz = TimeZone.getDefault()
        try {
            // Set device local timezone away from UTC to prove naive timestamps NEVER use local timezone
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))

            val expectedUtc = Instant.parse("2026-11-26T10:15:30Z").toEpochMilli()
            val expectedFractionUtc = Instant.parse("2026-11-26T10:15:30.250Z").toEpochMilli()

            // 7. UTC timestamps
            assertEquals(expectedUtc, NotificationDeliveryEvaluator.parseIsoToUtcMillis("2026-11-26T10:15:30Z"))
            assertEquals(expectedUtc, NotificationDeliveryEvaluator.parseIsoToUtcMillis("2026-11-26T10:15:30+00:00"))
            assertEquals(expectedFractionUtc, NotificationDeliveryEvaluator.parseIsoToUtcMillis("2026-11-26T10:15:30.250Z"))

            // 8. Positive & negative offsets represent the exact same instant
            assertEquals(expectedUtc, NotificationDeliveryEvaluator.parseIsoToUtcMillis("2026-11-26T15:45:30+05:30"))
            assertEquals(expectedUtc, NotificationDeliveryEvaluator.parseIsoToUtcMillis("2026-11-26T05:15:30-05:00"))
            assertEquals(expectedFractionUtc, NotificationDeliveryEvaluator.parseIsoToUtcMillis("2026-11-26T12:15:30.250+02:00"))

            // 9. Naive timestamps interpret strictly as UTC regardless of Asia/Kolkata or America/New_York
            assertEquals(expectedUtc, NotificationDeliveryEvaluator.parseIsoToUtcMillis("2026-11-26T10:15:30"))
            assertEquals(expectedUtc, NotificationDeliveryEvaluator.parseIsoToUtcMillis("2026-11-26 10:15:30"))
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
            assertEquals(expectedUtc, NotificationDeliveryEvaluator.parseIsoToUtcMillis("2026-11-26T10:15:30"))

            // 10. Invalid timestamps return null cleanly and never trigger delivery
            val invalids = listOf(
                null,
                "",
                "   ",
                "not-a-timestamp",
                "2026-02-30T10:15:30Z",
                "2026-13-01T10:15:30Z",
                "2026-11-26T25:00:00Z",
                "2026-11-26T10:15:30+25:00",
                "2026-11-26T10:15:30garbage"
            )
            for (bad in invalids) {
                assertNull("Invalid ISO '$bad' must parse to null", NotificationDeliveryEvaluator.parseIsoToUtcMillis(bad))
            }

            tokenManager.saveSession("jwt_a", userA)
            prefs.setExpiryRemindersEnabled(userA.id, true)
            val invalidSession = buildSession(
                id = 64,
                userId = userA.id,
                bookedEndIso = "not-a-timestamp",
                serverNowIso = "2026-11-26T10:00:00Z"
            )
            scheduler.checkSessionAlerts(invalidSession)
            assertTrue(NotificationHelper.lastDeliveredNotifications.isEmpty())

            val invalidServerNowSession = buildSession(
                id = 65,
                userId = userA.id,
                bookedEndIso = "2026-11-26T10:04:00Z",
                serverNowIso = "corrupt-server-clock"
            )
            scheduler.checkSessionAlerts(invalidServerNowSession)
            assertTrue(NotificationHelper.lastDeliveredNotifications.isEmpty())
        } finally {
            TimeZone.setDefault(originalTz)
        }
    }

    // --- 11. Offset timestamps drive accurate 5m departure window & dedupe + cancellation ---

    @Test
    fun offsetTimestampsDeduplicationTimingWindowsAndCancellationRemainIntact() {
        tokenManager.saveSession("jwt_a", userA)
        prefs.setExpiryRemindersEnabled(userA.id, true)

        // Booked end in +05:30 (15:34:00+05:30 == 10:04:00Z), server time in -04:00 (06:00:00-04:00 == 10:00:00Z) -> 4m remaining
        val offsetSession = buildSession(
            id = 70,
            userId = userA.id,
            bookedEndIso = "2026-11-26T15:34:00+05:30",
            serverNowIso = "2026-11-26T06:00:00-04:00"
        )
        scheduler.checkSessionAlerts(offsetSession)
        assertEquals(1, NotificationHelper.lastDeliveredNotifications.size)

        // Second identical check deduplicates
        NotificationHelper.clearDeliveredNotifications()
        scheduler.checkSessionAlerts(offsetSession)
        assertTrue(NotificationHelper.lastDeliveredNotifications.isEmpty())

        // Logout clears posted notifications while preserving account dedupe history
        scheduler.onUserLogout(userA.id)
        assertTrue(prefs.getPostedNotificationIds(userA.id).isEmpty())
        assertTrue(prefs.isNotificationSent(userA.id, "session_70_departure_5m"))

        // Existing mutually exclusive timing windows preserved
        assertEquals(TimingState.DELIVER, NotificationDeliveryEvaluator.getTimingState(300, 5))
        assertEquals(TimingState.STALE, NotificationDeliveryEvaluator.getTimingState(60, 5))
        assertEquals(TimingState.DELIVER, NotificationDeliveryEvaluator.getTimingState(60, 1))
    }
}
