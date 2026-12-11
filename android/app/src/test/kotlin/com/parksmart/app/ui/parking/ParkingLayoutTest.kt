package com.parksmart.app.ui.parking

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.model.SlotState
import com.parksmart.app.data.model.Vehicle
import com.parksmart.app.data.remote.api.ParkSmartApiService
import com.parksmart.app.data.remote.dto.CheckInRequestDto
import com.parksmart.app.data.remote.dto.CheckInResponseDto
import com.parksmart.app.data.remote.dto.FloorSlotsResponseDto
import com.parksmart.app.data.remote.dto.FloorSummaryDto
import com.parksmart.app.data.remote.dto.GenericMessageResponseDto
import com.parksmart.app.data.remote.dto.MallDetailResponseDto
import com.parksmart.app.data.remote.dto.MallResponseDto
import com.parksmart.app.data.remote.dto.NotificationDto
import com.parksmart.app.data.remote.dto.NotificationReadUpdateRequest
import com.parksmart.app.data.remote.dto.ParkingSessionDto
import com.parksmart.app.data.remote.dto.ParkingSlotResponseDto
import com.parksmart.app.data.remote.dto.PaymentHistoryResponseDto
import com.parksmart.app.data.remote.dto.ReservationCreateRequest
import com.parksmart.app.data.remote.dto.ReservationResponseDto
import com.parksmart.app.data.remote.dto.TokenDto
import com.parksmart.app.data.remote.dto.UserLoginRequest
import com.parksmart.app.data.remote.dto.UserRegisterRequest
import com.parksmart.app.data.remote.dto.UserResponseDto
import com.parksmart.app.data.remote.dto.UserUpdateRequest
import com.parksmart.app.data.remote.dto.VehicleCreateRequest
import com.parksmart.app.data.remote.dto.VehicleResponseDto
import com.parksmart.app.data.remote.dto.VehicleUpdateRequest
import com.parksmart.app.data.remote.dto.WebSocketEventDto
import com.parksmart.app.data.remote.ws.ConnectionStatus
import com.parksmart.app.data.remote.ws.ParkingWebSocketClient
import com.parksmart.app.data.repository.ParkSmartRepository
import com.parksmart.app.notifications.NotificationScheduler
import com.parksmart.app.ui.viewmodel.ParkingLayoutViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ParkingLayoutTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var tokenManager: AuthTokenManager
    private lateinit var fakeApi: FakeParkingApiService
    private lateinit var webSocketClient: ParkingWebSocketClient
    private lateinit var repository: ParkSmartRepository

    private val sampleMallDetail = MallDetailResponseDto(
        id = 1,
        name = "Nexus Grand Mall & Commercial Towers",
        slug = "nexus-grand-mall",
        address = "Koramangala 7th Block",
        city = "Bangalore",
        baseHourlyRate = 60.0,
        floors = listOf(
            FloorSummaryDto(
                id = 1,
                floorCode = "B1",
                name = "Basement 1 (EV Deck)",
                floorLevel = 1,
                totalSlots = 5,
                availableSlots = 2,
                occupiedSlots = 1,
                reservedSlots = 1,
                maintenanceSlots = 1,
                evSlots = 2,
                accessibleSlots = 1,
                isActive = true
            ),
            FloorSummaryDto(
                id = 2,
                floorCode = "B2",
                name = "Basement 2 (General)",
                floorLevel = 2,
                totalSlots = 4,
                availableSlots = 4,
                occupiedSlots = 0,
                reservedSlots = 0,
                maintenanceSlots = 0,
                evSlots = 0,
                accessibleSlots = 0,
                isActive = true
            )
        )
    )

    private val sampleSlotsB1 = listOf(
        ParkingSlotResponseDto(
            id = 1,
            floorId = 1,
            slotCode = "B1-A01",
            bayType = "standard",
            physicalStatus = "AVAILABLE",
            isReserved = false
        ),
        ParkingSlotResponseDto(
            id = 2,
            floorId = 1,
            slotCode = "B1-A02",
            bayType = "ev",
            physicalStatus = "OCCUPIED",
            isReserved = false
        ),
        ParkingSlotResponseDto(
            id = 3,
            floorId = 1,
            slotCode = "B1-A03",
            bayType = "accessible",
            physicalStatus = "AVAILABLE",
            isReserved = true // RESERVED
        ),
        ParkingSlotResponseDto(
            id = 4,
            floorId = 1,
            slotCode = "B1-A04",
            bayType = "standard",
            physicalStatus = "MAINTENANCE",
            isReserved = false
        ),
        ParkingSlotResponseDto(
            id = 5,
            floorId = 1,
            slotCode = "B1-A05",
            bayType = "standard",
            physicalStatus = "UNKNOWN",
            isReserved = false
        )
    )

    private val sampleUser = UserResponseDto(
        id = 2,
        email = "demo@parksmart.com",
        fullName = "Rahul S. Sharma",
        phone = "+91 98765 43210",
        role = "customer",
        createdAt = "2026-11-16T12:00:00Z"
    )

    private val sampleVehicles = listOf(
        VehicleResponseDto(
            id = 10,
            userId = 2,
            licensePlate = "KA-01-MJ-5501",
            model = "Tata Nexon EV",
            isDefault = true
        ),
        VehicleResponseDto(
            id = 11,
            userId = 2,
            licensePlate = "KA-05-NB-9988",
            model = "Hyundai Ioniq 5",
            isDefault = false
        )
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
        fakeApi.mallDetailResponse = sampleMallDetail
        fakeApi.floorSlotsResponse = FloorSlotsResponseDto(
            floor = sampleMallDetail.floors[0],
            slots = sampleSlotsB1
        )
        fakeApi.vehiclesResponse = sampleVehicles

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

    @Test
    fun testFloorSlotsLoadAndStatusMapping() = runTest(testDispatcher) {
        val viewModel = ParkingLayoutViewModel(repository = repository, enablePolling = false)
        viewModel.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertNotNull(state.mall)
        assertEquals("Nexus Grand Mall & Commercial Towers", state.mall?.name)
        assertEquals(2, state.floors.size)
        assertEquals(1, state.activeFloor?.id)
        assertEquals(60.0, state.mall?.baseHourlyRate ?: 0.0, 0.001)

        // Verify slot state mappings
        val slots = state.activeFloor?.slots ?: emptyList()
        assertEquals(5, slots.size)

        val slot1 = slots.find { it.slotCode == "B1-A01" }
        assertNotNull(slot1)
        assertEquals(SlotState.AVAILABLE, slot1?.state)

        val slot2 = slots.find { it.slotCode == "B1-A02" }
        assertNotNull(slot2)
        assertEquals(SlotState.OCCUPIED, slot2?.state)

        val slot3 = slots.find { it.slotCode == "B1-A03" }
        assertNotNull(slot3)
        assertEquals(SlotState.RESERVED, slot3?.state)

        val slot4 = slots.find { it.slotCode == "B1-A04" }
        assertNotNull(slot4)
        assertEquals(SlotState.MAINTENANCE, slot4?.state)

        val slot5 = slots.find { it.slotCode == "B1-A05" }
        assertNotNull(slot5)
        assertEquals(SlotState.UNKNOWN, slot5?.state)
    }

    @Test
    fun testRealtimeWebSocketOccupancyChange() = runTest(testDispatcher) {
        val viewModel = ParkingLayoutViewModel(repository = repository, enablePolling = false)
        viewModel.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        val initialSlot1 = viewModel.uiState.value.activeFloor?.slots?.find { it.slotCode == "B1-A01" }
        assertEquals(SlotState.AVAILABLE, initialSlot1?.state)

        // Emit real-time camera-originated occupancy update: B1-A01 -> OCCUPIED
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

        val updatedSlot1 = viewModel.uiState.value.activeFloor?.slots?.find { it.slotCode == "B1-A01" }
        assertEquals(SlotState.OCCUPIED, updatedSlot1?.state)
    }

    @Test
    fun testDeselectionWhenSelectedSlotBecomesOccupied() = runTest(testDispatcher) {
        val viewModel = ParkingLayoutViewModel(repository = repository, enablePolling = false)
        viewModel.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        val slot1 = viewModel.uiState.value.activeFloor?.slots?.find { it.slotCode == "B1-A01" }!!
        viewModel.onSlotSelected(slot1)
        assertEquals(slot1.id, viewModel.uiState.value.selectedSlot?.id)

        // Incoming camera event: B1-A01 is now OCCUPIED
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

        // Selection should be cleared immediately
        assertNull(viewModel.uiState.value.selectedSlot)
        assertNotNull(viewModel.uiState.value.errorFeedbackMessage)
        assertTrue(viewModel.uiState.value.errorFeedbackMessage!!.contains("no longer available"))
    }

    @Test
    fun testExplicitVehicleSelectionEnforcement() = runTest(testDispatcher) {
        val viewModel = ParkingLayoutViewModel(repository = repository, enablePolling = false)
        viewModel.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(2, state.vehicles.size)
        // Suggested vehicle exists, but selectedVehicle MUST remain null until explicitly chosen
        assertNotNull(state.suggestedVehicle)
        assertNull(state.selectedVehicle)

        val slot1 = state.activeFloor?.slots?.find { it.slotCode == "B1-A01" }!!
        viewModel.onSlotSelected(slot1)
        viewModel.startBookingFlow()

        // Attempting to submit hold without selecting vehicle should fail closed
        viewModel.confirmCreateHold()
        advanceUntilIdle()

        assertNull(viewModel.uiState.value.createdPendingHold)
        assertEquals("Please select a vehicle before confirming your reservation hold.", viewModel.uiState.value.errorFeedbackMessage)

        // Now explicitly select vehicle
        val chosenVehicle = state.vehicles[1]
        viewModel.onVehicleSelected(chosenVehicle)
        assertEquals("KA-05-NB-9988", viewModel.uiState.value.selectedVehicle?.licensePlate)

        // Now submit hold succeeds
        fakeApi.createReservationResponse = ReservationResponseDto(
            id = 101,
            reservationCode = "RES-20261117-99",
            userId = 2,
            slotId = 1,
            slotCode = "B1-A01",
            floorCode = "B1",
            mallName = "Nexus Grand Mall & Commercial Towers",
            status = "PENDING_PAYMENT",
            totalAmount = 120.0,
            vehiclePlate = "KA-05-NB-9988"
        )
        viewModel.confirmCreateHold()
        advanceUntilIdle()

        assertNotNull(viewModel.uiState.value.createdPendingHold)
        assertEquals("RES-20261117-99", viewModel.uiState.value.createdPendingHold?.reservationCode)
        assertTrue(viewModel.uiState.value.showPendingHoldDetails)
    }

    @Test
    fun testConflict409Handling() = runTest(testDispatcher) {
        val viewModel = ParkingLayoutViewModel(repository = repository, enablePolling = false)
        viewModel.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        val slot1 = viewModel.uiState.value.activeFloor?.slots?.find { it.slotCode == "B1-A01" }!!
        viewModel.onSlotSelected(slot1)
        viewModel.onVehicleSelected(viewModel.uiState.value.vehicles[0])

        fakeApi.createReservationError = "This bay was just reserved by another customer."
        viewModel.confirmCreateHold()
        advanceUntilIdle()

        assertNull(viewModel.uiState.value.createdPendingHold)
        assertNull(viewModel.uiState.value.selectedSlot)
        assertEquals("This parking bay was just taken. Please select another bay.", viewModel.uiState.value.errorFeedbackMessage)
    }

    @Test
    fun testDynamicPricingCalculation() = runTest(testDispatcher) {
        val viewModel = ParkingLayoutViewModel(repository = repository, enablePolling = false)
        viewModel.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        // Base rate is 60.0
        // Default duration is 2.0 hours -> 120.0
        assertEquals(2.0, viewModel.uiState.value.selectedDurationHours, 0.001)
        assertEquals(120.0, viewModel.uiState.value.estimatedPrice, 0.001)

        // Select 3 hours -> 180.0
        viewModel.onDurationSelected(3.0)
        assertEquals(3.0, viewModel.uiState.value.selectedDurationHours, 0.001)
        assertEquals(180.0, viewModel.uiState.value.estimatedPrice, 0.001)

        // Select 4 hours -> 240.0
        viewModel.onDurationSelected(4.0)
        assertEquals(4.0, viewModel.uiState.value.selectedDurationHours, 0.001)
        assertEquals(240.0, viewModel.uiState.value.estimatedPrice, 0.001)
    }

    @Test
    fun testCancelPendingHold() = runTest(testDispatcher) {
        val viewModel = ParkingLayoutViewModel(repository = repository, enablePolling = false)
        viewModel.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        val slot1 = viewModel.uiState.value.activeFloor?.slots?.find { it.slotCode == "B1-A01" }!!
        viewModel.onSlotSelected(slot1)
        viewModel.onVehicleSelected(viewModel.uiState.value.vehicles[0])

        fakeApi.createReservationResponse = ReservationResponseDto(
            id = 101,
            reservationCode = "RES-20261117-99",
            userId = 2,
            slotId = 1,
            slotCode = "B1-A01",
            floorCode = "B1",
            mallName = "Nexus Grand Mall & Commercial Towers",
            status = "PENDING_PAYMENT",
            totalAmount = 120.0
        )
        viewModel.confirmCreateHold()
        advanceUntilIdle()

        assertNotNull(viewModel.uiState.value.createdPendingHold)

        // Cancel the hold
        fakeApi.cancelReservationResponse = fakeApi.createReservationResponse?.copy(status = "CANCELLED")
        var doneCalled = false
        viewModel.cancelCreatedHold { doneCalled = true }
        advanceUntilIdle()

        assertTrue(doneCalled)
        assertNull(viewModel.uiState.value.createdPendingHold)
        assertFalse(viewModel.uiState.value.showPendingHoldDetails)
    }

    @Test
    fun testFallbackPollingStatusWhenWebSocketDisconnects() = runTest(testDispatcher) {
        val viewModel = ParkingLayoutViewModel(repository = repository, enablePolling = true)
        testDispatcher.scheduler.runCurrent()

        // Disconnected -> polling starts
        webSocketClient.setConnectionStatusForTesting(ConnectionStatus.DISCONNECTED)
        testDispatcher.scheduler.runCurrent()
        assertTrue(viewModel.uiState.value.isPollingActive)

        // Connected -> polling stops
        webSocketClient.setConnectionStatusForTesting(ConnectionStatus.CONNECTED)
        testDispatcher.scheduler.runCurrent()
        assertFalse(viewModel.uiState.value.isPollingActive)

        viewModel.stopFallbackPolling()
    }

    @Test
    fun testRecommendationApiIntegrationAndPreferences() = runTest(testDispatcher) {
        val geomSlotA01 = sampleSlotsB1[0].copy(
            distanceToEntrance = 14.5,
            xPos = 80.0,
            yPos = 60.0,
            width = 55.0,
            height = 95.0,
            rotation = 0.0
        )
        fakeApi.floorSlotsResponse = FloorSlotsResponseDto(
            floor = sampleMallDetail.floors[0],
            slots = listOf(geomSlotA01) + sampleSlotsB1.drop(1)
        )
        val recommendedDto = com.parksmart.app.data.remote.dto.RecommendedSlotDto(
            slot = geomSlotA01,
            score = 0.94,
            distance = 14.5,
            reasons = listOf("Closest entrance bay", "Standard width")
        )
        fakeApi.recommendationsResponse = com.parksmart.app.data.remote.dto.RecommendationResponseDto(
            recommendedSlot = recommendedDto,
            alternativeSlots = emptyList(),
            totalAvailableEvaluated = 1
        )

        val viewModel = ParkingLayoutViewModel(repository = repository, enablePolling = false)
        viewModel.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        assertEquals("B1-A01", viewModel.uiState.value.topRecommendedBay?.slot?.slotCode)
        assertEquals(1, viewModel.uiState.value.recommendationsEvaluatedCount)
        assertEquals(80.0, viewModel.uiState.value.activeFloor?.slots?.first { it.slotCode == "B1-A01" }?.xPos ?: 0.0, 0.01)

        viewModel.toggleRecommendationEv()
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.recommendationNeedEv)
        assertEquals(true, fakeApi.lastRecommendationsRequest?.third?.first)

        viewModel.toggleRecommendationAccessible()
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.recommendationNeedAccessible)
        assertEquals(true, fakeApi.lastRecommendationsRequest?.third?.second)

        viewModel.setRecommendationVehicleType("suv")
        advanceUntilIdle()
        assertEquals("suv", viewModel.uiState.value.recommendationVehicleType)
        assertEquals("suv", fakeApi.lastRecommendationsRequest?.second)
    }

    @Test
    fun testRecommendationsNeverRecommendOccupiedUnknownMaintenanceOrReservedBays() = runTest(testDispatcher) {
        val unknownRec = com.parksmart.app.data.remote.dto.RecommendedSlotDto(
            slot = sampleSlotsB1[4], // id=5 B1-A05 UNKNOWN
            score = 0.99,
            distance = 5.0,
            reasons = listOf("Closest bay")
        )
        val occupiedRec = com.parksmart.app.data.remote.dto.RecommendedSlotDto(
            slot = sampleSlotsB1[1], // id=2 B1-A02 OCCUPIED
            score = 0.95,
            distance = 8.0,
            reasons = listOf("EV bay")
        )
        val reservedRec = com.parksmart.app.data.remote.dto.RecommendedSlotDto(
            slot = sampleSlotsB1[2], // id=3 B1-A03 RESERVED
            score = 0.90,
            distance = 9.0,
            reasons = listOf("Accessible bay")
        )
        val maintenanceRec = com.parksmart.app.data.remote.dto.RecommendedSlotDto(
            slot = sampleSlotsB1[3], // id=4 B1-A04 MAINTENANCE
            score = 0.85,
            distance = 10.0,
            reasons = listOf("Near lift")
        )
        val availableRec = com.parksmart.app.data.remote.dto.RecommendedSlotDto(
            slot = sampleSlotsB1[0], // id=1 B1-A01 AVAILABLE
            score = 0.80,
            distance = 12.0,
            reasons = listOf("Verified available")
        )

        fakeApi.recommendationsResponse = com.parksmart.app.data.remote.dto.RecommendationResponseDto(
            recommendedSlot = unknownRec,
            alternativeSlots = listOf(occupiedRec, reservedRec, maintenanceRec, availableRec),
            totalAvailableEvaluated = 1
        )

        val viewModel = ParkingLayoutViewModel(repository = repository, enablePolling = false)
        viewModel.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        assertEquals("B1-A01", viewModel.uiState.value.topRecommendedBay?.slot?.slotCode)
        assertTrue(viewModel.uiState.value.alternativeRecommendedBays.isEmpty())

        // Selecting a valid recommended bay selects it on the floor map
        val chosen = viewModel.uiState.value.topRecommendedBay!!
        viewModel.selectRecommendedBay(chosen)
        advanceUntilIdle()
        assertEquals("B1-A01", viewModel.uiState.value.selectedSlot?.slotCode)

        // Pure helper check when no available recommendations exist
        val liveSlots = viewModel.uiState.value.activeFloor!!.slots
        val unknownDomain = com.parksmart.app.data.model.RecommendedBay(
            slot = liveSlots.first { it.state == com.parksmart.app.data.model.SlotState.UNKNOWN },
            score = 0.99,
            distanceMeters = 5.0,
            reasons = listOf("Unknown sensor")
        )
        val (safeTop, safeAlts) = ParkingLayoutViewModel.reconcileRecommendationsWithSlots(
            rawTop = unknownDomain,
            rawAlternatives = emptyList(),
            liveSlots = liveSlots
        )
        assertNull(safeTop)
        assertTrue(safeAlts.isEmpty())
    }
}

