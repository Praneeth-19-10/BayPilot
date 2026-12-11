package com.parksmart.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.graphicsLayer
import com.parksmart.app.ui.theme.ParkSmartMotion
import com.parksmart.app.ui.theme.bayPilotStaggerEntrance
import com.parksmart.app.ui.theme.rememberReducedMotionEnabled
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.EventNote
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SensorsOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.parksmart.app.data.model.Floor
import com.parksmart.app.data.model.ParkingZone
import com.parksmart.app.data.model.Slot
import com.parksmart.app.data.model.SlotState
import com.parksmart.app.data.model.computeFloorSpatialBounds
import com.parksmart.app.data.remote.ws.ConnectionStatus
import com.parksmart.app.ui.components.BookingConfirmationSheet
import com.parksmart.app.ui.components.ParkSmartEmptyState
import com.parksmart.app.ui.components.ParkSmartErrorState
import com.parksmart.app.ui.components.ParkSmartLoadingState
import com.parksmart.app.ui.components.ParkSmartShimmerBox
import com.parksmart.app.ui.components.ParkingSpaceMap
import com.parksmart.app.ui.components.ReservationSuccessScreen
import com.parksmart.app.ui.theme.ParkingRefTokens
import com.parksmart.app.ui.theme.TabularNumberStyle
import com.parksmart.app.ui.viewmodel.ParkingLayoutViewModel
import com.parksmart.app.ui.viewmodel.ViewModelFactory
import java.util.Locale
import kotlin.math.roundToInt

private enum class ParkingLayoutStage {
    MAP,
    BOOKING,
    CONFIRMED
}

/**
 * Orchestrates the 3-screen minimalist dark Parking Map -> Book Parking -> Reservation Confirmed experience.
 * Preserves live WebSocket telemetry isolation, authoritative backend geometry, interval availability,
 * UNKNOWN sensor safeguards, and authorized-only FastPass QR gating.
 */
