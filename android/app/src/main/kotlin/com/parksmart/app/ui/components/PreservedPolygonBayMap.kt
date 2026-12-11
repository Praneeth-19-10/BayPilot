package com.parksmart.app.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import com.parksmart.app.ui.theme.ParkSmartMotion
import com.parksmart.app.ui.theme.rememberLifecycleActive
import com.parksmart.app.ui.theme.rememberReducedMotionEnabled
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.wrapContentSize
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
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
import com.parksmart.app.data.model.SlotState
import com.parksmart.app.ui.theme.ParkingRefTokens
import com.parksmart.app.ui.theme.TabularNumberStyle
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Pure viewport projection result mapping normalized `[0..1]` quadrilaterals onto exact
 * aspect-ratio-preserving pixel coordinates without grid rearrangement or stretching.
 */
data class PreservedPolygonFit(
    val offsetXPx: Float,
    val offsetYPx: Float,
    val fitWidthPx: Float,
    val fitHeightPx: Float
)

fun computePreservedPolygonFit(
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    sourceAspectRatio: Float,
    paddingPx: Float = 16f
): PreservedPolygonFit {
    val usableW = max(1f, viewportWidthPx - paddingPx * 2f)
    val usableH = max(1f, viewportHeightPx - paddingPx * 2f)
    val aspect = sourceAspectRatio.coerceIn(0.45f, 2.50f)
    val fitW: Float
    val fitH: Float
    if (usableW / usableH > aspect) {
        fitH = usableH
        fitW = fitH * aspect
    } else {
        fitW = usableW
        fitH = fitW / aspect
    }
    return PreservedPolygonFit(
        offsetXPx = (viewportWidthPx - fitW) / 2f,
        offsetYPx = (viewportHeightPx - fitH) / 2f,
        fitWidthPx = max(1f, fitW),
        fitHeightPx = max(1f, fitH)
    )
}

/**
 * Compute dominant orientation angle (degrees) and centroid-inscribed dimensions for a polygon
 * in rendered pixel space so car silhouettes align with manually drawn stall angles.
 */
internal fun estimatePolygonOrientationAndSpan(
    polyNorm: List<List<Double>>,
    fitWidthPx: Float,
    fitHeightPx: Float
): Triple<Float, Float, Float> {
    if (polyNorm.size < 3) return Triple(0f, 36f, 54f)
    val pts = polyNorm.map { Offset((it[0].toFloat() * fitWidthPx), (it[1].toFloat() * fitHeightPx)) }
    val minX = pts.minOf { it.x }
    val maxX = pts.maxOf { it.x }
    val minY = pts.minOf { it.y }
    val maxY = pts.maxOf { it.y }
    val bboxW = max(20f, maxX - minX)
    val bboxH = max(20f, maxY - minY)

    var bestLen = 0f
    var bestAngle = 0f
    for (i in pts.indices) {
        val a = pts[i]
        val b = pts[(i + 1) % pts.size]
        val dx = b.x - a.x
        val dy = b.y - a.y
        val len = hypot(dx, dy)
        if (len > bestLen) {
            bestLen = len
            bestAngle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
        }
    }
    // OccupiedVehicleSilhouette(horizontalOrientation=false) has vertical major axis (-90/90 deg)
    val rotDeg = bestAngle - 90f
    return Triple(rotDeg, bboxW, bboxH)
}

/**
 * Geometry-preserving parking BayMap renderer for manually mapped quadrilaterals.
 * Preserves actual positions, dimensions, and angles without rearranging bays into an artificial grid.
 */
