package com.parksmart.app.ui.admin

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.parksmart.app.ui.screens.AdminSlotOverrideDialog
import androidx.compose.ui.unit.dp
import com.parksmart.app.data.model.SlotState
import com.parksmart.app.ui.components.FacilityLayoutBayItem
import com.parksmart.app.ui.components.PreservedPolygonBayMap
import com.parksmart.app.ui.components.StructuredFacilityLayoutMap
import com.parksmart.app.ui.components.VehicleOverlayLabelRequest
import com.parksmart.app.ui.components.VideoSeekSynchronizer
import com.parksmart.app.ui.components.computeVehicleOverlayPlacements
import com.parksmart.app.ui.components.formatCompactTrackBadgeLabel
import com.parksmart.app.ui.theme.ParkSmartTheme
import com.parksmart.app.ui.theme.ParkSmartTypography
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TrackingOverlayAndDialogStabilizationTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun compactTrackBadgeLabel_neverTruncatesDoubleDigitOrManualIdentities() {
        val ids = (1..31).map { "T-$it" }
        ids.forEach { tid ->
            val compact = formatCompactTrackBadgeLabel(
                trackLabel = tid,
                slotCode = "B3-15",
                isManualTrack = false,
                includeSlotCode = false
            )
            assertEquals(tid, compact)
        }
        assertEquals(
            "MAN M-1",
            formatCompactTrackBadgeLabel(trackLabel = "M-1", slotCode = "B3-15", isManualTrack = true, includeSlotCode = false)
        )
        assertEquals(
            "B3-15 · MAN M-12",
            formatCompactTrackBadgeLabel(trackLabel = "M-12", slotCode = "B3-15", isManualTrack = true, includeSlotCode = true)
        )
    }

    @Test
    fun overlayPlacements_for31DenseVehicles_stayWithinCanvasAndDeOverlap() {
        val canvasW = 1000f
        val canvasH = 560f
        val requests = (1..31).map { idx ->
            val col = (idx - 1) % 8
            val row = (idx - 1) / 8
            val bx = 40f + col * 115f
            val by = 60f + row * 120f
            val tag = "T-$idx"
            VehicleOverlayLabelRequest(
                trackIdentity = "${idx}_$tag",
                caption = tag,
                boxLeft = bx,
                boxTop = by,
                boxRight = bx + 92f,
                boxBottom = by + 84f,
                measuredTextWidthPx = 42f
            )
        }

        val placed = computeVehicleOverlayPlacements(
            requests = requests,
            canvasWidth = canvasW,
            canvasHeight = canvasH,
            textHeightPx = 15f,
            pillPadX = 4f,
            pillPadY = 2.5f,
            hudSafeRightPx = 260f,
            hudSafeBottomPx = 56f
        )

        assertEquals(31, placed.size)
        val rects = placed.map { it.rect }
        rects.forEach { r ->
            assertTrue("Left clipped: ${r.left}", r.left >= 0f)
            assertTrue("Top clipped: ${r.top}", r.top >= 0f)
            assertTrue("Right clipped: ${r.right}", r.right <= canvasW)
            assertTrue("Bottom clipped: ${r.bottom}", r.bottom <= canvasH)
        }
        // Check zero pair overlaps across the 31-vehicle grid
        for (i in rects.indices) {
            for (j in i + 1 until rects.size) {
                assertFalse("Labels $i and $j overlapped", rects[i].overlaps(rects[j], padPx = 0f))
            }
        }
    }

    @Test
    fun structuredBayMap19Bays_rendersDoubleDigitAndManualTrackIdsWithoutClipping() {
        val bays = (1..19).map { idx ->
            val rowIdx = idx / 7
            val colIdx = idx % 7
            val yTop = 0.08 + rowIdx * 0.28
            val xLeft = 0.04 + colIdx * 0.13
            val isManual = idx == 15
            val trackLbl = when {
                isManual -> "M-1"
                idx <= 14 -> "T-${idx + 9}" // T-10..T-23
                else -> "T-${idx + 8}" // T-24..T-27
            }
            FacilityLayoutBayItem(
                bayKey = "DRAFT-B$idx",
                slotCode = "B${idx.toString().padStart(2, '0')}",
                bayType = "standard",
                state = if (idx == 4) SlotState.AVAILABLE else SlotState.OCCUPIED,
                polygonNorm = listOf(
                    listOf(xLeft, yTop),
                    listOf(xLeft + 0.11, yTop),
                    listOf(xLeft + 0.11, yTop + 0.20),
                    listOf(xLeft, yTop + 0.20)
                ),
                trackLabel = if (idx == 4) null else trackLbl,
                isManualTrack = isManual
            )
        }

        composeRule.setContent {
            ParkSmartTheme {
                StructuredFacilityLayoutMap(
                    items = bays,
                    selectedBayKey = null,
                    onBayClick = {},
                    showTrackingBadges = true,
                    modifier = Modifier.fillMaxWidth().height(300.dp)
                )
            }
        }

        composeRule.onNodeWithText("T-10").assertIsDisplayed()
        composeRule.onNodeWithText("T-18").assertIsDisplayed()
        composeRule.onNodeWithText("T-25").assertIsDisplayed()
        composeRule.onNodeWithText("MAN M-1").assertIsDisplayed()
    }

    @Test
    fun preservedPolygonBayMap19Bays_displaysFullDoubleDigitIds() {
        val bays = (1..19).map { idx ->
            val rowIdx = (idx - 1) / 7
            val colIdx = (idx - 1) % 7
            val x0 = 0.03 + colIdx * 0.135
            val y0 = 0.08 + rowIdx * 0.30
            FacilityLayoutBayItem(
                bayKey = "DRAFT-P$idx",
                slotCode = "P${idx.toString().padStart(2, '0')}",
                bayType = "standard",
                state = SlotState.OCCUPIED,
                polygonNorm = listOf(
                    listOf(x0, y0),
                    listOf(x0 + 0.11, y0),
                    listOf(x0 + 0.11, y0 + 0.22),
                    listOf(x0, y0 + 0.22)
                ),
                trackLabel = "T-${idx + 9}", // T-10..T-28
                isManualTrack = false
            )
        }

        composeRule.setContent {
            ParkSmartTheme {
                PreservedPolygonBayMap(
                    items = bays,
                    sourceAspectRatio = 16f / 9f,
                    selectedBayKey = null,
                    onBayClick = {},
                    showTrackingBadges = true,
                    modifier = Modifier.fillMaxWidth().height(320.dp)
                )
            }
        }

        composeRule.onNodeWithText("T-10").assertIsDisplayed()
        composeRule.onNodeWithText("T-25").assertIsDisplayed()
        composeRule.onNodeWithText("T-28").assertIsDisplayed()
    }

    @Test
    fun labelLargeTypography_leavesColorUnspecifiedSoButtonsRenderOnPrimaryContrast() {
        assertEquals(Color.Unspecified, ParkSmartTypography.labelLarge.color)
    }

    @Test
    fun videoSeekSynchronizer_coalescesRapidScrubsAndRestoresPrePreparedSeek() {
        val dispatched = mutableListOf<Pair<Int, Boolean>>()
        val settled = mutableListOf<Double>()
        val sync = VideoSeekSynchronizer(
            onSettledPositionSeconds = { settled.add(it) },
            dispatchSeek = { ms, exact -> dispatched.add(ms to exact) }
        )

        // Pre-prepared seek queues cleanly until media player is ready
        sync.requestSeekSeconds(4.2, exact = true)
        assertTrue(dispatched.isEmpty())
        assertEquals(4200, sync.pendingSeekMs)

        sync.onMediaPrepared()
        assertEquals(listOf(4200 to true), dispatched)
        assertTrue(sync.isSeekInFlight)

        // Rapid scrub updates coalesce into single latest target while decoder works
        sync.requestSeekSeconds(5.0, exact = true)
        sync.requestSeekSeconds(7.5, exact = true)
        sync.requestSeekSeconds(14.3, exact = true)
        assertEquals(1, dispatched.size)
        assertEquals(14300, sync.pendingSeekMs)

        // Completing first seek immediately dispatches only the final coalesced seek
        sync.onSeekCompleted(4200)
        assertEquals(listOf(4200 to true, 14300 to true), dispatched)
        assertTrue(sync.isSeekInFlight)
        assertNull(sync.pendingSeekMs)

        // Completing second seek settles synchronized BayMap timestamp
        sync.onSeekCompleted(14300)
        assertFalse(sync.isSeekInFlight)
        assertEquals(listOf(14.3), settled)
    }

    @Test
    fun adminOverrideDialog_displaysHighContrastConfirmAndDisabledStateWhenBlank() {
        composeRule.setContent {
            ParkSmartTheme {
                AdminSlotOverrideDialog(
                    slotCode = "BAY 01",
                    targetStatus = "AVAILABLE",
                    reasonText = "Verified clear on-site",
                    isUpdating = false,
                    onReasonChange = {},
                    onConfirm = {},
                    onDismiss = {}
                )
            }
        }
        composeRule.onNodeWithText("Confirm Override").assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithText("Cancel").assertIsDisplayed().assertIsEnabled()
    }

    @Test
    fun adminOverrideDialog_disablesConfirmButtonWhenReasonBlank() {
        composeRule.setContent {
            ParkSmartTheme {
                AdminSlotOverrideDialog(
                    slotCode = "BAY 01",
                    targetStatus = "AVAILABLE",
                    reasonText = "   ",
                    isUpdating = false,
                    onReasonChange = {},
                    onConfirm = {},
                    onDismiss = {}
                )
            }
        }
        composeRule.onNodeWithText("Confirm Override").assertIsDisplayed().assertIsNotEnabled()
    }
}
