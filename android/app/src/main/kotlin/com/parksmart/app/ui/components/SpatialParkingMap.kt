package com.parksmart.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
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
import com.parksmart.app.data.model.FloorSpatialBounds
import com.parksmart.app.data.model.Slot
import com.parksmart.app.data.model.SlotState
import com.parksmart.app.ui.theme.ParkSmartMotion
import com.parksmart.app.ui.theme.ParkingRefTokens
import com.parksmart.app.ui.theme.TabularNumberStyle
import com.parksmart.app.ui.theme.bayPilotStaggerEntrance
import com.parksmart.app.ui.theme.rememberReducedMotionEnabled
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Projected pixel rectangle for a backend parking bay inside an available floor canvas.
 */
data class SpatialBayProjection(
    val slotId: Int,
    val slotCode: String,
    val leftPx: Float,
    val topPx: Float,
    val widthPx: Float,
    val heightPx: Float,
    val rotationDegrees: Float
)

data class SpatialCanvasFit(
    val scale: Float,
    val offsetXPx: Float,
    val offsetYPx: Float,
    val projectedBays: List<SpatialBayProjection>
)

data class NormalizedPolygonViewportFit(
    val offsetXPx: Float,
    val offsetYPx: Float,
    val fitWidthPx: Float,
    val fitHeightPx: Float,
    val sourceAspectRatio: Float
)

/**
 * Infer original camera video aspect ratio (`width / height`) from published slot geometry
 * paired with normalized polygon coordinates (`xPos + width/2 == canvasW * meanNormX`,
 * `yPos + height/2 == canvasH * meanNormY`). Falls back cleanly to 16:9 when unavailable.
 */
fun estimatePolygonSourceAspectRatio(slots: List<Slot>): Float {
    val ratios = slots.mapNotNull { slot ->
        val poly = slot.polygonCoordinates ?: return@mapNotNull null
        val geom = slot.geometry ?: return@mapNotNull null
        if (poly.size < 3) return@mapNotNull null
        val meanNx = poly.map { it[0] }.average()
        val meanNy = poly.map { it[1] }.average()
        if (meanNx <= 0.03 || meanNy <= 0.03) return@mapNotNull null
        val cx = geom.xPos + geom.width * 0.5
        val cy = geom.yPos + geom.height * 0.5
        if (cx <= 0.0 || cy <= 0.0) return@mapNotNull null
        val canvasWEst = cx / meanNx
        val canvasHEst = cy / meanNy
        if (canvasHEst <= 1.0) return@mapNotNull null
        (canvasWEst / canvasHEst).toFloat()
    }.filter { it.isFinite() && it in 0.40f..2.60f }.sorted()

    if (ratios.isEmpty()) return 16f / 9f
    return ratios[ratios.size / 2]
}

/**
 * Aspect-ratio-preserving projection mapping normalized `[0..1]` camera coordinates
 * centered inside the viewport without vertical or horizontal stretching.
 */
fun projectNormalizedFrameToViewport(
    slots: List<Slot>,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    paddingPx: Float = 22f,
    sourceAspectOverride: Float? = null
): NormalizedPolygonViewportFit {
    val usableW = max(1f, viewportWidthPx - paddingPx * 2f)
    val usableH = max(1f, viewportHeightPx - paddingPx * 2f)
    val srcAspect = (sourceAspectOverride ?: estimatePolygonSourceAspectRatio(slots)).coerceIn(0.45f, 2.50f)

    val fitW: Float
    val fitH: Float
    if (usableW / usableH > srcAspect) {
        fitH = usableH
        fitW = fitH * srcAspect
    } else {
        fitW = usableW
        fitH = fitW / srcAspect
    }
    val offsetX = (viewportWidthPx - fitW) / 2f
    val offsetY = (viewportHeightPx - fitH) / 2f
    return NormalizedPolygonViewportFit(
        offsetXPx = offsetX,
        offsetYPx = offsetY,
        fitWidthPx = max(1f, fitW),
        fitHeightPx = max(1f, fitH),
        sourceAspectRatio = srcAspect
    )
}

