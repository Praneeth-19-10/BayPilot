package com.parksmart.app.ui.session

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.model.PaymentVerificationState
import com.parksmart.app.data.remote.api.ParkSmartApiService
import com.parksmart.app.data.remote.dto.*
import com.parksmart.app.data.remote.ws.ConnectionStatus
import com.parksmart.app.data.remote.ws.ParkingWebSocketClient
import com.parksmart.app.data.repository.ParkSmartRepository
import com.parksmart.app.notifications.NotificationScheduler
import com.parksmart.app.ui.viewmodel.ActiveSessionSnapshotStore
import com.parksmart.app.ui.viewmodel.ParkingSessionViewModel
import com.parksmart.app.ui.viewmodel.SessionClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.ResponseBody.Companion.toResponseBody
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
import java.io.IOException
import java.time.Instant
import java.time.temporal.ChronoUnit

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ActiveSessionAndCheckoutTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var tokenManager: AuthTokenManager
    private lateinit var webSocketClient: ParkingWebSocketClient
    private lateinit var fakeClock: MutableSessionClock

    private val sampleUser = UserResponseDto(
        id = 31,
        email = "session.qa@parksmart.com",
        fullName = "Session Test Driver",
        phone = "+91 98111 22222",
        role = "customer",
        createdAt = "2026-11-20T10:00:00Z"
    )

    private class MutableSessionClock(
        var elapsedMs: Long = 1_000_000L,
        var wallMs: Long = 1_795_600_000_000L
    ) : SessionClock {
        override fun elapsedRealtimeMillis(): Long = elapsedMs
        override fun wallClockMillis(): Long = wallMs
    }

    private val createdViewModels = mutableListOf<ParkingSessionViewModel>()

    private fun createVm(
        repo: ParkSmartRepository,
        enablePeriodicResync: Boolean = false
    ): ParkingSessionViewModel {
        return ParkingSessionViewModel(repo, enablePeriodicResync = enablePeriodicResync, clock = fakeClock)
            .also { createdViewModels.add(it) }
    }

    private fun stopAllVmTimers() {
        createdViewModels.forEach { it.stopTimersForTesting() }
        createdViewModels.clear()
    }

    private fun runSessionTest(block: suspend kotlinx.coroutines.test.TestScope.() -> Unit) = runTest(testDispatcher) {
        try {
            block()
        } finally {
            stopAllVmTimers()
            runCurrent()
        }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
        ActiveSessionSnapshotStore(context).clear(sampleUser.id)
        tokenManager = AuthTokenManager.getInstance(context)
        tokenManager.saveSession("jwt_session_test", sampleUser)
        webSocketClient = ParkingWebSocketClient(context)
        fakeClock = MutableSessionClock()
        ShadowLooper.idleMainLooper()
    }

    @After
    fun tearDown() {
        stopAllVmTimers()
        webSocketClient.disconnect()
        ActiveSessionSnapshotStore(context).clear(sampleUser.id)
        Dispatchers.resetMain()
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
        ShadowLooper.idleMainLooper()
    }

    private fun buildDto(
        serverNow: Instant,
        entryTime: Instant,
        bookedEnd: Instant? = entryTime.plus(2, ChronoUnit.HOURS),
        schedStart: Instant? = entryTime,
        vehiclePlate: String? = "KA-05-QA-3131",
        baseRate: Double = 60.0,
        graceMin: Int = 15,
        penaltyRate: Double = 45.50,
        penaltyIntervalMin: Int = 10,
        reservationId: Int? = 401
    ): ActiveSessionDetailDto {
        return ActiveSessionDetailDto(
            id = 801,
            sessionCode = "SES-QA801",
            reservationId = reservationId,
            slotId = 55,
            slotCode = "B2-E05",
            floorCode = "B2",
            mallName = "Orion Smart Plaza",
            userId = sampleUser.id,
            entryTime = entryTime.toString(),
            status = "ACTIVE",
            paymentStatus = "PENDING",
            vehiclePlate = vehiclePlate,
            bookedEndTime = bookedEnd?.toString(),
            scheduledStartTime = schedStart?.toString(),
            serverCurrentTime = serverNow.toString(),
            gracePeriodMinutes = graceMin,
            overstayPenaltyRate = penaltyRate,
            overstayIntervalMinutes = penaltyIntervalMin,
            baseHourlyRate = baseRate,
            exitBarrierStatus = "LOCKED"
        )
    }

    @Test
    fun testInitialActiveSessionDisplayAndElapsedDurationImmuneToWallClockChanges() = runSessionTest {
        val baseServerNow = Instant.parse("2026-11-25T15:00:00Z")
        val entry = baseServerNow.minus(1800, ChronoUnit.SECONDS) // 30m ago

        val api = LocalSessionFakeApi().apply {
            activeSessionResponse = { Response.success(buildDto(baseServerNow, entry)) }
        }
        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = createVm(repo)
        runCurrent()

        val initial = vm.uiState.value
        assertNotNull(initial.activeSession)
        assertEquals("SES-QA801", initial.activeSession?.sessionCode)
        assertEquals("Orion Smart Plaza", initial.activeSession?.mallName)
        assertEquals("B2", initial.activeSession?.floorCode)
        assertEquals("B2-E05", initial.activeSession?.slotCode)
        assertEquals("KA-05-QA-3131", initial.activeSession?.vehiclePlate)
        assertEquals(1800L, initial.elapsedSeconds)
        assertTrue(initial.isTimeSynchronized)
        assertFalse(initial.isOffline)

        // Tamper device wall clock by +5 hours; monotonic elapsed time only moves 15s
        fakeClock.wallMs += 5 * 3600 * 1000L
        fakeClock.elapsedMs += 15_000L
        advanceTimeBy(1_000L)
        runCurrent()

        assertEquals(1815L, vm.uiState.value.elapsedSeconds)
    }

    @Test
    fun testTimerContinuityAfterBackgroundingAndForegroundResync() = runSessionTest {
        var serverNow = Instant.parse("2026-11-25T15:00:00Z")
        val entry = serverNow.minus(600, ChronoUnit.SECONDS)

        val api = LocalSessionFakeApi().apply {
            activeSessionResponse = { Response.success(buildDto(serverNow, entry)) }
        }
        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = createVm(repo)
        runCurrent()
        assertEquals(600L, vm.uiState.value.elapsedSeconds)

        // App stays backgrounded 120s, server also advances 122s (2s drift corrected on foreground)
        fakeClock.elapsedMs += 120_000L
        serverNow = serverNow.plus(122, ChronoUnit.SECONDS)
        vm.onAppForegrounded()
        runCurrent()

        assertEquals(722L, vm.uiState.value.elapsedSeconds)
        assertTrue(vm.uiState.value.isTimeSynchronized)
    }

    @Test
    fun testSessionRestorationAfterProcessRestartWhileOffline() = runSessionTest {
        val serverNow = Instant.parse("2026-11-25T15:00:00Z")
        val entry = serverNow.minus(900, ChronoUnit.SECONDS) // 15m elapsed

        val onlineApi = LocalSessionFakeApi().apply {
            activeSessionResponse = { Response.success(buildDto(serverNow, entry)) }
        }
        val repo1 = ParkSmartRepository(context, onlineApi, tokenManager, webSocketClient)
        val vm1 = createVm(repo1)
        runCurrent()
        assertEquals(900L, vm1.uiState.value.elapsedSeconds)

        // Process restarts 45s later (same boot) while network is disconnected
        fakeClock.elapsedMs += 45_000L
        val offlineApi = LocalSessionFakeApi().apply {
            activeSessionResponse = { throw IOException("Network unreachable") }
        }
        val repo2 = ParkSmartRepository(context, offlineApi, tokenManager, webSocketClient)
        val vm2 = createVm(repo2)
        runCurrent()

        val restored = vm2.uiState.value
        assertNotNull(restored.activeSession)
        assertEquals("SES-QA801", restored.activeSession?.sessionCode)
        assertEquals(945L, restored.elapsedSeconds)
        assertTrue(restored.isOffline)
        assertTrue(restored.isStaleData)
        assertFalse(restored.isRebootDetectedOffline)
    }

    @Test
    fun testDeviceRebootWhileOfflineFreezesAtVerifiedSnapshotAndRecoversOnSync() = runSessionTest {
        val serverNow = Instant.parse("2026-11-25T15:00:00Z")
        val entry = serverNow.minus(1200, ChronoUnit.SECONDS) // 20m elapsed

        val onlineApi = LocalSessionFakeApi().apply {
            activeSessionResponse = { Response.success(buildDto(serverNow, entry)) }
        }
        val repo1 = ParkSmartRepository(context, onlineApi, tokenManager, webSocketClient)
        createVm(repo1)
        runCurrent()

        // Simulate device reboot: SystemClock.elapsedRealtime resets far below saved 1_000_000ms
        fakeClock.elapsedMs = 8_000L
        val offlineApi = LocalSessionFakeApi().apply {
            activeSessionResponse = { throw IOException("Still offline after reboot") }
        }
        val repo2 = ParkSmartRepository(context, offlineApi, tokenManager, webSocketClient)
        val vmAfterReboot = createVm(repo2)
        runCurrent()

        assertTrue(vmAfterReboot.uiState.value.isRebootDetectedOffline)
        assertTrue(vmAfterReboot.uiState.value.isStaleData)
        assertEquals(1200L, vmAfterReboot.uiState.value.elapsedSeconds) // Non-negative & safe

        // Advance uptime without network -> does not drift negatively or spoof
        fakeClock.elapsedMs = 15_000L
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(1200L, vmAfterReboot.uiState.value.elapsedSeconds)

        // Network reconnects with authoritative new server timestamp (+180s)
        val recoveredServerNow = serverNow.plus(180, ChronoUnit.SECONDS)
        offlineApi.activeSessionResponse = { Response.success(buildDto(recoveredServerNow, entry)) }
        vmAfterReboot.loadActiveSession()
        runCurrent()

        assertFalse(vmAfterReboot.uiState.value.isRebootDetectedOffline)
        assertFalse(vmAfterReboot.uiState.value.isOffline)
        assertTrue(vmAfterReboot.uiState.value.isTimeSynchronized)
        assertEquals(1380L, vmAfterReboot.uiState.value.elapsedSeconds)
    }

    @Test
    fun testServerTimeOffsetIsoParsingAndWebSocketReconnectResync() = runSessionTest {
        // Use explicit +05:30 offset string matching FastAPI timezone responses
        var useUpdated = false
        val api = LocalSessionFakeApi().apply {
            activeSessionResponse = {
                val dto = if (!useUpdated) {
                    buildDto(
                        Instant.parse("2026-11-25T15:00:00Z"),
                        Instant.parse("2026-11-25T14:50:00Z")
                    ).copy(serverCurrentTime = "2026-11-25T20:30:00.123456+05:30")
                } else {
                    buildDto(
                        Instant.parse("2026-11-25T15:05:00Z"),
                        Instant.parse("2026-11-25T14:50:00Z")
                    )
                }
                if (!useUpdated) throw IOException("Disconnected") else Response.success(dto)
            }
        }
        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = createVm(repo)
        assertEquals(
            Instant.parse("2026-11-25T15:00:00.123Z").toEpochMilli(),
            vm.parseIsoToEpochMillis("2026-11-25T20:30:00.123456+05:30")
        )

        runCurrent()
        assertTrue(vm.uiState.value.isOffline)

        // Reconnect WebSocket -> should trigger immediate active session sync
        useUpdated = true
        webSocketClient.setConnectionStatusForTesting(ConnectionStatus.CONNECTED)
        runCurrent()

        assertFalse(vm.uiState.value.isOffline)
        assertEquals(900L, vm.uiState.value.elapsedSeconds)
    }

    @Test
    fun testNegativeOrImpossibleElapsedDurationClampedToZero() = runSessionTest {
        val serverNow = Instant.parse("2026-11-25T15:00:00Z")
        val futureEntry = serverNow.plus(60, ChronoUnit.SECONDS) // Clock skew / impossible future entry

        val api = LocalSessionFakeApi().apply {
            activeSessionResponse = {
                Response.success(
                    buildDto(
                        serverNow = serverNow,
                        entryTime = futureEntry,
                        bookedEnd = futureEntry.plus(2, ChronoUnit.HOURS),
                        penaltyIntervalMin = 0 // Guard division-by-zero
                    )
                )
            }
        }
        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = createVm(repo)
        runCurrent()

        assertEquals(0L, vm.uiState.value.elapsedSeconds)
        assertFalse(vm.uiState.value.isOverstay)
    }

    @Test
    fun testGracePeriodAndOverstayTransitionsWithDecimalServerPenaltyRules() = runSessionTest {
        val serverNow = Instant.parse("2026-11-25T15:59:50Z") // 10s before bookedEnd
        val entry = Instant.parse("2026-11-25T14:00:00Z")
        val bookedEnd = Instant.parse("2026-11-25T16:00:00Z")

        val api = LocalSessionFakeApi().apply {
            activeSessionResponse = {
                Response.success(
                    buildDto(
                        serverNow = serverNow,
                        entryTime = entry,
                        bookedEnd = bookedEnd,
                        graceMin = 15,
                        penaltyRate = 45.50,
                        penaltyIntervalMin = 10
                    )
                )
            }
        }
        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = createVm(repo)
        runCurrent()

        // 1. Normal parking (10s remaining)
        assertFalse(vm.uiState.value.isWithinGrace)
        assertFalse(vm.uiState.value.isOverstay)
        assertEquals(10L, vm.uiState.value.remainingSeconds)
        assertEquals(0.0, vm.uiState.value.overstayFeeEstimate, 0.001)

        // 2. Advance +40s (30s into 15m grace window) -> GRACE PERIOD
        fakeClock.elapsedMs += 40_000L
        advanceTimeBy(1_000L)
        runCurrent()
        assertTrue(vm.uiState.value.isWithinGrace)
        assertFalse(vm.uiState.value.isOverstay)
        assertEquals(870L, vm.uiState.value.graceRemainingSeconds)
        assertEquals(0.0, vm.uiState.value.overstayFeeEstimate, 0.001)

        // 3. Advance past grace (+15m grace + 11m chargeable = +26m past bookedEnd = +1560s past bookedEnd)
        // Total elapsed past serverNow (15:59:50) is 1570s
        fakeClock.elapsedMs += 1_530_000L
        advanceTimeBy(1_000L)
        runCurrent()
        assertFalse(vm.uiState.value.isWithinGrace)
        assertTrue(vm.uiState.value.isOverstay)
        assertEquals(11, vm.uiState.value.liveChargeableOverstayMinutes)
        // 11m chargeable at 10m intervals = ceil(11/10) = 2 intervals * 45.50 = 91.00
        assertEquals(91.00, vm.uiState.value.overstayFeeEstimate, 0.001)
    }

    @Test
    fun testCheckoutSummaryValuesAndPaymentTruthfulness() = runSessionTest {
        val serverNow = Instant.parse("2026-11-25T16:25:00Z") // 25m past booked end -> 10m chargeable
        val entry = Instant.parse("2026-11-25T14:00:00Z")
        val bookedEnd = Instant.parse("2026-11-25T16:00:00Z") // 2h * 60/hr = 120.00 base

        val api = LocalSessionFakeApi().apply {
            activeSessionResponse = {
                Response.success(
                    buildDto(
                        serverNow = serverNow,
                        entryTime = entry,
                        bookedEnd = bookedEnd,
                        baseRate = 60.0,
                        graceMin = 15,
                        penaltyRate = 30.0,
                        penaltyIntervalMin = 15,
                        reservationId = 401
                    )
                )
            }
            // No matching SUCCESS payment -> UNPAID_SIMULATED
            paymentHistoryResponse = { Response.success(PaymentHistoryResponseDto(items = emptyList(), total = 0)) }
        }
        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = createVm(repo)
        runCurrent()

        val unpaidState = vm.uiState.value
        assertEquals(PaymentVerificationState.UNPAID_SIMULATED, unpaidState.paymentVerificationState)
        assertEquals(120.00, unpaidState.baseFeeEstimate!!, 0.001)
        assertEquals(30.00, unpaidState.overstayFeeEstimate, 0.001)
        assertEquals(150.00, unpaidState.totalEstimatedDue, 0.001)

        // With verified ledger payment -> only overstay remains estimated due
        api.paymentHistoryResponse = {
            Response.success(
                PaymentHistoryResponseDto(
                    items = listOf(
                        PaymentHistoryItemDto(
                            id = 12,
                            paymentReference = "PAY-VERIFIED-401",
                            paymentPurpose = "RESERVATION",
                            amount = 120.0,
                            status = "SUCCESS",
                            reservationId = 401
                        )
                    ),
                    total = 1
                )
            )
        }
        vm.loadActiveSession()
        runCurrent()

        val paidState = vm.uiState.value
        assertEquals(PaymentVerificationState.VERIFIED_PAID, paidState.paymentVerificationState)
        assertEquals("PAY-VERIFIED-401", paidState.verifiedPaymentRecord?.paymentReference)
        assertEquals(30.00, paidState.totalEstimatedDue, 0.001)
    }

    @Test
    fun testMissingOptionalFieldsAndNoHardcoded80OrFakePlate() = runSessionTest {
        val serverNow = Instant.parse("2026-11-25T15:30:00Z")
        val entry = Instant.parse("2026-11-25T15:00:00Z")

        val api = LocalSessionFakeApi().apply {
            activeSessionResponse = {
                Response.success(
                    buildDto(
                        serverNow = serverNow,
                        entryTime = entry,
                        bookedEnd = null,
                        schedStart = null,
                        vehiclePlate = null,
                        baseRate = 55.0,
                        reservationId = null
                    )
                )
            }
        }
        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = createVm(repo)
        runCurrent()

        val state = vm.uiState.value
        assertEquals("Not assigned", state.activeSession?.vehiclePlate)
        assertNull(state.activeSession?.bookedEndTimeFormatted)
        assertNull(state.baseFeeEstimate) // No hardcoded 80.0!
        assertEquals(0.0, state.totalEstimatedDue, 0.001)
        assertFalse(state.isOverstay)
        assertFalse(state.isWithinGrace)
        assertEquals(PaymentVerificationState.UNPAID_SIMULATED, state.paymentVerificationState)
    }

    @Test
    fun testInaccessibleOrCompletedSessionClearsStaleSnapshot() = runSessionTest {
        val serverNow = Instant.parse("2026-11-25T15:00:00Z")
        val entry = serverNow.minus(300, ChronoUnit.SECONDS)

        val api = LocalSessionFakeApi().apply {
            activeSessionResponse = { Response.success(buildDto(serverNow, entry)) }
        }
        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = createVm(repo)
        runCurrent()
        assertNotNull(vm.uiState.value.activeSession)

        // Session revoked / HTTP 403 -> clears cached snapshot & stops active view
        api.activeSessionResponse = {
            Response.error(403, "{\"detail\":\"Session no longer accessible.\"}".toResponseBody("application/json".toMediaTypeOrNull()))
        }
        vm.loadActiveSession()
        runCurrent()

        assertNull(vm.uiState.value.activeSession)
        assertNull(ActiveSessionSnapshotStore(context).load(sampleUser.id))
        assertTrue(vm.uiState.value.errorMessage?.contains("no longer accessible") == true)
    }

    @Test
    fun testCheckoutConfirmationAndSingleFlightProtection() = runSessionTest {
        val serverNow = Instant.parse("2026-11-25T15:30:00Z")
        val entry = serverNow.minus(2700, ChronoUnit.SECONDS)
        val gate = kotlinx.coroutines.CompletableDeferred<Response<CheckOutResponseDto>>()
        var checkOutCallCount = 0

        val api = LocalSessionFakeApi().apply {
            activeSessionResponse = { Response.success(buildDto(serverNow, entry)) }
            checkOutResponse = { req ->
                checkOutCallCount++
                assertEquals(801, req.sessionId)
                gate.await()
            }
        }
        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = createVm(repo)
        runCurrent()

        vm.requestCheckoutConfirmation()
        assertTrue(vm.uiState.value.showCheckoutConfirmDialog)
        vm.dismissCheckoutConfirmation()
        assertFalse(vm.uiState.value.showCheckoutConfirmDialog)

        vm.requestCheckoutConfirmation()
        assertTrue(vm.uiState.value.showCheckoutConfirmDialog)

        vm.checkOut()
        runCurrent()
        assertTrue(vm.uiState.value.isCheckingOut)
        assertFalse(vm.uiState.value.showCheckoutConfirmDialog)

        // Duplicate submission while in-flight is ignored
        vm.checkOut()
        runCurrent()
        assertEquals(1, checkOutCallCount)

        api.activeSessionResponse = { Response.success(null) }
        gate.complete(
            Response.success(
                CheckOutResponseDto(
                    success = true,
                    message = "Exit barrier opened (simulated).",
                    sessionId = 801,
                    durationMinutes = 45,
                    totalFee = 60.0,
                    paymentStatus = "PAID",
                    exitTime = serverNow.toString(),
                    sessionCode = "SES-QA801",
                    slotCode = "B2-E05"
                )
            )
        )
        runCurrent()

        assertFalse(vm.uiState.value.isCheckingOut)
        assertTrue(vm.uiState.value.showCheckoutCompletedModal)
        assertEquals(801, vm.uiState.value.checkOutResult?.sessionId)
        assertEquals(60.0, vm.uiState.value.checkOutResult?.totalFee ?: 0.0, 0.01)
        assertEquals(1, checkOutCallCount)
    }

    @Test
    fun testCheckoutTimeoutReconcilesCompletedSessionFromServerWithoutBlindRetry() = runSessionTest {
        val serverNow = Instant.parse("2026-11-25T16:00:00Z")
        val entry = serverNow.minus(2100, ChronoUnit.SECONDS)
        var checkOutCallCount = 0

        val api = LocalSessionFakeApi().apply {
            activeSessionResponse = { Response.success(buildDto(serverNow, entry)) }
            checkOutResponse = {
                checkOutCallCount++
                throw java.net.SocketTimeoutException("Read timed out")
            }
        }
        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = createVm(repo)
        runCurrent()

        // Backend already completed the checkout before the HTTP response dropped
        api.activeSessionResponse = { Response.success(null) }
        api.mySessionsResponse = {
            Response.success(
                listOf(
                    ParkingSessionDto(
                        id = 801,
                        sessionCode = "SES-QA801",
                        reservationId = 401,
                        slotId = 55,
                        slotCode = "B2-E05",
                        floorCode = "B2",
                        mallName = "Orion Smart Plaza",
                        userId = sampleUser.id,
                        entryTime = entry.toString(),
                        exitTime = serverNow.toString(),
                        status = "COMPLETED",
                        totalDurationMinutes = 35,
                        totalFee = 60.0,
                        paymentStatus = "PAID"
                    )
                )
            )
        }

        vm.checkOut()
        runCurrent()

        assertEquals(1, checkOutCallCount)
        assertFalse(vm.uiState.value.isReconcilingCheckout)
        assertTrue(vm.uiState.value.showCheckoutCompletedModal)
        assertEquals(801, vm.uiState.value.checkOutResult?.sessionId)
        assertEquals(60.0, vm.uiState.value.checkOutResult?.totalFee ?: 0.0, 0.01)
        assertTrue(vm.uiState.value.checkOutResult?.message?.contains("confirmed by server", ignoreCase = true) == true)
    }

    @Test
    fun testCheckoutTimeoutWhenStillActiveOrOfflineNeverFakesCompletion() = runSessionTest {
        val serverNow = Instant.parse("2026-11-25T16:15:00Z")
        val entry = serverNow.minus(1200, ChronoUnit.SECONDS)
        var checkOutCallCount = 0

        val api = LocalSessionFakeApi().apply {
            activeSessionResponse = { Response.success(buildDto(serverNow, entry)) }
            checkOutResponse = {
                checkOutCallCount++
                throw java.net.SocketTimeoutException("Read timed out")
            }
        }
        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = createVm(repo)
        runCurrent()

        // Case 1: Timeout where server confirms session is still ACTIVE
        vm.checkOut()
        runCurrent()

        assertEquals(1, checkOutCallCount)
        assertFalse(vm.uiState.value.showCheckoutCompletedModal)
        assertNull(vm.uiState.value.checkOutResult)
        assertTrue(vm.uiState.value.errorMessage?.contains("still ACTIVE") == true)

        // Case 2: Timeout where reconciliation itself cannot reach server
        api.activeSessionResponse = { throw java.io.IOException("Network unreachable") }
        api.mySessionsResponse = { throw java.io.IOException("Network unreachable") }
        vm.checkOut()
        runCurrent()

        assertEquals(2, checkOutCallCount)
        assertFalse(vm.uiState.value.showCheckoutCompletedModal)
        assertNull(vm.uiState.value.checkOutResult)
        assertTrue(vm.uiState.value.errorMessage?.contains("could not verify checkout outcome") == true)
    }

    private class LocalSessionFakeApi : ParkSmartApiService {
        var activeSessionResponse: suspend () -> Response<ActiveSessionDetailDto?> = { Response.success(null) }
        var paymentHistoryResponse: suspend () -> Response<PaymentHistoryResponseDto> = {
            Response.success(PaymentHistoryResponseDto(items = emptyList(), total = 0))
        }
        var mySessionsResponse: suspend () -> Response<List<ParkingSessionDto>> = { Response.success(emptyList()) }
        var checkOutResponse: suspend (CheckOutRequestDto) -> Response<CheckOutResponseDto> = {
            throw UnsupportedOperationException()
        }

        override suspend fun getActiveSession(): Response<ActiveSessionDetailDto?> = activeSessionResponse()
        override suspend fun getPaymentHistory(): Response<PaymentHistoryResponseDto> = paymentHistoryResponse()
        override suspend fun getMySessions(): Response<List<ParkingSessionDto>> = mySessionsResponse()

        // Unused stubs
        override suspend fun login(request: UserLoginRequest) = throw UnsupportedOperationException()
        override suspend fun register(request: UserRegisterRequest) = throw UnsupportedOperationException()
        override suspend fun getMe() = throw UnsupportedOperationException()
        override suspend fun updateProfile(request: UserUpdateRequest) = throw UnsupportedOperationException()
        override suspend fun getMyVehicles() = throw UnsupportedOperationException()
        override suspend fun addVehicle(request: VehicleCreateRequest) = throw UnsupportedOperationException()
        override suspend fun updateVehicle(vehicleId: Int, request: VehicleUpdateRequest) = throw UnsupportedOperationException()
        override suspend fun deleteVehicle(vehicleId: Int) = throw UnsupportedOperationException()
        override suspend fun getAllMalls() = throw UnsupportedOperationException()
        override suspend fun getMallDetail(mallId: Int) = throw UnsupportedOperationException()
        override suspend fun getMallFloors(mallId: Int) = throw UnsupportedOperationException()
        override suspend fun getMallBookingPolicy(mallId: Int) = throw UnsupportedOperationException()
        override suspend fun getFloorSummary(floorId: Int) = throw UnsupportedOperationException()
        override suspend fun getSlotsByFloor(floorId: Int) = throw UnsupportedOperationException()
        override suspend fun getSlotsByFloorForInterval(floorId: Int, startTime: String?, endTime: String?) = throw UnsupportedOperationException()
        override suspend fun getSlotAvailability(slotId: Int, startTime: String, endTime: String) = throw UnsupportedOperationException()
        override suspend fun getSlotById(slotId: Int) = throw UnsupportedOperationException()
        override suspend fun getMyReservations() = throw UnsupportedOperationException()
        override suspend fun getReservationDetail(reservationId: Int) = throw UnsupportedOperationException()
        override suspend fun createReservation(request: ReservationCreateRequest) = throw UnsupportedOperationException()
        override suspend fun cancelReservation(reservationId: Int) = throw UnsupportedOperationException()
        override suspend fun checkIn(request: CheckInRequestDto) = throw UnsupportedOperationException()
        override suspend fun checkOut(request: CheckOutRequestDto) = checkOutResponse(request)
        override suspend fun getParkingRecommendations(
            floorId: Int,
            vehicleType: String,
            needEv: Boolean,
            needAccessible: Boolean
        ): Response<RecommendationResponseDto> = throw UnsupportedOperationException()
        override suspend fun validateEntranceQr(request: EntranceValidationRequestDto) = throw UnsupportedOperationException()
        override suspend fun getNotifications() = throw UnsupportedOperationException()
        override suspend fun markNotificationRead(notificationId: Int, request: NotificationReadUpdateRequest) = throw UnsupportedOperationException()
        override suspend fun markAllNotificationsRead() = throw UnsupportedOperationException()
    }
}
