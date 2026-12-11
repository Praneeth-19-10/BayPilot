package com.parksmart.app.ui.parking

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.model.Booking
import com.parksmart.app.data.model.SlotState
import com.parksmart.app.data.remote.dto.FloorSlotsResponseDto
import com.parksmart.app.data.remote.dto.FloorSummaryDto
import com.parksmart.app.data.remote.dto.MallDetailResponseDto
import com.parksmart.app.data.remote.dto.ParkingSlotResponseDto
import com.parksmart.app.data.remote.dto.ReservationCreateRequest
import com.parksmart.app.data.remote.dto.ReservationResponseDto
import com.parksmart.app.data.remote.dto.UserResponseDto
import com.parksmart.app.data.remote.dto.VehicleResponseDto
import com.parksmart.app.data.remote.dto.WebSocketEventDto
import com.parksmart.app.data.remote.ws.ParkingWebSocketClient
import com.parksmart.app.data.repository.ParkSmartRepository
import com.parksmart.app.notifications.NotificationScheduler
import com.parksmart.app.ui.components.computeRemainingSeconds
import com.parksmart.app.ui.viewmodel.BookingsViewModel
import com.parksmart.app.ui.viewmodel.ParkingLayoutViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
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
import java.net.SocketTimeoutException
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * Comprehensive unit tests for interactive bay selection, explicit vehicle selection,
 * duration & pricing, duplicate submission prevention, HTTP 409 conflict, network timeout
 * reconciliation, hold expiry display, and reservation restoration across restart.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ParkingReservationUxTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var tokenManager: AuthTokenManager
    private lateinit var webSocketClient: ParkingWebSocketClient

    private val sampleUser = UserResponseDto(
        id = 7,
        email = "uxtest@parksmart.com",
        fullName = "UX Verification Driver",
        phone = "+91 90000 11111",
        role = "customer",
        createdAt = "2026-11-20T10:00:00Z"
    )

    private val floorB1Summary = FloorSummaryDto(
        id = 1,
        floorCode = "B1",
        name = "Basement 1 (EV Deck)",
        floorLevel = 1,
        totalSlots = 5,
        availableSlots = 2,
        occupiedSlots = 1,
        reservedSlots = 1,
        maintenanceSlots = 1,
        evSlots = 1,
        accessibleSlots = 1,
        isActive = true
    )

    private val sampleMall = MallDetailResponseDto(
        id = 1,
        name = "Orion Central Mall",
        slug = "orion-central",
        address = "Rajajinagar",
        city = "Bangalore",
        baseHourlyRate = 75.0,
        floors = listOf(floorB1Summary)
    )

    private val sampleSlots = listOf(
        ParkingSlotResponseDto(id = 101, floorId = 1, slotCode = "B1-A01", bayType = "ev", physicalStatus = "AVAILABLE", isReserved = false),
        ParkingSlotResponseDto(id = 102, floorId = 1, slotCode = "B1-A02", bayType = "accessible", physicalStatus = "AVAILABLE", isReserved = false),
        ParkingSlotResponseDto(id = 103, floorId = 1, slotCode = "B1-A03", bayType = "standard", physicalStatus = "OCCUPIED", isReserved = false),
        ParkingSlotResponseDto(id = 104, floorId = 1, slotCode = "B1-A04", bayType = "standard", physicalStatus = "AVAILABLE", isReserved = true),
        ParkingSlotResponseDto(id = 105, floorId = 1, slotCode = "B1-A05", bayType = "standard", physicalStatus = "UNKNOWN", isReserved = false)
    )

    private val sampleVehicles = listOf(
        VehicleResponseDto(id = 21, userId = 7, licensePlate = "KA-01-AA-1111", vehicleType = "car", make = "Hyundai", model = "Creta", isDefault = false),
        VehicleResponseDto(id = 22, userId = 7, licensePlate = "KA-05-EV-2026", vehicleType = "ev", make = "Tata", model = "Nexon EV", isDefault = true)
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
        tokenManager = AuthTokenManager.getInstance(context)
        tokenManager.saveSession("jwt_ux_test", sampleUser)
        webSocketClient = ParkingWebSocketClient(context)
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

    private fun buildBaseApi(): FakeParkingApiService {
        return FakeParkingApiService().apply {
            mallDetailResponse = sampleMall
            floorSlotsResponse = FloorSlotsResponseDto(floor = floorB1Summary, slots = sampleSlots)
            vehiclesResponse = sampleVehicles
        }
    }

    @Test
    fun testBaySelectionAndSensorOfflineCannotAppearAvailable() = runTest(testDispatcher) {
        val repo = ParkSmartRepository(context, buildBaseApi(), tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        val slots = vm.uiState.value.activeFloor!!.slots
        val availableBay = slots.first { it.slotCode == "B1-A01" }
        val unknownSensorBay = slots.first { it.slotCode == "B1-A05" }

        // UNKNOWN sensor state must never be treated as AVAILABLE
        assertEquals(SlotState.UNKNOWN, unknownSensorBay.state)
        vm.onSlotSelected(unknownSensorBay)
        assertNull(vm.uiState.value.selectedSlot)
        assertFalse(vm.uiState.value.showBookingSheet)
        assertTrue(vm.uiState.value.errorFeedbackMessage!!.contains("sensor offline", ignoreCase = true))

        // Selecting an AVAILABLE bay succeeds without creating any reservation
        vm.onSlotSelected(availableBay)
        assertEquals(101, vm.uiState.value.selectedSlot?.id)
        assertNull(vm.uiState.value.createdPendingHold)
    }

    @Test
    fun testSelectedBayBecomesUnavailableOnRestSnapshotAndPreHoldValidation() = runTest(testDispatcher) {
        val api = buildBaseApi()
        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        val bay1 = vm.uiState.value.activeFloor!!.slots.first { it.id == 101 }
        vm.onSlotSelected(bay1)
        vm.startBookingFlow()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.showBookingSheet)

        // Bay becomes OCCUPIED on server snapshot refresh
        api.floorSlotsResponse = FloorSlotsResponseDto(
            floor = floorB1Summary,
            slots = sampleSlots.map {
                if (it.id == 101) it.copy(physicalStatus = "OCCUPIED") else it
            }
        )
        vm.refreshFloor()
        advanceUntilIdle()

        assertNull(vm.uiState.value.selectedSlot)
        assertFalse(vm.uiState.value.showBookingSheet)
        assertTrue(vm.uiState.value.errorFeedbackMessage!!.contains("no longer available"))
    }

    @Test
    fun testExplicitVehicleSelectionDefaultSuggestionChangingAndPreservationOnReturn() = runTest(testDispatcher) {
        val api = buildBaseApi()
        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        // Default vehicle is suggested, NOT silently auto-selected
        assertEquals(22, vm.uiState.value.suggestedVehicle?.id)
        assertNull(vm.uiState.value.selectedVehicle)

        // Select bay & verify enterReviewStep refuses without explicit vehicle selection
        val bay1 = vm.uiState.value.activeFloor!!.slots.first { it.id == 101 }
        vm.onSlotSelected(bay1)
        vm.startBookingFlow()
        advanceUntilIdle()
        vm.enterReviewStep()
        assertFalse(vm.uiState.value.isReviewStep)
        assertEquals("Please select a vehicle before confirming your reservation hold.", vm.uiState.value.errorFeedbackMessage)

        // Explicitly select vehicle 21, then change to vehicle 22
        vm.onVehicleSelected(vm.uiState.value.vehicles.first { it.id == 21 })
        assertEquals(21, vm.uiState.value.selectedVehicle?.id)
        vm.onVehicleSelected(vm.uiState.value.vehicles.first { it.id == 22 })
        assertEquals(22, vm.uiState.value.selectedVehicle?.id)

        // Simulate returning from VehicleManagementScreen with a new vehicle added
        api.vehiclesResponse = sampleVehicles + VehicleResponseDto(
            id = 23, userId = 7, licensePlate = "KA-09-NEW-99", vehicleType = "suv", isDefault = false
        )
        vm.onScreenResumed()
        advanceUntilIdle()

        // Selected bay and selected vehicle are preserved, new vehicle appears
        assertEquals(101, vm.uiState.value.selectedSlot?.id)
        assertEquals(22, vm.uiState.value.selectedVehicle?.id)
        assertEquals(3, vm.uiState.value.vehicles.size)
    }

    @Test
    fun testNoVehiclesRegisteredBlocksConfirmUntilAdded() = runTest(testDispatcher) {
        val api = buildBaseApi().apply { vehiclesResponse = emptyList() }
        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.vehicles.isEmpty())
        assertNull(vm.uiState.value.suggestedVehicle)
        assertNull(vm.uiState.value.selectedVehicle)

        val bay1 = vm.uiState.value.activeFloor!!.slots.first { it.id == 101 }
        vm.onSlotSelected(bay1)
        vm.startBookingFlow()
        vm.confirmCreateHold()
        advanceUntilIdle()

        assertNull(vm.uiState.value.createdPendingHold)
        assertEquals("Please select a vehicle before confirming your reservation hold.", vm.uiState.value.errorFeedbackMessage)

        // Adding vehicle selects it and allows proceeding
        api.vehiclesResponse = listOf(VehicleResponseDto(id = 99, userId = 7, licensePlate = "MH-02-ZZ-1234", isDefault = true))
        var addedCallbackFired = false
        vm.onAddVehicle("MH-02-ZZ-1234") { addedCallbackFired = true }
        advanceUntilIdle()
        assertTrue(addedCallbackFired)
        assertEquals("MH-02-ZZ-1234", vm.uiState.value.selectedVehicle?.licensePlate)
    }

    @Test
    fun testDurationSelectionAndAuthoritativePriceDisplay() = runTest(testDispatcher) {
        val repo = ParkSmartRepository(context, buildBaseApi(), tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        // Mall baseHourlyRate = 75.0
        val bay1 = vm.uiState.value.activeFloor!!.slots.first { it.id == 101 }
        assertEquals(75.0, bay1.hourlyRate, 0.001)
        assertEquals(150.0, vm.uiState.value.estimatedPrice, 0.001)

        vm.onDurationSelected(6.0)
        assertEquals(6.0, vm.uiState.value.selectedDurationHours, 0.001)
        assertEquals(450.0, vm.uiState.value.estimatedPrice, 0.001)

        vm.onDurationSelected(24.0)
        assertEquals(1800.0, vm.uiState.value.estimatedPrice, 0.001)
    }

    @Test
    fun testSuccessfulHoldCreationDisplaysIdExpiryAndPreventsDuplicateSubmission() = runTest(testDispatcher) {
        val gate = CompletableDeferred<Unit>()
        var createCalls = 0
        val futureExpiry = Instant.now().plus(15, ChronoUnit.MINUTES).toString()
        val startIso = Instant.now().toString()
        val endIso = Instant.now().plus(4, ChronoUnit.HOURS).toString()

        val trackingApi = object : FakeParkingApiService() {
            override suspend fun createReservation(request: ReservationCreateRequest): Response<ReservationResponseDto> {
                createCalls++
                gate.await()
                return Response.success(
                    ReservationResponseDto(
                        id = 555,
                        reservationCode = "RES-HOLD555",
                        userId = 7,
                        slotId = request.slotId,
                        slotCode = "B1-A01",
                        floorCode = "B1",
                        mallName = "Orion Central Mall",
                        vehicleId = request.vehicleId,
                        vehiclePlate = request.licensePlate,
                        startTime = startIso,
                        endTime = endIso,
                        status = "PENDING_PAYMENT",
                        paymentStatus = "PENDING",
                        totalAmount = 300.0,
                        expiresAt = futureExpiry,
                        holdDurationMinutes = 15
                    )
                )
            }
        }.apply {
            mallDetailResponse = sampleMall
            floorSlotsResponse = FloorSlotsResponseDto(floor = floorB1Summary, slots = sampleSlots)
            vehiclesResponse = sampleVehicles
        }

        val repo = ParkSmartRepository(context, trackingApi, tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        val bay1 = vm.uiState.value.activeFloor!!.slots.first { it.id == 101 }
        vm.onSlotSelected(bay1)
        vm.onVehicleSelected(vm.uiState.value.vehicles.first { it.id == 22 })
        vm.onDurationSelected(4.0)
        vm.enterReviewStep()
        assertTrue(vm.uiState.value.isReviewStep)

        // Rapid duplicate submissions while first request is suspended
        vm.confirmCreateHold()
        assertTrue(vm.uiState.value.isSubmittingHold)
        vm.confirmCreateHold()
        vm.confirmCreateHold()
        runCurrent()
        assertEquals("Duplicate confirm calls must only issue 1 API request", 1, createCalls)

        // Complete server response
        gate.complete(Unit)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.isSubmittingHold)
        assertTrue(state.showPendingHoldDetails)
        assertEquals(555, state.createdPendingHold?.id)
        assertEquals("RES-HOLD555", state.createdPendingHold?.reservationCode)
        assertEquals(futureExpiry, state.createdPendingHold?.expiresAt)
        assertEquals(4.0, state.createdPendingHold?.durationHours ?: 0.0, 0.1)
        assertEquals(300.0, state.createdPendingHold?.totalAmount ?: 0.0, 0.001)
    }

    @Test
    fun testHttp409ConflictGracefulCopyAndSelectionReset() = runTest(testDispatcher) {
        val conflictApi = buildBaseApi().apply {
            createReservationError = "This slot was just reserved by another customer."
        }
        val repo = ParkSmartRepository(context, conflictApi, tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        vm.onSlotSelected(vm.uiState.value.activeFloor!!.slots.first { it.id == 101 })
        vm.onVehicleSelected(vm.uiState.value.vehicles.first())
        vm.startBookingFlow()
        vm.confirmCreateHold()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertNull(state.createdPendingHold)
        assertFalse(state.showPendingHoldDetails)
        assertFalse(state.showBookingSheet)
        assertNull(state.selectedSlot)
        assertEquals("This parking bay was just taken. Please select another bay.", state.errorFeedbackMessage)
    }

    @Test
    fun testNetworkTimeoutWithoutServerHoldNeverShowsSuccessAndDoesNotBlindlyRetry() = runTest(testDispatcher) {
        var createAttempts = 0
        var reservationsQueries = 0
        val timeoutApi = object : FakeParkingApiService() {
            override suspend fun createReservation(request: ReservationCreateRequest): Response<ReservationResponseDto> {
                createAttempts++
                throw SocketTimeoutException("Simulated write timeout")
            }

            override suspend fun getMyReservations(): Response<List<ReservationResponseDto>> {
                reservationsQueries++
                return Response.success(emptyList())
            }
        }.apply {
            mallDetailResponse = sampleMall
            floorSlotsResponse = FloorSlotsResponseDto(floor = floorB1Summary, slots = sampleSlots)
            vehiclesResponse = sampleVehicles
        }

        val repo = ParkSmartRepository(context, timeoutApi, tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        vm.onSlotSelected(vm.uiState.value.activeFloor!!.slots.first { it.id == 101 })
        vm.onVehicleSelected(vm.uiState.value.vehicles.first { it.id == 22 })
        vm.confirmCreateHold()
        advanceUntilIdle()

        // Must NOT blindly retry POST /reservations; must reconcile via GET /reservations
        assertEquals(1, createAttempts)
        assertEquals(1, reservationsQueries)
        assertNull(vm.uiState.value.createdPendingHold)
        assertFalse(vm.uiState.value.showPendingHoldDetails)
        assertFalse(vm.uiState.value.isReconcilingTimeout)
        assertTrue(vm.uiState.value.errorFeedbackMessage!!.contains("no hold was created", ignoreCase = true))
    }

    @Test
    fun testNetworkTimeoutReconcilesExistingHoldWhenServerSucceededBeforeTimeout() = runTest(testDispatcher) {
        var createAttempts = 0
        val futureExpiry = Instant.now().plus(14, ChronoUnit.MINUTES).toString()
        val timeoutAfterCreateApi = object : FakeParkingApiService() {
            override suspend fun createReservation(request: ReservationCreateRequest): Response<ReservationResponseDto> {
                createAttempts++
                throw SocketTimeoutException("Response timed out after commit")
            }

            override suspend fun getMyReservations(): Response<List<ReservationResponseDto>> {
                return Response.success(
                    listOf(
                        ReservationResponseDto(
                            id = 777,
                            reservationCode = "RES-RECON777",
                            userId = 7,
                            slotId = 101,
                            slotCode = "B1-A01",
                            floorCode = "B1",
                            mallName = "Orion Central Mall",
                            vehicleId = 22,
                            vehiclePlate = "KA-05-EV-2026",
                            status = "PENDING_PAYMENT",
                            paymentStatus = "PENDING",
                            totalAmount = 150.0,
                            expiresAt = futureExpiry
                        )
                    )
                )
            }
        }.apply {
            mallDetailResponse = sampleMall
            floorSlotsResponse = FloorSlotsResponseDto(floor = floorB1Summary, slots = sampleSlots)
            vehiclesResponse = sampleVehicles
        }

        val repo = ParkSmartRepository(context, timeoutAfterCreateApi, tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        vm.onSlotSelected(vm.uiState.value.activeFloor!!.slots.first { it.id == 101 })
        vm.onVehicleSelected(vm.uiState.value.vehicles.first { it.id == 22 })
        vm.confirmCreateHold()
        advanceUntilIdle()

        assertEquals(1, createAttempts)
        assertTrue(vm.uiState.value.showPendingHoldDetails)
        assertEquals("RES-RECON777", vm.uiState.value.createdPendingHold?.reservationCode)
        assertNull(vm.uiState.value.errorFeedbackMessage)
    }

    @Test
    fun testHoldExpiryDisplayCalculationAndModelFlag() {
        val pastIso = Instant.now().minus(2, ChronoUnit.MINUTES).toString()
        val futureIso = Instant.now().plus(12, ChronoUnit.MINUTES).toString()

        val expiredBooking = Booking(
            id = 1, reservationCode = "RES-EXP", mallName = "Orion", floorCode = "B1", slotCode = "B1-A01",
            startTime = "Today", endTime = "Today", durationHours = 2.0, totalAmount = 150.0,
            status = "PENDING_PAYMENT", qrToken = "", vehiclePlate = "KA-01-AA-1111", expiresAt = pastIso
        )
        val activeBooking = expiredBooking.copy(id = 2, reservationCode = "RES-ACT", expiresAt = futureIso)

        assertTrue(expiredBooking.isExpired)
        assertEquals(0L, computeRemainingSeconds(pastIso))
        assertFalse(activeBooking.isExpired)
        assertTrue(computeRemainingSeconds(futureIso) > 600L)
    }

    @Test
    fun testReservationRestorationAfterAppRestart() = runTest(testDispatcher) {
        val futureExpiry = Instant.now().plus(10, ChronoUnit.MINUTES).toString()
        val startIso = Instant.now().toString()
        val endIso = Instant.now().plus(3, ChronoUnit.HOURS).toString()

        val restoreApi = object : FakeParkingApiService() {
            override suspend fun getMyReservations(): Response<List<ReservationResponseDto>> {
                return Response.success(
                    listOf(
                        ReservationResponseDto(
                            id = 888,
                            reservationCode = "RES-HOLD888",
                            userId = 7,
                            slotId = 101,
                            slotCode = "B1-A01",
                            floorCode = "B1",
                            mallName = "Orion Central Mall",
                            vehicleId = 22,
                            vehiclePlate = "KA-05-EV-2026",
                            startTime = startIso,
                            endTime = endIso,
                            status = "PENDING_PAYMENT",
                            paymentStatus = "PENDING",
                            totalAmount = 225.0,
                            expiresAt = futureExpiry,
                            holdDurationMinutes = 15
                        ),
                        ReservationResponseDto(
                            id = 889,
                            reservationCode = "RES-CONF889",
                            userId = 7,
                            slotId = 102,
                            slotCode = "B1-A02",
                            floorCode = "B1",
                            mallName = "Orion Central Mall",
                            vehicleId = 21,
                            vehiclePlate = "KA-01-AA-1111",
                            startTime = startIso,
                            endTime = endIso,
                            status = "CONFIRMED",
                            paymentStatus = "PAID",
                            qrToken = "VALID_QR_TOKEN_889",
                            totalAmount = 225.0
                        )
                    )
                )
            }
        }

        // Fresh BookingsViewModel simulates clean app restart restoring reservations from backend
        val repo = ParkSmartRepository(context, restoreApi, tokenManager, webSocketClient)
        val bookingsVm = BookingsViewModel(repo)
        advanceUntilIdle()

        val state = bookingsVm.uiState.value
        assertEquals(1, state.pendingHolds.size)
        assertEquals("RES-HOLD888", state.pendingHolds.first().reservationCode)
        assertEquals(3.0, state.pendingHolds.first().durationHours, 0.1)
        assertEquals(futureExpiry, state.pendingHolds.first().expiresAt)
        assertEquals("", state.pendingHolds.first().qrToken) // Unpaid hold must not expose QR

        assertEquals(1, state.activeBookings.size)
        assertEquals("VALID_QR_TOKEN_889", state.activeBookings.first().qrToken)
    }

    @Test
    fun testWebSocketIsolationRegressionInLayoutViewModel() = runTest(testDispatcher) {
        val repo = ParkSmartRepository(context, buildBaseApi(), tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(mallId = 1, initialFloorId = 1)
        advanceUntilIdle()

        // Cross-mall event with identical slotId/slotCode must be ignored
        webSocketClient.emitEventForTesting(
            WebSocketEventDto(slotId = 101, slotCode = "B1-A01", mallId = 2, floorId = 1, physicalStatus = "OCCUPIED")
        )
        advanceUntilIdle()
        assertEquals(SlotState.AVAILABLE, vm.uiState.value.activeFloor!!.slots.first { it.id == 101 }.state)

        // Matching mall & floor event updates slot & floor free count
        webSocketClient.emitEventForTesting(
            WebSocketEventDto(slotId = 101, slotCode = "B1-A01", mallId = 1, floorId = 1, physicalStatus = "OCCUPIED")
        )
        advanceUntilIdle()
        assertEquals(SlotState.OCCUPIED, vm.uiState.value.activeFloor!!.slots.first { it.id == 101 }.state)
        assertEquals(1, vm.uiState.value.floors.first { it.id == 1 }.availableSlots)
    }
}