data class SpatialBayStyle(
    val bgColor: Color,
    val borderColor: Color,
    val labelColor: Color,
    val statusBadgeColor: Color,
    val bumperColor: Color,
    val shortLabel: String
)

val SelectedBayGold: Color = ParkingRefTokens.SelectedGold

/**
 * Pure projection mapping backend coordinates `(xPos, yPos, width, height, rotation)`
 * proportionally into any target viewport dimensions without inventing or distorting geometry.
 */
fun projectSlotsToViewport(
    slots: List<Slot>,
    bounds: FloorSpatialBounds,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    paddingPx: Float = 24f
): SpatialCanvasFit {
    val usableW = max(1f, viewportWidthPx - paddingPx * 2f)
    val usableH = max(1f, viewportHeightPx - paddingPx * 2f)

    val contentW = max(1f, bounds.contentWidth.toFloat())
    val contentH = max(1f, bounds.contentHeight.toFloat())
    val scale = min(usableW / contentW, usableH / contentH)

    val renderedW = contentW * scale
    val renderedH = contentH * scale
    val offsetX = (viewportWidthPx - renderedW) / 2f
    val offsetY = (viewportHeightPx - renderedH) / 2f

    val projections = slots.mapNotNull { slot ->
        val geom = slot.geometry ?: return@mapNotNull null
        SpatialBayProjection(
            slotId = slot.id,
            slotCode = slot.slotCode,
            leftPx = offsetX + ((geom.xPos - bounds.minX).toFloat() * scale),
            topPx = offsetY + ((geom.yPos - bounds.minY).toFloat() * scale),
            widthPx = max(2f, geom.width.toFloat() * scale),
            heightPx = max(2f, geom.height.toFloat() * scale),
            rotationDegrees = geom.rotation.toFloat()
        )
    }

    return SpatialCanvasFit(
        scale = scale,
        offsetXPx = offsetX,
        offsetYPx = offsetY,
        projectedBays = projections
    )
}

/**
 * Authoritative status color styling matching the reference parking map.
 * UNKNOWN is strictly neutral amber/offline styling and NEVER uses green.
 */
fun resolveSpatialBayStyle(
    slot: Slot,
    isSelected: Boolean,
    isRecommended: Boolean
): SpatialBayStyle {
    return when {
        isSelected && slot.state == SlotState.AVAILABLE -> SpatialBayStyle(
            bgColor = ParkingRefTokens.SelectedFill,
            borderColor = ParkingRefTokens.SelectedGold,
            labelColor = ParkingRefTokens.PrimaryText,
            statusBadgeColor = ParkingRefTokens.SelectedGold,
            bumperColor = ParkingRefTokens.SelectedGold,
            shortLabel = "SELECTED"
        )
        slot.state == SlotState.AVAILABLE -> SpatialBayStyle(
            bgColor = ParkingRefTokens.AvailableFill,
            borderColor = if (isRecommended) {
                ParkingRefTokens.AvailableRecommendedGreen
            } else {
                ParkingRefTokens.AvailableGreen
            },
            labelColor = ParkingRefTokens.PrimaryText,
            statusBadgeColor = ParkingRefTokens.AvailableGreen,
            bumperColor = ParkingRefTokens.AvailableGreen,
            shortLabel = "FREE"
        )
        slot.state == SlotState.OCCUPIED -> SpatialBayStyle(
            bgColor = ParkingRefTokens.OccupiedFill,
            borderColor = ParkingRefTokens.OccupiedRed,
            labelColor = ParkingRefTokens.PrimaryText,
            statusBadgeColor = ParkingRefTokens.OccupiedRed,
            bumperColor = ParkingRefTokens.OccupiedRed,
            shortLabel = "OCC"
        )
        slot.state == SlotState.RESERVED -> SpatialBayStyle(
            bgColor = ParkingRefTokens.ReservedFill,
            borderColor = ParkingRefTokens.ReservedAmber,
            labelColor = ParkingRefTokens.ReservedAmber,
            statusBadgeColor = ParkingRefTokens.ReservedAmber,
            bumperColor = ParkingRefTokens.ReservedAmber,
            shortLabel = "RESV"
        )
        slot.state == SlotState.MAINTENANCE -> SpatialBayStyle(
            bgColor = ParkingRefTokens.MaintenanceFill,
            borderColor = ParkingRefTokens.MaintenanceGrey,
            labelColor = ParkingRefTokens.SecondaryText,
            statusBadgeColor = ParkingRefTokens.MaintenanceGrey,
            bumperColor = ParkingRefTokens.MaintenanceGrey,
            shortLabel = "MAINT"
        )
        else -> {
            // SlotState.UNKNOWN -> neutral amber sensor-offline style, NEVER green
            SpatialBayStyle(
                bgColor = ParkingRefTokens.UnknownFill,
                borderColor = ParkingRefTokens.UnknownAmber,
                labelColor = ParkingRefTokens.UnknownAmber,
                statusBadgeColor = ParkingRefTokens.UnknownAmber,
                bumperColor = ParkingRefTokens.UnknownAmber,
                shortLabel = "UNK"
            )
        }
    }
}

