package com.parksmart.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import com.parksmart.app.ui.theme.AccentTeal
import com.parksmart.app.ui.theme.BayPilotOccupancyRing
import com.parksmart.app.ui.theme.BayPilotPulsingDot
import com.parksmart.app.ui.theme.GraphiteSurface
import com.parksmart.app.ui.theme.MidnightGraphite
import com.parksmart.app.ui.theme.ParkSmartMotion
import com.parksmart.app.ui.theme.SoftTeal
import com.parksmart.app.ui.theme.bayPilotPressDepth
import com.parksmart.app.ui.theme.bayPilotSharedBounds
import com.parksmart.app.ui.theme.bayPilotSharedElement
import com.parksmart.app.ui.theme.bayPilotStaggerEntrance
import com.parksmart.app.ui.theme.rememberAnimatedIntCount
import com.parksmart.app.ui.theme.rememberReducedMotionEnabled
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.ElectricCar
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.model.ActiveSessionDetail
import com.parksmart.app.data.model.Booking
import com.parksmart.app.data.model.Mall
import com.parksmart.app.data.remote.NetworkClient
import com.parksmart.app.data.remote.ws.ConnectionStatus
import com.parksmart.app.ui.components.ParkSmartCard
import com.parksmart.app.ui.components.ParkSmartEmptyState
import com.parksmart.app.ui.components.ParkSmartErrorState
import com.parksmart.app.ui.components.ParkSmartPrimaryButton
import com.parksmart.app.ui.components.ParkSmartStatusBadge
import com.parksmart.app.ui.components.ParkSmartStatusType
import com.parksmart.app.ui.components.ParkSmartTextField
import com.parksmart.app.ui.components.ParkSmartWordmark
import com.parksmart.app.ui.components.StatCard
import com.parksmart.app.ui.theme.AvailableParking
import com.parksmart.app.ui.theme.ElevatedSurface
import com.parksmart.app.ui.theme.MainBackground
import com.parksmart.app.ui.theme.OccupiedParking
import com.parksmart.app.ui.theme.ParkSmartShapes
import com.parksmart.app.ui.theme.ParkSmartSpacing
import com.parksmart.app.ui.theme.ParkSmartTypography
import com.parksmart.app.ui.theme.PrimaryAccent
import com.parksmart.app.ui.theme.PrimaryCardSurface
import com.parksmart.app.ui.theme.PrimaryText
import com.parksmart.app.ui.theme.SecondaryBackground
import com.parksmart.app.ui.theme.SecondaryText
import com.parksmart.app.ui.theme.SubtleBorders
import com.parksmart.app.ui.theme.TabularNumberStyle
import com.parksmart.app.ui.theme.WarningAmber
import com.parksmart.app.ui.viewmodel.HomeViewModel
import com.parksmart.app.ui.viewmodel.ViewModelFactory

/**
 * Premium Automotive Mobility Home Screen.
 * Presents real-time parking discovery, verified facility metrics,
 * genuine active session management, and responsive search & filtering.
 */
