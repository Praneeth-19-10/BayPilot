package com.parksmart.app.data

import android.content.Context
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.model.SlotState
import com.parksmart.app.data.remote.NetworkClient
import com.parksmart.app.data.remote.dto.ActiveSessionDetailDto
import com.parksmart.app.data.remote.dto.FloorSlotsResponseDto
import com.parksmart.app.data.remote.dto.FloorSummaryDto
import com.parksmart.app.data.remote.dto.MallDetailResponseDto
import com.parksmart.app.data.remote.dto.MallResponseDto
import com.parksmart.app.data.remote.dto.NotificationDto
import com.parksmart.app.data.remote.dto.ParkingSessionDto
import com.parksmart.app.data.remote.dto.ParkingSlotResponseDto
import com.parksmart.app.data.remote.dto.ReservationResponseDto
import com.parksmart.app.data.remote.dto.TokenDto
import com.parksmart.app.data.remote.dto.UserLoginRequest
import com.parksmart.app.data.remote.dto.UserResponseDto
import com.parksmart.app.data.remote.ws.ConnectionStatus
import com.parksmart.app.data.remote.ws.ParkingWebSocketClient
import com.parksmart.app.data.remote.ws.WebSocketTransport
import com.parksmart.app.data.repository.ParkSmartRepository
import com.parksmart.app.notifications.NotificationScheduler
import com.parksmart.app.ui.parking.FakeParkingApiService
import com.parksmart.app.ui.viewmodel.HomeViewModel
import com.parksmart.app.ui.viewmodel.MallDetailViewModel
import com.parksmart.app.ui.viewmodel.ParkingLayoutViewModel
import com.parksmart.app.ui.viewmodel.ParkingSessionViewModel
import com.parksmart.app.ui.viewmodel.SessionClock
import com.parksmart.app.ui.viewmodel.SplashUiState
import com.parksmart.app.ui.viewmodel.SplashViewModel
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
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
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
import java.net.ServerSocket
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.concurrent.thread

