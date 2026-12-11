package com.parksmart.app.ui.theme

import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.parksmart.app.AdminRestrictedKey
import com.parksmart.app.AuthKey
import com.parksmart.app.BookingsKey
import com.parksmart.app.EntranceSimulationKey
import com.parksmart.app.HomeKey
import com.parksmart.app.MallDetailKey
import com.parksmart.app.ParkingLayoutKey
import com.parksmart.app.ProfileKey
import com.parksmart.app.SettingsKey
import com.parksmart.app.SplashKey
import com.parksmart.app.data.model.Booking
import com.parksmart.app.data.model.SlotState
import com.parksmart.app.ui.components.FacilityLayoutBayItem
import com.parksmart.app.ui.components.ParkSmartPrimaryButton
import com.parksmart.app.ui.components.PreservedPolygonBayMap
import com.parksmart.app.ui.components.ReservationSuccessScreen
import com.parksmart.app.ui.components.StructuredFacilityLayoutMap
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ParkSmartMotionSystemTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun reducedMotionPreference_disablesLongCountAnimationWhenAnimatorScaleZero() {
        var isReduced = false
        var observedCount = 0
        composeRule.setContent {
            val ctx = LocalContext.current
            Settings.Global.putFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
            isReduced = rememberReducedMotionEnabled()
            observedCount = rememberAnimatedIntCount(targetValue = 42)
            Text("Count: $observedCount")
        }
        composeRule.waitForIdle()
        assertTrue(isReduced)
        composeRule.onNodeWithText("Count: 42").assertIsDisplayed()
    }

    @Test
    fun kpiCounterAndOccupancyRing_renderAuthoritativeValuesWithoutFakeData() {
        var total by mutableStateOf(20)
        var occupied by mutableStateOf(11)
        var available by mutableStateOf(6)
        composeRule.setContent {
            val ctx = LocalContext.current
            Settings.Global.putFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            ParkSmartTheme {
                Column {
                    val animOcc = rememberAnimatedIntCount(targetValue = occupied, durationMs = 150)
                    BayPilotOccupancyRing(
                        occupied = occupied,
                        available = available,
                        total = total
                    )
                    Text("Occ: $animOcc")
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(300L)
        composeRule.onNodeWithText("Occ: 11").assertIsDisplayed()

        composeRule.runOnUiThread {
            occupied = 12
            available = 5
        }
        composeRule.mainClock.advanceTimeBy(300L)
        composeRule.onNodeWithText("Occ: 12").assertIsDisplayed()
    }

    @Test
    fun primaryButton_morphsToProcessingIndicatorAndBackCleanly() {
        var isLoading by mutableStateOf(false)
        composeRule.setContent {
            ParkSmartTheme {
                ParkSmartPrimaryButton(
                    text = "Authorize Driver",
                    onClick = {},
                    loading = isLoading
                )
            }
        }
        composeRule.onNodeWithText("Authorize Driver").assertIsDisplayed()

        composeRule.runOnUiThread { isLoading = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("PROCESSING...").assertIsDisplayed()

        composeRule.runOnUiThread { isLoading = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Authorize Driver").assertIsDisplayed()
    }

    @Test
    fun bayMapAndPolygonMap_animateOccupiedEntranceAndExitWithoutDroppingGeometry() {
        var bayState by mutableStateOf(SlotState.AVAILABLE)
        composeRule.setContent {
            ParkSmartTheme {
                val polyItem = FacilityLayoutBayItem(
                    bayKey = "B1-04",
                    slotCode = "B1-04",
                    bayType = "STANDARD",
                    state = bayState,
                    trackLabel = if (bayState == SlotState.OCCUPIED) "T-29" else null,
                    polygonNorm = listOf(
                        listOf(0.2, 0.2),
                        listOf(0.4, 0.2),
                        listOf(0.4, 0.45),
                        listOf(0.2, 0.45)
                    )
                )
                Column {
                    StructuredFacilityLayoutMap(
                        items = listOf(polyItem),
                        selectedBayKey = null,
                        onBayClick = {},
                        showTrackingBadges = true,
                        modifier = Modifier.fillMaxWidth().height(160.dp)
                    )
                    PreservedPolygonBayMap(
                        items = listOf(polyItem),
                        sourceAspectRatio = 1.5f,
                        selectedBayKey = null,
                        onBayClick = {},
                        showTrackingBadges = true,
                        modifier = Modifier.fillMaxWidth().height(160.dp)
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Manual Bay B1-04 AVAILABLE").assertIsDisplayed()

        composeRule.runOnUiThread { bayState = SlotState.OCCUPIED }
        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Manual Bay B1-04 OCCUPIED").assertIsDisplayed()

        composeRule.runOnUiThread { bayState = SlotState.AVAILABLE }
        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.waitForIdle()
        assertFalse(bayState == SlotState.OCCUPIED)
        composeRule.onNodeWithContentDescription("Manual Bay B1-04 AVAILABLE").assertIsDisplayed()
    }

    @Test
    fun reservationSuccessScreen_preservesConfirmedSemanticsAndTicketReveal() {
        val booking = Booking(
            id = 99,
            reservationCode = "RES-ANIM99",
            mallName = "Nexus Grand Mall & Commercial Towers",
            floorCode = "L4",
            slotCode = "L4-01",
            startTime = "2026-12-10 01:15 PM",
            endTime = "2026-12-10 03:15 PM",
            durationHours = 2.0,
            totalAmount = 80.0,
            status = "PENDING_PAYMENT",
            qrToken = "UNPAID_TOKEN",
            vehiclePlate = "KA 05 CD 1001"
        )
        composeRule.setContent {
            ParkSmartTheme {
                ReservationSuccessScreen(
                    booking = booking,
                    zoneLabel = null,
                    isCancelling = false,
                    onViewFastPass = {},
                    onGoToMyBookings = {},
                    onCancelHold = {},
                    onDismiss = {}
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(900L)
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Confirmed").assertIsDisplayed()
        composeRule.onNodeWithText("Reservation Confirmed").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("L4-01 · KA 05 CD 1001").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun routeAndAdminTabTransitions_returnDistinctSpatialAndReducedTransforms() {
        val pairs = listOf(
            SplashKey to AuthKey,
            AuthKey to HomeKey,
            AuthKey to AdminRestrictedKey,
            HomeKey to BookingsKey,
            BookingsKey to ProfileKey,
            HomeKey to MallDetailKey(1),
            MallDetailKey(1) to ParkingLayoutKey(1, 2),
            BookingsKey to EntranceSimulationKey("PASS123"),
            ProfileKey to SettingsKey
        )
        pairs.forEach { (fromKey, toKey) ->
            val forward = bayPilotRouteTransition(fromKey, toKey, isPop = false, reducedMotion = false)
            val pop = bayPilotRouteTransition(toKey, fromKey, isPop = true, reducedMotion = false)
            val reduced = bayPilotRouteTransition(fromKey, toKey, isPop = false, reducedMotion = true)
            assertTrue("Expected forward ContentTransform for $fromKey -> $toKey", forward.targetContentEnter != reduced.targetContentEnter)
            assertTrue("Expected pop ContentTransform for $toKey -> $fromKey", pop.targetContentEnter != reduced.targetContentEnter)
        }
        val adminExpand = bayPilotAdminTabTransform(0, 4, reducedMotion = false)
        val adminBack = bayPilotAdminTabTransform(4, 0, reducedMotion = false)
        val adminReduced = bayPilotAdminTabTransform(0, 4, reducedMotion = true)
        assertTrue(adminExpand.targetContentEnter != adminReduced.targetContentEnter)
        assertTrue(adminBack.targetContentEnter != adminReduced.targetContentEnter)
    }

    @Test
    fun qrLaserScanner_mountsInsideComposeHierarchyCleanly() {
        composeRule.setContent {
            ParkSmartTheme {
                BayPilotQrLaserScanner(active = true, modifier = Modifier.height(120.dp).fillMaxWidth())
            }
        }
        composeRule.mainClock.advanceTimeBy(300L)
        composeRule.waitForIdle()
    }
}