/**
 * Fake ParkSmartApiService for Parking Layout and Slot Telemetry tests.
 */
open class FakeParkingApiService : ParkSmartApiService {
    var mallDetailResponse: MallDetailResponseDto? = null
    var floorSlotsResponse: FloorSlotsResponseDto? = null
    var vehiclesResponse: List<VehicleResponseDto> = emptyList()
    var createReservationResponse: ReservationResponseDto? = null
    var createReservationError: String? = null
    var cancelReservationResponse: ReservationResponseDto? = null

    override suspend fun getMallDetail(mallId: Int): Response<MallDetailResponseDto> {
        return mallDetailResponse?.let { Response.success(it) }
            ?: Response.error(404, "Mall not found".toResponseBody("application/json".toMediaTypeOrNull()))
    }

    override suspend fun getSlotsByFloor(floorId: Int): Response<FloorSlotsResponseDto> {
        return floorSlotsResponse?.let { Response.success(it) }
            ?: Response.error(404, "Floor slots not found".toResponseBody("application/json".toMediaTypeOrNull()))
    }

    var slotsForIntervalCalls = 0
    var lastRequestedStartTime: String? = null
    var lastRequestedEndTime: String? = null
    var slotAvailabilityResponse: com.parksmart.app.data.remote.dto.SlotAvailabilityResponseDto? = null
    var bookingPolicyResponse: com.parksmart.app.data.remote.dto.BookingPolicyResponseDto? = null

