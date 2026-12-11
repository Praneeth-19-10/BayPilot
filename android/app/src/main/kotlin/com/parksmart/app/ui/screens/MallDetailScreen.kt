package com.parksmart.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.graphicsLayer
import com.parksmart.app.ui.theme.BayPilotPulsingDot
import com.parksmart.app.ui.theme.ParkSmartMotion
import com.parksmart.app.ui.theme.bayPilotPressDepth
import com.parksmart.app.ui.theme.bayPilotSharedBounds
import com.parksmart.app.ui.theme.bayPilotSharedElement
import com.parksmart.app.ui.theme.bayPilotStaggerEntrance
import com.parksmart.app.ui.theme.rememberAnimatedIntCount
import com.parksmart.app.ui.theme.rememberReducedMotionEnabled
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LocalParking
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.parksmart.app.data.model.Mall
import com.parksmart.app.data.model.Vehicle
import com.parksmart.app.ui.components.FacilityMiniVectorThumbnail
import com.parksmart.app.ui.components.ParkSmartErrorState
import com.parksmart.app.ui.components.ParkSmartLoadingState
import com.parksmart.app.ui.theme.ParkingRefTokens
import com.parksmart.app.ui.theme.TabularNumberStyle
import com.parksmart.app.ui.viewmodel.MallDetailViewModel
import com.parksmart.app.ui.viewmodel.ViewModelFactory
import java.util.Locale

/**
 * Screen 1: Parking Discovery Map matching the visual reference.
 * Displays top vehicle selector, dark stylized navigation map with real coordinate pin,
 * verified availability & pricing summary sheet, and "Choose parking" CTA.
 */