/**
 * Comprehensive regression tests covering the session-level WebSocket lifecycle:
 * - Authenticated app launch from Splash -> Home (single connection)
 * - Unauthenticated & expired launch (0 connections)
 * - Preserved connection across Home -> MallDetail -> ParkingLayout -> leave layout -> ActiveSession -> re-enter
 * - ParkingLayoutViewModel.onCleared() cancels its own collectors without closing shared socket
 * - Logout, 401 OkHttp interceptor clearing, and account switching disconnect previous account promptly
 * - Stale callbacks/events from Account A cannot leak into Account B
 * - Foreground resume restores missing connections once without duplicates
 * - Reconnect triggers authoritative REST snapshot refresh
 * - Exponential backoff retry without spawning duplicate sockets
 * - Cross-mall, cross-floor, and unrelated-slot event isolation preserved
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class WebSocketLifecycleRemediationTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var tokenManager: AuthTokenManager
    private lateinit var transport: FakeWebSocketTransport
    private lateinit var wsClient: ParkingWebSocketClient
    private lateinit var fakeApi: LifecycleFakeApiService
    private lateinit var repository: ParkSmartRepository
    private val trackedSessionVms = mutableListOf<ParkingSessionViewModel>()
    private val trackedHomeVms = mutableListOf<HomeViewModel>()

    private val userA = UserResponseDto(
        id = 10,
        email = "alpha@baypilot.io",
        fullName = "Driver Alpha",
        phone = "+91 90000 10010",
        role = "customer",
        createdAt = "2026-11-20T08:00:00Z"
    )

    private val userB = UserResponseDto(
        id = 20,
        email = "beta@baypilot.io",
        fullName = "Driver Beta",
        phone = "+91 90000 20020",
        role = "customer",
        createdAt = "2026-11-20T09:00:00Z"
    )

    private val floorSummary1 = FloorSummaryDto(
        id = 1,
        floorCode = "B1",
        name = "Basement 1",
        floorLevel = 1,
        totalSlots = 2,
        availableSlots = 2,
        occupiedSlots = 0,
        reservedSlots = 0,
        maintenanceSlots = 0,
        evSlots = 0,
        accessibleSlots = 0,
        isActive = true
    )

    private val slotsFloor1Initial = listOf(
        ParkingSlotResponseDto(id = 1, floorId = 1, slotCode = "B1-A01", bayType = "standard", physicalStatus = "AVAILABLE", isReserved = false),
        ParkingSlotResponseDto(id = 2, floorId = 1, slotCode = "B1-A02", bayType = "standard", physicalStatus = "AVAILABLE", isReserved = false)
    )

    private val mallDetail1 = MallDetailResponseDto(
        id = 1,
        name = "Nexus Grand Mall",
        slug = "nexus-grand",
        address = "Koramangala",
        city = "Bangalore",
        baseHourlyRate = 50.0,
        floors = listOf(floorSummary1)
    )

    private val fakeClock = object : SessionClock {
        override fun elapsedRealtimeMillis(): Long = 500_000L
        override fun wallClockMillis(): Long = 1_795_700_000_000L
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
        tokenManager = AuthTokenManager.getInstance(context)
        tokenManager.clearSession()

        transport = FakeWebSocketTransport(autoOpen = true)
        wsClient = ParkingWebSocketClient(context, transport, testDispatcher, enableHeartbeat = false)
        fakeApi = LifecycleFakeApiService(userA, mallDetail1, FloorSlotsResponseDto(floorSummary1, slotsFloor1Initial))
        repository = ParkSmartRepository(
            context = context,
            api = fakeApi,
            tokenManager = tokenManager,
            webSocketClient = wsClient
        )
        ShadowLooper.idleMainLooper()
    }

    @After
    fun tearDown() {
        trackedHomeVms.forEach { it.stopPolling() }
        trackedHomeVms.clear()
        trackedSessionVms.forEach { it.stopTimersForTesting() }
        trackedSessionVms.clear()
        repository.webSocketSessionManager.release()
        wsClient.disconnect()
        tokenManager.clearSession()
        Dispatchers.resetMain()
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
        ShadowLooper.idleMainLooper()
    }

    // ---------------------------------------------------------------------------
    // 1. Authenticated app launch Splash -> Home establishes one connection
    // ---------------------------------------------------------------------------
    @Test
    fun test01_authenticatedLaunchSplashToHomeEstablishesSingleConnection() = runTest(testDispatcher) {
        tokenManager.saveSession("jwt_alpha", userA)
        assertEquals("Pre-validation Splash wait must not connect prematurely", 0, transport.openedSockets.size)

        val splashVm = SplashViewModel(repository)
        advanceUntilIdle()

        assertTrue(splashVm.uiState.value is SplashUiState.ValidSession)
        assertEquals("Splash validation must open 1 connection", 1, transport.openedSockets.size)
        assertEquals(ConnectionStatus.CONNECTED, repository.connectionStatus.value)
        assertEquals("Bearer jwt_alpha", transport.lastOpened().request().header("Authorization"))

        // Navigating onto Home / calling ensureWebSocketConnected must not spawn a duplicate
        val homeVm = HomeViewModel(repository, enablePolling = false).also { trackedHomeVms.add(it) }
        repository.ensureWebSocketConnected()
        advanceUntilIdle()

        assertEquals(1, transport.openedSockets.size)
        assertEquals(ConnectionStatus.CONNECTED, homeVm.uiState.value.connectionStatus)
    }

    // ---------------------------------------------------------------------------
    // 2-6. Screen navigation preserves shared socket; ParkingLayout.onCleared
    //      cancels its own collectors without closing shared socket; Home & Active
    //      Session continue receiving events; re-entering ParkingLayout reuses socket
    // ---------------------------------------------------------------------------
    @Test
    fun test02_to_06_navigationPreservesSharedConnectionAcrossClearAndReentry() = runTest(testDispatcher) {
        tokenManager.saveSession("jwt_alpha", userA)
        repository.activateWebSocketSession()
        advanceUntilIdle()
        assertEquals(1, transport.openedSockets.size)
        val sharedSocket = transport.lastOpened()

        val homeVm = HomeViewModel(repository, enablePolling = false).also { trackedHomeVms.add(it) }
        val mallDetailVm = MallDetailViewModel(repository)
        mallDetailVm.loadMall(1)
        val sessionVm = ParkingSessionViewModel(repository, enablePeriodicResync = false, clock = fakeClock)
            .also { trackedSessionVms.add(it) }
        advanceUntilIdle()

        val homeCallsBaseline = fakeApi.mallsCallCount
        val sessionCallsBaseline = fakeApi.activeSessionCallCount

        // Mount ParkingLayoutViewModel in a ViewModelStore (as Navigation does)
        val layoutStore = ViewModelStore()
        val layoutVm1 = ParkingLayoutViewModel(repository, enablePolling = false)
        layoutStore.put("layout1", layoutVm1)
        layoutVm1.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        assertEquals("Home -> MallDetail -> ParkingLayout must keep 1 connection", 1, transport.openedSockets.size)
        assertEquals(0, sharedSocket.closeCount)

        // Clearing ParkingLayoutViewModel when leaving screen must NOT close shared socket
        layoutStore.clear()
        advanceUntilIdle()

        assertEquals("Leaving ParkingLayout must not disconnect shared WebSocket", 0, sharedSocket.closeCount)
        assertEquals(ConnectionStatus.CONNECTED, repository.connectionStatus.value)
        assertEquals(ConnectionStatus.CONNECTED, homeVm.uiState.value.connectionStatus)

        // Subsequent events from server must be ignored by cleared layoutVm1,
        // while still updating HomeViewModel and ParkingSessionViewModel
        val slotBeforeClearEvent = layoutVm1.uiState.value.activeFloor?.slots?.first { it.id == 1 }?.state
        assertEquals(SlotState.AVAILABLE, slotBeforeClearEvent)

        sharedSocket.sendServerText(
            """{"type":"PARKING_SLOT_UPDATED","slot_id":1,"slot_code":"B1-A01","mall_id":1,"floor_id":1,"physical_status":"OCCUPIED","is_reserved":false}"""
        )
        sharedSocket.sendServerText(
            """{"type":"CHECK_IN_SUCCESS","event_type":"PARKING_SESSION_STARTED","mall_id":1,"slot_code":"B1-A01"}"""
        )
        advanceUntilIdle()

        // Cleared layoutVm1's collectors were cancelled -> unchanged
        assertEquals(
            SlotState.AVAILABLE,
            layoutVm1.uiState.value.activeFloor?.slots?.first { it.id == 1 }?.state
        )
        // Home and Active Session continued receiving events
        assertTrue("HomeViewModel must refresh after leaving ParkingLayout", fakeApi.mallsCallCount > homeCallsBaseline)
        assertTrue("ParkingSessionViewModel must refresh on CHECK_IN_SUCCESS", fakeApi.activeSessionCallCount > sessionCallsBaseline)

        // Re-entering ParkingLayout reuses existing active connection
        val layoutStore2 = ViewModelStore()
        val layoutVm2 = ParkingLayoutViewModel(repository, enablePolling = false)
        layoutStore2.put("layout2", layoutVm2)
        layoutVm2.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        assertEquals("Re-entering ParkingLayout must reuse active socket", 1, transport.openedSockets.size)
        assertEquals(ConnectionStatus.CONNECTED, layoutVm2.uiState.value.connectionStatus)
        layoutStore2.clear()
    }

    // ---------------------------------------------------------------------------
    // 7. Unauthenticated launch (and expired Splash session) does not connect
    // ---------------------------------------------------------------------------
    @Test
    fun test07_unauthenticatedAndExpiredLaunchDoesNotConnect() = runTest(testDispatcher) {
        tokenManager.clearSession()
        val splashVm = SplashViewModel(repository)
        advanceUntilIdle()

        assertTrue(splashVm.uiState.value is SplashUiState.NoSession)
        repository.ensureWebSocketConnected()
        repository.onAppForeground()
        advanceUntilIdle()

        assertEquals(0, transport.openedSockets.size)
        assertEquals(ConnectionStatus.DISCONNECTED, repository.connectionStatus.value)

        // Expired persisted token (401 on /auth/me) -> cleared, zero sockets opened
        tokenManager.saveSession("expired_jwt", userA)
        fakeApi.getMeStatusCode = 401
        val expiredSplashVm = SplashViewModel(repository)
        advanceUntilIdle()

        assertTrue(expiredSplashVm.uiState.value is SplashUiState.ExpiredSession)
        assertFalse(tokenManager.hasValidSession())
        assertEquals(0, transport.openedSockets.size)
    }

    // ---------------------------------------------------------------------------
    // 8. Logout disconnects old connection promptly
    // ---------------------------------------------------------------------------
    @Test
    fun test08_logoutDisconnectsPreviousConnectionPromptly() = runTest(testDispatcher) {
        tokenManager.saveSession("jwt_alpha", userA)
        repository.activateWebSocketSession()
        advanceUntilIdle()
        assertEquals(1, transport.openedSockets.size)
        val socketA = transport.lastOpened()
        assertEquals(ConnectionStatus.CONNECTED, repository.connectionStatus.value)

        repository.logout()
        advanceUntilIdle()

        assertEquals("Logout must close active WebSocket immediately", 1, socketA.closeCount)
        assertEquals(ConnectionStatus.DISCONNECTED, repository.connectionStatus.value)
        assertFalse(tokenManager.hasValidSession())
    }

    // ---------------------------------------------------------------------------
    // 9. HTTP 401 interceptor session clear disconnects old connection
    // ---------------------------------------------------------------------------
    @Test
    fun test09_http401InterceptorClearSessionDisconnectsWebSocket() = runTest(testDispatcher) {
        tokenManager.saveSession("jwt_alpha", userA)
        repository.activateWebSocketSession()
        advanceUntilIdle()
        assertEquals(1, transport.openedSockets.size)
        val socketA = transport.lastOpened()
        assertEquals(ConnectionStatus.CONNECTED, repository.connectionStatus.value)

        // Spin up ephemeral local HTTP stub returning 401 Unauthorized and hit it via OkHttp interceptor
        ServerSocket(0).use { server ->
            val port = server.localPort
            val worker = thread(start = true) {
                val clientConn = server.accept()
                clientConn.use { sock ->
                    val reader = sock.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val body = "{\"detail\":\"Token expired\"}"
                    val resp = "HTTP/1.1 401 Unauthorized\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
                    sock.getOutputStream().write(resp.toByteArray())
                    sock.getOutputStream().flush()
                }
            }

            val okHttp = NetworkClient.getOkHttpClient(context)
            val httpRes = okHttp.newCall(
                Request.Builder().url("http://127.0.0.1:$port/api/reservations").build()
            ).execute()
            assertEquals(401, httpRes.code)
            httpRes.close()
            worker.join(2000)
        }

        advanceUntilIdle()
        assertFalse("401 interceptor must clear AuthTokenManager", tokenManager.hasValidSession())
        assertEquals("401 session clear must close WebSocket", 1, socketA.closeCount)
        assertEquals(ConnectionStatus.DISCONNECTED, repository.connectionStatus.value)
    }

    // ---------------------------------------------------------------------------
    // 10 & 11. Account switching disconnects Account A before Account B connects,
    //          and Account A events/state cannot leak into Account B's UI
    // ---------------------------------------------------------------------------
    @Test
    fun test10_and_11_accountSwitchDisconnectsOldAccountAndIsolatesEvents() = runTest(testDispatcher) {
        // Account A authenticates with an active session
        val now = Instant.now()
        fakeApi.activeSessionResponse = ActiveSessionDetailDto(
            id = 501,
            sessionCode = "SES-ALPHA-501",
            reservationId = 1,
            slotId = 1,
            slotCode = "B1-A01",
            floorCode = "B1",
            mallName = "Nexus Grand Mall",
            userId = userA.id,
            entryTime = now.minus(15, ChronoUnit.MINUTES).toString(),
            status = "ACTIVE",
            paymentStatus = "PENDING",
            bookedEndTime = now.plus(45, ChronoUnit.MINUTES).toString(),
            scheduledStartTime = now.minus(15, ChronoUnit.MINUTES).toString(),
            serverCurrentTime = now.toString(),
            baseHourlyRate = 50.0,
            gracePeriodMinutes = 15,
            overstayPenaltyRate = 30.0,
            overstayIntervalMinutes = 15
        )
        tokenManager.saveSession("jwt_alpha", userA)
        repository.activateWebSocketSession()
        runCurrent()

        val socketA = transport.lastOpened()
        val homeVm = HomeViewModel(repository, enablePolling = false).also { trackedHomeVms.add(it) }
        val sessionVm = ParkingSessionViewModel(repository, enablePeriodicResync = false, clock = fakeClock)
            .also { trackedSessionVms.add(it) }
        val layoutVm = ParkingLayoutViewModel(repository, enablePolling = false)
        layoutVm.initialize(mallId = 1, initialFloorId = 1)
        runCurrent()

        assertEquals("SES-ALPHA-501", homeVm.uiState.value.activeSession?.sessionCode)
        assertEquals("SES-ALPHA-501", sessionVm.uiState.value.activeSession?.sessionCode)

        // Switch to Account B (no active session)
        fakeApi.activeSessionResponse = null
        tokenManager.saveSession("jwt_beta", userB)
        runCurrent()

        assertEquals("Previous account socket A must be closed", 1, socketA.closeCount)
        assertEquals("New account socket B must be opened", 2, transport.openedSockets.size)
        val socketB = transport.lastOpened()
        assertEquals("Bearer jwt_beta", socketB.request().header("Authorization"))
        assertEquals(ConnectionStatus.CONNECTED, repository.connectionStatus.value)

        // UI ViewModels must have dropped Account A's active session
        assertNull("Account A active session must be cleared from HomeViewModel", homeVm.uiState.value.activeSession)
        assertNull("Account A active session must be cleared from ParkingSessionViewModel", sessionVm.uiState.value.activeSession)

        // Simulate late queued frames / failure on closed socket A -> must NOT affect Account B
        val homeCallsBeforeStale = fakeApi.mallsCallCount
        socketA.sendServerText(
            """{"type":"PARKING_SLOT_UPDATED","slot_id":1,"slot_code":"B1-A01","mall_id":1,"floor_id":1,"physical_status":"OCCUPIED","is_reserved":false}"""
        )
        socketA.triggerClosed()
        runCurrent()

        assertEquals("Late event on socket A must be dropped by client generation guard", homeCallsBeforeStale, fakeApi.mallsCallCount)
        assertEquals("Stale socket A close must not disconnect socket B", ConnectionStatus.CONNECTED, repository.connectionStatus.value)
        // Old Account A layoutVm must reject even direct test events now that currentUser is Account B
        assertEquals(
            SlotState.AVAILABLE,
            layoutVm.uiState.value.activeFloor?.slots?.first { it.id == 1 }?.state
        )
        sessionVm.stopTimersForTesting()
        layoutVm.stopFallbackPolling()
        runCurrent()
    }

    // ---------------------------------------------------------------------------
    // 12 & 13. Foreground resume restores missing connection once without duplicates;
    //          Reconnection refreshes authoritative REST snapshot
    // ---------------------------------------------------------------------------
    @Test
    fun test12_and_13_foregroundRestoreOnceAndReconnectRefreshesSnapshot() = runTest(testDispatcher) {
        tokenManager.saveSession("jwt_alpha", userA)
        repository.activateWebSocketSession()
        advanceUntilIdle()
        assertEquals(1, transport.openedSockets.size)

        val layoutVm = ParkingLayoutViewModel(repository, enablePolling = false)
        layoutVm.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()
        assertEquals(SlotState.AVAILABLE, layoutVm.uiState.value.activeFloor?.slots?.first { it.id == 1 }?.state)

        // Repeated foreground notifications while already CONNECTED must not open duplicates
        repository.onAppForeground()
        repository.onAppForeground()
        advanceUntilIdle()
        assertEquals("Already-connected foreground calls must be idempotent", 1, transport.openedSockets.size)

        // Backgrounding disconnects cleanly
        repository.onAppBackground()
        advanceUntilIdle()
        assertEquals(1, transport.openedSockets[0].closeCount)
        assertEquals(ConnectionStatus.DISCONNECTED, repository.connectionStatus.value)

        // Server bay state changes while app is backgrounded
        fakeApi.floorSlotsResponse = FloorSlotsResponseDto(
            floor = floorSummary1,
            slots = listOf(
                ParkingSlotResponseDto(id = 1, floorId = 1, slotCode = "B1-A01", bayType = "standard", physicalStatus = "OCCUPIED", isReserved = false),
                ParkingSlotResponseDto(id = 2, floorId = 1, slotCode = "B1-A02", bayType = "standard", physicalStatus = "AVAILABLE", isReserved = false)
            )
        )

        // Foreground resume twice -> opens missing connection ONCE and triggers REST snapshot refresh
        repository.onAppForeground()
        repository.onAppForeground()
        advanceUntilIdle()

        assertEquals("Foreground resume must restore missing connection exactly once", 2, transport.openedSockets.size)
        assertEquals(ConnectionStatus.CONNECTED, repository.connectionStatus.value)
        assertEquals(
            "Reconnect must refresh REST snapshot to authoritative OCCUPIED state",
            SlotState.OCCUPIED,
            layoutVm.uiState.value.activeFloor?.slots?.first { it.id == 1 }?.state
        )
        layoutVm.stopFallbackPolling()
    }

    // ---------------------------------------------------------------------------
    // 14. Failed connections follow exponential backoff without spawning multiple sockets
    // ---------------------------------------------------------------------------
    @Test
    fun test14_failedConnectionsFollowBackoffWithoutDuplicateSockets() = runTest(testDispatcher) {
        transport.autoOpen = false
        tokenManager.saveSession("jwt_alpha", userA)
        repository.activateWebSocketSession()
        runCurrent()

        assertEquals(1, transport.openedSockets.size)
        assertEquals(ConnectionStatus.CONNECTING, repository.connectionStatus.value)

        // Failure #1 -> backoff 2000ms
        transport.lastOpened().triggerFailure("network unreachable")
        runCurrent()
        assertEquals(ConnectionStatus.RECONNECTING, repository.connectionStatus.value)

        advanceTimeBy(1900)
        runCurrent()
        assertEquals("Must not reconnect before 2000ms backoff", 1, transport.openedSockets.size)

        advanceTimeBy(150)
        runCurrent()
        assertEquals("Must open exactly 1 retry socket after 2000ms", 2, transport.openedSockets.size)

        // Failure #2 -> backoff 2000ms
        transport.lastOpened().triggerFailure("timeout")
        runCurrent()
        assertEquals(ConnectionStatus.RECONNECTING, repository.connectionStatus.value)
        advanceTimeBy(2050)
        runCurrent()
        assertEquals(3, transport.openedSockets.size)

        // Failure #3 -> backoff 4000ms
        transport.lastOpened().triggerFailure("reset")
        runCurrent()
        advanceTimeBy(3500)
        runCurrent()
        assertEquals("Attempt #3 must wait 4000ms before retrying", 3, transport.openedSockets.size)

        advanceTimeBy(600)
        runCurrent()
        assertEquals(4, transport.openedSockets.size)

        // Open succeeds on attempt #4 -> resets backoff cleanly
        transport.lastOpened().triggerOpen()
        runCurrent()
        assertEquals(ConnectionStatus.CONNECTED, repository.connectionStatus.value)
        assertEquals(4, transport.openedSockets.size)
    }

    // ---------------------------------------------------------------------------
    // 15. Cross-mall, cross-floor, and unrelated-slot events remain isolated
    // ---------------------------------------------------------------------------
    @Test
    fun test15_crossMallCrossFloorAndUnrelatedSlotEventsIsolated() = runTest(testDispatcher) {
        tokenManager.saveSession("jwt_alpha", userA)
        repository.activateWebSocketSession()
        advanceUntilIdle()

        val layoutVm = ParkingLayoutViewModel(repository, enablePolling = false)
        layoutVm.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        val socket = transport.lastOpened()

        // Wrong mall
        socket.sendServerText("""{"slot_id":1,"slot_code":"B1-A01","mall_id":99,"floor_id":1,"physical_status":"OCCUPIED"}""")
        // Wrong floor
        socket.sendServerText("""{"slot_id":1,"slot_code":"B1-A01","mall_id":1,"floor_id":77,"physical_status":"OCCUPIED"}""")
        // Unrelated slotId
        socket.sendServerText("""{"slot_id":888,"slot_code":"B1-A01","mall_id":1,"floor_id":1,"physical_status":"OCCUPIED"}""")
        advanceUntilIdle()

        assertEquals(SlotState.AVAILABLE, layoutVm.uiState.value.activeFloor?.slots?.first { it.id == 1 }?.state)

        // Matching mall + floor + slot updates cleanly
        socket.sendServerText("""{"slot_id":1,"slot_code":"B1-A01","mall_id":1,"floor_id":1,"physical_status":"OCCUPIED"}""")
        advanceUntilIdle()

        assertEquals(SlotState.OCCUPIED, layoutVm.uiState.value.activeFloor?.slots?.first { it.id == 1 }?.state)
        assertEquals(SlotState.AVAILABLE, layoutVm.uiState.value.activeFloor?.slots?.first { it.id == 2 }?.state)
        layoutVm.stopFallbackPolling()
    }
}

private class FakeWebSocketTransport(
    var autoOpen: Boolean = true
) : WebSocketTransport {
    val openedSockets = mutableListOf<FakeWebSocket>()

    fun lastOpened(): FakeWebSocket = openedSockets.last()

    override fun open(request: Request, listener: WebSocketListener): WebSocket {
        val fake = FakeWebSocket(request, listener)
        openedSockets.add(fake)
        if (autoOpen) {
            fake.triggerOpen()
        }
        return fake
    }

    class FakeWebSocket(
        private val req: Request,
        private val listener: WebSocketListener
    ) : WebSocket {
        var closeCount = 0
            private set

        fun triggerOpen() {
            val response = Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(101)
                .message("Switching Protocols")
                .build()
            listener.onOpen(this, response)
        }

        fun sendServerText(json: String) {
            listener.onMessage(this, json)
        }

        fun triggerClosed(code: Int = 1001, reason: String = "Server closed") {
            listener.onClosed(this, code, reason)
        }

        fun triggerFailure(msg: String = "Connection failed") {
            listener.onFailure(this, RuntimeException(msg), null)
        }

        override fun request(): Request = req
        override fun queueSize(): Long = 0L
        override fun send(text: String): Boolean = true
        override fun send(bytes: ByteString): Boolean = true
        override fun close(code: Int, reason: String?): Boolean {
            closeCount++
            return true
        }
        override fun cancel() {
            closeCount++
        }
    }
}

private class LifecycleFakeApiService(
    var meUser: UserResponseDto,
    mallDetail: MallDetailResponseDto,
    floorSlots: FloorSlotsResponseDto
) : FakeParkingApiService() {
    var getMeStatusCode: Int = 200
    var activeSessionResponse: ActiveSessionDetailDto? = null
    var mallsCallCount: Int = 0
    var activeSessionCallCount: Int = 0

    init {
        mallDetailResponse = mallDetail
        floorSlotsResponse = floorSlots
    }

    override suspend fun getMe(): retrofit2.Response<UserResponseDto> {
        return if (getMeStatusCode == 200) {
            retrofit2.Response.success(meUser)
        } else {
            retrofit2.Response.error(
                getMeStatusCode,
                "{\"detail\":\"Unauthorized\"}".toResponseBody("application/json".toMediaTypeOrNull())
            )
        }
    }

    override suspend fun login(request: UserLoginRequest): retrofit2.Response<TokenDto> {
        return retrofit2.Response.success(TokenDto(accessToken = "jwt_${meUser.id}", user = meUser))
    }

    override suspend fun getAllMalls(): retrofit2.Response<List<MallResponseDto>> {
        mallsCallCount++
        return retrofit2.Response.success(emptyList())
    }

    override suspend fun getActiveSession(): retrofit2.Response<ActiveSessionDetailDto?> {
        activeSessionCallCount++
        return retrofit2.Response.success(activeSessionResponse)
    }

    override suspend fun getMyReservations(): retrofit2.Response<List<ReservationResponseDto>> =
        retrofit2.Response.success(emptyList())

    override suspend fun getMySessions(): retrofit2.Response<List<ParkingSessionDto>> =
        retrofit2.Response.success(emptyList())

    override suspend fun getNotifications(): retrofit2.Response<List<NotificationDto>> =
        retrofit2.Response.success(emptyList())
}
