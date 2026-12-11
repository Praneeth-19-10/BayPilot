package com.parksmart.app.notifications

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Data
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.remote.api.ParkSmartApiService
import com.parksmart.app.data.remote.dto.*
import com.parksmart.app.data.repository.ParkSmartRepository
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import retrofit2.Response
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class NotificationWorkerExecutionTest {

    private lateinit var context: Context
    private lateinit var fakeApi: TestFakeApiService
    private lateinit var repository: ParkSmartRepository
    private lateinit var tokenManager: AuthTokenManager
    private lateinit var prefs: NotificationPreferences

    private val userA = 101
    private val reservationId = 25
    private val expiryMillis = System.currentTimeMillis() + 500_000L // 500s remaining (~8.3 min, in 10m window)

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        NotificationScheduler.resetForTesting()
        fakeApi = TestFakeApiService()
        repository = ParkSmartRepository(context, api = fakeApi)
        tokenManager = AuthTokenManager.getInstance(context)
        prefs = NotificationPreferences.getInstance(context)

        // Set active session for userA
        tokenManager.saveSession(
            "fake_token",
            UserResponseDto(
                id = userA,
                email = "userA@parksmart.com",
                fullName = "User A",
                role = "customer"
            )
        )
        // Enable preferences
        prefs.setExpiryRemindersEnabled(userA, true)
        // Clear dedupe for test isolation
        prefs.clearNotificationSent(userA, "hold_${reservationId}_10m")
        prefs.clearNotificationSent(userA, "hold_${reservationId}_5m")
        prefs.clearNotificationSent(userA, "hold_${reservationId}_1m")
        NotificationHelper.clearDeliveredNotifications()
    }

    private fun buildWorker(
        leadMinutes: Int = 10,
        expiry: Long = expiryMillis,
        dedupeKey: String = "hold_${reservationId}_10m",
        scheduledUser: Int = userA,
        slotCode: String = "A-01"
    ): NotificationWorker {
        val inputData = Data.Builder()
            .putInt(NotificationWorker.KEY_USER_ID, scheduledUser)
            .putInt(NotificationWorker.KEY_RESERVATION_ID, reservationId)
            .putLong(NotificationWorker.KEY_EXPIRY_MILLIS, expiry)
            .putInt(NotificationWorker.KEY_LEAD_MINUTES, leadMinutes)
            .putString(NotificationWorker.KEY_TITLE, "${leadMinutes}-Minute Hold Expiry Warning")
            .putString(NotificationWorker.KEY_MESSAGE, "Hold expires in ${leadMinutes}m")
            .putString(NotificationWorker.KEY_CHANNEL_ID, NotificationHelper.CHANNEL_REMINDERS)
            .putInt(NotificationWorker.KEY_NOTIFICATION_ID, 2000 + reservationId * 10 + leadMinutes)
            .putString(NotificationWorker.KEY_DEDUPE_KEY, dedupeKey)
            .putString(NotificationWorker.KEY_CATEGORY, "reminders")
            .putString(NotificationWorker.KEY_SLOT_CODE, slotCode)
            .build()

        val worker = TestListenableWorkerBuilder<NotificationWorker>(context)
            .setInputData(inputData)
            .build()

        worker.repositoryOverride = repository
        worker.tokenManagerOverride = tokenManager
        worker.prefsOverride = prefs
        worker.schedulerOverride = NotificationScheduler.getInstance(context)
        return worker
    }

    private fun formatIso(millis: Long): String {
        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }
        return sdf.format(java.util.Date(millis))
    }

    // --- 1. Valid Backend Response (HTTP 200) -> Delivery ---
    @Test
    fun testDoWorkDeliversWithValidBackendHold() = runBlocking {
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = formatIso(expiryMillis)
            )
        )

        val worker = buildWorker()
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
    }

    // --- 2. Backend HTTP 403 / 404 -> Permanent Suppression ---
    @Test
    fun testDoWorkPermanentSuppressionOn403() = runBlocking {
        fakeApi.reservationDetailResponse = Response.error(
            403,
            "{\"detail\": \"Forbidden\"}".toResponseBody("application/json".toMediaTypeOrNull())
        )

        val worker = buildWorker()
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
    }

    @Test
    fun testDoWorkPermanentSuppressionOn404() = runBlocking {
        fakeApi.reservationDetailResponse = Response.error(
            404,
            "{\"detail\": \"Reservation not found\"}".toResponseBody("application/json".toMediaTypeOrNull())
        )

        val worker = buildWorker()
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
    }

    // --- 3. Network Failure / Timeout / 5xx within Useful Window -> Retry ---
    @Test
    fun testDoWorkRetriesOnNetworkTimeoutWithinUsefulWindow() = runBlocking {
        fakeApi.reservationDetailException = IOException("Connection timed out")

        val worker = buildWorker()
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.retry(), result)
    }

    @Test
    fun testDoWorkRetriesOnHttp500WithinUsefulWindow() = runBlocking {
        fakeApi.reservationDetailResponse = Response.error(
            500,
            "{\"detail\": \"Internal Server Error\"}".toResponseBody("application/json".toMediaTypeOrNull())
        )

        val worker = buildWorker()
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.retry(), result)
    }

    // --- 4. Network Failure when Reminder is Too Late -> Cancel / Suppress ---
    @Test
    fun testDoWorkSuppressesOnNetworkTimeoutWhenTooLate() = runBlocking {
        fakeApi.reservationDetailException = IOException("Network unreachable")

        // Expiry in only 100 seconds (too late for 10m reminder, as lower bound is 301s)
        val lateExpiry = System.currentTimeMillis() + 100_000L
        val worker = buildWorker(leadMinutes = 10, expiry = lateExpiry)
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
    }

    // --- 5. Owner Mismatch -> Suppress & Cancel ---
    @Test
    fun testDoWorkSuppressesOnOwnerMismatch() = runBlocking {
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = 999, // Different owner!
                slotId = 12,
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING"
            )
        )

        val worker = buildWorker()
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
    }

    // --- 6. Terminal Reservation Statuses -> Cancel Stale Work ---
    @Test
    fun testDoWorkCancelsStaleWorkOnConfirmedReservation() = runBlocking {
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                status = "CONFIRMED",
                paymentStatus = "PAID"
            )
        )

        val worker = buildWorker()
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
    }

    @Test
    fun testDoWorkCancelsStaleWorkOnCancelledReservation() = runBlocking {
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                status = "CANCELLED",
                paymentStatus = "REFUNDED"
            )
        )

        val worker = buildWorker()
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
    }

    @Test
    fun testDoWorkCancelsStaleWorkOnCheckedInReservation() = runBlocking {
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                status = "CHECKED_IN",
                paymentStatus = "PAID"
            )
        )

        val worker = buildWorker()
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
    }

    // --- 7. Preferences and Deduplication Isolation ---
    @Test
    fun testDoWorkSuppressesWhenAccountPreferenceDisabled() = runBlocking {
        // Disable for userA
        prefs.setExpiryRemindersEnabled(userA, false)

        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING"
            )
        )

        val worker = buildWorker()
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
    }

    @Test
    fun testDoWorkSuppressesWhenAlreadyDeliveredForThisUser() = runBlocking {
        // Mark as sent for userA
        prefs.markNotificationSent(userA, "hold_${reservationId}_10m")

        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING"
            )
        )

        val worker = buildWorker()
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
    }

    // --- 8. Conflicting Queued Workers Delayed by Doze ---
    @Test
    fun testTwoQueuedWorkersDelayedByDozeExecuteCloseTogether() = runBlocking {
        // Both 10m and 5m workers wake up when remaining time is 200s (inside 5m window, stale for 10m)
        val fixedExpiry = System.currentTimeMillis() + 200_000L // 200s remaining

        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = formatIso(fixedExpiry)
            )
        )

        // 1. Stale 10-minute worker executes first
        val worker10m = buildWorker(leadMinutes = 10, expiry = fixedExpiry, dedupeKey = "hold_${reservationId}_10m")
        val result10m = worker10m.doWork()

        assertEquals("Delayed 10m worker must finish with success (suppressing stale delivery)", ListenableWorker.Result.success(), result10m)
        org.junit.Assert.assertFalse("10m alert must NOT have been marked as sent/delivered", prefs.isNotificationSent(userA, "hold_${reservationId}_10m"))

        // 2. Active 5-minute worker executes immediately after
        val worker5m = buildWorker(leadMinutes = 5, expiry = fixedExpiry, dedupeKey = "hold_${reservationId}_5m")
        val result5m = worker5m.doWork()

        assertEquals("5m worker must deliver successfully within its [61..300] window", ListenableWorker.Result.success(), result5m)
        org.junit.Assert.assertTrue("5m alert must be marked as sent/delivered", prefs.isNotificationSent(userA, "hold_${reservationId}_5m"))

        // Confirm only one reminder tier was dispatched
        org.junit.Assert.assertFalse("10m reminder remained suppressed", prefs.isNotificationSent(userA, "hold_${reservationId}_10m"))
        org.junit.Assert.assertTrue("5m reminder delivered without conflict", prefs.isNotificationSent(userA, "hold_${reservationId}_5m"))
    }

    // --- 9. Premature Execution & Future Work Preservation ---

    @Test
    fun testAt330SecondsFutureRemindersArePreserved() = runBlocking {
        val fixedExpiry = System.currentTimeMillis() + 330_000L // 330s remaining
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = formatIso(fixedExpiry)
            )
        )

        // 1. 10-minute worker executes (window [301..660]): DELIVER
        val worker10m = buildWorker(leadMinutes = 10, expiry = fixedExpiry, dedupeKey = "hold_${reservationId}_10m")
        val result10m = worker10m.doWork()
        assertEquals(ListenableWorker.Result.success(), result10m)
        org.junit.Assert.assertTrue("10m reminder must deliver at 330s", prefs.isNotificationSent(userA, "hold_${reservationId}_10m"))

        // 2. 5-minute worker executes prematurely (330s > 300s): NOT_YET_DUE
        val worker5m = buildWorker(leadMinutes = 5, expiry = fixedExpiry, dedupeKey = "hold_${reservationId}_5m")
        val result5m = worker5m.doWork()
        assertEquals(ListenableWorker.Result.success(), result5m)
        org.junit.Assert.assertFalse("5m reminder must NOT deliver at 330s", prefs.isNotificationSent(userA, "hold_${reservationId}_5m"))

        // Verify 5m job is preserved / rescheduled in WorkManager
        val workManager = WorkManager.getInstance(context)
        val work5mList = workManager.getWorkInfosForUniqueWork("user_${userA}_hold_${reservationId}_5m").get()
        assertEquals(1, work5mList.size)
        assertEquals(WorkInfo.State.ENQUEUED, work5mList[0].state)

        // 3. 1-minute worker executes prematurely (330s > 60s): NOT_YET_DUE
        val worker1m = buildWorker(leadMinutes = 1, expiry = fixedExpiry, dedupeKey = "hold_${reservationId}_1m")
        val result1m = worker1m.doWork()
        assertEquals(ListenableWorker.Result.success(), result1m)
        org.junit.Assert.assertFalse("1m reminder must NOT deliver at 330s", prefs.isNotificationSent(userA, "hold_${reservationId}_1m"))

        // Verify 1m job is preserved / rescheduled in WorkManager
        val work1mList = workManager.getWorkInfosForUniqueWork("user_${userA}_hold_${reservationId}_1m").get()
        assertEquals(1, work1mList.size)
        assertEquals(WorkInfo.State.ENQUEUED, work1mList[0].state)
    }

    @Test
    fun testAt200Seconds1mJobRemainsScheduledAnd5mDelivers() = runBlocking {
        val fixedExpiry = System.currentTimeMillis() + 200_000L // 200s remaining
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = formatIso(fixedExpiry)
            )
        )

        // 1. 10m worker executes: STALE (< 301s)
        val worker10m = buildWorker(leadMinutes = 10, expiry = fixedExpiry, dedupeKey = "hold_${reservationId}_10m")
        val result10m = worker10m.doWork()
        assertEquals(ListenableWorker.Result.success(), result10m)
        org.junit.Assert.assertFalse("10m reminder is stale at 200s", prefs.isNotificationSent(userA, "hold_${reservationId}_10m"))

        // 2. 5m worker executes (window [61..300]): DELIVER
        val worker5m = buildWorker(leadMinutes = 5, expiry = fixedExpiry, dedupeKey = "hold_${reservationId}_5m")
        val result5m = worker5m.doWork()
        assertEquals(ListenableWorker.Result.success(), result5m)
        org.junit.Assert.assertTrue("5m reminder must deliver at 200s", prefs.isNotificationSent(userA, "hold_${reservationId}_5m"))

        // 3. 1m worker executes prematurely (200s > 60s): NOT_YET_DUE
        val worker1m = buildWorker(leadMinutes = 1, expiry = fixedExpiry, dedupeKey = "hold_${reservationId}_1m")
        val result1m = worker1m.doWork()
        assertEquals(ListenableWorker.Result.success(), result1m)
        org.junit.Assert.assertFalse("1m reminder must NOT deliver at 200s", prefs.isNotificationSent(userA, "hold_${reservationId}_1m"))

        // 1m job remains scheduled
        val workManager = WorkManager.getInstance(context)
        val work1mList = workManager.getWorkInfosForUniqueWork("user_${userA}_hold_${reservationId}_1m").get()
        assertEquals(1, work1mList.size)
        assertEquals(WorkInfo.State.ENQUEUED, work1mList[0].state)
    }

    @Test
    fun testAt75Seconds1mJobIsPreservedAnd5mDelivers() = runBlocking {
        val fixedExpiry = System.currentTimeMillis() + 75_000L // 75s remaining
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = formatIso(fixedExpiry)
            )
        )

        // 1. 10m worker executes: STALE
        val worker10m = buildWorker(leadMinutes = 10, expiry = fixedExpiry, dedupeKey = "hold_${reservationId}_10m")
        val result10m = worker10m.doWork()
        assertEquals(ListenableWorker.Result.success(), result10m)
        org.junit.Assert.assertFalse("10m reminder is stale at 75s", prefs.isNotificationSent(userA, "hold_${reservationId}_10m"))

        // 2. 5m worker executes: DELIVER
        val worker5m = buildWorker(leadMinutes = 5, expiry = fixedExpiry, dedupeKey = "hold_${reservationId}_5m")
        val result5m = worker5m.doWork()
        assertEquals(ListenableWorker.Result.success(), result5m)
        org.junit.Assert.assertTrue("5m reminder must deliver at 75s", prefs.isNotificationSent(userA, "hold_${reservationId}_5m"))

        // 3. 1m worker executes: NOT_YET_DUE (75s > 60s)
        val worker1m = buildWorker(leadMinutes = 1, expiry = fixedExpiry, dedupeKey = "hold_${reservationId}_1m")
        val result1m = worker1m.doWork()
        assertEquals(ListenableWorker.Result.success(), result1m)
        org.junit.Assert.assertFalse("1m reminder must NOT deliver at 75s", prefs.isNotificationSent(userA, "hold_${reservationId}_1m"))

        val workManager = WorkManager.getInstance(context)
        val work1mList = workManager.getWorkInfosForUniqueWork("user_${userA}_hold_${reservationId}_1m").get()
        assertEquals(1, work1mList.size)
        assertEquals(WorkInfo.State.ENQUEUED, work1mList[0].state)
    }

    @Test
    fun testAt45Seconds10mAnd5mAreCancelledAnd1mDelivers() = runBlocking {
        val fixedExpiry = System.currentTimeMillis() + 45_000L // 45s remaining
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = formatIso(fixedExpiry)
            )
        )

        // 1. 10m worker executes: STALE
        val worker10m = buildWorker(leadMinutes = 10, expiry = fixedExpiry, dedupeKey = "hold_${reservationId}_10m")
        val result10m = worker10m.doWork()
        assertEquals(ListenableWorker.Result.success(), result10m)
        org.junit.Assert.assertFalse(prefs.isNotificationSent(userA, "hold_${reservationId}_10m"))

        // 2. 5m worker executes: STALE (< 61s)
        val worker5m = buildWorker(leadMinutes = 5, expiry = fixedExpiry, dedupeKey = "hold_${reservationId}_5m")
        val result5m = worker5m.doWork()
        assertEquals(ListenableWorker.Result.success(), result5m)
        org.junit.Assert.assertFalse(prefs.isNotificationSent(userA, "hold_${reservationId}_5m"))

        // 3. 1m worker executes: DELIVER (45s in [1..60])
        val worker1m = buildWorker(leadMinutes = 1, expiry = fixedExpiry, dedupeKey = "hold_${reservationId}_1m")
        val result1m = worker1m.doWork()
        assertEquals(ListenableWorker.Result.success(), result1m)
        org.junit.Assert.assertTrue("1m reminder must deliver at 45s", prefs.isNotificationSent(userA, "hold_${reservationId}_1m"))
    }

    @Test
    fun testPrematureWorkerExecutionDoesNotEraseDeduplicationState() = runBlocking {
        // Pre-mark 10m alert as sent
        prefs.markNotificationSent(userA, "hold_${reservationId}_10m")
        org.junit.Assert.assertTrue(prefs.isNotificationSent(userA, "hold_${reservationId}_10m"))

        val fixedExpiry = System.currentTimeMillis() + 330_000L // 330s
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = formatIso(fixedExpiry)
            )
        )

        // Run 5m worker prematurely
        val worker5m = buildWorker(leadMinutes = 5, expiry = fixedExpiry, dedupeKey = "hold_${reservationId}_5m")
        worker5m.doWork()

        // 10m sent state MUST NOT be erased or affected
        org.junit.Assert.assertTrue("10m delivered status must be preserved", prefs.isNotificationSent(userA, "hold_${reservationId}_10m"))
        // 5m sent state MUST NOT be marked sent prematurely
        org.junit.Assert.assertFalse("5m must not be marked sent", prefs.isNotificationSent(userA, "hold_${reservationId}_5m"))
    }

    @Test
    fun testFutureReminderCanExecuteSuccessfullyWhenUsefulWindowBegins() = runBlocking {
        // 1. Initial premature run at 330s
        val earlyExpiry = System.currentTimeMillis() + 330_000L
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = formatIso(earlyExpiry)
            )
        )
        val earlyWorker = buildWorker(leadMinutes = 5, expiry = earlyExpiry, dedupeKey = "hold_${reservationId}_5m")
        val earlyResult = earlyWorker.doWork()
        assertEquals(ListenableWorker.Result.success(), earlyResult)
        org.junit.Assert.assertFalse(prefs.isNotificationSent(userA, "hold_${reservationId}_5m"))

        // 2. Later execution when useful window begins (200s remaining)
        val validExpiry = System.currentTimeMillis() + 200_000L
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = formatIso(validExpiry)
            )
        )
        val validWorker = buildWorker(leadMinutes = 5, expiry = validExpiry, dedupeKey = "hold_${reservationId}_5m")
        val validResult = validWorker.doWork()
        assertEquals(ListenableWorker.Result.success(), validResult)
        org.junit.Assert.assertTrue("5m reminder must successfully deliver when useful window begins", prefs.isNotificationSent(userA, "hold_${reservationId}_5m"))
    }

    @Test
    fun testExpiredHoldCancelsAllReminderJobs() = runBlocking {
        val expiredTime = System.currentTimeMillis() - 10_000L // 10s past expiry
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = formatIso(expiredTime)
            )
        )

        // First enqueue dummy jobs with tag "booking_25"
        val scheduler = NotificationScheduler.getInstance(context)
        val inputData = Data.Builder().build()
        scheduler.rescheduleReminder(userA, reservationId, 10, 100, inputData)
        scheduler.rescheduleReminder(userA, reservationId, 5, 200, inputData)

        val workManager = WorkManager.getInstance(context)
        var workList = workManager.getWorkInfosByTag("booking_$reservationId").get()
        org.junit.Assert.assertTrue(workList.isNotEmpty())

        // Run worker with expired timestamp
        val worker = buildWorker(leadMinutes = 1, expiry = expiredTime, dedupeKey = "hold_${reservationId}_1m")
        val result = worker.doWork()
        assertEquals(ListenableWorker.Result.success(), result)

        // All work for "booking_25" must be cancelled
        workList = workManager.getWorkInfosByTag("booking_$reservationId").get()
        for (work in workList) {
            assertEquals("All reminder jobs for expired hold must be cancelled", WorkInfo.State.CANCELLED, work.state)
        }
    }

    // --- 10. Accurate Notification Content & Authoritative Expiry Recalculation ---

    @Test
    fun testExactNotificationContentAt330SecondsRemaining() = runBlocking {
        val fixedExpiry = System.currentTimeMillis() + 330_000L // 330s = 5m 30s
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                slotCode = "A-01",
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = formatIso(fixedExpiry)
            )
        )

        val worker10m = buildWorker(leadMinutes = 10, expiry = fixedExpiry, dedupeKey = "hold_${reservationId}_10m", slotCode = "A-01")
        val result = worker10m.doWork()
        assertEquals(ListenableWorker.Result.success(), result)

        val notifId = 2000 + reservationId * 10 + 10
        val delivered = NotificationHelper.lastDeliveredNotifications[notifId]
        org.junit.Assert.assertNotNull("Notification must be delivered at 330s", delivered)
        assertEquals("Hold Expiry Warning", delivered!!.title)
        assertEquals("Your parking hold for bay A-01 expires in approximately 5 minutes.", delivered.message)
        // 5 minutes (300s) <= 330s: never promises more time than actual backend expiry allows!
    }

    @Test
    fun testExactNotificationContentAt200SecondsRemaining() = runBlocking {
        val fixedExpiry = System.currentTimeMillis() + 200_000L // 200s = 3m 20s
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                slotCode = "A-01",
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = formatIso(fixedExpiry)
            )
        )

        val worker5m = buildWorker(leadMinutes = 5, expiry = fixedExpiry, dedupeKey = "hold_${reservationId}_5m", slotCode = "A-01")
        val result = worker5m.doWork()
        assertEquals(ListenableWorker.Result.success(), result)

        val notifId = 2000 + reservationId * 10 + 5
        val delivered = NotificationHelper.lastDeliveredNotifications[notifId]
        org.junit.Assert.assertNotNull("Notification must be delivered at 200s", delivered)
        assertEquals("Hold Expiry Alert", delivered!!.title)
        assertEquals("Your parking hold for bay A-01 expires in approximately 3 minutes.", delivered.message)
        // 3 minutes (180s) <= 200s: never promises more time than actual backend expiry allows!
    }

    @Test
    fun testExactNotificationContentAt75SecondsRemaining() = runBlocking {
        val fixedExpiry = System.currentTimeMillis() + 75_000L // 75s = 1m 15s
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                slotCode = "A-01",
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = formatIso(fixedExpiry)
            )
        )

        val worker5m = buildWorker(leadMinutes = 5, expiry = fixedExpiry, dedupeKey = "hold_${reservationId}_5m", slotCode = "A-01")
        val result = worker5m.doWork()
        assertEquals(ListenableWorker.Result.success(), result)

        val notifId = 2000 + reservationId * 10 + 5
        val delivered = NotificationHelper.lastDeliveredNotifications[notifId]
        org.junit.Assert.assertNotNull("Notification must be delivered at 75s", delivered)
        assertEquals("Hold Expiry Alert", delivered!!.title)
        assertEquals("Your parking hold for bay A-01 expires in approximately 1 minute.", delivered.message)
        // 1 minute (60s) <= 75s: never promises more time than actual backend expiry allows!
    }

    @Test
    fun testExactNotificationContentAt45SecondsRemaining() = runBlocking {
        val fixedExpiry = System.currentTimeMillis() + 45_000L // 45s
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                slotCode = "A-01",
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = formatIso(fixedExpiry)
            )
        )

        val worker1m = buildWorker(leadMinutes = 1, expiry = fixedExpiry, dedupeKey = "hold_${reservationId}_1m", slotCode = "A-01")
        val result = worker1m.doWork()
        assertEquals(ListenableWorker.Result.success(), result)

        val notifId = 2000 + reservationId * 10 + 1
        val delivered = NotificationHelper.lastDeliveredNotifications[notifId]
        org.junit.Assert.assertNotNull("Notification must be delivered at 45s", delivered)
        assertEquals("Final Warning: Hold Expiring Soon", delivered!!.title)
        assertEquals("Your parking hold for bay A-01 expires in less than 1 minute.", delivered.message)
        // accurately represents < 60s remaining
    }

    @Test
    fun testBackendAuthoritativeExpiryOverridesStaleLocalInputData() = runBlocking {
        // Local inputData claims 600s (10m) remain
        val staleLocalExpiry = System.currentTimeMillis() + 600_000L

        // Authoritative backend response returns a shortened expiry (only 200s remain)
        val isoFormat = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }
        val serverExpiryMillis = System.currentTimeMillis() + 200_000L
        val serverIso = isoFormat.format(java.util.Date(serverExpiryMillis))

        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                slotCode = "B2-10",
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = serverIso
            )
        )

        // 1. 10m worker executes with stale local expiry claiming 600s:
        // Must use authoritative backend expiry (200s) -> detects 10m is STALE (< 301s) and suppresses!
        val worker10m = buildWorker(leadMinutes = 10, expiry = staleLocalExpiry, dedupeKey = "hold_${reservationId}_10m", slotCode = "B2-10")
        val result10m = worker10m.doWork()
        assertEquals(ListenableWorker.Result.success(), result10m)
        org.junit.Assert.assertFalse("10m reminder must NOT deliver when server expiry says 200s remain", prefs.isNotificationSent(userA, "hold_${reservationId}_10m"))

        // 2. 5m worker executes with stale local expiry:
        // Must use authoritative backend expiry (200s) -> DELIVER in [61..300] window with dynamic 3 minutes text!
        val worker5m = buildWorker(leadMinutes = 5, expiry = staleLocalExpiry, dedupeKey = "hold_${reservationId}_5m", slotCode = "B2-10")
        val result5m = worker5m.doWork()
        assertEquals(ListenableWorker.Result.success(), result5m)
        org.junit.Assert.assertTrue("5m reminder must deliver based on server expiry", prefs.isNotificationSent(userA, "hold_${reservationId}_5m"))

        val notifId = 2000 + reservationId * 10 + 5
        val delivered = NotificationHelper.lastDeliveredNotifications[notifId]
        org.junit.Assert.assertNotNull(delivered)
        assertEquals("Hold Expiry Alert", delivered!!.title)
        assertEquals("Your parking hold for bay B2-10 expires in approximately 3 minutes.", delivered.message)
    }

    // --- 12. Backend Expiry Timestamp Hardening ---

    @Test
    fun testMissingBackendExpirySuppressesDelivery() = runBlocking {
        // Backend returns a valid PENDING_PAYMENT reservation but expiresAt is absent (default null)
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                slotCode = "A-01",
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING"
                // expiresAt intentionally omitted — defaults to null
            )
        )

        val worker = buildWorker(leadMinutes = 10, expiry = expiryMillis, dedupeKey = "hold_${reservationId}_10m")
        val result = worker.doWork()
        assertEquals(ListenableWorker.Result.success(), result)
        org.junit.Assert.assertFalse(
            "Delivery must be suppressed when backend expiresAt is missing",
            prefs.isNotificationSent(userA, "hold_${reservationId}_10m")
        )
    }

    @Test
    fun testNullBackendExpirySuppressesDelivery() = runBlocking {
        // Explicitly set expiresAt = null
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                slotCode = "A-01",
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = null
            )
        )

        val worker = buildWorker(leadMinutes = 5, expiry = expiryMillis, dedupeKey = "hold_${reservationId}_5m")
        val result = worker.doWork()
        assertEquals(ListenableWorker.Result.success(), result)
        org.junit.Assert.assertFalse(
            "Delivery must be suppressed when backend expiresAt is null",
            prefs.isNotificationSent(userA, "hold_${reservationId}_5m")
        )
    }

    @Test
    fun testBlankBackendExpirySuppressesDelivery() = runBlocking {
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                slotCode = "A-01",
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = "   "
            )
        )

        val worker = buildWorker(leadMinutes = 10, expiry = expiryMillis, dedupeKey = "hold_${reservationId}_10m")
        val result = worker.doWork()
        assertEquals(ListenableWorker.Result.success(), result)
        org.junit.Assert.assertFalse(
            "Delivery must be suppressed when backend expiresAt is blank",
            prefs.isNotificationSent(userA, "hold_${reservationId}_10m")
        )
    }

    @Test
    fun testMalformedBackendExpirySuppressesDelivery() = runBlocking {
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                slotCode = "A-01",
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = "not-a-date-at-all"
            )
        )

        val worker = buildWorker(leadMinutes = 5, expiry = expiryMillis, dedupeKey = "hold_${reservationId}_5m")
        val result = worker.doWork()
        assertEquals(ListenableWorker.Result.success(), result)
        org.junit.Assert.assertFalse(
            "Delivery must be suppressed when backend expiresAt is malformed",
            prefs.isNotificationSent(userA, "hold_${reservationId}_5m")
        )
    }

    @Test
    fun testNetworkTimeoutNeverDeliversFromLocalExpiry() = runBlocking {
        // Network failure — local expiry is in the 10m delivery window but must never authorize delivery
        fakeApi.reservationDetailException = IOException("Connection refused")

        val worker = buildWorker(leadMinutes = 10, expiry = expiryMillis, dedupeKey = "hold_${reservationId}_10m")
        val result = worker.doWork()

        // Should retry (still in useful window), but must NOT deliver
        assertEquals(ListenableWorker.Result.retry(), result)
        org.junit.Assert.assertFalse(
            "Network timeout must never result in delivery from local expiry",
            prefs.isNotificationSent(userA, "hold_${reservationId}_10m")
        )
        val notifId = 2000 + reservationId * 10 + 10
        org.junit.Assert.assertNull(
            "No notification should have been posted",
            NotificationHelper.lastDeliveredNotifications[notifId]
        )
    }

    @Test
    fun testValidBackendExpiryOverridesStaleLocalAndPermitsDelivery() = runBlocking {
        // Local inputData claims 600s remain (inside 10m window)
        val staleLocal = System.currentTimeMillis() + 600_000L
        // Server says only 200s remain (inside 5m window, stale for 10m)
        val serverExpiry = System.currentTimeMillis() + 200_000L

        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                slotCode = "C-05",
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = formatIso(serverExpiry)
            )
        )

        // 10m worker with stale local: server says 200s → STALE for 10m, must NOT deliver
        val worker10m = buildWorker(leadMinutes = 10, expiry = staleLocal, dedupeKey = "hold_${reservationId}_10m", slotCode = "C-05")
        val result10m = worker10m.doWork()
        assertEquals(ListenableWorker.Result.success(), result10m)
        org.junit.Assert.assertFalse(
            "10m must not deliver when server says 200s remain",
            prefs.isNotificationSent(userA, "hold_${reservationId}_10m")
        )

        // 5m worker with stale local: server says 200s → DELIVER in [61..300] window
        val worker5m = buildWorker(leadMinutes = 5, expiry = staleLocal, dedupeKey = "hold_${reservationId}_5m", slotCode = "C-05")
        val result5m = worker5m.doWork()
        assertEquals(ListenableWorker.Result.success(), result5m)
        org.junit.Assert.assertTrue(
            "5m must deliver when server says 200s remain",
            prefs.isNotificationSent(userA, "hold_${reservationId}_5m")
        )

        // Verify dynamic wording uses server-authoritative remaining time
        val notifId = 2000 + reservationId * 10 + 5
        val delivered = NotificationHelper.lastDeliveredNotifications[notifId]
        org.junit.Assert.assertNotNull("5m notification must be posted", delivered)
        assertEquals("Hold Expiry Alert", delivered!!.title)
        assertEquals("Your parking hold for bay C-05 expires in approximately 3 minutes.", delivered.message)
    }

    @Test
    fun testValidBackendTimestampPermitsCorrectDynamicWording() = runBlocking {
        // Backend says 330s remain — 10m window: should deliver with "approximately 5 minutes"
        val serverExpiry = System.currentTimeMillis() + 330_000L

        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                slotCode = "D-12",
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = formatIso(serverExpiry)
            )
        )

        val worker = buildWorker(leadMinutes = 10, expiry = serverExpiry, dedupeKey = "hold_${reservationId}_10m", slotCode = "D-12")
        val result = worker.doWork()
        assertEquals(ListenableWorker.Result.success(), result)
        org.junit.Assert.assertTrue(prefs.isNotificationSent(userA, "hold_${reservationId}_10m"))

        val notifId = 2000 + reservationId * 10 + 10
        val delivered = NotificationHelper.lastDeliveredNotifications[notifId]
        org.junit.Assert.assertNotNull("Notification must be delivered with valid backend timestamp", delivered)
        assertEquals("Hold Expiry Warning", delivered!!.title)
        assertEquals("Your parking hold for bay D-12 expires in approximately 5 minutes.", delivered.message)
    }

    // --- 13. Ownership Verification & Network Retry Hardening ---

    @Test
    fun testBackendUserIdMissingSuppressesDelivery() = runBlocking {
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = null, // Missing backend user ID
                slotId = 12,
                slotCode = "A-01",
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = formatIso(expiryMillis)
            )
        )

        val worker = buildWorker(leadMinutes = 10, expiry = expiryMillis, dedupeKey = "hold_${reservationId}_10m")
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        org.junit.Assert.assertFalse(
            "Delivery must be suppressed when backend user ID is missing (null)",
            prefs.isNotificationSent(userA, "hold_${reservationId}_10m")
        )
        val notifId = 2000 + reservationId * 10 + 10
        org.junit.Assert.assertNull(NotificationHelper.lastDeliveredNotifications[notifId])
    }

    @Test
    fun testBackendUserIdZeroSuppressesDelivery() = runBlocking {
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = 0, // Zero/default backend user ID
                slotId = 12,
                slotCode = "A-01",
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = formatIso(expiryMillis)
            )
        )

        val worker = buildWorker(leadMinutes = 10, expiry = expiryMillis, dedupeKey = "hold_${reservationId}_10m")
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        org.junit.Assert.assertFalse(
            "Delivery must be suppressed when backend user ID is zero",
            prefs.isNotificationSent(userA, "hold_${reservationId}_10m")
        )
        val notifId = 2000 + reservationId * 10 + 10
        org.junit.Assert.assertNull(NotificationHelper.lastDeliveredNotifications[notifId])
    }

    @Test
    fun testBackendUserIdMatchingPermitsDelivery() = runBlocking {
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA, // Explicitly matches scheduled user
                slotId = 12,
                slotCode = "M-01",
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = formatIso(expiryMillis)
            )
        )

        val worker = buildWorker(leadMinutes = 10, expiry = expiryMillis, dedupeKey = "hold_${reservationId}_10m", slotCode = "M-01")
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        org.junit.Assert.assertTrue(
            "Delivery must succeed when backend user ID matches scheduled user",
            prefs.isNotificationSent(userA, "hold_${reservationId}_10m")
        )
        val notifId = 2000 + reservationId * 10 + 10
        org.junit.Assert.assertNotNull(NotificationHelper.lastDeliveredNotifications[notifId])
    }

    @Test
    fun testBackendUserIdMismatchSuppressesDelivery() = runBlocking {
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = 999, // Mismatched user ID
                slotId = 12,
                slotCode = "A-01",
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = formatIso(expiryMillis)
            )
        )

        val worker = buildWorker(leadMinutes = 10, expiry = expiryMillis, dedupeKey = "hold_${reservationId}_10m")
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        org.junit.Assert.assertFalse(
            "Delivery must be suppressed when backend user ID mismatches scheduled user",
            prefs.isNotificationSent(userA, "hold_${reservationId}_10m")
        )
        val notifId = 2000 + reservationId * 10 + 10
        org.junit.Assert.assertNull(NotificationHelper.lastDeliveredNotifications[notifId])
    }

    @Test
    fun testNetworkFailureWhileReminderNotYetDueReschedulesWork() = runBlocking {
        fakeApi.reservationDetailException = IOException("Network unreachable")

        // 600 seconds remaining: for a 5m reminder (window [61..300]), 600s is NOT_YET_DUE
        val futureExpiry = System.currentTimeMillis() + 600_000L
        val worker = buildWorker(leadMinutes = 5, expiry = futureExpiry, dedupeKey = "hold_${reservationId}_5m")
        val result = worker.doWork()

        assertEquals("Premature reminder during network error must return success after rescheduling", ListenableWorker.Result.success(), result)
        org.junit.Assert.assertFalse(
            "Notification must not be delivered when network fails and reminder is NOT_YET_DUE",
            prefs.isNotificationSent(userA, "hold_${reservationId}_5m")
        )

        // WorkManager unique work must be preserved/rescheduled
        val workManager = WorkManager.getInstance(context)
        val workList = workManager.getWorkInfosForUniqueWork("user_${userA}_hold_${reservationId}_5m").get()
        assertEquals(1, workList.size)
        assertEquals(WorkInfo.State.ENQUEUED, workList[0].state)
    }

    @Test
    fun testNetworkFailureWhileReminderInUsefulWindowReturnsRetry() = runBlocking {
        fakeApi.reservationDetailException = IOException("Network timeout")

        // 200 seconds remaining: inside 5m useful window [61..300]
        val usefulExpiry = System.currentTimeMillis() + 200_000L
        val worker = buildWorker(leadMinutes = 5, expiry = usefulExpiry, dedupeKey = "hold_${reservationId}_5m")
        val result = worker.doWork()

        assertEquals("Reminder in useful window during network error must return retry", ListenableWorker.Result.retry(), result)
        org.junit.Assert.assertFalse(
            "Notification must not be delivered during transient network failure",
            prefs.isNotificationSent(userA, "hold_${reservationId}_5m")
        )
        val notifId = 2000 + reservationId * 10 + 5
        org.junit.Assert.assertNull(NotificationHelper.lastDeliveredNotifications[notifId])
    }

    @Test
    fun testNetworkFailureAfterReminderBecomesStaleCancelsSpecificTier() = runBlocking {
        val scheduler = NotificationScheduler.getInstance(context)
        scheduler.rescheduleReminder(userA, reservationId, 10, 100, Data.Builder().build())

        val workManager = WorkManager.getInstance(context)
        var workList = workManager.getWorkInfosForUniqueWork("user_${userA}_hold_${reservationId}_10m").get()
        assertEquals(1, workList.size)

        fakeApi.reservationDetailException = IOException("Network unreachable")

        // 100 seconds remaining: stale for 10m reminder (lower bound is 301s)
        val staleExpiry = System.currentTimeMillis() + 100_000L
        val worker = buildWorker(leadMinutes = 10, expiry = staleExpiry, dedupeKey = "hold_${reservationId}_10m")
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        org.junit.Assert.assertFalse(prefs.isNotificationSent(userA, "hold_${reservationId}_10m"))

        // Specific 10m work must be cancelled
        workList = workManager.getWorkInfosForUniqueWork("user_${userA}_hold_${reservationId}_10m").get()
        assertEquals(WorkInfo.State.CANCELLED, workList[0].state)
    }

    @Test
    fun testNetworkFailureAfterReservationExpiresCancelsAllWork() = runBlocking {
        val scheduler = NotificationScheduler.getInstance(context)
        val dummyData = Data.Builder().build()
        scheduler.rescheduleReminder(userA, reservationId, 10, 100, dummyData)
        scheduler.rescheduleReminder(userA, reservationId, 5, 200, dummyData)

        val workManager = WorkManager.getInstance(context)
        var workList = workManager.getWorkInfosByTag("booking_$reservationId").get()
        org.junit.Assert.assertTrue(workList.isNotEmpty())

        fakeApi.reservationDetailException = IOException("Network unreachable")

        // Hold expired 5 seconds ago
        val expiredTime = System.currentTimeMillis() - 5_000L
        val worker = buildWorker(leadMinutes = 1, expiry = expiredTime, dedupeKey = "hold_${reservationId}_1m")
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        org.junit.Assert.assertFalse(prefs.isNotificationSent(userA, "hold_${reservationId}_1m"))

        // All work for booking must be cancelled
        workList = workManager.getWorkInfosByTag("booking_$reservationId").get()
        for (work in workList) {
            assertEquals("All reminder work must be cancelled on expired reservation", WorkInfo.State.CANCELLED, work.state)
        }
    }

    @Test
    fun testSuccessfulRetryAfterBackendConnectivityReturns() = runBlocking {
        val validExpiry = System.currentTimeMillis() + 200_000L // 200s (5m useful window)

        // Step 1: Transient network failure -> returns Result.retry()
        fakeApi.reservationDetailException = IOException("Transient DNS failure")
        val worker = buildWorker(leadMinutes = 5, expiry = validExpiry, dedupeKey = "hold_${reservationId}_5m", slotCode = "E-01")
        val retryResult = worker.doWork()
        assertEquals(ListenableWorker.Result.retry(), retryResult)
        org.junit.Assert.assertFalse(prefs.isNotificationSent(userA, "hold_${reservationId}_5m"))

        // Step 2: Connectivity restored -> returns Result.success() and delivers
        fakeApi.reservationDetailException = null
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                slotCode = "E-01",
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = formatIso(validExpiry)
            )
        )
        val recoveredResult = worker.doWork()
        assertEquals(ListenableWorker.Result.success(), recoveredResult)
        org.junit.Assert.assertTrue(prefs.isNotificationSent(userA, "hold_${reservationId}_5m"))

        val notifId = 2000 + reservationId * 10 + 5
        val delivered = NotificationHelper.lastDeliveredNotifications[notifId]
        org.junit.Assert.assertNotNull("Notification must be delivered upon successful retry", delivered)
        assertEquals("Hold Expiry Alert", delivered!!.title)
        assertEquals("Your parking hold for bay E-01 expires in approximately 3 minutes.", delivered.message)
    }

    @Test
    fun testNoNotificationCanBeDeliveredUsingLocalExpiryOrLocalOwnershipFallback() = runBlocking {
        // Local inputData has valid userA (101) and valid expiry (330s)
        val localExpiry = System.currentTimeMillis() + 330_000L

        // Sub-case A: Backend has null user_id
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = null,
                slotId = 12,
                slotCode = "Z-01",
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = formatIso(localExpiry)
            )
        )
        var worker = buildWorker(leadMinutes = 10, expiry = localExpiry, dedupeKey = "hold_${reservationId}_10m", slotCode = "Z-01")
        worker.doWork()
        org.junit.Assert.assertFalse("Null backend user ID must never authorize delivery via local fallback", prefs.isNotificationSent(userA, "hold_${reservationId}_10m"))

        // Sub-case B: Backend has zero user_id
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = 0,
                slotId = 12,
                slotCode = "Z-01",
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = formatIso(localExpiry)
            )
        )
        worker = buildWorker(leadMinutes = 10, expiry = localExpiry, dedupeKey = "hold_${reservationId}_10m", slotCode = "Z-01")
        worker.doWork()
        org.junit.Assert.assertFalse("Zero backend user ID must never authorize delivery via local fallback", prefs.isNotificationSent(userA, "hold_${reservationId}_10m"))

        // Sub-case C: Backend has null expires_at
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = userA,
                slotId = 12,
                slotCode = "Z-01",
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = null
            )
        )
        worker = buildWorker(leadMinutes = 10, expiry = localExpiry, dedupeKey = "hold_${reservationId}_10m", slotCode = "Z-01")
        worker.doWork()
        org.junit.Assert.assertFalse("Null backend expiresAt must never authorize delivery via local fallback", prefs.isNotificationSent(userA, "hold_${reservationId}_10m"))

        // Sub-case D: Backend has mismatched user_id
        fakeApi.reservationDetailResponse = Response.success(
            ReservationResponseDto(
                id = reservationId,
                reservationCode = "RES-TEST-25",
                userId = 888,
                slotId = 12,
                slotCode = "Z-01",
                status = "PENDING_PAYMENT",
                paymentStatus = "PENDING",
                expiresAt = formatIso(localExpiry)
            )
        )
        worker = buildWorker(leadMinutes = 10, expiry = localExpiry, dedupeKey = "hold_${reservationId}_10m", slotCode = "Z-01")
        worker.doWork()
        org.junit.Assert.assertFalse("Mismatched backend user ID must never authorize delivery via local fallback", prefs.isNotificationSent(userA, "hold_${reservationId}_10m"))

        val notifId = 2000 + reservationId * 10 + 10
        org.junit.Assert.assertNull("Zero notifications must be posted across all fallback attempts", NotificationHelper.lastDeliveredNotifications[notifId])
    }
}

