package com.parksmart.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import com.parksmart.app.ui.theme.ParkSmartMotion
import com.parksmart.app.ui.theme.rememberReducedMotionEnabled
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Accessible
import androidx.compose.material.icons.automirrored.filled.EventNote
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ElectricCar
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.SensorsOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.parksmart.app.data.model.Slot
import com.parksmart.app.data.model.SlotGeometry
import com.parksmart.app.data.model.SlotState
import com.parksmart.app.ui.theme.ParkingRefTokens
import com.parksmart.app.ui.theme.TabularNumberStyle
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.wrapContentSize

/**
 * Unified data item representing an individual parking bay in the top-down architectural layout.
 * Built strictly from backend/AI-discovered geometry and occupancy without synthetic fabrication.
 */
data class FacilityLayoutBayItem(
    val bayKey: String,
    val slotCode: String,
    val bayType: String,
    val state: SlotState,
    val polygonNorm: List<List<Double>>? = null,
    val geometry: SlotGeometry? = null,
    val trackLabel: String? = null,
    val vehicleClass: String? = null,
    val occupancyConfidence: Double? = null,
    val isRecommended: Boolean = false,
    val pendingConfirmation: Boolean = false,
    val pendingTrackLabel: String? = null,
    val isManualTrack: Boolean = false
)

data class StructuredBayNode(
    val item: FacilityLayoutBayItem,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val facingDown: Boolean
)

data class StructuredAisleStrip(
    val y: Float,
    val height: Float
)

data class StructuredFacilityPlan(
    val nodes: List<StructuredBayNode>,
    val aisles: List<StructuredAisleStrip>,
    val canvasWidth: Float,
    val canvasHeight: Float
)

/**
 * Derive structured row-and-aisle top-down coordinates deterministically from real bay polygons.
 */
fun buildStructuredFacilityPlan(items: List<FacilityLayoutBayItem>): StructuredFacilityPlan {
    if (items.isEmpty()) {
        return StructuredFacilityPlan(emptyList(), emptyList(), 800f, 480f)
    }

    data class CentroidItem(val item: FacilityLayoutBayItem, val cx: Double, val cy: Double)
    val centroids = items.mapIndexed { idx, item ->
        val poly = item.polygonNorm
        val cx = when {
            !poly.isNullOrEmpty() -> poly.mapNotNull { it.getOrNull(0) }.average()
            item.geometry != null -> item.geometry.xPos + item.geometry.width * 0.5
            else -> idx.toDouble()
        }
        val cy = when {
            !poly.isNullOrEmpty() -> poly.mapNotNull { it.getOrNull(1) }.average()
            item.geometry != null -> item.geometry.yPos + item.geometry.height * 0.5
            else -> 0.5
        }
        CentroidItem(item, cx, cy)
    }

    // Group bays into visual horizontal rows strictly by vertical centroid separation
    val sortedByY = centroids.sortedBy { it.cy }
    val rawRows = mutableListOf<MutableList<CentroidItem>>()
    val rowGapThreshold = if (centroids.all { !it.item.polygonNorm.isNullOrEmpty() }) 0.085 else 45.0
    for (ci in sortedByY) {
        val lastRow = rawRows.lastOrNull()
        if (lastRow == null) {
            rawRows.add(mutableListOf(ci))
        } else {
            val rowMeanY = lastRow.map { it.cy }.average()
            if (abs(ci.cy - rowMeanY) > rowGapThreshold) {
                rawRows.add(mutableListOf(ci))
            } else {
                lastRow.add(ci)
            }
        }
    }

    // Sort bays left-to-right within each row strictly by camera X coordinate
    val sortedRows = rawRows.map { row -> row.sortedBy { it.cx } }
    val maxCols = max(4, sortedRows.maxOfOrNull { it.size } ?: 4)

    val bayW = 58f
    val bayH = 98f
    val bayGapX = 14f
    val rowGapSmall = 22f
    val aisleH = 78f
    val sidePad = 24f

    val rowWidth = maxCols * bayW + max(0, maxCols - 1) * bayGapX
    val canvasW = rowWidth + sidePad * 2f

    val nodes = mutableListOf<StructuredBayNode>()
    val aisles = mutableListOf<StructuredAisleStrip>()

    var curY = sidePad
    when (sortedRows.size) {
        1 -> {
            // Single row sitting above central driving lane
            val row = sortedRows[0]
            val thisRowW = row.size * bayW + max(0, row.size - 1) * bayGapX
            val startX = (canvasW - thisRowW) / 2f
            row.forEachIndexed { colIdx, ci ->
                nodes.add(
                    StructuredBayNode(
                        item = ci.item,
                        x = startX + colIdx * (bayW + bayGapX),
                        y = curY,
                        width = bayW,
                        height = bayH,
                        facingDown = true
                    )
                )
            }
            curY += bayH + 12f
            aisles.add(StructuredAisleStrip(y = curY, height = aisleH))
            curY += aisleH + sidePad
        }
        else -> {
            // Pair adjacent rows across driving aisles (2-row layout puts Row A above aisle, Row B below)
            sortedRows.forEachIndexed { rIdx, row ->
                val thisRowW = row.size * bayW + max(0, row.size - 1) * bayGapX
                val startX = (canvasW - thisRowW) / 2f
                val facingDown = (rIdx % 2 == 0)
                row.forEachIndexed { colIdx, ci ->
                    nodes.add(
                        StructuredBayNode(
                            item = ci.item,
                            x = startX + colIdx * (bayW + bayGapX),
                            y = curY,
                            width = bayW,
                            height = bayH,
                            facingDown = facingDown
                        )
                    )
                }
                curY += bayH
                if (rIdx < sortedRows.lastIndex) {
                    if (rIdx % 2 == 0) {
                        curY += 10f
                        aisles.add(StructuredAisleStrip(y = curY, height = aisleH))
                        curY += aisleH + 10f
                    } else {
                        curY += rowGapSmall
                    }
                }
            }
            curY += sidePad
        }
    }

    return StructuredFacilityPlan(
        nodes = nodes,
        aisles = aisles,
        canvasWidth = canvasW.coerceAtLeast(360f),
        canvasHeight = curY.coerceAtLeast(260f)
    )
}