    override suspend fun getSlotsByFloorForInterval(
        floorId: Int,
        startTime: String?,
        endTime: String?
    ): Response<FloorSlotsResponseDto> {
        slotsForIntervalCalls++
        lastRequestedStartTime = startTime
        lastRequestedEndTime = endTime
        return getSlotsByFloor(floorId)
    }

    override suspend fun getSlotAvailability(
        slotId: Int,
        startTime: String,
        endTime: String
    ): Response<com.parksmart.app.data.remote.dto.SlotAvailabilityResponseDto> {
        return slotAvailabilityResponse?.let { Response.success(it) }
            ?: Response.success(
                com.parksmart.app.data.remote.dto.SlotAvailabilityResponseDto(
                    slotId = slotId,
                    slotCode = "B1-A01",
                    floorId = 1,
                    mallId = 1,
                    physicalStatus = "AVAILABLE",
                    isAvailableForInterval = true,
                    startTime = startTime,
                    endTime = endTime,
                    durationMinutes = 120,
                    hourlyRate = mallDetailResponse?.baseHourlyRate ?: 40.0,
                    estimatedAmount = (mallDetailResponse?.baseHourlyRate ?: 40.0) * 2.0
                )
            )
    }

    override suspend fun getMallBookingPolicy(mallId: Int): Response<com.parksmart.app.data.remote.dto.BookingPolicyResponseDto> {
        return bookingPolicyResponse?.let { Response.success(it) }
            ?: Response.success(
                com.parksmart.app.data.remote.dto.BookingPolicyResponseDto(
                    mallId = mallId,
                    baseHourlyRate = mallDetailResponse?.baseHourlyRate ?: 40.0
                )
            )
    }