@Composable
fun ParkingSpaceMap(
    slots: List<Slot>,
    bounds: FloorSpatialBounds,
    selectedSlotId: Int?,
    recommendedSlotId: Int?,
    onSlotClick: (Slot) -> Unit,
    modifier: Modifier = Modifier
) {
    SpatialParkingMap(
        slots = slots,
        bounds = bounds,
        selectedSlotId = selectedSlotId,
        recommendedSlotId = recommendedSlotId,
        onSlotClick = onSlotClick,
        modifier = modifier
    )
}

@Composable
fun SpatialParkingMap(
    slots: List<Slot>,
    bounds: FloorSpatialBounds,
    selectedSlotId: Int?,
    recommendedSlotId: Int?,
    onSlotClick: (Slot) -> Unit,
    modifier: Modifier = Modifier
) {
    val floorScopeKey = slots.firstOrNull()?.floorId
    val hasExplicitPolygons = remember(slots) {
        slots.isNotEmpty() && slots.all { (it.polygonCoordinates?.size ?: 0) >= 3 }
    }
    var showCameraPolygons by remember(floorScopeKey, hasExplicitPolygons) { mutableStateOf(hasExplicitPolygons) }
    var zoomScale by remember(bounds, floorScopeKey) { mutableFloatStateOf(1f) }
    var panOffset by remember(bounds, floorScopeKey) { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current
    val reducedMotion = rememberReducedMotionEnabled()
    val outlineDraw = remember(floorScopeKey, showCameraPolygons) { Animatable(if (reducedMotion) 1f else 0f) }
    LaunchedEffect(floorScopeKey, showCameraPolygons, reducedMotion) {
        if (reducedMotion) {
            outlineDraw.snapTo(1f)
        } else {
            outlineDraw.snapTo(0f)
            outlineDraw.animateTo(1f, tween(durationMillis = ParkSmartMotion.DurationSlow, easing = ParkSmartMotion.FuturisticEase))
        }
    }

    if (hasExplicitPolygons && !showCameraPolygons) {
        val facilityItems = remember(slots, recommendedSlotId) {
            slots.map { s ->
                FacilityLayoutBayItem(
                    bayKey = s.id.toString(),
                    slotCode = s.slotCode,
                    bayType = s.bayType,
                    state = s.state,
                    polygonNorm = s.polygonCoordinates,
                    geometry = s.geometry,
                    isRecommended = recommendedSlotId == s.id
                )
            }
        }
        Box(modifier = modifier.fillMaxWidth()) {
            StructuredFacilityLayoutMap(
                items = facilityItems,
                selectedBayKey = selectedSlotId?.toString(),
                onBayClick = { item ->
                    val hit = slots.firstOrNull { it.id.toString() == item.bayKey }
                    if (hit != null) onSlotClick(hit)
                },
                showTrackingBadges = false,
                modifier = Modifier.fillMaxSize()
            )
            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
                    .clip(CircleShape)
                    .clickable { showCameraPolygons = true },
                shape = CircleShape,
                color = ParkingRefTokens.SurfaceCard.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
            ) {
                Text(
                    text = "Exact Layout",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ParkingRefTokens.SecondaryText,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }
        return
    }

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
                .pointerInput(bounds, floorScopeKey) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val newZoom = (zoomScale * zoom).coerceIn(1f, 3.0f)
                        val maxPanX = (size.width * (newZoom - 1f)) / 2f + 56f
                        val maxPanY = (size.height * (newZoom - 1f)) / 2f + 56f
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
            val widthPx = with(density) { maxWidth.toPx() }
            val heightPx = with(density) { maxHeight.toPx() }
            val paddingPx = with(density) { 18.dp.toPx() }

            val fit = remember(slots, bounds, widthPx, heightPx, paddingPx) {
                projectSlotsToViewport(
                    slots = slots,
                    bounds = bounds,
                    viewportWidthPx = widthPx,
                    viewportHeightPx = heightPx,
                    paddingPx = paddingPx
                )
            }
            val slotById = remember(slots) { slots.associateBy { it.id } }
            val polyFit = remember(slots, widthPx, heightPx) {
                projectNormalizedFrameToViewport(
                    slots = slots,
                    viewportWidthPx = widthPx,
                    viewportHeightPx = heightPx,
                    paddingPx = 18f
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = zoomScale
                        scaleY = zoomScale
                        translationX = panOffset.x
                        translationY = panOffset.y
                    }
                    .let { baseMod ->
                        if (hasExplicitPolygons) {
                            baseMod.pointerInput(slots, polyFit, zoomScale, panOffset) {
                                detectTapGestures { tap ->
                                    val normX = ((tap.x - polyFit.offsetXPx) / polyFit.fitWidthPx).toDouble()
                                    val normY = ((tap.y - polyFit.offsetYPx) / polyFit.fitHeightPx).toDouble()
                                    val hit = slots.firstOrNull { slot ->
                                        val poly = slot.polygonCoordinates
                                        poly != null && poly.size >= 3 && pointInNormalizedPolygon(normX, normY, poly)
                                    }
                                    if (hit != null) onSlotClick(hit)
                                }
                            }
                        } else {
                            baseMod
                        }
                    }
            ) {
                if (hasExplicitPolygons) {
                    // Render perspective-accurate polygons preserving exact source video aspect ratio
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawRect(
                            color = ParkingRefTokens.BayMapCardSurface,
                            topLeft = Offset(polyFit.offsetXPx, polyFit.offsetYPx),
                            size = Size(polyFit.fitWidthPx, polyFit.fitHeightPx)
                        )
                        drawRect(
                            color = ParkingRefTokens.SubtleBorder.copy(alpha = 0.7f),
                            topLeft = Offset(polyFit.offsetXPx, polyFit.offsetYPx),
                            size = Size(polyFit.fitWidthPx, polyFit.fitHeightPx),
                            style = Stroke(width = 1.5f)
                        )
                        slots.forEach { slot ->
                            val poly = slot.polygonCoordinates
                            if (poly != null && poly.size >= 3) {
                                val style = resolveSpatialBayStyle(
                                    slot = slot,
                                    isSelected = selectedSlotId == slot.id,
                                    isRecommended = recommendedSlotId == slot.id && slot.state == SlotState.AVAILABLE
                                )
                                val path = Path().apply {
                                    poly.forEachIndexed { idx, pt ->
                                        val px = polyFit.offsetXPx + (pt[0].toFloat() * polyFit.fitWidthPx)
                                        val py = polyFit.offsetYPx + (pt[1].toFloat() * polyFit.fitHeightPx)
                                        if (idx == 0) moveTo(px, py) else lineTo(px, py)
                                    }
                                    close()
                                }
                                drawPath(path = path, color = style.bgColor.copy(alpha = style.bgColor.alpha * outlineDraw.value))
                                if (outlineDraw.value >= 0.99f) {
                                    drawPath(
                                        path = path,
                                        color = style.borderColor,
                                        style = Stroke(width = if (selectedSlotId == slot.id) 5f else 2.6f, join = StrokeJoin.Round)
                                    )
                                } else {
                                    val measure = PathMeasure().apply { setPath(path, false) }
                                    val partialPath = Path()
                                    measure.getSegment(0f, measure.length * outlineDraw.value, partialPath, true)
                                    drawPath(
                                        path = partialPath,
                                        color = style.borderColor,
                                        style = Stroke(width = if (selectedSlotId == slot.id) 5f else 2.6f, join = StrokeJoin.Round)
                                    )
                                }
                            }
                        }
                    }
                    // Center labels / car icons inside projected polygon centroids
                    slots.forEach { slot ->
                        val poly = slot.polygonCoordinates
                        if (poly != null && poly.size >= 3) {
                            val minX = poly.minOf { polyFit.offsetXPx + it[0].toFloat() * polyFit.fitWidthPx }
                            val maxX = poly.maxOf { polyFit.offsetXPx + it[0].toFloat() * polyFit.fitWidthPx }
                            val minY = poly.minOf { polyFit.offsetYPx + it[1].toFloat() * polyFit.fitHeightPx }
                            val maxY = poly.maxOf { polyFit.offsetYPx + it[1].toFloat() * polyFit.fitHeightPx }
                            val bw = max(24f, maxX - minX)
                            val bh = max(24f, maxY - minY)
                            val isSelected = selectedSlotId == slot.id
                            val style = resolveSpatialBayStyle(
                                slot = slot,
                                isSelected = isSelected,
                                isRecommended = recommendedSlotId == slot.id && slot.state == SlotState.AVAILABLE
                            )
                            Box(
                                modifier = Modifier
                                    .offset { IntOffset(minX.roundToInt(), minY.roundToInt()) }
                                    .size(
                                        width = with(density) { bw.toDp() },
                                        height = with(density) { bh.toDp() }
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                PolygonBayOverlayContent(
                                    slot = slot,
                                    isSelected = isSelected,
                                    style = style,
                                    horizontalStall = bw > bh * 1.15f
                                )
                            }
                        }
                    }
                } else {
                    // Driving aisle lanes rendered strictly from detected backend Y-gaps
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        for (aisle in bounds.aisleBands) {
                            val yTop = fit.offsetYPx + ((aisle.yStart - bounds.minY).toFloat() * fit.scale)
                            val aisleH = aisle.height.toFloat() * fit.scale
                            val laneY = yTop + aisleH / 2f
                            val leftX = fit.offsetXPx
                            val rightX = fit.offsetXPx + (bounds.contentWidth.toFloat() * fit.scale)
                            val span = max(1f, rightX - leftX)

                            drawRect(
                                color = Color(0xFF0A0B0D),
                                topLeft = Offset(leftX, yTop + 4f),
                                size = Size(width = span, height = max(1f, aisleH - 8f))
                            )
                            drawLine(
                                color = Color.White.copy(alpha = 0.24f),
                                start = Offset(leftX + 10f, laneY),
                                end = Offset(rightX - 10f, laneY),
                                strokeWidth = 2f,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f)
                            )
                            // Minimalist directional arrows in the driving lane
                            listOf(0.22f, 0.78f).forEachIndexed { idx, frac ->
                                val cx = leftX + span * frac
                                val dir = if (idx == 0) 1f else -1f
                                val yOff = if (idx == 0) -aisleH * 0.16f else aisleH * 0.16f
                                val ay = laneY + yOff
                                drawLine(
                                    color = Color.White.copy(alpha = 0.6f),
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
                                    color = Color.White.copy(alpha = 0.6f),
                                    style = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                                )
                            }
                        }
                    }

                    // Render every parking bay strictly at projected backend geometry and rotation
                    fit.projectedBays.forEachIndexed { index, proj ->
                        val slot = slotById[proj.slotId] ?: return@forEachIndexed
                        val isSelected = selectedSlotId == slot.id
                        val isRecommended = recommendedSlotId == slot.id && slot.state == SlotState.AVAILABLE

                        ParkingBay(
                            slot = slot,
                            proj = proj,
                            isSelected = isSelected,
                            isRecommended = isRecommended,
                            onClick = { onSlotClick(slot) },
                            modifier = Modifier.bayPilotStaggerEntrance(
                                index = index,
                                stepDelayMs = 16,
                                slidePx = 8f
                            )
                        )
                    }
                }
            }

            // Top-left toggle back to structured Facility Map when inspecting Camera Polygons
            if (hasExplicitPolygons) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                        .clip(CircleShape)
                        .clickable { showCameraPolygons = false },
                    shape = CircleShape,
                    color = ParkingRefTokens.PrimaryActionBg,
                    border = BorderStroke(1.dp, ParkingRefTokens.PrimaryActionFg.copy(alpha = 0.25f))
                ) {
                    Text(
                        text = "Grid Layout",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ParkingRefTokens.PrimaryActionFg,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            // Bottom-right circular Fit/Reset control matching the left reference screen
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
fun ParkingBay(
    slot: Slot,
    proj: SpatialBayProjection,
    isSelected: Boolean,
    isRecommended: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val style = resolveSpatialBayStyle(slot, isSelected, isRecommended)
    val borderAnim by animateColorAsState(
        targetValue = style.borderColor,
        label = "SpatialBorder_${slot.id}"
    )
    val selectionPop by animateFloatAsState(
        targetValue = if (isSelected) 1.07f else 1f,
        animationSpec = ParkSmartMotion.CornerPopSpring,
        label = "BayPop_${slot.id}"
    )
    val widthDp = with(density) { proj.widthPx.toDp() }
    val heightDp = with(density) { proj.heightPx.toDp() }
    val shortCode = slot.slotCode.substringAfter('-').ifBlank { slot.slotCode }
    val horizontalStall = proj.widthPx > proj.heightPx * 1.15f

    Surface(
        modifier = modifier
            .offset { IntOffset(proj.leftPx.roundToInt(), proj.topPx.roundToInt()) }
            .size(width = widthDp, height = heightDp)
            .graphicsLayer {
                rotationZ = proj.rotationDegrees
                scaleX = selectionPop
                scaleY = selectionPop
            }
            .clip(RoundedCornerShape(6.dp))
            .semantics {
                contentDescription = "Bay ${slot.slotCode} ${slot.state.name}"
            }
            .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(6.dp),
        color = style.bgColor,
        border = BorderStroke(
            width = if (isSelected) 2.4.dp else 1.25.dp,
            color = borderAnim
        )
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            AnimatedVisibility(
                visible = slot.state == SlotState.OCCUPIED,
                enter = scaleIn(initialScale = 0.78f, animationSpec = ParkSmartMotion.SnappySpring) + fadeIn(tween(220)),
                exit = scaleOut(targetScale = 0.72f, animationSpec = tween(200)) + fadeOut(tween(180))
            ) {
                // Clean, realistic silver-graphite overhead car silhouette matching reference
                OccupiedVehicleSilhouette(
                    horizontalOrientation = horizontalStall,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(3.dp)
                )
            }
            if (slot.state != SlotState.OCCUPIED) {
                // Counter-rotate internal label so text remains upright even on 180-deg bays
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(2.dp)
                        .graphicsLayer { rotationZ = -proj.rotationDegrees },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    val bayIcon = when {
                        slot.state == SlotState.RESERVED -> Icons.AutoMirrored.Filled.EventNote
                        slot.state == SlotState.MAINTENANCE -> Icons.Default.Build
                        slot.state == SlotState.UNKNOWN -> Icons.Default.SensorsOff
                        slot.bayType.equals("EV", true) -> Icons.Default.ElectricCar
                        slot.bayType.equals("ACCESSIBLE", true) -> Icons.AutoMirrored.Filled.Accessible
                        else -> null
                    }
                    if (bayIcon != null) {
                        Icon(
                            imageVector = bayIcon,
                            contentDescription = null,
                            tint = when {
                                isSelected -> ParkingRefTokens.SelectedGold
                                slot.state == SlotState.AVAILABLE -> ParkingRefTokens.AvailableGreen
                                else -> style.statusBadgeColor
                            },
                            modifier = Modifier.size(10.dp)
                        )
                        Spacer(modifier = Modifier.height(1.dp))
                    }

                    Text(
                        text = shortCode,
                        style = TabularNumberStyle.copy(
                            fontSize = if (proj.widthPx < 48f) 8.sp else 9.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = style.labelColor
                        ),
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Clip
                    )

                    if (isSelected && slot.state == SlotState.AVAILABLE && proj.heightPx >= 28f) {
                        Text(
                            text = "SEL",
                            fontSize = if (proj.widthPx < 130f) 6.sp else 7.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = ParkingRefTokens.SelectedGold,
                            softWrap = false,
                            maxLines = 1
                        )
                    } else if (slot.state == SlotState.UNKNOWN) {
                        Text(
                            text = "?",
                            style = TabularNumberStyle.copy(
                                fontSize = 8.sp,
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

@Composable
private fun PolygonBayOverlayContent(
    slot: Slot,
    isSelected: Boolean,
    style: SpatialBayStyle,
    horizontalStall: Boolean
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AnimatedVisibility(
            visible = slot.state == SlotState.OCCUPIED,
            enter = scaleIn(initialScale = 0.78f, animationSpec = ParkSmartMotion.SnappySpring) + fadeIn(tween(220)),
            exit = scaleOut(targetScale = 0.72f, animationSpec = tween(200)) + fadeOut(tween(180))
        ) {
            OccupiedVehicleSilhouette(
                horizontalOrientation = horizontalStall,
                modifier = Modifier
                    .fillMaxSize(0.74f)
                    .padding(4.dp)
            )
        }
        if (slot.state != SlotState.OCCUPIED) {
            Column(
                modifier = Modifier.padding(2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                val iconVec = when {
                    slot.state == SlotState.RESERVED -> Icons.AutoMirrored.Filled.EventNote
                    slot.state == SlotState.MAINTENANCE -> Icons.Default.Build
                    slot.state == SlotState.UNKNOWN -> Icons.Default.SensorsOff
                    slot.bayType.equals("EV", true) -> Icons.Default.ElectricCar
                    slot.bayType.equals("ACCESSIBLE", true) -> Icons.AutoMirrored.Filled.Accessible
                    else -> null
                }
                if (iconVec != null) {
                    Icon(
                        imageVector = iconVec,
                        contentDescription = null,
                        tint = when {
                            isSelected -> ParkingRefTokens.SelectedGold
                            slot.state == SlotState.AVAILABLE -> ParkingRefTokens.AvailableGreen
                            else -> style.statusBadgeColor
                        },
                        modifier = Modifier.size(10.dp)
                    )
                }
                Text(
                    text = slot.slotCode,
                    style = TabularNumberStyle.copy(
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = style.labelColor
                    ),
                    textAlign = TextAlign.Center,
                    maxLines = 1
                )
                when {
                    isSelected && slot.state == SlotState.AVAILABLE -> Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = ParkingRefTokens.SelectedGold.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = "SEL",
                            fontSize = 7.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = ParkingRefTokens.SelectedGold,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                    slot.state == SlotState.UNKNOWN -> Text(
                        text = "?",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = style.statusBadgeColor,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

internal fun pointInNormalizedPolygon(x: Double, y: Double, poly: List<List<Double>>): Boolean {
    var inside = false
    var j = poly.size - 1
    for (i in poly.indices) {
        val xi = poly[i].getOrNull(0) ?: 0.0
        val yi = poly[i].getOrNull(1) ?: 0.0
        val xj = poly[j].getOrNull(0) ?: 0.0
        val yj = poly[j].getOrNull(1) ?: 0.0
        val intersect = ((yi > y) != (yj > y)) &&
            (x < (xj - xi) * (y - yi) / ((yj - yi).let { if (kotlin.math.abs(it) < 1e-9) 1e-9 else it }) + xi)
        if (intersect) inside = !inside
        j = i
    }
    return inside
}

@Composable
internal fun OccupiedVehicleSilhouette(
    horizontalOrientation: Boolean,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (horizontalOrientation) {
            // Left/Right horizontal stall
            val carW = w * 0.78f
            val carH = h * 0.64f
            val left = (w - carW) / 2f
            val top = (h - carH) / 2f

            // Subtle underbody shadow
            drawRoundRect(
                color = ParkingRefTokens.VehicleShadow,
                topLeft = Offset(left - 1.5f, top + 1.5f),
                size = Size(carW + 3f, carH + 1f),
                cornerRadius = CornerRadius(carH * 0.34f, carH * 0.34f)
            )
            // Metallic car chassis
            drawRoundRect(
                color = ParkingRefTokens.VehicleBodyBase,
                topLeft = Offset(left, top),
                size = Size(carW, carH),
                cornerRadius = CornerRadius(carH * 0.34f, carH * 0.34f)
            )
            // Cabin / roof highlight
            drawRoundRect(
                color = ParkingRefTokens.VehicleBodyHighlight,
                topLeft = Offset(left + carW * 0.24f, top + carH * 0.14f),
                size = Size(carW * 0.44f, carH * 0.72f),
                cornerRadius = CornerRadius(carH * 0.22f, carH * 0.22f)
            )
            // Front windshield
            drawRoundRect(
                color = ParkingRefTokens.VehicleGlassDark,
                topLeft = Offset(left + carW * 0.64f, top + carH * 0.16f),
                size = Size(carW * 0.14f, carH * 0.68f),
                cornerRadius = CornerRadius(3f, 3f)
            )
            // Rear glass
            drawRoundRect(
                color = ParkingRefTokens.VehicleGlassDark,
                topLeft = Offset(left + carW * 0.15f, top + carH * 0.20f),
                size = Size(carW * 0.11f, carH * 0.60f),
                cornerRadius = CornerRadius(2.5f, 2.5f)
            )
        } else {
            // Standard vertical stall
            val carW = w * 0.66f
            val carH = h * 0.78f
            val left = (w - carW) / 2f
            val top = (h - carH) / 2f

            drawRoundRect(
                color = ParkingRefTokens.VehicleShadow,
                topLeft = Offset(left - 1.5f, top + 1.5f),
                size = Size(carW + 3f, carH + 1f),
                cornerRadius = CornerRadius(carW * 0.36f, carW * 0.36f)
            )
            drawRoundRect(
                color = ParkingRefTokens.VehicleBodyBase,
                topLeft = Offset(left, top),
                size = Size(carW, carH),
                cornerRadius = CornerRadius(carW * 0.36f, carW * 0.36f)
            )
            drawRoundRect(
                color = ParkingRefTokens.VehicleBodyHighlight,
                topLeft = Offset(left + carW * 0.14f, top + carH * 0.28f),
                size = Size(carW * 0.72f, carH * 0.44f),
                cornerRadius = CornerRadius(carW * 0.22f, carW * 0.22f)
            )
            // Front windshield (facing top stop-line)
            drawRoundRect(
                color = ParkingRefTokens.VehicleGlassDark,
                topLeft = Offset(left + carW * 0.16f, top + carH * 0.17f),
                size = Size(carW * 0.68f, carH * 0.16f),
                cornerRadius = CornerRadius(3f, 3f)
            )
            // Rear glass
            drawRoundRect(
                color = ParkingRefTokens.VehicleGlassDark,
                topLeft = Offset(left + carW * 0.20f, top + carH * 0.70f),
                size = Size(carW * 0.60f, carH * 0.13f),
                cornerRadius = CornerRadius(2.5f, 2.5f)
            )
        }
    }
}