@Composable
fun PreservedPolygonBayMap(
    items: List<FacilityLayoutBayItem>,
    sourceAspectRatio: Float,
    selectedBayKey: String?,
    onBayClick: (FacilityLayoutBayItem) -> Unit,
    modifier: Modifier = Modifier,
    backgroundBitmap: Bitmap? = null,
    showTrackingBadges: Boolean = true,
    showBayTypes: Boolean = true
) {
    val scopeKey = items.firstOrNull()?.bayKey
    var zoomScale by remember(scopeKey) { mutableFloatStateOf(1f) }
    var panOffset by remember(scopeKey) { mutableStateOf(Offset.Zero) }
    val currentZoom by rememberUpdatedState(zoomScale)
    val currentPan by rememberUpdatedState(panOffset)
    val currentItems by rememberUpdatedState(items)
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
                .pointerInput(scopeKey) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextZoom = (zoomScale * zoom).coerceIn(1f, 3.5f)
                        val maxPanX = (size.width * (nextZoom - 1f)) / 2f + 48f
                        val maxPanY = (size.height * (nextZoom - 1f)) / 2f + 48f
                        zoomScale = nextZoom
                        panOffset = if (nextZoom <= 1.01f) {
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
            val padPx = with(density) { if (backgroundBitmap != null) 4.dp.toPx() else 12.dp.toPx() }
            val fit = remember(viewW, viewH, sourceAspectRatio, padPx) {
                computePreservedPolygonFit(viewW, viewH, sourceAspectRatio, padPx)
            }
            val currentFit by rememberUpdatedState(fit)

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = zoomScale
                        scaleY = zoomScale
                        translationX = panOffset.x
                        translationY = panOffset.y
                    }
                    .pointerInput(scopeKey, items.size) {
                        detectTapGestures { tap ->
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            val contentX = ((tap.x - w / 2f - currentPan.x) / currentZoom) + w / 2f
                            val contentY = ((tap.y - h / 2f - currentPan.y) / currentZoom) + h / 2f
                            val normX = ((contentX - currentFit.offsetXPx) / currentFit.fitWidthPx).toDouble()
                            val normY = ((contentY - currentFit.offsetYPx) / currentFit.fitHeightPx).toDouble()
                            val hit = currentItems.firstOrNull { bay ->
                                val poly = bay.polygonNorm
                                poly != null && poly.size >= 3 && pointInNormalizedPolygon(normX, normY, poly)
                            }
                            if (hit != null) onBayClick(hit)
                        }
                    }
            ) {
                if (backgroundBitmap != null) {
                    Image(
                        bitmap = backgroundBitmap.asImageBitmap(),
                        contentDescription = "Selected Video Frame Map Preview",
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier
                            .offset { IntOffset(fit.offsetXPx.roundToInt(), fit.offsetYPx.roundToInt()) }
                            .size(
                                width = with(density) { fit.fitWidthPx.toDp() },
                                height = with(density) { fit.fitHeightPx.toDp() }
                            )
                    )
                }

                val reducedMotion = rememberReducedMotionEnabled()
                val lifecycleActive = rememberLifecycleActive()
                val selGlowAlpha = if (!selectedBayKey.isNullOrBlank() && lifecycleActive && !reducedMotion) {
                    val glowTransition = rememberInfiniteTransition(label = "SelectedPolyGlow")
                    val alpha by glowTransition.animateFloat(
                        initialValue = 0.24f,
                        targetValue = 0.48f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(1200, easing = ParkSmartMotion.FuturisticEase),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "SelectedPolyGlowAlpha"
                    )
                    alpha
                } else {
                    0.34f
                }

                Canvas(modifier = Modifier.fillMaxSize()) {
                    if (backgroundBitmap == null) {
                        drawRect(
                            color = ParkingRefTokens.BayMapCardSurface.copy(alpha = 0.72f),
                            topLeft = Offset(fit.offsetXPx, fit.offsetYPx),
                            size = Size(fit.fitWidthPx, fit.fitHeightPx)
                        )
                        drawRect(
                            color = ParkingRefTokens.SubtleBorder.copy(alpha = 0.25f),
                            topLeft = Offset(fit.offsetXPx, fit.offsetYPx),
                            size = Size(fit.fitWidthPx, fit.fitHeightPx),
                            style = Stroke(width = 1.4f)
                        )
                    }

                    items.forEach { item ->
                        val poly = item.polygonNorm ?: return@forEach
                        if (poly.size < 3) return@forEach
                        val isSel = item.bayKey == selectedBayKey
                        val strokeCol = when {
                            isSel -> ParkingRefTokens.SelectedGold
                            item.pendingConfirmation && item.state != SlotState.OCCUPIED -> ParkingRefTokens.UnknownAmber
                            item.state == SlotState.AVAILABLE -> ParkingRefTokens.AvailableGreen
                            item.state == SlotState.OCCUPIED -> ParkingRefTokens.OccupiedRed
                            item.state == SlotState.RESERVED -> ParkingRefTokens.ReservedAmber
                            item.state == SlotState.MAINTENANCE -> ParkingRefTokens.MaintenanceGrey
                            else -> ParkingRefTokens.UnknownAmber
                        }
                        val fillAlpha = when {
                            isSel -> selGlowAlpha
                            backgroundBitmap != null -> 0.24f
                            else -> 0.20f
                        }
                        val path = Path().apply {
                            poly.forEachIndexed { idx, pt ->
                                val px = fit.offsetXPx + pt[0].toFloat() * fit.fitWidthPx
                                val py = fit.offsetYPx + pt[1].toFloat() * fit.fitHeightPx
                                if (idx == 0) moveTo(px, py) else lineTo(px, py)
                            }
                            close()
                        }
                        drawPath(path = path, color = strokeCol.copy(alpha = fillAlpha))
                        drawPath(
                            path = path,
                            color = strokeCol,
                            style = Stroke(
                                width = (if (isSel) 4.4f else 2.6f) / zoomScale.coerceAtLeast(1f),
                                join = StrokeJoin.Round
                            )
                        )
                    }
                }

                // Centroid overlay per manually mapped quadrilateral (IDs, types, occupied car silhouettes)
                items.forEach { item ->
                    val poly = item.polygonNorm ?: return@forEach
                    if (poly.size < 3) return@forEach
                    val cxPx = fit.offsetXPx + (poly.sumOf { it[0] } / poly.size).toFloat() * fit.fitWidthPx
                    val cyPx = fit.offsetYPx + (poly.sumOf { it[1] } / poly.size).toFloat() * fit.fitHeightPx
                    val (rotDeg, spanW, spanH) = estimatePolygonOrientationAndSpan(
                        polyNorm = poly,
                        fitWidthPx = fit.fitWidthPx,
                        fitHeightPx = fit.fitHeightPx
                    )
                    val boxW = spanW.coerceIn(40f, 180f)
                    val boxH = spanH.coerceIn(32f, 160f)
                    val leftPx = cxPx - boxW / 2f
                    val topPx = cyPx - boxH / 2f
                    val isSel = item.bayKey == selectedBayKey

                    val syntheticSlot = Slot(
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
                    val style = resolveSpatialBayStyle(
                        slot = syntheticSlot,
                        isSelected = isSel,
                        isRecommended = false
                    )

                    Box(
                        modifier = Modifier
                            .offset { IntOffset(leftPx.roundToInt(), topPx.roundToInt()) }
                            .size(
                                width = with(density) { boxW.toDp() },
                                height = with(density) { boxH.toDp() }
                            )
                            .semantics {
                                contentDescription = "Manual Bay ${item.slotCode} ${item.state.name}"
                            }
                            .clickable(role = Role.Button) { onBayClick(item) },
                        contentAlignment = Alignment.Center
                    ) {
                        AnimatedVisibility(
                            visible = item.state == SlotState.OCCUPIED,
                            enter = if (reducedMotion) fadeIn(tween(1)) else (fadeIn(tween(ParkSmartMotion.DurationNormal)) + scaleIn(initialScale = 0.56f, animationSpec = ParkSmartMotion.OccupancySpring)),
                            exit = if (reducedMotion) fadeOut(tween(1)) else (fadeOut(tween(180)) + scaleOut(targetScale = 0.56f)),
                            modifier = Modifier.align(Alignment.Center)
                        ) {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                val silSize = (maxOf(spanW, spanH) * 0.56f).coerceIn(38f, 92f)
                                Box(
                                    modifier = Modifier
                                        .size(
                                            width = with(density) { (silSize * 0.72f).toDp() },
                                            height = with(density) { silSize.toDp() }
                                        )
                                        .graphicsLayer { rotationZ = rotDeg },
                                    contentAlignment = Alignment.Center
                                ) {
                                    OccupiedVehicleSilhouette(
                                        horizontalOrientation = false,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                if (showTrackingBadges && !item.trackLabel.isNullOrBlank()) {
                                    val effSpanW = spanW * zoomScale.coerceAtLeast(1f)
                                    val includeSlot = effSpanW >= 120f && items.size <= 10
                                    val badgeText = formatCompactTrackBadgeLabel(
                                        trackLabel = item.trackLabel,
                                        slotCode = item.slotCode,
                                        isManualTrack = item.isManualTrack,
                                        includeSlotCode = includeSlot
                                    )
                                    val badgeScale = (1f / zoomScale.coerceAtLeast(1f).pow(0.35f)).coerceIn(0.65f, 1f)
                                    val fontSp = when {
                                        effSpanW < 70f -> 6.5f
                                        effSpanW < 110f -> 7.2f
                                        else -> 7.8f
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = if (item.isManualTrack) Color(0xEC0C4A6E) else ParkingRefTokens.BayMapCanvasBg.copy(alpha = 0.94f),
                                        border = BorderStroke(
                                            0.75.dp,
                                            if (item.isManualTrack) Color(0xFF38BDF8) else ParkingRefTokens.SelectedGold.copy(alpha = 0.72f)
                                        ),
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .wrapContentSize(unbounded = true)
                                            .graphicsLayer {
                                                scaleX = badgeScale
                                                scaleY = badgeScale
                                            }
                                    ) {
                                        Text(
                                            text = badgeText,
                                            style = TabularNumberStyle.copy(
                                                fontSize = fontSp.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (item.isManualTrack) Color(0xFF38BDF8) else ParkingRefTokens.SelectedGold
                                            ),
                                            softWrap = false,
                                            maxLines = 1,
                                            overflow = TextOverflow.Visible,
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }
                        }
                        if (item.state != SlotState.OCCUPIED) {
                            Surface(
                                modifier = Modifier.wrapContentSize(unbounded = true),
                                shape = RoundedCornerShape(6.dp),
                                color = ParkingRefTokens.BayMapCanvasBg.copy(alpha = if (backgroundBitmap != null) 0.80f else 0.74f),
                                border = if (isSel) BorderStroke(1.dp, ParkingRefTokens.SelectedGold) else null
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    val iconVec = when {
                                        item.state == SlotState.RESERVED -> Icons.AutoMirrored.Filled.EventNote
                                        item.state == SlotState.MAINTENANCE -> Icons.Default.Build
                                        item.state == SlotState.UNKNOWN -> Icons.Default.SensorsOff
                                        showBayTypes && item.bayType.equals("EV", true) -> Icons.Default.ElectricCar
                                        showBayTypes && item.bayType.equals("ACCESSIBLE", true) -> Icons.AutoMirrored.Filled.Accessible
                                        else -> null
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        if (iconVec != null) {
                                            Icon(
                                                imageVector = iconVec,
                                                contentDescription = null,
                                                tint = if (isSel) ParkingRefTokens.SelectedGold
                                                else if (item.state == SlotState.AVAILABLE) ParkingRefTokens.AvailableGreen
                                                else style.statusBadgeColor,
                                                modifier = Modifier.size(9.dp)
                                            )
                                        }
                                        Text(
                                            text = item.slotCode,
                                            style = TabularNumberStyle.copy(
                                                fontSize = if (spanW < 64f) 7.5.sp else 8.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (isSel) ParkingRefTokens.SelectedGold else Color.White
                                            ),
                                            textAlign = TextAlign.Center,
                                            softWrap = false,
                                            maxLines = 1,
                                            overflow = TextOverflow.Visible
                                        )
                                    }
                                    if (item.pendingConfirmation) {
                                        Text(
                                            text = item.pendingTrackLabel ?: "PEND",
                                            fontSize = 6.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = ParkingRefTokens.UnknownAmber,
                                            softWrap = false,
                                            maxLines = 1
                                        )
                                    } else if (showBayTypes && !item.bayType.equals("standard", true)) {
                                        Text(
                                            text = if (item.bayType.equals("accessible", true)) "ADA" else item.bayType.uppercase(),
                                            fontSize = 6.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color.White.copy(alpha = 0.85f),
                                            softWrap = false,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            IconButton(
                onClick = {
                    zoomScale = 1f
                    panOffset = Offset.Zero
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp)
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(ParkingRefTokens.SurfaceCard)
                    .border(1.dp, ParkingRefTokens.SubtleBorder, CircleShape)
            ) {
                Icon(
                    imageVector = Icons.Default.MyLocation,
                    contentDescription = "Reset Map Fit",
                    tint = ParkingRefTokens.PrimaryText,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