    override suspend fun getMyVehicles(): Response<List<VehicleResponseDto>> {
        return Response.success(vehiclesResponse)
    }

    override suspend fun createReservation(request: ReservationCreateRequest): Response<ReservationResponseDto> {
        if (createReservationError != null) {
            val jsonErr = "{\"detail\":\"${createReservationError}\"}"
            return Response.error(409, jsonErr.toResponseBody("application/json".toMediaTypeOrNull()))
        }
        return createReservationResponse?.let { Response.success(it) }
            ?: Response.error(400, "Failed to create reservation".toResponseBody("application/json".toMediaTypeOrNull()))
    }

    override suspend fun cancelReservation(reservationId: Int): Response<ReservationResponseDto> {
        return cancelReservationResponse?.let { Response.success(it) }
            ?: Response.error(400, "Failed to cancel".toResponseBody("application/json".toMediaTypeOrNull()))
    }

    override suspend fun addVehicle(request: VehicleCreateRequest): Response<VehicleResponseDto> {
        val newVeh = VehicleResponseDto(id = 99, userId = 2, licensePlate = request.licensePlate, model = request.model)
        return Response.success(newVeh)
    }

    // Unused stubs
    override suspend fun login(request: UserLoginRequest): Response<TokenDto> = throw UnsupportedOperationException()
    override suspend fun register(request: UserRegisterRequest): Response<TokenDto> = throw UnsupportedOperationException()
    override suspend fun getMe(): Response<UserResponseDto> = throw UnsupportedOperationException()
    override suspend fun updateProfile(request: UserUpdateRequest): Response<UserResponseDto> = throw UnsupportedOperationException()
    override suspend fun updateVehicle(vehicleId: Int, request: VehicleUpdateRequest): Response<VehicleResponseDto> = throw UnsupportedOperationException()
    override suspend fun deleteVehicle(vehicleId: Int): Response<GenericMessageResponseDto> = throw UnsupportedOperationException()
    override suspend fun getAllMalls(): Response<List<MallResponseDto>> = throw UnsupportedOperationException()
    override suspend fun getMallFloors(mallId: Int): Response<List<FloorSummaryDto>> = throw UnsupportedOperationException()
    var recommendationsResponse: com.parksmart.app.data.remote.dto.RecommendationResponseDto? = null
    var recommendationsError: Exception? = null
    var lastRecommendationsRequest: Triple<Int, String, Pair<Boolean, Boolean>>? = null

