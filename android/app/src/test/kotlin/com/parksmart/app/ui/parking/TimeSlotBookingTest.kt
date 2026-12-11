package com.parksmart.app.ui.parking

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.model.ASIA_KOLKATA_ZONE
import com.parksmart.app.data.model.BookingPolicy
import com.parksmart.app.data.model.ReservedWindow
import com.parksmart.app.data.model.Slot
import com.parksmart.app.data.model.SlotState
import com.parksmart.app.data.model.VehicleCategoryFilter
import com.parksmart.app.data.model.calculateEstimatedPriceBreakdown
import com.parksmart.app.data.model.computeFloorSpatialBounds
import com.parksmart.app.data.model.computeScheduleInterval
import com.parksmart.app.data.model.evaluateVehicleBayCompatibility
import com.parksmart.app.data.model.formatTimeIst
import com.parksmart.app.data.model.generateStartTimeOptions
import com.parksmart.app.data.model.isDateSelectableIst
import com.parksmart.app.data.model.matchesVehicleCategoryFilter
import com.parksmart.app.data.model.snapMinuteToInterval
import com.parksmart.app.data.model.todayIst
import com.parksmart.app.data.remote.dto.BookingPolicyResponseDto
import com.parksmart.app.data.remote.dto.FloorSlotsResponseDto
import com.parksmart.app.data.remote.dto.FloorSummaryDto
import com.parksmart.app.data.remote.dto.MallDetailResponseDto
import com.parksmart.app.data.remote.dto.ParkingSlotResponseDto
import com.parksmart.app.data.remote.dto.ParkingZoneResponseDto
import com.parksmart.app.data.remote.dto.ReservationCreateRequest
import com.parksmart.app.data.remote.dto.ReservationResponseDto
import com.parksmart.app.data.remote.dto.SlotAvailabilityResponseDto
import com.parksmart.app.data.remote.dto.SlotTimeWindowDto
import com.parksmart.app.data.remote.dto.UserResponseDto
import com.parksmart.app.data.remote.dto.VehicleResponseDto
import com.parksmart.app.data.remote.dto.WebSocketEventDto
import com.parksmart.app.data.remote.ws.ParkingWebSocketClient
import com.parksmart.app.data.repository.ParkSmartRepository
import com.parksmart.app.notifications.NotificationScheduler
import com.parksmart.app.ui.components.SelectedBayGold
import com.parksmart.app.ui.components.projectSlotsToViewport
import com.parksmart.app.ui.components.resolveSpatialBayStyle
import com.parksmart.app.ui.theme.AvailableParking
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
import org.junit.Assert.assertNotEquals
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
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class TimeSlotBookingTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var tokenManager: AuthTokenManager
    private lateinit var webSocketClient: ParkingWebSocketClient

    private val testUser = UserResponseDto(
        id = 12,
        email = "timeslot.driver@parksmart.com",
        fullName = "Time Slot Driver",
        phone = "+91 98765 11111",
        role = "customer"
    )

    private val zonesB1 = listOf(
        ParkingZoneResponseDto(id = 1, floorId = 1, code = "Zone A", name = "North Wing", zoneType = "standard"),
        ParkingZoneResponseDto(id = 2, floorId = 1, code = "Zone B", name = "South Wing", zoneType = "ev_accessible")
    )

    private val floorSummary = FloorSummaryDto(
        id = 1,
        floorCode = "B1",
        name = "Basement 1",
        floorLevel = 1,
        totalSlots = 5,
        availableSlots = 2,
        occupiedSlots = 1,
        reservedSlots = 1,
        maintenanceSlots = 0,
        evSlots = 2,
        accessibleSlots = 1,
        isActive = true
    )

    private val policyDto = BookingPolicyResponseDto(
        mallId = 1,
        baseHourlyRate = 50.0,
        currency = "INR",
        intervalMinutes = 15,
        minDurationMinutes = 60,
        maxDurationMinutes = 1440,
        durationStepMinutes = 30,
        advanceBookingDays = 90,
        is24Hours = true,
        openingTime = "00:00",
        closingTime = "23:59",
        timezone = "Asia/Kolkata"
    )

    private val mallDetail = MallDetailResponseDto(
        id = 1,
        name = "Nexus Grand Mall",
        slug = "nexus-grand",
        address = "Koramangala",
        city = "Bangalore",
        baseHourlyRate = 50.0,
        floors = listOf(floorSummary),
        bookingPolicy = policyDto
    )

    private val tomorrowBaseUtc: ZonedDateTime
        get() = ZonedDateTime.of(todayIst().plusDays(1), LocalTime.of(10, 0), ASIA_KOLKATA_ZONE)

    private fun buildSlots(): List<ParkingSlotResponseDto> {
        val resStart = tomorrowBaseUtc.toInstant().toString()
        val resEnd = tomorrowBaseUtc.plusHours(2).toInstant().toString()
        return listOf(
            ParkingSlotResponseDto(
                id = 1, floorId = 1, zoneId = 1, slotCode = "B1-A01", bayType = "standard",
                physicalStatus = "AVAILABLE", isReserved = false,
                xPos = 80.0, yPos = 60.0, width = 55.0, height = 95.0, rotation = 0.0
            ),
            ParkingSlotResponseDto(
                id = 2, floorId = 1, zoneId = 1, slotCode = "B1-A02", bayType = "ev",
                physicalStatus = "UNKNOWN", isReserved = false,
                xPos = 155.0, yPos = 60.0, width = 55.0, height = 95.0, rotation = 0.0
            ),
            ParkingSlotResponseDto(
                id = 3, floorId = 1, zoneId = 2, slotCode = "B1-B01", bayType = "ev",
                physicalStatus = "AVAILABLE", isReserved = false,
                xPos = 80.0, yPos = 280.0, width = 55.0, height = 95.0, rotation = 180.0
            ),
            ParkingSlotResponseDto(
                id = 4, floorId = 1, zoneId = 2, slotCode = "B1-B02", bayType = "standard",
                physicalStatus = "OCCUPIED", isReserved = false,
                xPos = 155.0, yPos = 280.0, width = 55.0, height = 95.0, rotation = 180.0
            ),
            ParkingSlotResponseDto(
                id = 5, floorId = 1, zoneId = 2, slotCode = "B1-B03", bayType = "compact",
                physicalStatus = "AVAILABLE", isReserved = true,
                reservedWindows = listOf(SlotTimeWindowDto(startTime = resStart, endTime = resEnd, isOwnBooking = true, reservationCode = "RES-OWN01")),
                xPos = 230.0, yPos = 280.0, width = 55.0, height = 95.0, rotation = 180.0
            )
        )
    }

    private val vehicles = listOf(
        VehicleResponseDto(id = 10, userId = 12, licensePlate = "KA-01-EV-1010", vehicleType = "ev", make = "Tata", model = "Nexon EV", isDefault = true),
        VehicleResponseDto(id = 11, userId = 12, licensePlate = "KA-05-TW-2020", vehicleType = "motorcycle", make = "Ather", model = "450X", isDefault = false),
        VehicleResponseDto(id = 12, userId = 12, licensePlate = "KA-03-SUV-3030", vehicleType = "suv", make = "Mahindra", model = "XUV700", isDefault = false)
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
        tokenManager = AuthTokenManager.getInstance(context)
        tokenManager.saveSession("jwt_ts", testUser)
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

    private fun createApi(slots: List<ParkingSlotResponseDto> = buildSlots()): FakeParkingApiService {
        return FakeParkingApiService().apply {
            mallDetailResponse = mallDetail
            floorSlotsResponse = FloorSlotsResponseDto(floor = floorSummary, slots = slots, zones = zonesB1)
            vehiclesResponse = vehicles
        }
    }

    // 1. Zone selection
    @Test
    fun test_01_zoneSelectionFiltersSlotsAndPreservesValidSelection() = runTest(testDispatcher) {
        val repo = ParkSmartRepository(context, createApi(), tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(1, 1)
        advanceUntilIdle()

        assertEquals(2, vm.uiState.value.zones.size)
        assertEquals(5, vm.uiState.value.visibleSlots.size)

        vm.selectZone(1)
        assertEquals(2, vm.uiState.value.visibleSlots.size)
        assertTrue(vm.uiState.value.visibleSlots.all { it.zoneId == 1 })

        val a01 = vm.uiState.value.visibleSlots.first { it.id == 1 }
        vm.onSlotSelected(a01)
        assertEquals(1, vm.uiState.value.selectedSlot?.id)

        // Switching to Zone B clears selected bay outside Zone B
        vm.selectZone(2)
        assertEquals(3, vm.uiState.value.visibleSlots.size)
        assertNull(vm.uiState.value.selectedSlot)
    }

    // 2. Parking-space geometry rendering
    @Test
    fun test_02_parkingSpaceGeometryRenderingPreservesPositionsAndBounds() = runTest(testDispatcher) {
        val repo = ParkSmartRepository(context, createApi(), tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(1, 1)
        advanceUntilIdle()

        val slots = vm.uiState.value.visibleSlots
        val bounds = computeFloorSpatialBounds(slots)!!
        assertEquals(1, bounds.aisleBands.size)
        val fit = projectSlotsToViewport(slots, bounds, viewportWidthPx = 1000f, viewportHeightPx = 700f)
        assertEquals(5, fit.projectedBays.size)
        val a01Proj = fit.projectedBays.first { it.slotCode == "B1-A01" }
        val a02Proj = fit.projectedBays.first { it.slotCode == "B1-A02" }
        assertTrue(a02Proj.leftPx > a01Proj.leftPx)
    }

    // 3. Bay rotation
    @Test
    fun test_03_bayRotationProjectedAccurately() {
        val slots = listOf(
            Slot(id = 1, floorId = 1, slotCode = "B1-A01", xPos = 80.0, yPos = 60.0, width = 55.0, height = 95.0, rotation = 0.0),
            Slot(id = 3, floorId = 1, slotCode = "B1-B01", xPos = 80.0, yPos = 280.0, width = 55.0, height = 95.0, rotation = 180.0)
        )
        val bounds = computeFloorSpatialBounds(slots)!!
        val fit = projectSlotsToViewport(slots, bounds, 900f, 600f)
        assertEquals(0f, fit.projectedBays[0].rotationDegrees, 0.01f)
        assertEquals(180f, fit.projectedBays[1].rotationDegrees, 0.01f)
    }

    // 4. Bay selection
    @Test
    fun test_04_baySelectionHighlightsAvailableAndRejectsNonBookable() = runTest(testDispatcher) {
        val repo = ParkSmartRepository(context, createApi(), tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(1, 1)
        advanceUntilIdle()

        val a01 = vm.uiState.value.visibleSlots.first { it.id == 1 }
        vm.onSlotSelected(a01)
        assertEquals(1, vm.uiState.value.selectedSlot?.id)
        val style = resolveSpatialBayStyle(a01, isSelected = true, isRecommended = false)
        assertEquals(SelectedBayGold, style.borderColor)
    }

    // 5. UNKNOWN bay disabled
    @Test
    fun test_05_unknownBayDisabledAndNeverGreen() = runTest(testDispatcher) {
        val repo = ParkSmartRepository(context, createApi(), tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(1, 1)
        advanceUntilIdle()

        val unknownBay = vm.uiState.value.activeFloor!!.slots.first { it.id == 2 }
        val style = resolveSpatialBayStyle(unknownBay, isSelected = false, isRecommended = false)
        assertNotEquals(AvailableParking, style.borderColor)
        assertEquals("UNK", style.shortLabel)

        vm.onSlotSelected(unknownBay)
        assertNull(vm.uiState.value.selectedSlot)
        assertTrue(vm.uiState.value.errorFeedbackMessage!!.contains("sensor offline", ignoreCase = true))
    }

    // 6. OCCUPIED bay disabled
    @Test
    fun test_06_occupiedBayDisabledAndNotSelectable() = runTest(testDispatcher) {
        val repo = ParkSmartRepository(context, createApi(), tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(1, 1)
        advanceUntilIdle()

        val occupiedBay = vm.uiState.value.activeFloor!!.slots.first { it.id == 4 }
        vm.onSlotSelected(occupiedBay)
        assertNull(vm.uiState.value.selectedSlot)
        assertFalse(vm.uiState.value.showBookingSheet)
        assertTrue(vm.uiState.value.errorFeedbackMessage!!.contains("occupied", ignoreCase = true))
    }

    // 7. RESERVED interval conflict display
    @Test
    fun test_07_reservedIntervalConflictDisplayAndAuthorizedTimeWindow() = runTest(testDispatcher) {
        val repo = ParkSmartRepository(context, createApi(), tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(1, 1)
        advanceUntilIdle()

        val reservedBay = vm.uiState.value.activeFloor!!.slots.first { it.id == 5 }
        assertEquals(SlotState.RESERVED, reservedBay.state)
        assertEquals(1, reservedBay.reservedWindows.size)
        assertEquals("RES-OWN01", reservedBay.reservedWindows.first().reservationCode)

        vm.onSlotSelected(reservedBay)
        assertNull(vm.uiState.value.selectedSlot)
        assertTrue(vm.uiState.value.errorFeedbackMessage!!.contains("reserved by you", ignoreCase = true))
    }

    // 8. Available bay selection opens booking sheet
    @Test
    fun test_08_availableBaySelectionOpensScheduleAndAvailabilityCheck() = runTest(testDispatcher) {
        val api = createApi()
        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(1, 1)
        advanceUntilIdle()

        val availableBay = vm.uiState.value.activeFloor!!.slots.first { it.id == 3 }
        vm.onSlotSelected(availableBay)
        vm.startBookingFlow()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.showBookingSheet)
        assertNotNull(vm.uiState.value.slotAvailability)
        assertTrue(vm.uiState.value.isTimeSlotFilterActive)
    }

    // 9. Date selection
    @Test
    fun test_09_dateSelectionUpdatesScheduleAndQueriesInterval() = runTest(testDispatcher) {
        val api = createApi()
        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(1, 1)
        advanceUntilIdle()

        val tomorrow = todayIst().plusDays(1)
        vm.selectScheduleDate(tomorrow)
        advanceUntilIdle()

        assertEquals(tomorrow, vm.uiState.value.selectedDateIst)
        assertTrue(vm.uiState.value.isTimeSlotFilterActive)
        assertTrue(api.slotsForIntervalCalls >= 1)
        assertNotNull(api.lastRequestedStartTime)
        assertNotNull(api.lastRequestedEndTime)
    }

    // 10. Past date rejection
    @Test
    fun test_10_pastDateRejectionPreservesValidState() = runTest(testDispatcher) {
        val repo = ParkSmartRepository(context, createApi(), tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(1, 1)
        advanceUntilIdle()

        val initialDate = vm.uiState.value.selectedDateIst
        val yesterday = todayIst().minusDays(1)
        assertFalse(isDateSelectableIst(yesterday))

        vm.selectScheduleDate(yesterday)
        assertEquals(initialDate, vm.uiState.value.selectedDateIst)
        assertTrue(vm.uiState.value.errorFeedbackMessage!!.contains("Past dates", ignoreCase = true))
    }

    // 11. Time timeline selection
    @Test
    fun test_11_timeTimelineSelectionSnapsAndMarksConflicts() {
        val tomorrow = todayIst().plusDays(1)
        val winStart = ZonedDateTime.of(tomorrow, LocalTime.of(10, 0), ASIA_KOLKATA_ZONE).toInstant().toString()
        val winEnd = ZonedDateTime.of(tomorrow, LocalTime.of(12, 0), ASIA_KOLKATA_ZONE).toInstant().toString()
        val policy = BookingPolicy(mallId = 1, intervalMinutes = 15)

        val options = generateStartTimeOptions(
            selectedDate = tomorrow,
            nowZonedIst = ZonedDateTime.of(todayIst(), LocalTime.of(9, 0), ASIA_KOLKATA_ZONE),
            policy = policy,
            reservedWindows = listOf(ReservedWindow(winStart, winEnd)),
            durationMinutes = 120
        )

        // 10:00 AM - 12:00 PM conflicts; 12:00 PM does NOT conflict
        val opt1000 = options.first { it.minuteOfDay == 10 * 60 }
        val opt1200 = options.first { it.minuteOfDay == 12 * 60 }
        assertTrue(opt1000.isConflicting)
        assertFalse(opt1000.isSelectable)
        assertFalse(opt1200.isConflicting)
        assertTrue(opt1200.isSelectable)
    }

    // 12. Configurable interval snapping
    @Test
    fun test_12_configurableIntervalSnappingFromBackendPolicy() {
        assertEquals(600, snapMinuteToInterval(607, 15))
        assertEquals(615, snapMinuteToInterval(608, 15))
        assertEquals(630, snapMinuteToInterval(620, 30))
        assertEquals(600, snapMinuteToInterval(610, 30))

        val customPolicy = BookingPolicy(mallId = 1, intervalMinutes = 30)
        val opts = generateStartTimeOptions(
            selectedDate = todayIst().plusDays(1),
            policy = customPolicy,
            durationMinutes = 60
        )
        assertEquals(48, opts.size) // 24h * 2 slots/hour
        assertEquals(30, opts[1].minuteOfDay)
    }

    // 13. Duration calculations
    @Test
    fun test_13_durationCalculationsRespectMinMaxPolicy() = runTest(testDispatcher) {
        val repo = ParkSmartRepository(context, createApi(), tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(1, 1)
        advanceUntilIdle()

        vm.onDurationMinutesSelected(10) // Below 60m min -> clamped to 60
        assertEquals(60, vm.uiState.value.selectedDurationMinutes)
        assertEquals(50.0, vm.uiState.value.estimatedPrice, 0.01)

        vm.onDurationMinutesSelected(3000) // Above 1440m max -> clamped to 1440 (24h)
        assertEquals(1440, vm.uiState.value.selectedDurationMinutes)
        assertEquals(1200.0, vm.uiState.value.estimatedPrice, 0.01)
    }

    // 14. End-time calculations
    @Test
    fun test_14_endTimeCalculationsAccuracy() {
        val date = todayIst().plusDays(1)
        val interval = computeScheduleInterval(date, startMinuteOfDay = 14 * 60 + 30, durationMinutes = 150) // 2:30 PM + 2.5h -> 5:00 PM
        assertEquals("02:30 PM", formatTimeIst(interval.startZonedIst))
        assertEquals("05:00 PM", formatTimeIst(interval.endZonedIst))
        assertFalse(interval.crossesMidnight)
    }

    // 15. Midnight boundary handling
    @Test
    fun test_15_midnightBoundaryHandlingCrossesDayCleanly() {
        val date = todayIst().plusDays(1)
        val interval = computeScheduleInterval(date, startMinuteOfDay = 23 * 60 + 30, durationMinutes = 120) // 11:30 PM -> 01:30 AM next day
        assertTrue(interval.crossesMidnight)
        assertEquals(date.plusDays(1), interval.endZonedIst.toLocalDate())
        assertEquals("11:30 PM", formatTimeIst(interval.startZonedIst))
        assertEquals("01:30 AM", formatTimeIst(interval.endZonedIst))
        assertEquals(7200L, ChronoUnit.SECONDS.between(Instant.parse(interval.startIsoUtc), Instant.parse(interval.endIsoUtc)))
    }

    // 16. Vehicle compatibility
    @Test
    fun test_16_vehicleCompatibilityValidationAndCategoryFilter() = runTest(testDispatcher) {
        assertFalse(evaluateVehicleBayCompatibility("motorcycle", "ev").isCompatible)
        assertFalse(evaluateVehicleBayCompatibility("suv", "compact").isCompatible)
        assertTrue(evaluateVehicleBayCompatibility("ev", "ev").isCompatible)
        assertTrue(evaluateVehicleBayCompatibility("ev", "ev").isPreferred)

        assertTrue(matchesVehicleCategoryFilter("motorcycle", VehicleCategoryFilter.TWO_WHEELER))
        assertFalse(matchesVehicleCategoryFilter("ev", VehicleCategoryFilter.TWO_WHEELER))
        assertTrue(matchesVehicleCategoryFilter("ev", VehicleCategoryFilter.FOUR_WHEELER))

        // Choosing motorcycle on EV bay B1-B01 disables review step cleanly
        val repo = ParkSmartRepository(context, createApi(), tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(1, 1)
        advanceUntilIdle()

        val evBay = vm.uiState.value.activeFloor!!.slots.first { it.id == 3 }
        val bike = vm.uiState.value.vehicles.first { it.type == "MOTORCYCLE" }
        vm.onSlotSelected(evBay)
        vm.onVehicleSelected(bike)
        vm.enterReviewStep()
        assertFalse(vm.uiState.value.isReviewStep)
        assertFalse(vm.uiState.value.vehicleCompatibility?.isCompatible ?: true)
    }

    // 17. Price breakdown mapping
    @Test
    fun test_17_priceBreakdownMappingMatchesServerRate() {
        val breakdown = calculateEstimatedPriceBreakdown(hourlyRate = 45.50, durationMinutes = 90, currency = "INR")
        assertEquals(45.50, breakdown.hourlyRate, 0.001)
        assertEquals(90, breakdown.durationMinutes)
        assertEquals(68.25, breakdown.baseCharge, 0.01)
        assertEquals(0.0, breakdown.additionalFees, 0.001)
        assertEquals(68.25, breakdown.estimatedTotal, 0.01)
    }

    // 18. Reservation submission
    @Test
    fun test_18_reservationSubmissionSendsStartAndEndTimestamps() = runTest(testDispatcher) {
        var capturedRequest: ReservationCreateRequest? = null
        val api = object : FakeParkingApiService() {
            override suspend fun createReservation(request: ReservationCreateRequest): Response<ReservationResponseDto> {
                capturedRequest = request
                return Response.success(
                    ReservationResponseDto(
                        id = 901,
                        reservationCode = "RES-TS901",
                        userId = 12,
                        slotId = request.slotId,
                        slotCode = "B1-A01",
                        floorCode = "B1",
                        mallName = "Nexus Grand Mall",
                        vehicleId = request.vehicleId,
                        vehiclePlate = request.licensePlate,
                        startTime = request.startTime,
                        endTime = request.endTime,
                        status = "PENDING_PAYMENT",
                        paymentStatus = "PENDING",
                        totalAmount = 100.0
                    )
                )
            }
        }.apply {
            mallDetailResponse = mallDetail
            floorSlotsResponse = FloorSlotsResponseDto(floor = floorSummary, slots = buildSlots(), zones = zonesB1)
            vehiclesResponse = vehicles
        }

        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(1, 1)
        advanceUntilIdle()

        val bay1 = vm.uiState.value.activeFloor!!.slots.first { it.id == 1 }
        vm.onSlotSelected(bay1)
        vm.selectScheduleDate(todayIst().plusDays(1))
        vm.selectStartMinute(11 * 60)
        vm.onDurationMinutesSelected(120)
        vm.onVehicleSelected(vm.uiState.value.vehicles.first { it.id == 10 })
        advanceUntilIdle()

        vm.confirmCreateHold()
        advanceUntilIdle()

        assertNotNull(capturedRequest?.startTime)
        assertNotNull(capturedRequest?.endTime)
        assertEquals("RES-TS901", vm.uiState.value.createdPendingHold?.reservationCode)
    }

    // 19. Concurrent submission prevention
    @Test
    fun test_19_concurrentSubmissionPreventionBlocksDoubleSubmit() = runTest(testDispatcher) {
        val gate = CompletableDeferred<Unit>()
        var submitCount = 0
        val api = object : FakeParkingApiService() {
            override suspend fun createReservation(request: ReservationCreateRequest): Response<ReservationResponseDto> {
                submitCount++
                gate.await()
                return Response.success(
                    ReservationResponseDto(
                        id = 902, reservationCode = "RES-CONC", slotId = request.slotId,
                        slotCode = "B1-A01", status = "PENDING_PAYMENT", paymentStatus = "PENDING", totalAmount = 100.0
                    )
                )
            }
        }.apply {
            mallDetailResponse = mallDetail
            floorSlotsResponse = FloorSlotsResponseDto(floor = floorSummary, slots = buildSlots(), zones = zonesB1)
            vehiclesResponse = vehicles
        }

        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(1, 1)
        advanceUntilIdle()

        vm.onSlotSelected(vm.uiState.value.activeFloor!!.slots.first { it.id == 1 })
        vm.onVehicleSelected(vm.uiState.value.vehicles.first { it.id == 10 })
        vm.confirmCreateHold()
        vm.confirmCreateHold()
        runCurrent()
        assertEquals(1, submitCount)
        gate.complete(Unit)
        advanceUntilIdle()
    }

    // 20. Timeout reconciliation
    @Test
    fun test_20_timeoutReconciliationRecoversCreatedHold() = runTest(testDispatcher) {
        val futureExpiry = Instant.now().plus(14, ChronoUnit.MINUTES).toString()
        val api = object : FakeParkingApiService() {
            override suspend fun createReservation(request: ReservationCreateRequest): Response<ReservationResponseDto> {
                throw SocketTimeoutException("Read timed out")
            }

            override suspend fun getMyReservations(): Response<List<ReservationResponseDto>> {
                return Response.success(
                    listOf(
                        ReservationResponseDto(
                            id = 903, reservationCode = "RES-TIMEOUT903", userId = 12,
                            slotId = 1, slotCode = "B1-A01", floorCode = "B1", mallName = "Nexus Grand Mall",
                            vehicleId = 10, vehiclePlate = "KA-01-EV-1010", status = "PENDING_PAYMENT",
                            paymentStatus = "PENDING", totalAmount = 100.0, expiresAt = futureExpiry
                        )
                    )
                )
            }
        }.apply {
            mallDetailResponse = mallDetail
            floorSlotsResponse = FloorSlotsResponseDto(floor = floorSummary, slots = buildSlots(), zones = zonesB1)
            vehiclesResponse = vehicles
        }

        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(1, 1)
        advanceUntilIdle()

        vm.onSlotSelected(vm.uiState.value.activeFloor!!.slots.first { it.id == 1 })
        vm.onVehicleSelected(vm.uiState.value.vehicles.first { it.id == 10 })
        vm.confirmCreateHold()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.showPendingHoldDetails)
        assertEquals("RES-TIMEOUT903", vm.uiState.value.createdPendingHold?.reservationCode)
    }

    // 21. Reservation conflict handling
    @Test
    fun test_21_reservationConflict409HandlingResetsAndRefreshes() = runTest(testDispatcher) {
        val api = createApi().apply {
            createReservationError = "Overlapping reservation conflict"
        }
        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(1, 1)
        advanceUntilIdle()

        vm.onSlotSelected(vm.uiState.value.activeFloor!!.slots.first { it.id == 1 })
        vm.onVehicleSelected(vm.uiState.value.vehicles.first { it.id == 10 })
        vm.startBookingFlow()
        advanceUntilIdle()
        vm.confirmCreateHold()
        advanceUntilIdle()

        assertFalse(vm.uiState.value.showBookingSheet)
        assertNull(vm.uiState.value.selectedSlot)
        assertTrue(vm.uiState.value.errorFeedbackMessage!!.contains("taken", ignoreCase = true))
    }

    // 22. WebSocket bay updates
    @Test
    fun test_22_webSocketBayUpdatesSeparatePhysicalAndReservationState() = runTest(testDispatcher) {
        val repo = ParkSmartRepository(context, createApi(), tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(1, 1)
        advanceUntilIdle()

        // Future non-overlapping WS reservation for 16:00-18:00 must NOT block 10:00-12:00 schedule
        val tomorrow = todayIst().plusDays(1)
        vm.selectScheduleDate(tomorrow)
        vm.selectStartMinute(10 * 60)
        vm.onDurationMinutesSelected(120)
        advanceUntilIdle()

        val wsStart = ZonedDateTime.of(tomorrow, LocalTime.of(16, 0), ASIA_KOLKATA_ZONE).toInstant().toString()
        val wsEnd = ZonedDateTime.of(tomorrow, LocalTime.of(18, 0), ASIA_KOLKATA_ZONE).toInstant().toString()
        webSocketClient.emitEventForTesting(
            WebSocketEventDto(
                slotId = 1, slotCode = "B1-A01", mallId = 1, floorId = 1,
                physicalStatus = "AVAILABLE", isReserved = true, startTime = wsStart, endTime = wsEnd
            )
        )
        advanceUntilIdle()
        val bay1AfterNonOverlap = vm.uiState.value.activeFloor!!.slots.first { it.id == 1 }
        assertEquals(SlotState.AVAILABLE, bay1AfterNonOverlap.state)

        // Overlapping physical occupancy marks OCCUPIED immediately
        webSocketClient.emitEventForTesting(
            WebSocketEventDto(slotId = 1, slotCode = "B1-A01", mallId = 1, floorId = 1, physicalStatus = "OCCUPIED")
        )
        advanceUntilIdle()
        assertEquals(SlotState.OCCUPIED, vm.uiState.value.activeFloor!!.slots.first { it.id == 1 }.state)
    }

    // 23. Facility/floor event isolation
    @Test
    fun test_23_facilityAndFloorEventIsolationIgnoresForeignEvents() = runTest(testDispatcher) {
        val repo = ParkSmartRepository(context, createApi(), tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(1, 1)
        advanceUntilIdle()

        // Different mallId -> ignored
        webSocketClient.emitEventForTesting(
            WebSocketEventDto(slotId = 1, slotCode = "B1-A01", mallId = 99, floorId = 1, physicalStatus = "OCCUPIED")
        )
        // Different floorId -> ignored
        webSocketClient.emitEventForTesting(
            WebSocketEventDto(slotId = 1, slotCode = "B1-A01", mallId = 1, floorId = 99, physicalStatus = "OCCUPIED")
        )
        advanceUntilIdle()
        assertEquals(SlotState.AVAILABLE, vm.uiState.value.activeFloor!!.slots.first { it.id == 1 }.state)
    }

    // 24. State restoration after returning to the map
    @Test
    fun test_24_stateRestorationAfterReturningToMapPreservesSelection() = runTest(testDispatcher) {
        val repo = ParkSmartRepository(context, createApi(), tokenManager, webSocketClient)
        val vm = ParkingLayoutViewModel(repo, enablePolling = false)
        vm.initialize(1, 1)
        advanceUntilIdle()

        val tomorrow = todayIst().plusDays(1)
        val bay1 = vm.uiState.value.activeFloor!!.slots.first { it.id == 1 }
        val evCar = vm.uiState.value.vehicles.first { it.id == 10 }
        vm.onSlotSelected(bay1)
        vm.selectScheduleDate(tomorrow)
        vm.selectStartMinute(14 * 60)
        vm.onDurationMinutesSelected(180)
        vm.onVehicleSelected(evCar)
        vm.startBookingFlow()
        advanceUntilIdle()

        // User dismisses booking sheet back to map (not deliberately cancelled)
        vm.dismissBookingSheet()
        assertFalse(vm.uiState.value.showBookingSheet)
        assertEquals(1, vm.uiState.value.selectedSlot?.id)
        assertEquals(tomorrow, vm.uiState.value.selectedDateIst)
        assertEquals(14 * 60, vm.uiState.value.selectedStartMinuteIst)
        assertEquals(180, vm.uiState.value.selectedDurationMinutes)
        assertEquals(10, vm.uiState.value.selectedVehicle?.id)

        // Screen resume / re-initialize preserves active selection and schedule
        vm.initialize(1, 1)
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.selectedSlot?.id)
        assertEquals(180, vm.uiState.value.selectedDurationMinutes)
    }
}
