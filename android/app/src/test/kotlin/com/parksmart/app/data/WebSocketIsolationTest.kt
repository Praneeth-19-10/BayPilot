package com.parksmart.app.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.model.Floor
import com.parksmart.app.data.model.SlotState
import com.parksmart.app.data.remote.dto.FloorSlotsResponseDto
import com.parksmart.app.data.remote.dto.FloorSummaryDto
import com.parksmart.app.data.remote.dto.MallDetailResponseDto
import com.parksmart.app.data.remote.dto.ParkingSlotResponseDto
import com.parksmart.app.data.remote.dto.UserResponseDto
import com.parksmart.app.data.remote.dto.WebSocketEventDto
import com.parksmart.app.data.remote.ws.ConnectionStatus
import com.parksmart.app.data.remote.ws.ParkingWebSocketClient
import com.parksmart.app.data.repository.ParkSmartRepository
import com.parksmart.app.notifications.NotificationScheduler
import com.parksmart.app.ui.parking.FakeParkingApiService
import com.parksmart.app.ui.viewmodel.ParkingLayoutViewModel
import kotlinx.coroutines.CompletableDeferred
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import retrofit2.Response

/**
 * WebSocketIsolationTest — Tests A through I
 *
 * Verifies that ParkingLayoutViewModel strictly scopes WebSocket events to the
 * currently displayed mall and floor, and that reconnection triggers a REST snapshot.
 *
 * Fix A: handleWebSocketEvent enforces mallId AND floorId (fail-closed on null).
 * Fix B: ConnectionStatus.CONNECTED triggers a REST snapshot before stopping fallback polling.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class WebSocketIsolationTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var tokenManager: AuthTokenManager
    private lateinit var fakeApi: FakeParkingApiService
    private lateinit var webSocketClient: ParkingWebSocketClient
    private lateinit var repository: ParkSmartRepository

    // --- Fixtures ---

    private val sampleUser = UserResponseDto(
        id = 2,
        email = "test@parksmart.com",
        fullName = "Test User",
        phone = "+91 00000 00000",
        role = "customer",
        createdAt = "2026-01-01T00:00:00Z"
    )

    private val floorSummaryB1 = FloorSummaryDto(
        id = 1, floorCode = "B1", name = "Basement 1",
        floorLevel = 1, totalSlots = 3,
        availableSlots = 2, occupiedSlots = 1,
        reservedSlots = 0, maintenanceSlots = 0,
        evSlots = 0, accessibleSlots = 0, isActive = true
    )

    private val floorSummaryB2 = FloorSummaryDto(
        id = 2, floorCode = "B2", name = "Basement 2",
        floorLevel = 2, totalSlots = 2,
        availableSlots = 2, occupiedSlots = 0,
        reservedSlots = 0, maintenanceSlots = 0,
        evSlots = 0, accessibleSlots = 0, isActive = true
    )

    private val mallDetail1 = MallDetailResponseDto(
        id = 1,
        name = "Nexus Grand Mall",
        slug = "nexus-grand",
        address = "Koramangala",
        city = "Bangalore",
        baseHourlyRate = 60.0,
        floors = listOf(floorSummaryB1, floorSummaryB2)
    )

    /** Slots for Mall 1, Floor B1 (id=1) — slot id=1 is AVAILABLE */
    private val slotsB1 = listOf(
        ParkingSlotResponseDto(id = 1, floorId = 1, slotCode = "B1-A01", bayType = "standard", physicalStatus = "AVAILABLE", isReserved = false),
        ParkingSlotResponseDto(id = 2, floorId = 1, slotCode = "B1-A02", bayType = "standard", physicalStatus = "OCCUPIED",  isReserved = false),
        ParkingSlotResponseDto(id = 3, floorId = 1, slotCode = "B1-A03", bayType = "standard", physicalStatus = "AVAILABLE", isReserved = false)
    )

    /** Slots for Mall 1, Floor B2 (id=2) */
    private val slotsB2 = listOf(
        ParkingSlotResponseDto(id = 10, floorId = 2, slotCode = "B2-A01", bayType = "standard", physicalStatus = "AVAILABLE", isReserved = false),
        ParkingSlotResponseDto(id = 11, floorId = 2, slotCode = "B2-A02", bayType = "standard", physicalStatus = "AVAILABLE", isReserved = false)
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
        tokenManager = AuthTokenManager.getInstance(context)
        tokenManager.saveSession("test_token", sampleUser)

        fakeApi = FakeParkingApiService()
        fakeApi.mallDetailResponse = mallDetail1
        fakeApi.floorSlotsResponse = FloorSlotsResponseDto(
            floor = floorSummaryB1,
            slots = slotsB1
        )
        fakeApi.vehiclesResponse = emptyList()

        webSocketClient = ParkingWebSocketClient(context)
        repository = ParkSmartRepository(
            context = context,
            api = fakeApi,
            tokenManager = tokenManager,
            webSocketClient = webSocketClient
        )
        ShadowLooper.idleMainLooper()
    }

    @After
    fun tearDown() {
        webSocketClient.disconnect()
        Dispatchers.resetMain()
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
        ShadowLooper.idleMainLooper()
    }

    // ---------------------------------------------------------------------------
    // Test A — Cross-mall event: same slot code, wrong mallId → IGNORED
    // ---------------------------------------------------------------------------
    @Test
    fun testA_crossMallEventIgnored() = runTest(testDispatcher) {
        val viewModel = ParkingLayoutViewModel(repository = repository, enablePolling = false)
        viewModel.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        val slotBefore = viewModel.uiState.value.activeFloor?.slots?.find { it.slotCode == "B1-A01" }
        assertNotNull(slotBefore)
        assertEquals(SlotState.AVAILABLE, slotBefore?.state)

        // Event from mall 2 — same slot code, wrong mall — must be ignored
        webSocketClient.emitEventForTesting(
            WebSocketEventDto(
                slotId = 1,
                slotCode = "B1-A01",
                mallId = 2,       // WRONG MALL
                floorId = 1,
                physicalStatus = "OCCUPIED",
                isReserved = false
            )
        )
        advanceUntilIdle()

        val slotAfter = viewModel.uiState.value.activeFloor?.slots?.find { it.slotCode == "B1-A01" }
        assertEquals("Event from wrong mall must not change slot state", SlotState.AVAILABLE, slotAfter?.state)
    }

    // ---------------------------------------------------------------------------
    // Test B — Cross-floor event: same slot code, wrong floorId → IGNORED
    // ---------------------------------------------------------------------------
    @Test
    fun testB_crossFloorEventIgnored() = runTest(testDispatcher) {
        val viewModel = ParkingLayoutViewModel(repository = repository, enablePolling = false)
        viewModel.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        val slotBefore = viewModel.uiState.value.activeFloor?.slots?.find { it.slotCode == "B1-A01" }
        assertEquals(SlotState.AVAILABLE, slotBefore?.state)

        // Event for floor 99 — wrong floor — must be ignored
        webSocketClient.emitEventForTesting(
            WebSocketEventDto(
                slotId = 1,
                slotCode = "B1-A01",
                mallId = 1,
                floorId = 99,     // WRONG FLOOR
                physicalStatus = "OCCUPIED",
                isReserved = false
            )
        )
        advanceUntilIdle()

        val slotAfter = viewModel.uiState.value.activeFloor?.slots?.find { it.slotCode == "B1-A01" }
        assertEquals("Event from wrong floor must not change slot state", SlotState.AVAILABLE, slotAfter?.state)
    }

    // ---------------------------------------------------------------------------
    // Test C — Matching mall + floor + slot → physicalStatus updated correctly
    // ---------------------------------------------------------------------------
    @Test
    fun testC_matchingEventApplied() = runTest(testDispatcher) {
        val viewModel = ParkingLayoutViewModel(repository = repository, enablePolling = false)
        viewModel.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        val slotBefore = viewModel.uiState.value.activeFloor?.slots?.find { it.slotCode == "B1-A01" }
        assertEquals(SlotState.AVAILABLE, slotBefore?.state)

        // Correctly scoped event: mall=1, floor=1, slotId=1
        webSocketClient.emitEventForTesting(
            WebSocketEventDto(
                slotId = 1,
                slotCode = "B1-A01",
                mallId = 1,
                floorId = 1,
                physicalStatus = "OCCUPIED",
                isReserved = false
            )
        )
        advanceUntilIdle()

        val slotAfter = viewModel.uiState.value.activeFloor?.slots?.find { it.slotCode == "B1-A01" }
        assertEquals("Valid event must update slot to OCCUPIED", SlotState.OCCUPIED, slotAfter?.state)
    }

    // ---------------------------------------------------------------------------
    // Test D — event.mallId == null → IGNORED (fail closed)
    // ---------------------------------------------------------------------------
    @Test
    fun testD_nullMallIdIgnored() = runTest(testDispatcher) {
        val viewModel = ParkingLayoutViewModel(repository = repository, enablePolling = false)
        viewModel.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        val slotBefore = viewModel.uiState.value.activeFloor?.slots?.find { it.slotCode == "B1-A01" }
        assertEquals(SlotState.AVAILABLE, slotBefore?.state)

        // No mallId in the event — must be rejected (fail closed)
        webSocketClient.emitEventForTesting(
            WebSocketEventDto(
                slotId = 1,
                slotCode = "B1-A01",
                mallId = null,    // NULL — fail closed
                floorId = 1,
                physicalStatus = "OCCUPIED",
                isReserved = false
            )
        )
        advanceUntilIdle()

        val slotAfter = viewModel.uiState.value.activeFloor?.slots?.find { it.slotCode == "B1-A01" }
        assertEquals("Null mallId must be rejected (fail closed)", SlotState.AVAILABLE, slotAfter?.state)
    }

    // ---------------------------------------------------------------------------
    // Test E — event.floorId == null → IGNORED (fail closed)
    // ---------------------------------------------------------------------------
    @Test
    fun testE_nullFloorIdIgnored() = runTest(testDispatcher) {
        val viewModel = ParkingLayoutViewModel(repository = repository, enablePolling = false)
        viewModel.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        val slotBefore = viewModel.uiState.value.activeFloor?.slots?.find { it.slotCode == "B1-A01" }
        assertEquals(SlotState.AVAILABLE, slotBefore?.state)

        // No floorId — must be rejected (fail closed)
        webSocketClient.emitEventForTesting(
            WebSocketEventDto(
                slotId = 1,
                slotCode = "B1-A01",
                mallId = 1,
                floorId = null,   // NULL — fail closed
                physicalStatus = "OCCUPIED",
                isReserved = false
            )
        )
        advanceUntilIdle()

        val slotAfter = viewModel.uiState.value.activeFloor?.slots?.find { it.slotCode == "B1-A01" }
        assertEquals("Null floorId must be rejected (fail closed)", SlotState.AVAILABLE, slotAfter?.state)
    }

    // ---------------------------------------------------------------------------
    // Test F — event.slotId not in activeFloor.slots → IGNORED
    // ---------------------------------------------------------------------------
    @Test
    fun testF_unknownSlotIdIgnored() = runTest(testDispatcher) {
        val viewModel = ParkingLayoutViewModel(repository = repository, enablePolling = false)
        viewModel.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        val availableCountBefore = viewModel.uiState.value.activeFloor?.slots?.count { it.state == SlotState.AVAILABLE }

        // slotId=999 is not in the active floor's slot list
        webSocketClient.emitEventForTesting(
            WebSocketEventDto(
                slotId = 999,     // NOT IN FLOOR
                slotCode = "B1-A01",
                mallId = 1,
                floorId = 1,
                physicalStatus = "OCCUPIED",
                isReserved = false
            )
        )
        advanceUntilIdle()

        val availableCountAfter = viewModel.uiState.value.activeFloor?.slots?.count { it.state == SlotState.AVAILABLE }
        assertEquals("Unknown slotId must not change any slot state", availableCountBefore, availableCountAfter)
    }

    // ---------------------------------------------------------------------------
    // Test G — WebSocket reconnects (CONNECTED) → REST snapshot is requested
    //          Verified by observing slot state is refreshed from the API
    // ---------------------------------------------------------------------------
    @Test
    fun testG_reconnectTriggersRestSnapshot() = runTest(testDispatcher) {
        // Arrange: start with B1-A01 = AVAILABLE
        val viewModel = ParkingLayoutViewModel(repository = repository, enablePolling = false)
        viewModel.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        val slotBefore = viewModel.uiState.value.activeFloor?.slots?.find { it.slotCode == "B1-A01" }
        assertEquals(SlotState.AVAILABLE, slotBefore?.state)

        // Update the fake API to return B1-A01 = OCCUPIED (simulates server state change)
        fakeApi.floorSlotsResponse = FloorSlotsResponseDto(
            floor = floorSummaryB1,
            slots = listOf(
                ParkingSlotResponseDto(id = 1, floorId = 1, slotCode = "B1-A01", bayType = "standard", physicalStatus = "OCCUPIED", isReserved = false),
                ParkingSlotResponseDto(id = 2, floorId = 1, slotCode = "B1-A02", bayType = "standard", physicalStatus = "OCCUPIED",  isReserved = false),
                ParkingSlotResponseDto(id = 3, floorId = 1, slotCode = "B1-A03", bayType = "standard", physicalStatus = "AVAILABLE", isReserved = false)
            )
        )

        // Simulate WebSocket reconnect
        webSocketClient.setConnectionStatusForTesting(ConnectionStatus.DISCONNECTED)
        advanceUntilIdle()
        webSocketClient.setConnectionStatusForTesting(ConnectionStatus.CONNECTED)
        advanceUntilIdle()

        // The reconnect snapshot must have fetched the updated server state
        val slotAfter = viewModel.uiState.value.activeFloor?.slots?.find { it.slotCode == "B1-A01" }
        assertEquals(
            "Reconnect must trigger a REST snapshot — slot must reflect updated server state",
            SlotState.OCCUPIED,
            slotAfter?.state
        )
    }

    // ---------------------------------------------------------------------------
    // Test H — Reconnect + snapshot failure → isPollingActive remains true
    // ---------------------------------------------------------------------------
    @Test
    fun testH_snapshotFailurePreservesFallbackPolling() = runTest(testDispatcher) {
        // Tracking fake: first call succeeds, all subsequent fail
        var slotCallCount = 0
        val failingApi = object : FakeParkingApiService() {
            override suspend fun getSlotsByFloor(floorId: Int): Response<FloorSlotsResponseDto> {
                slotCallCount++
                return if (slotCallCount == 1) {
                    Response.success(
                        FloorSlotsResponseDto(floor = floorSummaryB1, slots = slotsB1)
                    )
                } else {
                    Response.error(
                        503,
                        "Service unavailable".toResponseBody("application/json".toMediaTypeOrNull())
                    )
                }
            }
        }
        failingApi.mallDetailResponse = mallDetail1
        failingApi.vehiclesResponse = emptyList()

        val failingRepository = ParkSmartRepository(
            context = context,
            api = failingApi,
            tokenManager = tokenManager,
            webSocketClient = webSocketClient
        )

        val viewModel = ParkingLayoutViewModel(repository = failingRepository, enablePolling = true)
        viewModel.initialize(mallId = 1, initialFloorId = 1)
        // Use advanceTimeBy + runCurrent() instead of advanceUntilIdle() because enablePolling=true runs an infinite delay(8_000) loop
        advanceTimeBy(100)
        runCurrent()
        assertEquals("Initial load should fetch floor slots once", 1, slotCallCount)
        assertNotNull("Active floor should be initialized", viewModel.uiState.value.activeFloor)

        // Disconnect to ensure fallback polling is active
        webSocketClient.setConnectionStatusForTesting(ConnectionStatus.DISCONNECTED)
        runCurrent()
        assertTrue("Polling must be active while disconnected", viewModel.uiState.value.isPollingActive)

        // Reconnect — the snapshot will fail (slotCallCount == 2 → error 503)
        webSocketClient.setConnectionStatusForTesting(ConnectionStatus.CONNECTED)
        advanceTimeBy(100)
        runCurrent()
        assertEquals("Reconnect snapshot should have been attempted", 2, slotCallCount)

        // Polling must STILL be active because snapshot failed (degraded mode)
        assertTrue(
            "Polling must remain active when reconnect snapshot fails (degraded mode)",
            viewModel.uiState.value.isPollingActive
        )

        viewModel.stopFallbackPolling()
        runCurrent()
    }

    // ---------------------------------------------------------------------------
    // Test I — Floor switch during in-flight B1 snapshot: stale B1 snapshot must not overwrite B2
    // ---------------------------------------------------------------------------
    @Test
    fun testI_floorSwitchDuringReconnectUsesCurrentFloor() = runTest(testDispatcher) {
        var b1Gate: CompletableDeferred<Unit>? = null
        val switchingApi = object : FakeParkingApiService() {
            override suspend fun getSlotsByFloor(floorId: Int): Response<FloorSlotsResponseDto> {
                return when (floorId) {
                    1 -> {
                        b1Gate?.await()
                        Response.success(
                            FloorSlotsResponseDto(floor = floorSummaryB1, slots = slotsB1)
                        )
                    }
                    2 -> Response.success(
                        FloorSlotsResponseDto(floor = floorSummaryB2, slots = slotsB2)
                    )
                    else -> Response.error(
                        404,
                        "Not found".toResponseBody("application/json".toMediaTypeOrNull())
                    )
                }
            }
        }
        switchingApi.mallDetailResponse = mallDetail1
        switchingApi.vehiclesResponse = emptyList()

        val switchingRepository = ParkSmartRepository(
            context = context,
            api = switchingApi,
            tokenManager = tokenManager,
            webSocketClient = webSocketClient
        )

        val viewModel = ParkingLayoutViewModel(repository = switchingRepository, enablePolling = false)
        viewModel.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        // Verify we start on B1
        assertEquals(1, viewModel.uiState.value.activeFloor?.id)

        // Arm the gate so the next B1 snapshot stays in-flight
        val deferred = CompletableDeferred<Unit>()
        b1Gate = deferred

        // Trigger reconnect while B1 is active — B1 snapshot starts and suspends on b1Gate
        webSocketClient.setConnectionStatusForTesting(ConnectionStatus.DISCONNECTED)
        runCurrent()
        webSocketClient.setConnectionStatusForTesting(ConnectionStatus.CONNECTED)
        runCurrent()

        // Build the B2 Floor domain object (matches Fields in Models.kt)
        val floorB2 = Floor(
            id = 2,
            mallId = 1,
            floorCode = "B2",
            floorName = "Basement 2",
            totalSlots = 2,
            availableSlots = 2,
            occupiedSlots = 0,
            reservedSlots = 0,
            maintenanceSlots = 0,
            evSlots = 0,
            accessibleSlots = 0,
            slots = emptyList()
        )

        // Switch to B2 WHILE B1 reconnect snapshot is still in-flight
        viewModel.selectFloor(floorB2)
        runCurrent()
        assertEquals("Active floor must be B2 after selectFloor()", 2, viewModel.uiState.value.activeFloor?.id)

        // Now release the stale B1 reconnect snapshot response
        deferred.complete(Unit)
        advanceUntilIdle()

        // Active floor must still be B2 — stale B1 snapshot must not overwrite B2
        assertEquals(
            "Active floor must remain B2 after stale B1 snapshot completes",
            2,
            viewModel.uiState.value.activeFloor?.id
        )
        // B2 slots must be present
        val activeSlots = viewModel.uiState.value.activeFloor?.slots ?: emptyList()
        assertTrue("B2 slots must be loaded", activeSlots.any { it.slotCode == "B2-A01" })
        assertFalse("B1 slots must not appear in B2 view", activeSlots.any { it.slotCode == "B1-A01" })
    }
}