@Composable
fun ParkingLayoutScreen(
    mallId: Int,
    initialFloorId: Int? = null,
    onBack: () -> Unit,
    onConfirmSlot: (Slot, Double) -> Unit,
    onManageVehicles: () -> Unit = {},
    onViewFastPass: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: ParkingLayoutViewModel = viewModel(factory = ViewModelFactory.getInstance(LocalContext.current))
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasStartedOnce by remember { mutableStateOf(false) }

    LaunchedEffect(mallId, initialFloorId) {
        viewModel.initialize(mallId, initialFloorId)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (hasStartedOnce) {
                    viewModel.onScreenResumed()
                } else {
                    hasStartedOnce = true
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val stage = when {
        state.showPendingHoldDetails && state.createdPendingHold != null -> ParkingLayoutStage.CONFIRMED
        state.showBookingSheet && state.selectedSlot != null -> ParkingLayoutStage.BOOKING
        else -> ParkingLayoutStage.MAP
    }
    var isSearchOpen by rememberSaveable(mallId) { mutableStateOf(false) }
    var searchQuery by rememberSaveable(mallId) { mutableStateOf("") }
    val reducedMotionStage = rememberReducedMotionEnabled()

    AnimatedContent(
        targetState = stage,
        transitionSpec = {
            if (reducedMotionStage) {
                fadeIn(tween(1)) togetherWith fadeOut(tween(1))
            } else {
                val ease = ParkSmartMotion.CinematicEase
                val exitEase = ParkSmartMotion.ExitEasing
                when {
                    initialState == ParkingLayoutStage.MAP && targetState == ParkingLayoutStage.BOOKING -> {
                        (slideInVertically(tween(ParkSmartMotion.DurationSlow, easing = ease)) { (it * 0.55f).toInt() } +
                            scaleIn(initialScale = 0.90f, animationSpec = tween(ParkSmartMotion.DurationSlow, easing = ease)) +
                            fadeIn(tween(380, easing = ease))) togetherWith
                            (scaleOut(targetScale = 0.92f, animationSpec = tween(320, easing = exitEase)) +
                                fadeOut(tween(260, easing = exitEase)))
                    }
                    targetState == ParkingLayoutStage.CONFIRMED -> {
                        (scaleIn(initialScale = 0.85f, animationSpec = tween(ParkSmartMotion.DurationSlow, easing = ease)) +
                            slideInVertically(tween(ParkSmartMotion.DurationSlow, easing = ease)) { it / 4 } +
                            fadeIn(tween(420, easing = ease))) togetherWith
                            (scaleOut(targetScale = 1.06f, animationSpec = tween(320, easing = exitEase)) +
                                fadeOut(tween(260, easing = exitEase)))
                    }
                    else -> {
                        // Reverse back to MAP
                        (scaleIn(initialScale = 0.92f, animationSpec = tween(ParkSmartMotion.DurationMedium, easing = ease)) +
                            fadeIn(tween(320, easing = ease))) togetherWith
                            (slideOutVertically(tween(340, easing = exitEase)) { (it * 0.55f).toInt() } +
                                scaleOut(targetScale = 0.90f, animationSpec = tween(340, easing = exitEase)) +
                                fadeOut(tween(260, easing = exitEase)))
                    }
                }
            }
        },
        label = "ParkingLayoutStageTransition"
    ) { activeStage ->
        when (activeStage) {
            ParkingLayoutStage.CONFIRMED -> {
                val booking = state.createdPendingHold
                if (booking != null) {
                    val holdSlot = state.activeFloor?.slots?.find {
                        it.id == booking.slotId || it.slotCode.equals(booking.slotCode, ignoreCase = true)
                    }
                    val holdZoneName = holdSlot?.zoneId?.let { zid -> state.zones.find { it.id == zid }?.code }
                    ReservationSuccessScreen(
                        booking = booking,
                        zoneLabel = holdZoneName,
                        isCancelling = state.isCancellingHold,
                        onViewFastPass = onViewFastPass,
                        onGoToMyBookings = {
                            viewModel.dismissPendingHoldDetails()
                            onConfirmSlot(
                                holdSlot ?: Slot(
                                    id = booking.slotId ?: booking.id,
                                    floorId = state.activeFloor?.id ?: 1,
                                    slotCode = booking.slotCode
                                ),
                                booking.durationHours
                            )
                        },
                        onCancelHold = { viewModel.cancelCreatedHold {} },
                        onDismiss = { viewModel.dismissPendingHoldDetails() },
                        modifier = modifier
                    )
                }
            }

            ParkingLayoutStage.BOOKING -> {
                val selectedForSheet = state.selectedSlot
                if (selectedForSheet != null) {
                    BookingConfirmationSheet(
                        slot = selectedForSheet,
                        floor = state.activeFloor,
                        mall = state.mall,
                        zoneLabel = state.selectedSlotZoneName,
                        bookingPolicy = state.bookingPolicy,
                        vehicles = state.vehicles,
                        vehicleCategoryFilter = state.vehicleCategoryFilter,
                        suggestedVehicle = state.suggestedVehicle,
                        selectedVehicle = state.selectedVehicle,
                        vehicleCompatibility = state.vehicleCompatibility,
                        selectedDateIst = state.selectedDateIst,
                        selectedStartMinuteIst = state.selectedStartMinuteIst,
                        selectedDurationMinutes = state.selectedDurationMinutes,
                        scheduleInterval = state.scheduleInterval,
                        timeSlotOptions = state.timeSlotOptions,
                        slotAvailability = state.slotAvailability,
                        isCheckingAvailability = state.isCheckingSlotAvailability,
                        priceBreakdown = state.priceBreakdown,
                        isReviewStep = state.isReviewStep,
                        isSubmitting = state.isSubmittingHold,
                        isReconcilingTimeout = state.isReconcilingTimeout,
                        errorMessage = state.errorFeedbackMessage,
                        onSelectCategoryFilter = { viewModel.setVehicleCategoryFilter(it) },
                        onSelectVehicle = { viewModel.onVehicleSelected(it) },
                        onSelectDate = { viewModel.selectScheduleDate(it) },
                        onSelectStartMinute = { viewModel.selectStartMinute(it) },
                        onSelectDurationMinutes = { viewModel.onDurationMinutesSelected(it) },
                        onAddVehicle = { plate, vType, onDone -> viewModel.onAddVehicle(plate, vType, onDone) },
                        onManageVehicles = onManageVehicles,
                        onEnterReview = { viewModel.enterReviewStep() },
                        onExitReview = { viewModel.exitReviewStep() },
                        onConfirmHold = { viewModel.confirmCreateHold() },
                        onDismiss = { viewModel.dismissBookingSheet() }
                    )
                }
            }

            ParkingLayoutStage.MAP -> {
                // Screen 1: Parking Map
                Box(
                    modifier = modifier
                        .fillMaxSize()
                        .background(ParkingRefTokens.CanvasBg)
                        .statusBarsPadding()
                ) {
        when {
            state.isLoading && state.activeFloor == null -> {
                ParkingLayoutLoadingContent()
            }
            state.errorMessage != null && state.activeFloor == null -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    ParkSmartErrorState(
                        title = "Connection Error",
                        message = state.errorMessage ?: "Failed to load floor layout",
                        onRetry = { viewModel.initialize(mallId, initialFloorId) }
                    )
                }
            }
            else -> {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val isCompactHeight = maxHeight < 620.dp
                    val baseSlots = state.visibleSlots
                    val displayedSlots = remember(baseSlots, isSearchOpen, searchQuery) {
                        val trimmed = searchQuery.trim()
                        if (isSearchOpen && trimmed.isNotEmpty()) {
                            baseSlots.filter { it.slotCode.contains(trimmed, ignoreCase = true) }
                        } else {
                            baseSlots
                        }
                    }

                    val floorBounds = remember(displayedSlots) {
                        computeFloorSpatialBounds(displayedSlots)
                    }
                    val activeRecommendedId = state.topRecommendedBay
                        ?.slot
                        ?.takeIf { it.state == SlotState.AVAILABLE }
                        ?.id

                    Column(
                        modifier = if (isCompactHeight) {
                            Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                        } else {
                            Modifier.fillMaxSize()
                        }
                    ) {
                        // 1. Minimalist Header ("Choose your space" matching Screen 2)
                        ChooseSpaceTopBar(
                            isSearchOpen = isSearchOpen,
                            onBack = onBack,
                            onToggleSearch = {
                                isSearchOpen = !isSearchOpen
                                if (!isSearchOpen) searchQuery = ""
                            },
                            onRefresh = { viewModel.reconnectAndRefresh() }
                        )

                        // Full-width dark floor dropdown selector ("B1 · Basement 1 v")
                        ChooseSpaceFloorDropdown(
                            floors = state.floors,
                            activeFloor = state.activeFloor,
                            onFloorSelect = { floor -> viewModel.selectFloor(floor) },
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                        )

                        // Optional Search Filter Field when Search icon is toggled
                        AnimatedVisibility(visible = isSearchOpen) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it.uppercase() },
                                singleLine = true,
                                placeholder = {
                                    Text(
                                        text = "Search bay ID (e.g. B04)",
                                        fontSize = 13.sp,
                                        color = ParkingRefTokens.MutedText
                                    )
                                },
                                trailingIcon = {
                                    if (searchQuery.isNotEmpty()) {
                                        IconButton(onClick = { searchQuery = "" }) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = "Clear search",
                                                tint = ParkingRefTokens.SecondaryText,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = ParkingRefTokens.PrimaryText,
                                    unfocusedTextColor = ParkingRefTokens.PrimaryText,
                                    focusedContainerColor = ParkingRefTokens.SurfaceCard,
                                    unfocusedContainerColor = ParkingRefTokens.SurfaceCard,
                                    focusedBorderColor = ParkingRefTokens.PrimaryActionBg,
                                    unfocusedBorderColor = ParkingRefTokens.SubtleBorder
                                ),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp)
                            )
                        }

                        // Compact offline/stale notice only when stream is disconnected
                        if (state.connectionStatus == ConnectionStatus.DISCONNECTED ||
                            state.connectionStatus == ConnectionStatus.RECONNECTING
                        ) {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp)
                                    .clickable { viewModel.reconnectAndRefresh() },
                                shape = RoundedCornerShape(8.dp),
                                color = ParkingRefTokens.SurfaceCard,
                                border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = if (state.connectionStatus == ConnectionStatus.RECONNECTING) {
                                            "Reconnecting live bay telemetry..."
                                        } else {
                                            "Telemetry stream offline · Showing snapshot"
                                        },
                                        fontSize = 11.5.sp,
                                        color = ParkingRefTokens.SecondaryText
                                    )
                                    Text(
                                        text = "Retry",
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = ParkingRefTokens.PrimaryText
                                    )
                                }
                            }
                        }

                        // Validation / non-bookable error banner (e.g. UNKNOWN / OCCUPIED bay tapped)
                        AnimatedVisibility(
                            visible = state.errorFeedbackMessage != null,
                            enter = fadeIn(tween(ParkSmartMotion.DurationFast)) + slideInVertically { -it / 2 },
                            exit = fadeOut(tween(120))
                        ) {
                            state.errorFeedbackMessage?.let { msg ->
                                ErrorFeedbackBanner(
                                    message = msg,
                                    onDismiss = { viewModel.clearErrorFeedback() },
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        // 2. Backend Zone Selector Tabs (when facility defines multiple zones)
                        if (state.zones.isNotEmpty()) {
                            ParkingZoneSelector(
                                zones = state.zones,
                                selectedZoneId = state.selectedZoneId,
                                onZoneSelect = { viewModel.selectZone(it) }
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                        } else {
                            Spacer(modifier = Modifier.height(4.dp))
                        }

                        // 3. Spatial Parking Map with Smooth Floor Switch Transition
                        val reducedMotion = rememberReducedMotionEnabled()
                        AnimatedContent(
                            targetState = state.activeFloor?.id ?: -1,
                            transitionSpec = {
                                if (reducedMotion) {
                                    fadeIn(tween(1)) togetherWith fadeOut(tween(1))
                                } else {
                                    (fadeIn(tween(ParkSmartMotion.DurationNormal, easing = ParkSmartMotion.FuturisticEase)) + scaleIn(initialScale = 0.97f)) togetherWith
                                        fadeOut(tween(160))
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .let { if (isCompactHeight) it.height(330.dp) else it.weight(1f).heightIn(min = 260.dp) },
                            label = "FloorMapTransition"
                        ) { _ ->
                            if (displayedSlots.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 16.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    ParkSmartEmptyState(
                                        title = "No Parking Bays Found",
                                        description = if (searchQuery.isNotBlank()) {
                                            "No bays match \"$searchQuery\" on this deck."
                                        } else {
                                            "No active parking bays match the current zone."
                                        },
                                        actionText = if (searchQuery.isNotBlank()) "Clear Search" else if (state.selectedZoneId != null) "Show All Zones" else "Refresh",
                                        onActionClick = {
                                            when {
                                                searchQuery.isNotBlank() -> searchQuery = ""
                                                state.selectedZoneId != null -> viewModel.selectZone(null)
                                                else -> viewModel.refreshFloor()
                                            }
                                        }
                                    )
                                }
                            } else if (floorBounds != null) {
                                ParkingSpaceMap(
                                    slots = displayedSlots,
                                    bounds = floorBounds,
                                    selectedSlotId = state.selectedSlot?.id,
                                    recommendedSlotId = activeRecommendedId,
                                    onSlotClick = { slot -> viewModel.onSlotSelected(slot) },
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 16.dp)
                                )
                            } else {
                                // Structured Bay Grid fallback only if backend floor has no x/y coordinates
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(2),
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    items(items = displayedSlots, key = { it.id }) { slot ->
                                        FallbackBayTile(
                                            slot = slot,
                                            isSelected = state.selectedSlot?.id == slot.id,
                                            onClick = { viewModel.onSlotSelected(slot) }
                                        )
                                    }
                                }
                            }
                        }

                        // 4. Minimal Legend Row matching Left Reference
                        ParkingStatusLegend(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        )

                        // Keep clean spacing below legend so SelectedParkingSpaceSheet never covers legend or map controls
                        if (state.selectedSlot == null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .navigationBarsPadding()
                                    .padding(bottom = 14.dp, top = 2.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Tap an available green bay to book",
                                    fontSize = 12.5.sp,
                                    color = ParkingRefTokens.MutedText
                                )
                            }
                        } else {
                            // Exact height placeholder matching ChooseSpaceBottomSheet when anchored at bottom
                            Spacer(
                                modifier = Modifier
                                    .navigationBarsPadding()
                                    .height(186.dp)
                            )
                        }
                    }

                        // 5. Bottom Selected Bay & Duration Sheet matching Screen 2 ("Continue")
                        AnimatedVisibility(
                            visible = state.selectedSlot != null,
                            enter = slideInVertically(
                                tween(ParkSmartMotion.DurationNormal, easing = ParkSmartMotion.CinematicEase)
                            ) { it } + fadeIn(tween(240)),
                            exit = slideOutVertically(
                                tween(ParkSmartMotion.DurationFast, easing = ParkSmartMotion.ExitEasing)
                            ) { it } + fadeOut(tween(180)),
                            modifier = Modifier.align(Alignment.BottomCenter)
                        ) {
                            state.selectedSlot?.let { selected ->
                                val zoneCode = selected.zoneId?.let { zid ->
                                    state.zones.find { it.id == zid }?.code
                                }
                                ChooseSpaceBottomSheet(
                                    slot = selected,
                                    zoneLabel = zoneCode,
                                    hourlyRate = state.mall?.baseHourlyRate ?: selected.hourlyRate,
                                    selectedDurationHours = (state.selectedDurationMinutes / 60).coerceIn(1, 3),
                                    onSelectDurationHours = { hrs ->
                                        viewModel.onDurationMinutesSelected(hrs * 60)
                                    },
                                    onContinueClick = { viewModel.startBookingFlow() }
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
fun ChooseSpaceTopBar(
    isSearchOpen: Boolean,
    onBack: () -> Unit,
    onToggleSearch: () -> Unit,
    onRefresh: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.size(44.dp)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back",
                tint = ParkingRefTokens.PrimaryText,
                modifier = Modifier.size(22.dp)
            )
        }

        Spacer(modifier = Modifier.width(6.dp))

        Text(
            text = "Choose your space",
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
            color = ParkingRefTokens.PrimaryText,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        IconButton(
            onClick = onRefresh,
            modifier = Modifier.size(40.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = "Refresh Deck",
                tint = ParkingRefTokens.SecondaryText,
                modifier = Modifier.size(20.dp)
            )
        }

        IconButton(
            onClick = onToggleSearch,
            modifier = Modifier.size(44.dp)
        ) {
            Icon(
                imageVector = if (isSearchOpen) Icons.Default.Close else Icons.Default.Search,
                contentDescription = if (isSearchOpen) "Close Search" else "Search Bays",
                tint = ParkingRefTokens.PrimaryText,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
fun ChooseSpaceFloorDropdown(
    floors: List<Floor>,
    activeFloor: Floor?,
    onFloorSelect: (Floor) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val floorCode = activeFloor?.floorCode ?: "B1"
    val floorName = activeFloor?.floorName ?: "Level 1"

    Box(modifier = modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(enabled = floors.size > 1) { expanded = true },
            shape = RoundedCornerShape(12.dp),
            color = ParkingRefTokens.SurfaceCard,
            border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Layers,
                    contentDescription = null,
                    tint = ParkingRefTokens.SecondaryText,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "$floorCode · $floorName",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = ParkingRefTokens.PrimaryText,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (floors.size > 1) {
                    val chevronRot by animateFloatAsState(
                        targetValue = if (expanded) 180f else 0f,
                        animationSpec = tween(240, easing = ParkSmartMotion.FuturisticEase),
                        label = "FloorChevronRot"
                    )
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = "Switch Floor",
                        tint = ParkingRefTokens.SecondaryText,
                        modifier = Modifier
                            .size(20.dp)
                            .graphicsLayer { rotationZ = chevronRot }
                    )
                }
            }
        }

        if (floors.size > 1) {
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                modifier = Modifier.background(ParkingRefTokens.SurfaceCard)
            ) {
                floors.forEach { floor ->
                    val isCurrent = floor.id == activeFloor?.id
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "${floor.floorCode} · ${floor.floorName} (${floor.availableSlots} free)",
                                fontSize = 13.5.sp,
                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                color = if (isCurrent) ParkingRefTokens.PureWhite else ParkingRefTokens.SecondaryText
                            )
                        },
                        onClick = {
                            expanded = false
                            onFloorSelect(floor)
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun ChooseSpaceBottomSheet(
    slot: Slot,
    zoneLabel: String?,
    hourlyRate: Double,
    selectedDurationHours: Int,
    onSelectDurationHours: (Int) -> Unit,
    onContinueClick: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        color = ParkingRefTokens.SecondaryBg,
        border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val bayTypeLabel = slot.bayType.lowercase().replaceFirstChar { it.uppercase() }
                Text(
                    text = "${slot.slotCode} · $bayTypeLabel",
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    color = ParkingRefTokens.PrimaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "${formatCurrency(hourlyRate)}/hour",
                    style = TabularNumberStyle.copy(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ParkingRefTokens.PrimaryText
                    )
                )
            }

            if (!zoneLabel.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "$zoneLabel · Available",
                    fontSize = 12.sp,
                    color = ParkingRefTokens.AvailableGreen
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Duration",
                fontSize = 12.5.sp,
                color = ParkingRefTokens.SecondaryText
            )
            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                listOf(1, 2, 3).forEach { hrs ->
                    val isSelected = selectedDurationHours == hrs
                    Surface(
                        onClick = { onSelectDurationHours(hrs) },
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp),
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SurfaceCard,
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SubtleBorder
                        )
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = if (hrs == 1) "1 hr" else "$hrs hrs",
                                fontSize = 13.5.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (isSelected) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.SecondaryText
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Surface(
                onClick = onContinueClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(12.dp),
                color = ParkingRefTokens.PrimaryActionBg
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "Continue",
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ParkingRefTokens.PrimaryActionFg
                    )
                }
            }
        }
    }
}

@Composable
fun ParkingMapHeader(
    mallName: String,
    floors: List<Floor>,
    activeFloor: Floor?,
    isSearchOpen: Boolean,
    onBack: () -> Unit,
    onFloorSelect: (Floor) -> Unit,
    onToggleSearch: () -> Unit,
    onRefresh: () -> Unit
) {
    var floorMenuExpanded by remember { mutableStateOf(false) }
    val floorCode = activeFloor?.floorCode ?: "B1"
    val floorName = activeFloor?.floorName ?: "Basement Parking"

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.size(44.dp)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back",
                tint = ParkingRefTokens.PrimaryText,
                modifier = Modifier.size(22.dp)
            )
        }

        Spacer(modifier = Modifier.width(4.dp))

        Box(modifier = Modifier.weight(1f)) {
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = floors.size > 1) { floorMenuExpanded = true }
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            ) {
                Text(
                    text = mallName,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ParkingRefTokens.PrimaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "$floorCode · $floorName",
                        fontSize = 12.5.sp,
                        color = ParkingRefTokens.SecondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (floors.size > 1) {
                        Spacer(modifier = Modifier.width(2.dp))
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = "Switch Floor",
                            tint = ParkingRefTokens.SecondaryText,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            if (floors.size > 1) {
                DropdownMenu(
                    expanded = floorMenuExpanded,
                    onDismissRequest = { floorMenuExpanded = false },
                    modifier = Modifier.background(ParkingRefTokens.SurfaceCard)
                ) {
                    floors.forEach { floor ->
                        val isCurrent = floor.id == activeFloor?.id
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "${floor.floorCode} · ${floor.floorName} (${floor.availableSlots} free)",
                                    fontSize = 13.5.sp,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isCurrent) ParkingRefTokens.PureWhite else ParkingRefTokens.SecondaryText
                                )
                            },
                            onClick = {
                                floorMenuExpanded = false
                                onFloorSelect(floor)
                            }
                        )
                    }
                }
            }
        }

        IconButton(
            onClick = onRefresh,
            modifier = Modifier.size(40.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = "Refresh Deck",
                tint = ParkingRefTokens.SecondaryText,
                modifier = Modifier.size(20.dp)
            )
        }

        IconButton(
            onClick = onToggleSearch,
            modifier = Modifier.size(44.dp)
        ) {
            Icon(
                imageVector = if (isSearchOpen) Icons.Default.Close else Icons.Default.Search,
                contentDescription = if (isSearchOpen) "Close Search" else "Search Bays",
                tint = ParkingRefTokens.PrimaryText,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
fun ParkingZoneSelector(
    zones: List<ParkingZone>,
    selectedZoneId: Int?,
    onZoneSelect: (Int?) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ZoneFilterPill(
            label = "All Zones",
            selected = selectedZoneId == null,
            onClick = { onZoneSelect(null) }
        )

        zones.forEach { zone ->
            ZoneFilterPill(
                label = zone.code,
                selected = selectedZoneId == zone.id,
                onClick = { onZoneSelect(zone.id) }
            )
        }
    }
}

@Composable
private fun ZoneFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .clip(CircleShape)
            .clickable(role = Role.Tab, onClick = onClick),
        shape = CircleShape,
        color = if (selected) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SurfaceCard,
        border = if (selected) null else BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.SecondaryText,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            maxLines = 1
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ParkingStatusLegend(modifier: Modifier = Modifier) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        LegendOutlineItem(borderColor = ParkingRefTokens.AvailableGreen, label = "Available")
        LegendOutlineItem(borderColor = ParkingRefTokens.OccupiedRed, label = "Occupied")
        LegendOutlineItem(borderColor = ParkingRefTokens.ReservedAmber, label = "Reserved")
        LegendOutlineItem(borderColor = ParkingRefTokens.MaintenanceGrey, label = "Maintenance")
        LegendOutlineItem(borderColor = ParkingRefTokens.UnknownAmber, label = "Unknown")
    }
}