/**
 * Top-down architectural parking facility map matching the dark rounded bay reference design.
 * Reused across both Admin `Review Parking Layout` and Customer `ParkingLayoutScreen`.
 */
@Composable
fun StructuredFacilityLayoutMap(
    items: List<FacilityLayoutBayItem>,
    selectedBayKey: String?,
    onBayClick: (FacilityLayoutBayItem) -> Unit,
    modifier: Modifier = Modifier,
    showTrackingBadges: Boolean = false
) {
    val plan = remember(items) { buildStructuredFacilityPlan(items) }
    val scopeKey = items.firstOrNull()?.bayKey
    var zoomScale by remember(scopeKey) { mutableFloatStateOf(1f) }
    var panOffset by remember(scopeKey) { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = ParkingRefTokens.BayMapCanvasBg,
        border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .pointerInput(plan) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val newZoom = (zoomScale * zoom).coerceIn(1f, 3.0f)
                        val maxPanX = (size.width * (newZoom - 1f)) / 2f + 48f
                        val maxPanY = (size.height * (newZoom - 1f)) / 2f + 48f
                        zoomScale = newZoom
                        panOffset = if (newZoom <= 1.01f) {
                            Offset.Zero
                        } else {
                            Offset(
                                x = (panOffset.x + pan.x).coerceIn(-maxPanX, maxPanX),
                                y = (panOffset.y + pan.y).coerceIn(-maxPanY, maxPanY)
                            )
                        }
                    }
                }
        ) {
            val viewW = with(density) { maxWidth.toPx() }
            val viewH = with(density) { maxHeight.toPx() }
            val padPx = with(density) { 12.dp.toPx() }
            val usableW = max(1f, viewW - padPx * 2f)
            val usableH = max(1f, viewH - padPx * 2f)
            val scale = min(usableW / plan.canvasWidth, usableH / plan.canvasHeight)
            val renderedW = plan.canvasWidth * scale
            val renderedH = plan.canvasHeight * scale
            val offsetX = (viewW - renderedW) / 2f
            val offsetY = (viewH - renderedH) / 2f

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = zoomScale
                        scaleY = zoomScale
                        translationX = panOffset.x
                        translationY = panOffset.y
                    }
            ) {
                // Driving aisle(s) with dashed center line and directional arrows
                Canvas(modifier = Modifier.fillMaxSize()) {
                    plan.aisles.forEach { aisle ->
                        val yTop = offsetY + aisle.y * scale
                        val aisleH = aisle.height * scale
                        val laneY = yTop + aisleH * 0.5f
                        val leftX = offsetX + 12f * scale
                        val rightX = offsetX + (plan.canvasWidth - 12f) * scale
                        val span = max(1f, rightX - leftX)

                        drawRect(
                            color = Color(0xFF0A0B0D),
                            topLeft = Offset(leftX, yTop),
                            size = Size(span, aisleH)
                        )
                        drawLine(
                            color = Color.White.copy(alpha = 0.24f),
                            start = Offset(leftX + 10f, laneY),
                            end = Offset(rightX - 10f, laneY),
                            strokeWidth = 2f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f)
                        )

                        listOf(0.24f, 0.76f).forEachIndexed { idx, frac ->
                            val cx = leftX + span * frac
                            val dir = if (idx == 0) 1f else -1f
                            val yOff = if (idx == 0) -aisleH * 0.18f else aisleH * 0.18f
                            val ay = laneY + yOff
                            drawLine(
                                color = Color.White.copy(alpha = 0.58f),
                                start = Offset(cx - 8f * dir, ay),
                                end = Offset(cx + 8f * dir, ay),
                                strokeWidth = 2f,
                                cap = StrokeCap.Round
                            )
                            val head = Path().apply {
                                moveTo(cx + 2f * dir, ay - 5f)
                                lineTo(cx + 8f * dir, ay)
                                lineTo(cx + 2f * dir, ay + 5f)
                            }
                            drawPath(
                                path = head,
                                color = Color.White.copy(alpha = 0.58f),
                                style = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                            )
                        }
                    }
                }

                // Individually aligned rounded rectangular bays matching the reference design
                plan.nodes.forEach { node ->
                    val bx = offsetX + node.x * scale
                    val by = offsetY + node.y * scale
                    val bw = max(18f, node.width * scale)
                    val bh = max(28f, node.height * scale)
                    StructuredFacilityBayCard(
                        item = node.item,
                        isSelected = node.item.bayKey == selectedBayKey,
                        leftPx = bx,
                        topPx = by,
                        widthPx = bw,
                        heightPx = bh,
                        facingDown = node.facingDown,
                        zoomScale = zoomScale,
                        showTrackingBadge = showTrackingBadges,
                        onClick = { onBayClick(node.item) }
                    )
                }
            }

            IconButton(
                onClick = {
                    zoomScale = 1f
                    panOffset = Offset.Zero
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp)
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(ParkingRefTokens.SurfaceCard)
                    .border(1.dp, ParkingRefTokens.SubtleBorder, CircleShape)
            ) {
                Icon(
                    imageVector = Icons.Default.MyLocation,
                    contentDescription = "Reset Map Fit",
                    tint = ParkingRefTokens.PrimaryText,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

@Composable
private fun StructuredFacilityBayCard(
    item: FacilityLayoutBayItem,
    isSelected: Boolean,
    leftPx: Float,
    topPx: Float,
    widthPx: Float,
    heightPx: Float,
    facingDown: Boolean,
    zoomScale: Float,
    showTrackingBadge: Boolean,
    onClick: () -> Unit
) {
    val density = LocalDensity.current
    val syntheticSlot = remember(item) {
        Slot(
            id = item.bayKey.hashCode(),
            floorId = 1,
            slotCode = item.slotCode,
            bayType = item.bayType,
            physicalStatus = when (item.state) {
                SlotState.OCCUPIED -> "OCCUPIED"
                SlotState.MAINTENANCE -> "MAINTENANCE"
                SlotState.UNKNOWN -> "UNKNOWN"
                else -> "AVAILABLE"
            },
            isReserved = item.state == SlotState.RESERVED
        )
    }
    val style = resolveSpatialBayStyle(
        slot = syntheticSlot,
        isSelected = isSelected,
        isRecommended = item.isRecommended && item.state == SlotState.AVAILABLE
    )
    val reducedMotion = rememberReducedMotionEnabled()
    val darkBgTarget = when {
        isSelected && item.state == SlotState.AVAILABLE -> Color(0xFF282210)
        item.pendingConfirmation && item.state != SlotState.OCCUPIED -> Color(0xFF332610)
        item.state == SlotState.AVAILABLE -> Color(0xFF12271B)
        item.state == SlotState.OCCUPIED -> Color(0xFF2A1417)
        item.state == SlotState.RESERVED -> Color(0xFF2A2112)
        item.state == SlotState.MAINTENANCE -> Color(0xFF202227)
        else -> Color(0xFF2B1F0F)
    }
    val darkBgColor by animateColorAsState(
        targetValue = darkBgTarget,
        animationSpec = tween(if (reducedMotion) 1 else ParkSmartMotion.DurationNormal, easing = ParkSmartMotion.FuturisticEase),
        label = "StructuredBg_${item.bayKey}"
    )
    val darkLabelColor = when {
        isSelected && item.state == SlotState.AVAILABLE -> Color.White
        item.pendingConfirmation && item.state != SlotState.OCCUPIED -> ParkingRefTokens.UnknownAmber
        item.state == SlotState.AVAILABLE -> Color.White
        item.state == SlotState.OCCUPIED -> Color.White
        item.state == SlotState.MAINTENANCE -> Color(0xFFD1D5DB)
        else -> style.labelColor
    }
    val borderTarget = when {
        isSelected -> ParkingRefTokens.SelectedGold
        item.pendingConfirmation && item.state != SlotState.OCCUPIED -> ParkingRefTokens.UnknownAmber
        else -> style.borderColor
    }
    val borderAnim by animateColorAsState(
        targetValue = borderTarget,
        animationSpec = tween(if (reducedMotion) 1 else ParkSmartMotion.DurationNormal, easing = ParkSmartMotion.FuturisticEase),
        label = "StructuredBorder_${item.bayKey}"
    )
    val borderStrokeWidth by animateDpAsState(
        targetValue = if (isSelected || item.pendingConfirmation) 2.2.dp else 1.4.dp,
        label = "StructuredStrokeW_${item.bayKey}"
    )
    val selectedScale by animateFloatAsState(
        targetValue = if (!reducedMotion && isSelected) 1.045f else 1f,
        animationSpec = ParkSmartMotion.CornerPopSpring,
        label = "StructuredSelectedScale_${item.bayKey}"
    )

    val shortCode = item.slotCode.substringAfter('-').ifBlank { item.slotCode }
    val widthDp = with(density) { widthPx.toDp() }
    val heightDp = with(density) { heightPx.toDp() }

    Surface(
        modifier = Modifier
            .offset { IntOffset(leftPx.roundToInt(), topPx.roundToInt()) }
            .size(width = widthDp, height = heightDp)
            .graphicsLayer {
                scaleX = selectedScale
                scaleY = selectedScale
            }
            .clip(RoundedCornerShape(8.dp))
            .semantics {
                val pendingSuffix = if (item.pendingConfirmation && item.state != SlotState.OCCUPIED) " PENDING" else ""
                contentDescription = "Bay ${item.slotCode} ${item.state.name}$pendingSuffix"
            }
            .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(8.dp),
        color = darkBgColor,
        border = BorderStroke(
            width = borderStrokeWidth,
            color = borderAnim
        )
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            AnimatedVisibility(
                visible = item.state == SlotState.OCCUPIED,
                enter = if (reducedMotion) fadeIn(tween(1)) else (fadeIn(tween(ParkSmartMotion.DurationNormal)) + scaleIn(initialScale = 0.56f, animationSpec = ParkSmartMotion.OccupancySpring) + slideInVertically(tween(ParkSmartMotion.DurationNormal)) { if (facingDown) -it / 3 else it / 3 }),
                exit = if (reducedMotion) fadeOut(tween(1)) else (fadeOut(tween(180)) + scaleOut(targetScale = 0.56f) + slideOutVertically(tween(180)) { if (facingDown) -it / 3 else it / 3 }),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    // Car silhouette strictly inside occupied bay, facing central aisle when row-paired
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(3.dp)
                            .graphicsLayer { rotationZ = if (facingDown) 180f else 0f }
                    ) {
                        OccupiedVehicleSilhouette(
                            horizontalOrientation = false,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    if (showTrackingBadge && !item.trackLabel.isNullOrBlank()) {
                        val effectiveW = widthPx * zoomScale.coerceAtLeast(1f)
                        val badgeText = formatCompactTrackBadgeLabel(
                            trackLabel = item.trackLabel,
                            slotCode = item.slotCode,
                            isManualTrack = item.isManualTrack,
                            includeSlotCode = false
                        )
                        val baseSp = when {
                            badgeText.length > 5 && effectiveW < 125f -> (effectiveW / 18.5f).coerceIn(5.0f, 6.5f)
                            effectiveW < 95f -> 6.5f
                            effectiveW < 130f -> 7.5f
                            else -> 8.2f
                        }
                        val hPadDp = if (badgeText.length > 5 && effectiveW < 125f) 2.dp else 4.dp
                        // Counter-scale badge slightly when pinched in so text never bloats over neighbors
                        val badgeScale = (1f / zoomScale.coerceAtLeast(1f).pow(0.32f)).coerceIn(0.68f, 1f)
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = if (item.isManualTrack) Color(0xEC0C4A6E) else ParkingRefTokens.BayMapCanvasBg.copy(alpha = 0.94f),
                            border = BorderStroke(
                                0.75.dp,
                                if (item.isManualTrack) Color(0xFF38BDF8) else ParkingRefTokens.SelectedGold.copy(alpha = 0.72f)
                            ),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 2.dp)
                                .wrapContentSize(unbounded = true)
                                .graphicsLayer {
                                    scaleX = badgeScale
                                    scaleY = badgeScale
                                }
                        ) {
                            Text(
                                text = badgeText,
                                style = TabularNumberStyle.copy(
                                    fontSize = baseSp.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (item.isManualTrack) Color(0xFF38BDF8) else ParkingRefTokens.SelectedGold
                                ),
                                softWrap = false,
                                maxLines = 1,
                                overflow = TextOverflow.Visible,
                                modifier = Modifier.padding(horizontal = hPadDp, vertical = 1.dp)
                            )
                        }
                    }
                }
            }
            if (item.state != SlotState.OCCUPIED) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    val bayIcon = when {
                        item.state == SlotState.RESERVED -> Icons.AutoMirrored.Filled.EventNote
                        item.state == SlotState.MAINTENANCE -> Icons.Default.Build
                        item.state == SlotState.UNKNOWN -> Icons.Default.SensorsOff
                        item.bayType.equals("EV", true) -> Icons.Default.ElectricCar
                        item.bayType.equals("ACCESSIBLE", true) -> Icons.AutoMirrored.Filled.Accessible
                        else -> null
                    }
                    if (bayIcon != null) {
                        Icon(
                            imageVector = bayIcon,
                            contentDescription = null,
                            tint = when {
                                isSelected -> ParkingRefTokens.SelectedGold
                                item.pendingConfirmation -> ParkingRefTokens.UnknownAmber
                                item.state == SlotState.AVAILABLE -> ParkingRefTokens.AvailableGreen
                                else -> style.statusBadgeColor
                            },
                            modifier = Modifier.size(if (widthPx < 54f) 10.dp else 12.dp)
                        )
                        Spacer(modifier = Modifier.height(1.dp))
                    }

                    Text(
                        text = shortCode,
                        style = TabularNumberStyle.copy(
                            fontSize = if (widthPx < 50f) 8.5.sp else 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = darkLabelColor
                        ),
                        textAlign = TextAlign.Center,
                        softWrap = false,
                        maxLines = 1,
                        overflow = TextOverflow.Visible
                    )

                    if (item.pendingConfirmation) {
                        Text(
                            text = item.pendingTrackLabel ?: "PEND",
                            style = TabularNumberStyle.copy(
                                fontSize = 7.sp,
                                fontWeight = FontWeight.Bold,
                                color = ParkingRefTokens.UnknownAmber
                            ),
                            maxLines = 1
                        )
                    } else if (isSelected && item.state == SlotState.AVAILABLE && heightPx >= 48f) {
                        Text(
                            text = "Sel",
                            fontSize = 7.sp,
                            fontWeight = FontWeight.Bold,
                            color = ParkingRefTokens.SelectedGold,
                            maxLines = 1
                        )
                    } else if (item.state == SlotState.UNKNOWN) {
                        Text(
                            text = "?",
                            style = TabularNumberStyle.copy(
                                fontSize = 8.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = style.statusBadgeColor
                            ),
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