/**
 * Concrete Fake implementation of ParkSmartApiService for deterministic testing.
 */
class TestFakeApiService : ParkSmartApiService {
    var reservationDetailResponse: Response<ReservationResponseDto>? = null
    var reservationDetailException: Throwable? = null

    override suspend fun getReservationDetail(reservationId: Int): Response<ReservationResponseDto> {
        reservationDetailException?.let { throw it }
        return reservationDetailResponse ?: Response.error(404, "Not Found".toResponseBody())
    }

    override suspend fun login(request: UserLoginRequest) = TODO()
    override suspend fun register(request: UserRegisterRequest) = TODO()
    override suspend fun getMe() = TODO()
    override suspend fun updateProfile(request: UserUpdateRequest) = TODO()
    override suspend fun getMyVehicles() = TODO()
    override suspend fun addVehicle(request: VehicleCreateRequest) = TODO()
    override suspend fun updateVehicle(vehicleId: Int, request: VehicleUpdateRequest) = TODO()
    override suspend fun deleteVehicle(vehicleId: Int) = TODO()
    override suspend fun getAllMalls() = TODO()
    override suspend fun getMallDetail(mallId: Int) = TODO()
    override suspend fun getMallFloors(mallId: Int) = TODO()
    override suspend fun getMallBookingPolicy(mallId: Int): Response<com.parksmart.app.data.remote.dto.BookingPolicyResponseDto> = TODO()
    override suspend fun getFloorSummary(floorId: Int) = TODO()
    override suspend fun getSlotsByFloor(floorId: Int) = TODO()
    override suspend fun getSlotsByFloorForInterval(floorId: Int, startTime: String?, endTime: String?): Response<com.parksmart.app.data.remote.dto.FloorSlotsResponseDto> = TODO()
    override suspend fun getSlotAvailability(slotId: Int, startTime: String, endTime: String): Response<com.parksmart.app.data.remote.dto.SlotAvailabilityResponseDto> = TODO()
    override suspend fun getSlotById(slotId: Int) = TODO()
    override suspend fun getParkingRecommendations(floorId: Int, vehicleType: String, needEv: Boolean, needAccessible: Boolean): Response<com.parksmart.app.data.remote.dto.RecommendationResponseDto> = TODO()
    override suspend fun getMyReservations() = TODO()
    override suspend fun createReservation(request: ReservationCreateRequest) = TODO()
    override suspend fun cancelReservation(reservationId: Int) = TODO()
    override suspend fun checkIn(request: CheckInRequestDto) = TODO()
    override suspend fun checkOut(request: com.parksmart.app.data.remote.dto.CheckOutRequestDto): retrofit2.Response<com.parksmart.app.data.remote.dto.CheckOutResponseDto> = TODO()
    override suspend fun validateEntranceQr(request: com.parksmart.app.data.remote.dto.EntranceValidationRequestDto): retrofit2.Response<com.parksmart.app.data.remote.dto.EntranceValidationResponseDto> = TODO()
    override suspend fun getActiveSession() = TODO()
    override suspend fun getMySessions() = TODO()
    override suspend fun getPaymentHistory() = TODO()
    override suspend fun getNotifications() = TODO()
    override suspend fun markNotificationRead(notificationId: Int, request: NotificationReadUpdateRequest) = TODO()
    override suspend fun markAllNotificationsRead() = TODO()
}