@Composable
private fun LegendOutlineItem(
    borderColor: Color,
    label: String
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(11.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(borderColor.copy(alpha = 0.14f))
                .border(1.4.dp, borderColor, RoundedCornerShape(3.dp))
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            fontSize = 10.5.sp,
            color = ParkingRefTokens.SecondaryText,
            softWrap = false,
            maxLines = 1
        )
    }
}

@Composable
fun SelectedParkingSpaceSheet(
    slot: Slot,
    zoneLabel: String?,
    hourlyRate: Double,
    onBookClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        color = ParkingRefTokens.SurfaceCard,
        border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Subtle drag handle
            Box(
                modifier = Modifier
                    .size(width = 36.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(ParkingRefTokens.MutedText.copy(alpha = 0.6f))
            )

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = slot.slotCode,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = ParkingRefTokens.PrimaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(ParkingRefTokens.AvailableGreen)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        val meta = buildString {
                            append("Available")
                            if (!zoneLabel.isNullOrBlank()) append(" · $zoneLabel")
                            append(" · ${formatCurrency(hourlyRate)}/hr")
                        }
                        Text(
                            text = meta,
                            fontSize = 13.sp,
                            color = ParkingRefTokens.AvailableGreen,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button, onClick = onBookClick),
                    shape = RoundedCornerShape(10.dp),
                    color = ParkingRefTokens.PrimaryActionBg
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 28.dp, vertical = 11.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Book",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ParkingRefTokens.PrimaryActionFg,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FallbackBayTile(
    slot: Slot,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val borderColor by animateColorAsState(
        targetValue = when {
            isSelected && slot.state == SlotState.AVAILABLE -> ParkingRefTokens.SelectedGold
            slot.state == SlotState.AVAILABLE -> ParkingRefTokens.AvailableGreen
            slot.state == SlotState.OCCUPIED -> ParkingRefTokens.OccupiedRed
            slot.state == SlotState.RESERVED -> ParkingRefTokens.ReservedAmber
            slot.state == SlotState.UNKNOWN -> ParkingRefTokens.UnknownAmber
            else -> ParkingRefTokens.MaintenanceGrey
        },
        label = "GridBayBorder"
    )
    val bgColor = when {
        isSelected && slot.state == SlotState.AVAILABLE -> ParkingRefTokens.SelectedFill
        slot.state == SlotState.AVAILABLE -> ParkingRefTokens.AvailableFill
        slot.state == SlotState.OCCUPIED -> ParkingRefTokens.OccupiedFill
        slot.state == SlotState.RESERVED -> ParkingRefTokens.ReservedFill
        slot.state == SlotState.UNKNOWN -> ParkingRefTokens.UnknownFill
        else -> ParkingRefTokens.MaintenanceFill
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = bgColor,
        border = BorderStroke(if (isSelected) 2.2.dp else 1.2.dp, borderColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = slot.slotCode,
                    style = TabularNumberStyle.copy(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ParkingRefTokens.PrimaryText
                    )
                )
                Text(
                    text = when (slot.state) {
                        SlotState.AVAILABLE -> "Available"
                        SlotState.OCCUPIED -> "Occupied"
                        SlotState.RESERVED -> "Reserved"
                        SlotState.UNKNOWN -> "Unknown"
                        else -> "Maintenance"
                    },
                    fontSize = 11.5.sp,
                    color = borderColor
                )
            }
            val icon = when (slot.state) {
                SlotState.OCCUPIED -> Icons.Default.DirectionsCar
                SlotState.RESERVED -> Icons.AutoMirrored.Filled.EventNote
                SlotState.UNKNOWN -> Icons.Default.SensorsOff
                SlotState.MAINTENANCE -> Icons.Default.Build
                else -> null
            }
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = borderColor,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun ErrorFeedbackBanner(
    message: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = ParkingRefTokens.OccupiedFill,
        border = BorderStroke(1.dp, ParkingRefTokens.OccupiedRed.copy(alpha = 0.65f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = ParkingRefTokens.OccupiedRed,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = message,
                fontSize = 12.5.sp,
                color = ParkingRefTokens.PrimaryText,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Dismiss",
                    tint = ParkingRefTokens.SecondaryText,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}

@Composable
private fun ParkingLayoutLoadingContent() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(16.dp))
        ParkSmartShimmerBox(modifier = Modifier.fillMaxWidth().height(48.dp))
        Spacer(modifier = Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            repeat(3) {
                ParkSmartShimmerBox(modifier = Modifier.weight(1f).height(36.dp))
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
        Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            ParkSmartLoadingState(message = "Loading parking map...")
        }
    }
}

data class FloorMetrics(
    val totalCount: Int,
    val freeCount: Int,
    val occupiedCount: Int,
    val reservedCount: Int,
    val unavailableCount: Int,
    val evFreeCount: Int
)

internal fun resolveFloorMetrics(floor: Floor, slots: List<Slot>): FloorMetrics {
    if (slots.isEmpty()) {
        val unavailableFallback = floor.maintenanceSlots.coerceAtLeast(
            (floor.totalSlots - floor.availableSlots - floor.occupiedSlots - floor.reservedSlots).coerceAtLeast(0)
        )
        return FloorMetrics(
            totalCount = floor.totalSlots,
            freeCount = floor.availableSlots,
            occupiedCount = floor.occupiedSlots,
            reservedCount = floor.reservedSlots,
            unavailableCount = unavailableFallback,
            evFreeCount = floor.evSlots
        )
    }
    return FloorMetrics(
        totalCount = slots.size,
        freeCount = slots.count { it.state == SlotState.AVAILABLE },
        occupiedCount = slots.count { it.state == SlotState.OCCUPIED },
        reservedCount = slots.count { it.state == SlotState.RESERVED },
        unavailableCount = slots.count { it.state == SlotState.MAINTENANCE || it.state == SlotState.UNKNOWN },
        evFreeCount = slots.count { it.bayType.equals("EV", ignoreCase = true) && it.state == SlotState.AVAILABLE }
    )
}

private fun formatCurrency(amount: Double): String {
    val rounded = (amount * 100.0).roundToInt() / 100.0
    return if (rounded % 1.0 == 0.0) {
        "₹${rounded.toInt()}"
    } else {
        String.format(Locale.US, "₹%.2f", rounded)
    }
}
