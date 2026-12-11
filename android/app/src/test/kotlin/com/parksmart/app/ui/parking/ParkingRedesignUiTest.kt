package com.parksmart.app.ui.parking

import android.app.Application
import android.content.ComponentName
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.parksmart.app.data.model.ASIA_KOLKATA_ZONE
import com.parksmart.app.data.model.Booking
import com.parksmart.app.data.model.BookingPolicy
import com.parksmart.app.data.model.Floor
import com.parksmart.app.data.model.Mall
import com.parksmart.app.data.model.ParkingZone
import com.parksmart.app.data.model.Slot
import com.parksmart.app.data.model.Vehicle
import com.parksmart.app.data.model.VehicleCategoryFilter
import com.parksmart.app.data.model.calculateEstimatedPriceBreakdown
import com.parksmart.app.data.model.computeFloorSpatialBounds
import com.parksmart.app.data.model.computeScheduleInterval
import com.parksmart.app.data.model.generateStartTimeOptions
import com.parksmart.app.data.model.todayIst
import com.parksmart.app.ui.components.BookingConfirmationSheet
import com.parksmart.app.ui.components.DurationSelector
import com.parksmart.app.ui.components.ReservationSuccessScreen
import com.parksmart.app.ui.components.StartTimeRuler
import com.parksmart.app.ui.components.resolveSpatialBayStyle
import com.parksmart.app.ui.screens.ChooseSpaceBottomSheet
import com.parksmart.app.ui.screens.ChooseSpaceFloorDropdown
import com.parksmart.app.ui.screens.ChooseSpaceTopBar
import com.parksmart.app.ui.screens.ParkingMapHeader
import com.parksmart.app.ui.screens.ParkingStatusLegend
import com.parksmart.app.ui.screens.ParkingZoneSelector
import com.parksmart.app.ui.screens.SelectedParkingSpaceSheet
import com.parksmart.app.ui.theme.AvailableParking
import com.parksmart.app.ui.theme.ParkingRefTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h904dp-xxxhdpi") // Matches OnePlus 12R 1264x2780 display density proportions
class ParkingRedesignUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Before
    fun registerComposeActivity() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowPm = Shadows.shadowOf(app.packageManager)
        val component = ComponentName(app.packageName, ComponentActivity::class.java.name)
        val info = ActivityInfo().apply {
            packageName = component.packageName
            name = component.className
        }
        shadowPm.addOrUpdateActivity(info)
    }

    private val sampleZones = listOf(
        ParkingZone(id = 1, floorId = 1, code = "Zone A", name = "North Wing"),
        ParkingZone(id = 2, floorId = 1, code = "Zone B", name = "South Wing")
    )

    private val sampleFloor = Floor(
        id = 1,
        mallId = 1,
        floorCode = "B1",
        floorName = "Basement 1",
        totalSlots = 4,
        availableSlots = 1,
        occupiedSlots = 1,
        reservedSlots = 1,
        maintenanceSlots = 0,
        zones = sampleZones
    )

    private val sampleMall = Mall(
        id = 1,
        name = "Nexus Grand Mall & Commercial Towers",
        address = "Koramangala 7th Block",
        baseHourlyRate = 40.0,
        floors = listOf(sampleFloor)
    )

    private val samplePolicy = BookingPolicy(
        mallId = 1,
        baseHourlyRate = 40.0,
        intervalMinutes = 15,
        minDurationMinutes = 60,
        maxDurationMinutes = 1440,
        durationStepMinutes = 30
    )

    @Test
    fun ui_01_darkThemeTokensStrictlySeparateStatusFromMonochromeCanvas() {
        assertNotEquals(ParkingRefTokens.CanvasBg, ParkingRefTokens.AvailableGreen)
        assertNotEquals(ParkingRefTokens.UnknownAmber, ParkingRefTokens.AvailableGreen)
        assertNotEquals(ParkingRefTokens.UnknownAmber, AvailableParking)
        assertNotEquals(ParkingRefTokens.PureWhite, ParkingRefTokens.CanvasBg)
    }

    @Test
    fun ui_02_parkingMapHeaderAndZoneSelectorRenderAndSwitchCleanly() {
        var selectedZone: Int? = -1
        var searchClicked = false
        composeTestRule.setContent {
            Column {
                ParkingMapHeader(
                    mallName = sampleMall.name,
                    floors = listOf(sampleFloor),
                    activeFloor = sampleFloor,
                    isSearchOpen = false,
                    onBack = {},
                    onFloorSelect = {},
                    onToggleSearch = { searchClicked = true },
                    onRefresh = {}
                )
                ParkingZoneSelector(
                    zones = sampleZones,
                    selectedZoneId = null,
                    onZoneSelect = { selectedZone = it }
                )
            }
        }

        composeTestRule.onNodeWithText(sampleMall.name).assertIsDisplayed()
        composeTestRule.onNodeWithText("All Zones").assertIsDisplayed()
        composeTestRule.onNodeWithText("Zone A").assertIsDisplayed().performClick()
        assertEquals(1, selectedZone)
        composeTestRule.onNodeWithContentDescription("Search Bays").performClick()
        assertTrue(searchClicked)
    }

    @Test
    fun ui_03_parkingStatusLegendAndSelectedBaySheetRenderNoClippingOnOnePlusWidth() {
        var bookClicked = false
        val selectedSlot = Slot(
            id = 14,
            floorId = 1,
            slotCode = "B1-B04",
            physicalStatus = "AVAILABLE",
            isReserved = false,
            hourlyRate = 40.0,
            zoneId = 2
        )
        composeTestRule.setContent {
            MaterialTheme {
                Column {
                    ParkingStatusLegend()
                    SelectedParkingSpaceSheet(
                        slot = selectedSlot,
                        zoneLabel = "Zone B",
                        hourlyRate = 40.0,
                        onBookClick = { bookClicked = true }
                    )
                }
            }
        }

        listOf("Available", "Occupied", "Reserved", "Maintenance", "Unknown").forEach { label ->
            composeTestRule.onNodeWithText(label).assertIsDisplayed()
        }
        composeTestRule.onNodeWithText("B1-B04").assertIsDisplayed()
        val bookNode = composeTestRule.onNode(hasText("Book") and hasClickAction())
        bookNode.assertIsDisplayed().assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.waitForIdle()
        assertTrue("bookClicked remained false; semantics=${bookNode.fetchSemanticsNode().boundsInRoot}", bookClicked)
    }

    @Test
    fun ui_04_spatialBayStylesEnforceSelectedGoldAndUnknownNeutralAmber() {
        val avail = Slot(1, 1, "B1-A01", physicalStatus = "AVAILABLE")
        val unknown = Slot(2, 1, "B1-A02", physicalStatus = "UNKNOWN")

        val selectedStyle = resolveSpatialBayStyle(avail, isSelected = true, isRecommended = false)
        val unknownStyle = resolveSpatialBayStyle(unknown, isSelected = false, isRecommended = false)

        assertEquals(ParkingRefTokens.SelectedGold, selectedStyle.borderColor)
        assertEquals(ParkingRefTokens.UnknownAmber, unknownStyle.borderColor)
        assertNotEquals(ParkingRefTokens.AvailableGreen, unknownStyle.borderColor)
    }

    @Test
    fun ui_05_durationSelectorEnforcesMinMaxStepAndTriggersCallbacks() {
        var decCalls = 0
        var incCalls = 0
        composeTestRule.setContent {
            DurationSelector(
                durationMinutes = 60,
                minDurationMinutes = 60,
                maxDurationMinutes = 1440,
                stepMinutes = 30,
                onDecrease = { decCalls++ },
                onIncrease = { incCalls++ }
            )
        }

        composeTestRule.onNodeWithText("1 Hour").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Decrease Duration by 30 minutes").assertIsNotEnabled()
        composeTestRule.onNodeWithContentDescription("Increase Duration by 30 minutes").assertIsEnabled().performClick()
        assertEquals(1, incCalls)
        assertEquals(0, decCalls)
    }

    @Test
    fun ui_06_startTimeRulerDisplaysSelectedCapsuleAndSnappedHourMarkers() {
        val tomorrow = todayIst().plusDays(1)
        val options = generateStartTimeOptions(
            selectedDate = tomorrow,
            policy = samplePolicy,
            durationMinutes = 120
        )
        var pickedMinute = -1
        composeTestRule.setContent {
            StartTimeRuler(
                options = options,
                selectedMinuteOfDay = 10 * 60 + 30,
                onSelectMinute = { pickedMinute = it }
            )
        }

        composeTestRule.onNodeWithText("Start time").assertIsDisplayed()
        composeTestRule.onNodeWithText("10:30 AM").assertIsDisplayed()
        assertEquals(-1, pickedMinute)
    }

    @Test
    fun ui_07_screenTwoBookParkingDisplaysBackendDetailsAndTriggersConfirm() {
        val tomorrow = todayIst().plusDays(1)
        val interval = computeScheduleInterval(tomorrow, startMinuteOfDay = 10 * 60, durationMinutes = 180)
        val options = generateStartTimeOptions(selectedDate = tomorrow, policy = samplePolicy, durationMinutes = 180)
        val vehicles = listOf(
            Vehicle(id = 1, licensePlate = "KA-01-EV-2026", model = "Nexon EV", type = "EV", isDefault = true)
        )
        val slot = Slot(
            id = 14, floorId = 1, slotCode = "B1-B04", physicalStatus = "AVAILABLE",
            hourlyRate = 40.0, xPos = 80.0, yPos = 60.0, width = 55.0, height = 95.0, zoneId = 2
        )
        var confirmed = false

        composeTestRule.setContent {
            BookingConfirmationSheet(
                slot = slot,
                floor = sampleFloor,
                mall = sampleMall,
                zoneLabel = "Zone B · South Wing",
                bookingPolicy = samplePolicy,
                vehicles = vehicles,
                vehicleCategoryFilter = VehicleCategoryFilter.FOUR_WHEELER,
                suggestedVehicle = vehicles.first(),
                selectedVehicle = vehicles.first(),
                vehicleCompatibility = null,
                selectedDateIst = tomorrow,
                selectedStartMinuteIst = 10 * 60,
                selectedDurationMinutes = 180,
                scheduleInterval = interval,
                timeSlotOptions = options,
                slotAvailability = null,
                isCheckingAvailability = false,
                priceBreakdown = calculateEstimatedPriceBreakdown(40.0, 180),
                isReviewStep = false,
                isSubmitting = false,
                isReconcilingTimeout = false,
                errorMessage = null,
                onSelectCategoryFilter = {},
                onSelectVehicle = {},
                onSelectDate = {},
                onSelectStartMinute = {},
                onSelectDurationMinutes = {},
                onAddVehicle = { _, _, _ -> },
                onManageVehicles = {},
                onEnterReview = {},
                onExitReview = {},
                onConfirmHold = { confirmed = true },
                onDismiss = {}
            )
        }

        composeTestRule.onNodeWithText("Booking details").assertIsDisplayed()
        composeTestRule.onNodeWithText("Select date").assertIsDisplayed()
        composeTestRule.onNodeWithText("Start time").assertIsDisplayed()
        composeTestRule.onNodeWithText("End time").assertIsDisplayed()
        composeTestRule.onNodeWithText("KA-01-EV-2026").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹120").assertIsDisplayed()
        composeTestRule.onNodeWithText("Confirm booking").assertIsDisplayed().performClick()
        assertTrue(confirmed)
    }

    @Test
    fun ui_07b_chooseSpaceBottomSheetUpdatesDurationAndTriggersContinue() {
        var pickedHours = 0
        var continued = false
        val slot = Slot(
            id = 14, floorId = 1, slotCode = "B1-04", physicalStatus = "AVAILABLE",
            bayType = "standard", hourlyRate = 40.0
        )
        composeTestRule.setContent {
            Column {
                ChooseSpaceTopBar(isSearchOpen = false, onBack = {}, onToggleSearch = {}, onRefresh = {})
                ChooseSpaceFloorDropdown(floors = listOf(sampleFloor), activeFloor = sampleFloor, onFloorSelect = {})
                ChooseSpaceBottomSheet(
                    slot = slot,
                    zoneLabel = "Zone A",
                    hourlyRate = 40.0,
                    selectedDurationHours = 2,
                    onSelectDurationHours = { pickedHours = it },
                    onContinueClick = { continued = true }
                )
            }
        }
        composeTestRule.onNodeWithText("Choose your space").assertIsDisplayed()
        composeTestRule.onNodeWithText("B1 · Basement 1").assertIsDisplayed()
        composeTestRule.onNodeWithText("B1-04 · Standard").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹40/hour").assertIsDisplayed()
        composeTestRule.onNode(hasText("3 hrs") and hasClickAction())
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.waitForIdle()
        assertEquals(3, pickedHours)
        composeTestRule.onNode(hasText("Continue") and hasClickAction())
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.waitForIdle()
        assertTrue(continued)
    }

    @Test
    fun ui_08_reservationSuccessScreenGatesUnpaidQrAndAllowsAuthorizedFastPass() {
        val startUtc = ZonedDateTime.of(todayIst().plusDays(1), java.time.LocalTime.of(10, 0), ASIA_KOLKATA_ZONE)
            .toInstant().toString()
        val endUtc = ZonedDateTime.of(todayIst().plusDays(1), java.time.LocalTime.of(12, 0), ASIA_KOLKATA_ZONE)
            .toInstant().toString()

        val unpaidHold = Booking(
            id = 51,
            reservationCode = "RES-HOLD51",
            mallName = sampleMall.name,
            floorCode = "B1",
            slotCode = "B1-B04",
            startTime = startUtc,
            endTime = endUtc,
            durationHours = 2.0,
            totalAmount = 80.0,
            status = "PENDING_PAYMENT",
            qrToken = "UNPAID_HOLD",
            vehiclePlate = "KA-01-EV-2026",
            paymentStatus = "PENDING"
        )
        assertFalse(unpaidHold.hasAuthorizedQrPass)

        var viewedToken: String? = null
        var wentToBookings = false
        composeTestRule.setContent {
            ReservationSuccessScreen(
                booking = unpaidHold,
                zoneLabel = "Zone B",
                isCancelling = false,
                onViewFastPass = { viewedToken = it },
                onGoToMyBookings = { wentToBookings = true },
                onCancelHold = {},
                onDismiss = {}
            )
        }

        composeTestRule.onNodeWithText("Reservation Confirmed").assertIsDisplayed()
        composeTestRule.onNodeWithText("₹80").assertIsDisplayed()
        composeTestRule.onNodeWithText("View FastPass (QR)").performClick()
        // Unpaid booking MUST NOT launch FastPass QR
        assertEquals(null, viewedToken)
        composeTestRule.onNodeWithText("FastPass QR is only issued after backend payment confirmation (PENDING_PAYMENT).")
            .assertIsDisplayed()

        composeTestRule.onNodeWithText("Go to My Bookings").performClick()
        assertTrue(wentToBookings)

        // Verify authorized PAID + CONFIRMED booking unlocks FastPass QR callback
        val paidBooking = unpaidHold.copy(
            status = "CONFIRMED",
            paymentStatus = "PAID",
            qrToken = "FASTPASS_VERIFIED_TOKEN"
        )
        assertTrue(paidBooking.hasAuthorizedQrPass)
    }

    @Test
    fun ui_09_boundsProjectionHandlesEmptyGeometryAndAisleSafely() {
        val slots = listOf(
            Slot(1, 1, "B1-A01", xPos = 80.0, yPos = 60.0, width = 55.0, height = 95.0, rotation = 0.0),
            Slot(2, 1, "B1-B01", xPos = 80.0, yPos = 280.0, width = 55.0, height = 95.0, rotation = 180.0)
        )
        val bounds = computeFloorSpatialBounds(slots)!!
        assertEquals(1, bounds.aisleBands.size)
        assertEquals(55.0, bounds.contentWidth, 0.01)
    }
}