@Composable
fun HomeScreen(
    onMallSelected: (Int) -> Unit,
    onViewActivePass: (Booking) -> Unit,
    onViewActiveSession: (ActiveSessionDetail) -> Unit = {},
    onProfileClick: () -> Unit,
    onNotificationClick: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: HomeViewModel = viewModel(factory = ViewModelFactory.getInstance(LocalContext.current))
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val tokenManager = AuthTokenManager.getInstance(context)
    val currentUser by tokenManager.currentUser.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(viewModel) {
        viewModel.refreshIfStale()
    }

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshIfStale()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val filterOptions = listOf("All Facilities", "Available Spots", "EV Charging", "Accessible Parking")

    val totalSpots = state.malls.sumOf { it.totalSpots }
    val freeSpots = state.malls.sumOf { it.availableSpots }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MainBackground)
            .statusBarsPadding()
            .padding(horizontal = ParkSmartSpacing.lg)
    ) {
        // 1. Top Header with Wordmark, Telemetry Pill & Actions
        item {
            Spacer(modifier = Modifier.height(ParkSmartSpacing.md))
            Row(
                modifier = Modifier
                    .bayPilotStaggerEntrance(index = 0)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ParkSmartWordmark()

                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Gateway Connectivity Pill
                    val isLiveConn = state.connectionStatus == ConnectionStatus.CONNECTED || state.isLiveBackendData
                    val (statusColor, statusText) = when {
                        state.connectionStatus == ConnectionStatus.CONNECTED ->
                            Pair(AvailableParking, "LIVE TELEMETRY")
                        state.isLiveBackendData ->
                            Pair(AvailableParking, "FASTAPI LIVE")
                        state.connectionStatus == ConnectionStatus.CONNECTING ||
                        state.connectionStatus == ConnectionStatus.RECONNECTING ->
                            Pair(WarningAmber, "CONNECTING")
                        else ->
                            Pair(SecondaryText, "OFFLINE")
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(ElevatedSurface)
                            .border(1.dp, statusColor.copy(alpha = 0.4f), RoundedCornerShape(20.dp))
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            BayPilotPulsingDot(
                                color = statusColor,
                                active = isLiveConn,
                                size = 6.dp
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = statusText,
                                style = ParkSmartTypography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = statusColor,
                                letterSpacing = 0.5.sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(ParkSmartSpacing.sm))

                    // Notifications Shortcut with Real Unread Badge
                    Box(contentAlignment = Alignment.TopEnd) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(ElevatedSurface)
                                .border(1.dp, SubtleBorders, CircleShape)
                                .clickable(role = Role.Button, onClick = onNotificationClick),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Notifications,
                                contentDescription = "Notification Centre",
                                tint = PrimaryAccent,
                                modifier = Modifier.size(19.dp)
                            )
                        }

                        if (state.unreadNotificationCount > 0) {
                            Box(
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .background(PrimaryAccent),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (state.unreadNotificationCount > 9) "9+" else state.unreadNotificationCount.toString(),
                                    style = TabularNumberStyle.copy(
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.width(ParkSmartSpacing.sm))

                    // Profile Shortcut
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(ElevatedSurface)
                            .border(1.dp, SubtleBorders, CircleShape)
                            .clickable(role = Role.Button, onClick = onProfileClick),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Person,
                            contentDescription = "Driver Profile",
                            tint = PrimaryAccent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(ParkSmartSpacing.lg))

            // 2. Layered Midnight Graphite Hero Welcome + Occupancy Ring Cockpit Card
            val driverName = currentUser?.fullName?.takeIf { it.isNotBlank() } ?: "Driver"
            val heroFree = rememberAnimatedIntCount(freeSpots, label = "HeroFree")
            val heroTotal = rememberAnimatedIntCount(totalSpots, label = "HeroTotal")
            val heroOccupied = (totalSpots - freeSpots).coerceAtLeast(0)
            Box(
                modifier = Modifier
                    .bayPilotStaggerEntrance(index = 0)
                    .fillMaxWidth()
                    .clip(ParkSmartShapes.card)
                    .background(Brush.verticalGradient(listOf(MidnightGraphite, GraphiteSurface)))
                    .border(1.dp, AccentTeal.copy(alpha = 0.28f), ParkSmartShapes.card)
                    .padding(horizontal = ParkSmartSpacing.base, vertical = ParkSmartSpacing.md)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Welcome back, $driverName",
                            style = ParkSmartTypography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                            color = Color.White
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = "Real-time bay guidance and automated ANPR access active",
                            style = ParkSmartTypography.bodySmall,
                            color = Color(0xFFA8B6C8)
                        )
                        if (state.isLiveBackendData) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(SoftTeal.copy(alpha = 0.14f))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CloudDone,
                                    contentDescription = null,
                                    tint = Color(0xFF4ADE80),
                                    modifier = Modifier.size(13.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "Synchronized with Authoritative Database",
                                    style = ParkSmartTypography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = Color(0xFFDDF2F0)
                                )
                            }
                        }
                    }

                    if (totalSpots > 0) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(contentAlignment = Alignment.Center) {
                                BayPilotOccupancyRing(
                                    occupied = heroOccupied,
                                    available = freeSpots,
                                    total = totalSpots,
                                    size = 56.dp,
                                    strokeWidth = 5.dp
                                )
                                Text(
                                    text = "$heroFree",
                                    style = TabularNumberStyle.copy(
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                )
                            }
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = "OF $heroTotal FREE",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = SoftTeal,
                                letterSpacing = 0.6.sp
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(ParkSmartSpacing.lg))

            // 3. Search Field with Clear Action
            ParkSmartTextField(
                value = state.searchQuery,
                onValueChange = { viewModel.onSearchQueryChanged(it) },
                placeholder = "Search destination malls or location...",
                leadingIcon = Icons.Default.Search,
                trailingIcon = if (state.searchQuery.isNotBlank()) {
                    {
                        IconButton(onClick = { viewModel.clearSearch() }) {
                            Icon(
                                imageVector = Icons.Default.Clear,
                                contentDescription = "Clear Search",
                                tint = SecondaryText,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                } else null,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(ParkSmartSpacing.md))

            // 4. Genuine Category Filter Pills Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(ParkSmartSpacing.sm)
            ) {
                filterOptions.forEach { filter ->
                    val isSelected = state.selectedFilter == filter
                    val pillBg by animateColorAsState(
                        targetValue = if (isSelected) SoftTeal else ElevatedSurface,
                        label = "pill_bg"
                    )
                    val pillBorder by animateColorAsState(
                        targetValue = if (isSelected) AccentTeal else SubtleBorders,
                        label = "pill_border"
                    )
                    val pillTextColor by animateColorAsState(
                        targetValue = if (isSelected) AccentTeal else SecondaryText,
                        label = "pill_text"
                    )

                    val reducedMotionChip = rememberReducedMotionEnabled()
                    val chipScale by animateFloatAsState(
                        targetValue = if (!reducedMotionChip && isSelected) 1.045f else 1f,
                        animationSpec = ParkSmartMotion.CornerPopSpring,
                        label = "chip_scale"
                    )
                    val chipInteraction = remember { MutableInteractionSource() }

                    Box(
                        modifier = Modifier
                            .graphicsLayer {
                                scaleX = chipScale
                                scaleY = chipScale
                            }
                            .bayPilotPressDepth(chipInteraction, pressedScale = 0.94f)
                            .clip(RoundedCornerShape(20.dp))
                            .background(pillBg)
                            .border(1.dp, pillBorder, RoundedCornerShape(20.dp))
                            .clickable(
                                interactionSource = chipInteraction,
                                indication = null,
                                role = Role.Tab
                            ) { viewModel.onFilterSelected(filter) }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = filter,
                            style = ParkSmartTypography.labelMedium.copy(
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = pillTextColor
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(ParkSmartSpacing.lg))

            // 5. Authoritative Live Mobility Metrics Overview
            Row(
                modifier = Modifier
                    .bayPilotStaggerEntrance(index = 2)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ParkSmartSpacing.sm)
            ) {
                StatCard(
                    value = if (state.isLoading) "--" else "$freeSpots",
                    label = "Free Spots",
                    icon = Icons.Default.DirectionsCar,
                    accentColor = AvailableParking,
                    modifier = Modifier.weight(1f)
                )
                StatCard(
                    value = if (state.isLoading) "--" else "$totalSpots",
                    label = "Total Capacity",
                    icon = Icons.Default.LocationOn,
                    accentColor = PrimaryAccent,
                    modifier = Modifier.weight(1f)
                )
                StatCard(
                    value = "${state.malls.size}",
                    label = "Smart Hubs",
                    icon = Icons.Default.ElectricCar,
                    accentColor = PrimaryAccent,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(ParkSmartSpacing.xl))

            // 6. Active Parking State (Genuine Active Session or Upcoming Hold Card)
            if (state.activeSession != null) {
                val session = state.activeSession!!
                ParkSmartCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) { onViewActiveSession(session) },
                    borderColor = PrimaryAccent.copy(alpha = 0.5f),
                    backgroundColor = PrimaryCardSurface
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(ParkSmartShapes.small)
                                        .background(PrimaryAccent.copy(alpha = 0.15f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DirectionsCar,
                                        contentDescription = null,
                                        tint = PrimaryAccent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(ParkSmartSpacing.sm))
                                Column {
                                    Text(
                                        text = "ACTIVE PARKING SESSION",
                                        style = ParkSmartTypography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = PrimaryAccent,
                                        letterSpacing = 1.sp
                                    )
                                    Text(
                                        text = "${session.mallName} • Bay ${session.slotCode}",
                                        style = ParkSmartTypography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                        color = PrimaryText
                                    )
                                }
                            }
                            ParkSmartStatusBadge(
                                status = ParkSmartStatusType.ACTIVE,
                                label = "ACTIVE"
                            )
                        }

                        Spacer(modifier = Modifier.height(ParkSmartSpacing.sm))

                        // Session details row
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(ParkSmartShapes.small)
                                .background(SecondaryBackground)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Timer,
                                    contentDescription = null,
                                    tint = SecondaryText,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Floor ${session.floorCode} • ${session.vehiclePlate.ifBlank { "Verified Vehicle" }}",
                                    style = ParkSmartTypography.bodySmall,
                                    color = SecondaryText
                                )
                            }
                            Text(
                                text = "Manage Session →",
                                style = ParkSmartTypography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = PrimaryAccent
                            )
                        }

                        if (session.isOverstay) {
                            Spacer(modifier = Modifier.height(ParkSmartSpacing.xs))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = WarningAmber,
                                    modifier = Modifier.size(13.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Session overstay active — please proceed to exit gate",
                                    style = ParkSmartTypography.bodySmall,
                                    color = WarningAmber
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(ParkSmartSpacing.lg))
            } else if (state.activeBooking != null) {
                val active = state.activeBooking!!
                ParkSmartCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) { onViewActivePass(active) },
                    borderColor = PrimaryAccent.copy(alpha = 0.4f),
                    backgroundColor = PrimaryCardSurface
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(ParkSmartShapes.small)
                                        .background(PrimaryAccent.copy(alpha = 0.15f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.QrCode,
                                        contentDescription = null,
                                        tint = PrimaryAccent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(ParkSmartSpacing.sm))
                                Column {
                                    Text(
                                        text = "UPCOMING RESERVATION HOLD",
                                        style = ParkSmartTypography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = PrimaryAccent,
                                        letterSpacing = 1.sp
                                    )
                                    Text(
                                        text = "${active.mallName} • ${active.slotCode}",
                                        style = ParkSmartTypography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                        color = PrimaryText
                                    )
                                }
                            }
                            ParkSmartStatusBadge(
                                status = if (active.status == "CONFIRMED") ParkSmartStatusType.RESERVED else ParkSmartStatusType.ACTIVE,
                                label = active.status
                            )
                        }

                        Spacer(modifier = Modifier.height(ParkSmartSpacing.sm))

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(ParkSmartShapes.small)
                                .background(SecondaryBackground)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Timer,
                                    contentDescription = null,
                                    tint = SecondaryText,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Valid: ${active.startTime} – ${active.endTime}",
                                    style = ParkSmartTypography.bodySmall,
                                    color = SecondaryText
                                )
                            }
                            Text(
                                text = "View Hold Pass →",
                                style = ParkSmartTypography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = PrimaryAccent
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(ParkSmartSpacing.lg))
            }

            // 7. Section Heading: Connected Facilities
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "CONNECTED SMART HUBS",
                    style = ParkSmartTypography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = SecondaryText,
                    letterSpacing = 1.2.sp
                )
                Text(
                    text = "${state.filteredMalls.size} Hubs",
                    style = ParkSmartTypography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = PrimaryAccent
                )
            }

            Spacer(modifier = Modifier.height(ParkSmartSpacing.sm))
        }

        // Error State with Retry
        if (state.errorMessage != null && state.malls.isEmpty()) {
            item {
                val configuredTarget = NetworkClient.getEffectiveEndpointDisplay(context)
                ParkSmartErrorState(
                    title = "Backend Gateway Unreachable",
                    message = state.errorMessage ?: "Could not connect to BayPilot server ($configuredTarget).",
                    onRetry = { viewModel.loadData() },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(ParkSmartSpacing.md))
            }
        }

        // Loading Skeleton Placeholders
        if (state.isLoading && state.malls.isEmpty()) {
            items(2) {
                ParkSmartCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp),
                    backgroundColor = ElevatedSurface
                ) {
                    Box(modifier = Modifier.fillMaxSize())
                }
                Spacer(modifier = Modifier.height(ParkSmartSpacing.md))
            }
        }

        // 8. Featured Mall Cards (Staggered Entrance)
        itemsIndexed(state.filteredMalls, key = { _, mall -> mall.id }) { idx, mall ->
            FeaturedMallCard(
                mall = mall,
                onClick = { onMallSelected(mall.id) },
                modifier = Modifier.bayPilotStaggerEntrance(index = idx + 3)
            )
            Spacer(modifier = Modifier.height(ParkSmartSpacing.md))
        }

        // Empty Search Results
        if (!state.isLoading && state.errorMessage == null && state.filteredMalls.isEmpty() && state.malls.isNotEmpty()) {
            item {
                ParkSmartEmptyState(
                    title = "No facilities match your search",
                    description = if (state.searchQuery.isNotBlank()) "No facilities matching '${state.searchQuery}' with the selected filter." else "No facilities available under this filter.",
                    actionText = "Clear Filters",
                    onActionClick = { viewModel.clearAllFilters() },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        item {
            Spacer(modifier = Modifier.height(80.dp)) // Padding for bottom bar
        }
    }
}

/**
 * High-Contrast Automotive Mall Card with Live Availability Metrics
 * Displays strictly verified backend metadata. No invented ratings, arrival times, or fabricated amenities.
 */
@Composable
fun FeaturedMallCard(
    mall: Mall,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val animatedTotal = rememberAnimatedIntCount(mall.totalSpots, label = "MallTotal_${mall.id}")
    val animatedFree = rememberAnimatedIntCount(mall.availableSpots, label = "MallFree_${mall.id}")

    ParkSmartCard(
        modifier = modifier
            .bayPilotSharedBounds(key = "baypilot_mall_card_${mall.id}", cornerRadiusDp = 16.dp)
            .fillMaxWidth(),
        onClick = onClick,
        backgroundColor = PrimaryCardSurface
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Mall Top Row: Name and Address
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = mall.name,
                        style = ParkSmartTypography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = PrimaryText,
                        modifier = Modifier.bayPilotSharedElement("baypilot_mall_title_${mall.id}")
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = mall.address,
                        style = ParkSmartTypography.bodyMedium,
                        color = SecondaryText,
                        maxLines = 2
                    )
                }

                Spacer(modifier = Modifier.width(ParkSmartSpacing.sm))

                // Availability Badge
                ParkSmartStatusBadge(
                    status = if (mall.availableSpots > 0) ParkSmartStatusType.AVAILABLE else ParkSmartStatusType.OCCUPIED,
                    label = "$animatedFree Free"
                )
            }

            Spacer(modifier = Modifier.height(ParkSmartSpacing.md))

            // Metrics Banner: Base Rate, Capacity & Live Free Spots
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(ParkSmartShapes.small)
                    .background(SecondaryBackground)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "BASE RATE",
                        style = ParkSmartTypography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = SecondaryText,
                        letterSpacing = 0.8.sp
                    )
                    Text(
                        text = "₹${mall.baseHourlyRate.toInt()}/hr",
                        style = TabularNumberStyle.copy(
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = PrimaryText
                        )
                    )
                }

                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(24.dp)
                        .background(SubtleBorders)
                )

                Column {
                    Text(
                        text = "TOTAL SPOTS",
                        style = ParkSmartTypography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = SecondaryText,
                        letterSpacing = 0.8.sp
                    )
                    Text(
                        text = "$animatedTotal",
                        style = TabularNumberStyle.copy(
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = PrimaryText
                        )
                    )
                }

                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(24.dp)
                        .background(SubtleBorders)
                )

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "AVAILABLE",
                        style = ParkSmartTypography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = SecondaryText,
                        letterSpacing = 0.8.sp
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (mall.availableSpots > 0) {
                            BayPilotPulsingDot(
                                color = AvailableParking,
                                active = true,
                                size = 5.5.dp
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                        }
                        Text(
                            text = "$animatedFree Free",
                            style = TabularNumberStyle.copy(
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (mall.availableSpots > 0) AvailableParking else OccupiedParking
                            )
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(ParkSmartSpacing.sm))

            // Genuine Amenities & Navigation Action Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    mall.amenities.forEach { amenity ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(ElevatedSurface)
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = amenity,
                                style = ParkSmartTypography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = SecondaryText
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable(role = Role.Button, onClick = onClick)
                ) {
                    Text(
                        text = "Select Deck",
                        style = ParkSmartTypography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = PrimaryAccent
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = null,
                        tint = PrimaryAccent,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}