@Composable
fun MallDetailScreen(
    mallId: Int,
    onBack: () -> Unit,
    onFloorSelected: (Int, Int) -> Unit, // mallId, floorId
    modifier: Modifier = Modifier,
    viewModel: MallDetailViewModel = viewModel(factory = ViewModelFactory.getInstance(LocalContext.current))
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(mallId) {
        viewModel.loadMall(mallId)
    }

    val mall = state.mall
    var showVehicleMenu by remember { mutableStateOf(false) }
    var sheetExpanded by remember { mutableStateOf(false) }
    var mapFocusZoom by remember { mutableFloatStateOf(1f) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ParkingRefTokens.MapCanvasBg)
    ) {
        when {
            state.isLoading && mall == null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding(),
                    contentAlignment = Alignment.Center
                ) {
                    ParkSmartLoadingState(message = "Loading facility discovery map...")
                }
            }

            state.errorMessage != null && mall == null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding(),
                    contentAlignment = Alignment.Center
                ) {
                    ParkSmartErrorState(
                        title = "Facility Unavailable",
                        message = state.errorMessage ?: "Could not load facility details",
                        onRetry = { viewModel.loadMall(mallId) }
                    )
                }
            }

            mall != null -> {
                val activeFloor = mall.floors.find { it.id == state.selectedFloorId } ?: mall.floors.firstOrNull()

                // 1. Stylized Dark Vector Navigation Map Canvas (full-bleed)
                DarkDiscoveryMapCanvas(
                    mall = mall,
                    focusZoom = mapFocusZoom,
                    modifier = Modifier.fillMaxSize()
                )

                // 2. Top Overlay Controls + Facility Headline
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(ParkingRefTokens.SurfaceCard.copy(alpha = 0.92f))
                                .border(1.dp, ParkingRefTokens.SubtleBorder, CircleShape)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = ParkingRefTokens.PrimaryText,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        // Vehicle selector pill matching top-right of reference Screen 1
                        Box {
                            Surface(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable(enabled = state.vehicles.isNotEmpty()) { showVehicleMenu = true },
                                shape = CircleShape,
                                color = ParkingRefTokens.SurfaceCard.copy(alpha = 0.94f),
                                border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DirectionsCar,
                                        contentDescription = null,
                                        tint = ParkingRefTokens.PrimaryText,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    val selectedVeh = state.selectedVehicle
                                    val vehLabel = when {
                                        selectedVeh == null -> "No vehicle saved"
                                        selectedVeh.model.isNotBlank() -> "Your vehicle · ${selectedVeh.model}"
                                        else -> "Your vehicle · ${selectedVeh.licensePlate}"
                                    }
                                    Text(
                                        text = vehLabel,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = ParkingRefTokens.PrimaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (state.vehicles.size > 1) {
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Icon(
                                            imageVector = Icons.Default.KeyboardArrowDown,
                                            contentDescription = "Select Vehicle",
                                            tint = ParkingRefTokens.SecondaryText,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }

                            if (state.vehicles.isNotEmpty()) {
                                DropdownMenu(
                                    expanded = showVehicleMenu,
                                    onDismissRequest = { showVehicleMenu = false },
                                    modifier = Modifier.background(ParkingRefTokens.SurfaceCard)
                                ) {
                                    state.vehicles.forEach { veh ->
                                        val isCurrent = veh.id == state.selectedVehicle?.id
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = formatVehicleMenuLabel(veh),
                                                    fontSize = 13.sp,
                                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                                    color = if (isCurrent) ParkingRefTokens.PureWhite else ParkingRefTokens.SecondaryText
                                                )
                                            },
                                            onClick = {
                                                showVehicleMenu = false
                                                viewModel.selectVehicle(veh.id)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = mall.city.ifBlank { "Bengaluru" },
                                fontSize = 12.5.sp,
                                color = ParkingRefTokens.SecondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.bayPilotStaggerEntrance(index = 0)
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = mall.name,
                                fontSize = 23.sp,
                                lineHeight = 28.sp,
                                fontWeight = FontWeight.Bold,
                                color = ParkingRefTokens.PrimaryText,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.bayPilotSharedElement("baypilot_mall_title_${mall.id}")
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.DirectionsCar,
                                    contentDescription = null,
                                    tint = ParkingRefTokens.SecondaryText,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                // Honest verified metadata only: never fabricate fake GPS distances or ETAs
                                val geoLabel = when {
                                    mall.distanceKm != null -> String.format(Locale.US, "%.1f km", mall.distanceKm)
                                    mall.latitude != null && mall.longitude != null ->
                                        String.format(Locale.US, "%.3f°N, %.3f°E · ${mall.floors.size} levels", mall.latitude, mall.longitude)
                                    else -> "${mall.floors.size} parking levels · Live inventory"
                                }
                                Text(
                                    text = geoLabel,
                                    fontSize = 13.sp,
                                    color = ParkingRefTokens.SecondaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        IconButton(
                            onClick = { viewModel.toggleFavorite() },
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(ParkingRefTokens.SurfaceCard.copy(alpha = 0.92f))
                                .border(1.dp, ParkingRefTokens.SubtleBorder, CircleShape)
                        ) {
                            Icon(
                                imageVector = if (state.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                contentDescription = "Save Facility",
                                tint = if (state.isFavorite) ParkingRefTokens.OccupiedRed else ParkingRefTokens.PrimaryText,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // 3. Floating Map Controls + Destination Pin Labels + Bottom Discovery Sheet
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                ) {
                    // Right-aligned map action buttons right above sheet
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            IconButton(
                                onClick = { mapFocusZoom = if (mapFocusZoom > 1.05f) 1f else 1.25f },
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(ParkingRefTokens.SurfaceCard.copy(alpha = 0.94f))
                                    .border(1.dp, ParkingRefTokens.SubtleBorder, CircleShape)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.NearMe,
                                    contentDescription = "Center Route View",
                                    tint = ParkingRefTokens.PrimaryText,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            IconButton(
                                onClick = { mapFocusZoom = 1f },
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(ParkingRefTokens.SurfaceCard.copy(alpha = 0.94f))
                                    .border(1.dp, ParkingRefTokens.SubtleBorder, CircleShape)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MyLocation,
                                    contentDescription = "Reset Map",
                                    tint = ParkingRefTokens.PrimaryText,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }

                    // Bottom Discovery Summary Sheet matching Screen 1
                    Surface(
                        modifier = Modifier
                            .bayPilotSharedBounds("baypilot_mall_card_${mall.id}", cornerRadiusDp = 24.dp)
                            .bayPilotStaggerEntrance(index = 1, slidePx = 70f)
                            .fillMaxWidth(),
                        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                        color = ParkingRefTokens.SecondaryBg,
                        border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(horizontal = 20.dp, vertical = 14.dp)
                        ) {
                            // Drag pill
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterHorizontally)
                                    .size(width = 38.dp, height = 4.dp)
                                    .clip(CircleShape)
                                    .background(ParkingRefTokens.MutedText.copy(alpha = 0.55f))
                                    .clickable { sheetExpanded = !sheetExpanded }
                            )

                            Spacer(modifier = Modifier.height(14.dp))

                            // Facility Thumbnail + Name + Address + Expand arrow
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { sheetExpanded = !sheetExpanded },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                FacilityMiniVectorThumbnail(
                                    modifier = Modifier.size(width = 74.dp, height = 52.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = mall.name,
                                        fontSize = 15.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = ParkingRefTokens.PrimaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.height(3.dp))
                                    Row(verticalAlignment = Alignment.Top) {
                                        Icon(
                                            imageVector = Icons.Default.LocationOn,
                                            contentDescription = null,
                                            tint = ParkingRefTokens.SecondaryText,
                                            modifier = Modifier.size(14.dp).padding(top = 2.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = mall.address.ifBlank { mall.city },
                                            fontSize = 12.sp,
                                            lineHeight = 16.sp,
                                            color = ParkingRefTokens.SecondaryText,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                val chevronRot by animateFloatAsState(
                                    targetValue = if (sheetExpanded) 180f else 0f,
                                    animationSpec = tween(260, easing = ParkSmartMotion.FuturisticEase),
                                    label = "SheetChevronRot"
                                )
                                Icon(
                                    imageVector = Icons.Default.KeyboardArrowUp,
                                    contentDescription = "Toggle Facility Details",
                                    tint = ParkingRefTokens.SecondaryText,
                                    modifier = Modifier
                                        .size(20.dp)
                                        .graphicsLayer { rotationZ = chevronRot }
                                )
                            }

                            // Optional Expandable Floor Picker & Amenities
                            AnimatedVisibility(visible = sheetExpanded || mall.floors.size > 1) {
                                Column(modifier = Modifier.padding(top = 12.dp)) {
                                    if (mall.floors.size > 1) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            mall.floors.forEachIndexed { flIdx, fl ->
                                                val isSel = fl.id == activeFloor?.id
                                                val chipScale by animateFloatAsState(
                                                    targetValue = if (isSel) 1.04f else 1f,
                                                    animationSpec = ParkSmartMotion.CornerPopSpring,
                                                    label = "MallFloorScale_${fl.id}"
                                                )
                                                val chipBg by animateColorAsState(
                                                    targetValue = if (isSel) ParkingRefTokens.DeepObsidian else ParkingRefTokens.SurfaceCard,
                                                    label = "MallFloorBg_${fl.id}"
                                                )
                                                val chipBorder by animateColorAsState(
                                                    targetValue = if (isSel) ParkingRefTokens.AccentTeal else ParkingRefTokens.SubtleBorder,
                                                    label = "MallFloorBorder_${fl.id}"
                                                )
                                                Surface(
                                                    modifier = Modifier
                                                        .bayPilotStaggerEntrance(index = flIdx.coerceAtMost(5), stepDelayMs = 40)
                                                        .graphicsLayer {
                                                            scaleX = chipScale
                                                            scaleY = chipScale
                                                        }
                                                        .clip(RoundedCornerShape(10.dp))
                                                        .clickable(role = Role.Tab) { viewModel.selectFloor(fl) },
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = chipBg,
                                                    border = BorderStroke(
                                                        if (isSel) 1.5.dp else 1.dp,
                                                        chipBorder
                                                    )
                                                ) {
                                                    Text(
                                                        text = "${fl.floorCode} · ${fl.availableSlots} free",
                                                        fontSize = 12.sp,
                                                        fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                                                        color = if (isSel) ParkingRefTokens.PureWhite else ParkingRefTokens.SecondaryText,
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    if (sheetExpanded && mall.amenities.isNotEmpty()) {
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Text(
                                            text = "Features: ${mall.amenities.joinToString(" · ")}",
                                            fontSize = 11.5.sp,
                                            color = ParkingRefTokens.MutedText
                                        )
                                    }
                                }
                            }

                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 12.dp),
                                color = ParkingRefTokens.DividerLine
                            )

                            // Available Count + Price/hr Row
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.DirectionsCar,
                                        contentDescription = null,
                                        tint = ParkingRefTokens.SecondaryText,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    val verifiedAvail = activeFloor?.availableSlots ?: mall.availableSpots
                                    val animatedFloorAvail = rememberAnimatedIntCount(verifiedAvail, label = "MallFloorAvailCount")
                                    Text(
                                        text = "$animatedFloorAvail",
                                        style = TabularNumberStyle.copy(
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (verifiedAvail > 0) ParkingRefTokens.AvailableGreen else ParkingRefTokens.UnknownAmber
                                        )
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = if (verifiedAvail == 1) "space available" else "spaces available",
                                        fontSize = 14.sp,
                                        color = ParkingRefTokens.PrimaryText
                                    )
                                }

                                Row(verticalAlignment = Alignment.Bottom) {
                                    Text(
                                        text = "₹${mall.baseHourlyRate.toInt()}",
                                        style = TabularNumberStyle.copy(
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = ParkingRefTokens.PrimaryText
                                        )
                                    )
                                    Text(
                                        text = "/hr",
                                        fontSize = 13.sp,
                                        color = ParkingRefTokens.SecondaryText,
                                        modifier = Modifier.padding(bottom = 1.dp, start = 1.dp)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(14.dp))

                            // Full-width crisp white CTA matching Screen 1 ("Choose parking ->")
                            val canChooseFloor = activeFloor != null
                            val ctaInteraction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                            Surface(
                                modifier = Modifier
                                    .bayPilotPressDepth(ctaInteraction, enabled = canChooseFloor)
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable(
                                        interactionSource = ctaInteraction,
                                        indication = null,
                                        enabled = canChooseFloor,
                                        role = Role.Button
                                    ) {
                                        if (activeFloor != null) {
                                            onFloorSelected(mall.id, activeFloor.id)
                                        }
                                    },
                                shape = RoundedCornerShape(14.dp),
                                color = if (canChooseFloor) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.ElevatedControl
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxSize(),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (canChooseFloor) "Choose parking" else "No active levels",
                                        fontSize = 15.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (canChooseFloor) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.MutedText
                                    )
                                    if (canChooseFloor) {
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                            contentDescription = null,
                                            tint = ParkingRefTokens.PrimaryActionFg,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DarkDiscoveryMapCanvas(
    mall: Mall,
    focusZoom: Float,
    modifier: Modifier = Modifier
) {
    val hasVerifiedCoords = mall.latitude != null && mall.longitude != null
    val reducedMotion = rememberReducedMotionEnabled()
    val animatedFocusZoom by animateFloatAsState(
        targetValue = focusZoom,
        animationSpec = ParkSmartMotion.SnappySpring,
        label = "MapFocusZoom"
    )
    val routeDraw = remember(mall.id) { Animatable(if (reducedMotion) 1f else 0f) }
    val pinPop = remember(mall.id) { Animatable(if (reducedMotion) 1f else 0.4f) }
    LaunchedEffect(mall.id, reducedMotion) {
        if (reducedMotion) return@LaunchedEffect
        launch {
            delay(180)
            routeDraw.animateTo(1f, tween(760, easing = ParkSmartMotion.CinematicEase))
        }
        launch {
            delay(120)
            pinPop.animateTo(1f, ParkSmartMotion.CornerPopSpring)
        }
    }

    Box(modifier = modifier.background(ParkingRefTokens.MapCanvasBg)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // Secondary dark city grid streets
            val minorColor = ParkingRefTokens.MapRoadMinor
            val majorColor = ParkingRefTokens.MapRoadMajor
            listOf(0.18f, 0.34f, 0.52f, 0.68f, 0.84f).forEach { xf ->
                drawLine(minorColor, Offset(w * xf, 0f), Offset(w * xf + 40f, h), strokeWidth = 2.5f)
            }
            listOf(0.24f, 0.38f, 0.50f, 0.62f, 0.74f).forEach { yf ->
                drawLine(minorColor, Offset(0f, h * yf), Offset(w, h * yf - 36f), strokeWidth = 2.5f)
            }

            // Arterial diagonal roads matching Screen 1
            drawLine(majorColor, Offset(w * 0.05f, h * 0.52f), Offset(w * 0.95f, h * 0.32f), strokeWidth = 11f)
            drawLine(majorColor, Offset(w * 0.20f, h * 0.66f), Offset(w * 0.92f, h * 0.50f), strokeWidth = 9f)
            drawLine(majorColor, Offset(w * 0.54f, h * 0.14f), Offset(w * 0.72f, h * 0.72f), strokeWidth = 10f)

            val pinCenter = Offset(w * 0.66f, h * 0.40f)
            val originCenter = Offset(w * 0.28f, h * 0.58f)

            if (hasVerifiedCoords) {
                val fullRoutePath = Path().apply {
                    moveTo(originCenter.x, originCenter.y)
                    lineTo(w * 0.39f, h * 0.58f)
                    lineTo(w * 0.43f, h * 0.51f)
                    lineTo(w * 0.55f, h * 0.48f)
                    lineTo(pinCenter.x, pinCenter.y + 12f)
                }
                val visibleRoute = Path()
                val meas = PathMeasure()
                meas.setPath(fullRoutePath, false)
                meas.getSegment(0f, meas.length * routeDraw.value.coerceIn(0f, 1f), visibleRoute, true)

                // Progressive Route glow + crisp guidance stroke
                drawPath(
                    path = visibleRoute,
                    color = ParkingRefTokens.ActionBlue.copy(alpha = 0.28f),
                    style = Stroke(width = 16f * animatedFocusZoom, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                drawPath(
                    path = visibleRoute,
                    color = ParkingRefTokens.BrightRouteBlue,
                    style = Stroke(width = 7f * animatedFocusZoom, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )

                // Pulsing origin focus dot
                drawCircle(
                    color = ParkingRefTokens.ActionBlue.copy(alpha = 0.28f),
                    radius = 22f * animatedFocusZoom,
                    center = originCenter
                )
                drawCircle(
                    color = ParkingRefTokens.PureWhite,
                    radius = 12f * animatedFocusZoom,
                    center = originCenter
                )
                drawCircle(
                    color = ParkingRefTokens.ActionBlue,
                    radius = 7f * animatedFocusZoom,
                    center = originCenter
                )
            }
        }

        // Authentic road name subtle label extracted from mall address (never fake road names)
        val streetHint = remember(mall.address) {
            mall.address.split(",").firstOrNull()?.trim()?.take(24).orEmpty()
        }
        if (streetHint.isNotBlank()) {
            Text(
                text = streetHint,
                fontSize = 11.sp,
                color = ParkingRefTokens.MapRoadLabel.copy(alpha = 0.8f),
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 24.dp, bottom = 60.dp)
            )
        }

        // Crisp Black Parking ("P") destination marker pin with spring pop entrance
        Surface(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .offset(x = (-104).dp, y = (-72).dp)
                .graphicsLayer {
                    scaleX = pinPop.value
                    scaleY = pinPop.value
                }
                .size(40.dp),
            shape = CircleShape,
            color = ParkingRefTokens.PrimaryActionBg,
            shadowElevation = 4.dp
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.LocalParking,
                    contentDescription = "Facility Location Pin",
                    tint = ParkingRefTokens.PrimaryActionFg,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

private fun formatVehicleMenuLabel(vehicle: Vehicle): String {
    val desc = listOfNotNull(vehicle.make, vehicle.model.takeIf { it.isNotBlank() }).joinToString(" ").ifBlank { vehicle.type.uppercase() }
    return "$desc · ${vehicle.licensePlate}"
}