    override suspend fun getFloorSummary(floorId: Int): Response<FloorSummaryDto> = throw UnsupportedOperationException()
    override suspend fun getParkingRecommendations(
        floorId: Int,
        vehicleType: String,
        needEv: Boolean,
        needAccessible: Boolean
    ): Response<com.parksmart.app.data.remote.dto.RecommendationResponseDto> {
        lastRecommendationsRequest = Triple(floorId, vehicleType, needEv to needAccessible)
        recommendationsError?.let { throw it }
        return recommendationsResponse?.let { Response.success(it) }
            ?: Response.success(com.parksmart.app.data.remote.dto.RecommendationResponseDto())
    }
    override suspend fun getSlotById(slotId: Int): Response<ParkingSlotResponseDto> = throw UnsupportedOperationException()
    override suspend fun getMyReservations(): Response<List<ReservationResponseDto>> = throw UnsupportedOperationException()
    override suspend fun getReservationDetail(reservationId: Int): Response<ReservationResponseDto> = throw UnsupportedOperationException()
    override suspend fun checkIn(request: CheckInRequestDto): Response<CheckInResponseDto> = throw UnsupportedOperationException()
    override suspend fun checkOut(request: com.parksmart.app.data.remote.dto.CheckOutRequestDto): Response<com.parksmart.app.data.remote.dto.CheckOutResponseDto> = throw UnsupportedOperationException()
    override suspend fun validateEntranceQr(request: com.parksmart.app.data.remote.dto.EntranceValidationRequestDto): Response<com.parksmart.app.data.remote.dto.EntranceValidationResponseDto> = throw UnsupportedOperationException()
    override suspend fun getActiveSession(): Response<com.parksmart.app.data.remote.dto.ActiveSessionDetailDto?> = throw UnsupportedOperationException()
    override suspend fun getMySessions(): Response<List<ParkingSessionDto>> = throw UnsupportedOperationException()
    override suspend fun getPaymentHistory(): Response<PaymentHistoryResponseDto> = throw UnsupportedOperationException()
    override suspend fun getNotifications(): Response<List<NotificationDto>> = throw UnsupportedOperationException()
    override suspend fun markNotificationRead(notificationId: Int, request: NotificationReadUpdateRequest): Response<NotificationDto> = throw UnsupportedOperationException()
    override suspend fun markAllNotificationsRead(): Response<GenericMessageResponseDto> = throw UnsupportedOperationException()
}
