package com.parksmart.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.viewmodel.compose.viewModel
import com.parksmart.app.BuildConfig
import com.parksmart.app.data.model.Booking
import com.parksmart.app.data.model.ParkingSession
import com.parksmart.app.data.model.PaymentRecord
import com.parksmart.app.ui.components.CountdownTimerText
import com.parksmart.app.ui.components.GlassCard
import com.parksmart.app.ui.components.ParkSmartButton
import com.parksmart.app.ui.components.ParkSmartSecondaryButton
import com.parksmart.app.ui.components.SkeletonPlaceholder
import com.parksmart.app.ui.components.StatusBadge
import com.parksmart.app.ui.theme.AvailableParking
import com.parksmart.app.ui.theme.ElevatedSurface
import com.parksmart.app.ui.theme.GradientCard
import com.parksmart.app.ui.theme.GradientPrimary
import com.parksmart.app.ui.theme.HighlightBorder
import com.parksmart.app.ui.theme.MainBackground
import com.parksmart.app.ui.theme.OccupiedParking
import com.parksmart.app.ui.theme.ParkSmartTheme
import androidx.compose.foundation.lazy.itemsIndexed
import com.parksmart.app.ui.theme.AccentTeal
import com.parksmart.app.ui.theme.BayPilotPulsingDot
import com.parksmart.app.ui.theme.BayPilotQrLaserScanner
import com.parksmart.app.ui.theme.ParkSmartMotion
import com.parksmart.app.ui.theme.SoftTeal
import com.parksmart.app.ui.theme.bayPilotDialogReveal
import com.parksmart.app.ui.theme.bayPilotStaggerEntrance
import com.parksmart.app.ui.theme.ParkingRefTokens
import com.parksmart.app.ui.theme.PrimaryAccent
import com.parksmart.app.ui.theme.PrimaryCardSurface
import com.parksmart.app.ui.theme.PrimaryText
import com.parksmart.app.ui.theme.ReservedParking
import com.parksmart.app.ui.theme.SecondaryAccent
import com.parksmart.app.ui.theme.SecondaryBackground
import com.parksmart.app.ui.theme.SecondaryText
import com.parksmart.app.ui.theme.SubtleBorders
import com.parksmart.app.ui.theme.TabularNumberStyle
import com.parksmart.app.ui.viewmodel.BookingsViewModel
import com.parksmart.app.ui.viewmodel.ParkingSessionViewModel
import com.parksmart.app.ui.viewmodel.ViewModelFactory

@Composable
fun BookingsScreen(
    onNavigateToHome: () -> Unit,
    onNavigateToActiveSession: () -> Unit = {},
    onNavigateToEntranceSimulation: (String) -> Unit = {},
    onNotificationClick: () -> Unit = {},
    onNavigateToPaymentHistory: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: BookingsViewModel = viewModel(factory = ViewModelFactory.getInstance(LocalContext.current)),
    sessionViewModel: ParkingSessionViewModel = viewModel(factory = ViewModelFactory.getInstance(LocalContext.current)),
    showSampleControls: Boolean = BuildConfig.DEBUG
) {
    val state by viewModel.uiState.collectAsState()
    val sessionState by sessionViewModel.uiState.collectAsState()
    val samplePreviewEnabled = BuildConfig.DEBUG && showSampleControls
    var showSamplePassPreview by remember(samplePreviewEnabled) { mutableStateOf(false) }
    var modalBooking by remember { mutableStateOf<Booking?>(null) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MainBackground)
            .statusBarsPadding()
            .padding(horizontal = 20.dp)
    ) {
        // 1. Screen Title Header
        item {
            Spacer(modifier = Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "MOBILITY TICKETING",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = PrimaryAccent,
                    letterSpacing = 1.2.sp
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(ElevatedSurface)
                        .border(1.dp, if (state.isLiveBackendData) AvailableParking.copy(alpha = 0.5f) else SubtleBorders, RoundedCornerShape(20.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BayPilotPulsingDot(
                            color = if (state.isLiveBackendData) AvailableParking else SecondaryText,
                            active = state.isLiveBackendData,
                            size = 6.dp
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (state.isLiveBackendData) "FASTAPI LIVE" else "SYNCING",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (state.isLiveBackendData) AvailableParking else SecondaryText,
                            letterSpacing = 0.5.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "My Reservations",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = PrimaryText,
                    modifier = Modifier.weight(1f)
                )

                // Header right: Payments Ledger, Notification bell, Refresh button
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onNavigateToPaymentHistory,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(ElevatedSurface)
                            .border(1.dp, SubtleBorders, CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ReceiptLong,
                            contentDescription = "Payment History",
                            tint = PrimaryAccent,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    IconButton(
                        onClick = onNotificationClick,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(ElevatedSurface)
                            .border(1.dp, SubtleBorders, CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Notifications,
                            contentDescription = "Notifications",
                            tint = PrimaryAccent,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    IconButton(
                        onClick = { viewModel.loadBookings() },
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(ElevatedSurface)
                            .border(1.dp, SubtleBorders, CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh",
                            tint = PrimaryText,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Action success banner (e.g. hold cancelled)
            if (state.actionSuccessMessage != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFFECFDF3))
                        .border(1.dp, AvailableParking, RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                tint = AvailableParking,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = state.actionSuccessMessage ?: "",
                                fontSize = 11.5.sp,
                                color = AvailableParking,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        IconButton(
                            onClick = { viewModel.clearMessages() },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Dismiss",
                                tint = AvailableParking,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            // Inline error banner for check-in denials or hold cancellation failures even when cached bookings exist
            val inlineError = sessionState.errorMessage ?: state.errorMessage
            if (inlineError != null && (state.activeBookings.isNotEmpty() || state.pendingHolds.isNotEmpty() || state.pastBookings.isNotEmpty())) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFFFEF2F2))
                        .border(1.dp, OccupiedParking, RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = OccupiedParking,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = inlineError,
                                fontSize = 11.5.sp,
                                color = PrimaryText,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        IconButton(
                            onClick = {
                                viewModel.clearMessages()
                                sessionViewModel.clearMessages()
                            },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Dismiss error",
                                tint = OccupiedParking,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            // Notice
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(ElevatedSurface)
                    .border(1.dp, SubtleBorders, RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                Text(
                    text = "RESERVATIONS RADAR · Synchronised with BayPilot Central Service",
                    fontSize = 10.sp,
                    color = SecondaryText
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Active Parking Session In Progress Banner
            val currentActive = sessionState.activeSession
            if (currentActive != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(PrimaryCardSurface)
                        .border(1.5.dp, HighlightBorder, RoundedCornerShape(14.dp))
                        .clickable { onNavigateToActiveSession() }
                        .padding(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(AvailableParking.copy(alpha = 0.2f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Timer,
                                    contentDescription = null,
                                    tint = AvailableParking,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = "ACTIVE PARKING SESSION IN PROGRESS",
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = PrimaryAccent,
                                    letterSpacing = 1.sp
                                )
                                Text(
                                    text = "${currentActive.mallName} • Bay ${currentActive.slotCode}",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = PrimaryText
                                )
                                Text(
                                    text = "Tap to open digital timer & checkout estimation",
                                    fontSize = 10.sp,
                                    color = SecondaryText
                                )
                            }
                        }

                        StatusBadge(status = "ACTIVE")
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
            }

            // 2. Segmented Filter: Active Passes vs Pending Holds vs History
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(ElevatedSurface)
                    .border(1.dp, SubtleBorders, RoundedCornerShape(12.dp))
                    .padding(3.dp)
            ) {
                // Tab 1: Active Passes
                val isAct = state.selectedTab == "active"
                val activeBg by animateColorAsState(
                    targetValue = if (isAct) SoftTeal else Color.Transparent,
                    label = "tab_act_bg"
                )
                val activeText by animateColorAsState(
                    targetValue = if (isAct) AccentTeal else SecondaryText,
                    label = "tab_act_txt"
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .clip(RoundedCornerShape(9.dp))
                        .background(activeBg)
                        .clickable { viewModel.selectTab("active") },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Active (${state.activeBookings.size})",
                        fontSize = 12.sp,
                        fontWeight = if (isAct) FontWeight.Bold else FontWeight.Medium,
                        color = activeText
                    )
                }

                // Tab 2: Pending Holds
                val isHolds = state.selectedTab == "holds"
                val holdsBg by animateColorAsState(
                    targetValue = if (isHolds) PrimaryCardSurface else Color.Transparent,
                    label = "tab_holds_bg"
                )
                val holdsText by animateColorAsState(
                    targetValue = if (isHolds) ReservedParking else SecondaryText,
                    label = "tab_holds_txt"
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .clip(RoundedCornerShape(9.dp))
                        .background(holdsBg)
                        .clickable { viewModel.selectTab("holds") },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Holds (${state.pendingHolds.size})",
                        fontSize = 12.sp,
                        fontWeight = if (isHolds) FontWeight.Bold else FontWeight.Medium,
                        color = holdsText
                    )
                }

                // Tab 3: History
                val isHist = state.selectedTab == "history"
                val histBg by animateColorAsState(
                    targetValue = if (isHist) PrimaryCardSurface else Color.Transparent,
                    label = "tab_hist_bg"
                )
                val histText by animateColorAsState(
                    targetValue = if (isHist) PrimaryAccent else SecondaryText,
                    label = "tab_hist_txt"
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .clip(RoundedCornerShape(9.dp))
                        .background(histBg)
                        .clickable { viewModel.selectTab("history") },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "History (${state.pastBookings.size + sessionState.sessionHistory.size})",
                        fontSize = 12.sp,
                        fontWeight = if (isHist) FontWeight.Bold else FontWeight.Medium,
                        color = histText
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
        }

        // 3. Tab Content
        if (state.isLoading && state.activeBookings.isEmpty() && state.pendingHolds.isEmpty() && state.pastBookings.isEmpty()) {
            item {
                SkeletonPlaceholder(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .clip(RoundedCornerShape(16.dp))
                )
            }
        } else if (state.errorMessage != null && state.activeBookings.isEmpty() && state.pendingHolds.isEmpty() && state.pastBookings.isEmpty()) {
            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth().padding(12.dp)
                    ) {
                        Text(
                            text = "Connection Error",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = OccupiedParking
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = state.errorMessage ?: "Failed to connect to reservations service",
                            fontSize = 12.sp,
                            color = SecondaryText
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        ParkSmartSecondaryButton(
                            text = "Retry",
                            icon = Icons.Default.Refresh,
                            onClick = { viewModel.loadBookings() }
                        )
                    }
                }
            }
        } else if (state.selectedTab == "active") {
            if (state.activeBookings.isEmpty()) {
                item {
                    EmptyPassesState(
                        onExplore = onNavigateToHome,
                        showSampleToggle = samplePreviewEnabled,
                        isSampleShowing = samplePreviewEnabled && showSamplePassPreview,
                        onToggleSample = {
                            if (samplePreviewEnabled) {
                                showSamplePassPreview = !showSamplePassPreview
                            }
                        }
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                }

                if (samplePreviewEnabled && showSamplePassPreview) {
                    item {
                        ActiveFastPassCard(
                            booking = Booking(
                                id = 9999,
                                reservationCode = "SAMPLE-FASTPASS-99",
                                mallName = "Nexus Grand Mall & Commercial Towers",
                                floorCode = "B1",
                                slotCode = "B1-A01",
                                startTime = "Today, 11:00 AM",
                                endTime = "Today, 01:00 PM",
                                durationHours = 2.0,
                                totalAmount = 80.0,
                                status = "CONFIRMED",
                                qrToken = "SAMPLE_FASTPASS_TOKEN",
                                vehiclePlate = "KA 03 MH 4921",
                                paymentStatus = "PAID"
                            ),
                            isSamplePass = true,
                            onSimulateEntrance = { onNavigateToEntranceSimulation("SAMPLE_FASTPASS_TOKEN") },
                            onCardClick = {
                                modalBooking = Booking(
                                    id = 9999,
                                    reservationCode = "SAMPLE-FASTPASS-99",
                                    mallName = "Nexus Grand Mall & Commercial Towers",
                                    floorCode = "B1",
                                    slotCode = "B1-A01",
                                    startTime = "Today, 11:00 AM",
                                    endTime = "Today, 01:00 PM",
                                    durationHours = 2.0,
                                    totalAmount = 80.0,
                                    status = "CONFIRMED",
                                    qrToken = "SAMPLE_FASTPASS_TOKEN",
                                    vehiclePlate = "KA 03 MH 4921",
                                    paymentStatus = "PAID"
                                )
                            }
                        )
                        Spacer(modifier = Modifier.height(18.dp))
                    }
                }
            } else {
                itemsIndexed(state.activeBookings, key = { _, b -> b.id }) { bIdx, booking ->
                    Box(modifier = Modifier.bayPilotStaggerEntrance(index = bIdx.coerceAtMost(7))) {
                        ActiveFastPassCard(
                        booking = booking,
                        verifiedPayment = state.verifiedPaymentsByReservationId[booking.id],
                        isSamplePass = false,
                        isCheckingIn = sessionState.isCheckingIn,
                        onSimulateEntrance = { onNavigateToEntranceSimulation(booking.qrToken) },
                        onCardClick = { modalBooking = booking },
                        onCheckIn = {
                            sessionViewModel.checkIn(booking.qrToken) { success ->
                                if (success) {
                                    viewModel.loadBookings()
                                    onNavigateToActiveSession()
                                }
                            }
                        },
                        onViewActiveSession = onNavigateToActiveSession
                    )
                    }
                    Spacer(modifier = Modifier.height(18.dp))
                }
            }
        } else if (state.selectedTab == "holds") {
            // Holds Tab (Screen G & H)
            if (state.pendingHolds.isEmpty()) {
                item {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.fillMaxWidth().padding(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Timer,
                                contentDescription = null,
                                tint = ReservedParking,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "No Temporary Holds Active",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = PrimaryText
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Reserved slot holds with 15-minute countdown windows will appear here.",
                                fontSize = 12.sp,
                                color = SecondaryText
                            )
                        }
                    }
                }
            } else {
                itemsIndexed(state.pendingHolds, key = { _, h -> h.id }) { hIdx, booking ->
                    Box(modifier = Modifier.bayPilotStaggerEntrance(index = hIdx.coerceAtMost(7))) {
                        HoldPassCard(
                        booking = booking,
                        isCancelling = state.cancellingReservationId == booking.id,
                        onCancel = { viewModel.cancelHold(booking.id) },
                        onExpired = { viewModel.loadBookings(preserveMessages = true) },
                        onCardClick = { modalBooking = booking }
                    )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        } else {
            // History Tab
            val pastSessions = sessionState.sessionHistory
            val pastBookings = state.pastBookings
            if (pastSessions.isEmpty() && pastBookings.isEmpty()) {
                item {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.fillMaxWidth().padding(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Receipt,
                                contentDescription = null,
                                tint = SecondaryText,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "No Past Bookings or Trips Recorded",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = PrimaryText
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Completed sessions, cancelled holds, and expired reservations appear here.",
                                fontSize = 12.sp,
                                color = SecondaryText
                            )
                        }
                    }
                }
            } else {
                if (pastSessions.isNotEmpty()) {
                    item {
                        Text(
                            text = "COMPLETED PARKING TRIPS (${pastSessions.size})",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = PrimaryAccent,
                            letterSpacing = 1.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    items(pastSessions) { sess ->
                        PastSessionCard(session = sess)
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                    item {
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }

                if (pastBookings.isNotEmpty()) {
                    item {
                        Text(
                            text = "PAST RESERVATION TICKETS (${pastBookings.size})",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = SecondaryAccent,
                            letterSpacing = 1.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    items(pastBookings) { booking ->
                        PastBookingCard(
                            booking = booking,
                            onCardClick = { modalBooking = booking }
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(80.dp)) // Space for bottom navigation
        }
    }

    // Unified readable Booking & FastPass details dialog
    modalBooking?.let { booking ->
        val latestBooking = (state.activeBookings + state.pendingHolds + state.pastBookings)
            .find { it.id == booking.id } ?: booking
        FastPassDetailsModal(
            booking = latestBooking,
            verifiedPayment = state.verifiedPaymentsByReservationId[latestBooking.id],
            isCheckingIn = sessionState.isCheckingIn,
            isCancelling = state.cancellingReservationId == latestBooking.id,
            onDismiss = { modalBooking = null },
            onSimulateEntrance = {
                val token = latestBooking.qrToken
                modalBooking = null
                onNavigateToEntranceSimulation(token)
            },
            onCheckIn = {
                sessionViewModel.checkIn(latestBooking.qrToken) { success ->
                    if (success) {
                        modalBooking = null
                        viewModel.loadBookings()
                        onNavigateToActiveSession()
                    }
                }
            },
            onCancelHold = {
                viewModel.cancelHold(latestBooking.id) { success ->
                    if (success) {
                        modalBooking = null
                    }
                }
            },
            onViewActiveSession = {
                modalBooking = null
                onNavigateToActiveSession()
            }
        )
    }
}

/**
 * High-Impact Active FastPass Card with Visual QR Matrix Representation
 */
@Composable
fun ActiveFastPassCard(
    booking: Booking,
    verifiedPayment: PaymentRecord? = null,
    isSamplePass: Boolean = false,
    isCheckingIn: Boolean = false,
    onCheckIn: () -> Unit = {},
    onSimulateEntrance: () -> Unit = {},
    onViewActiveSession: () -> Unit = {},
    onCardClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val isQrAuthorized = isSamplePass || booking.hasAuthorizedQrPass
    val isCheckedIn = booking.effectiveStatus == "CHECKED_IN"
    val paymentLabel = when {
        isSamplePass -> "Sample Demo ₹${booking.totalAmount.toInt()}"
        verifiedPayment != null -> "Paid ₹${booking.totalAmount.toInt()} • ${verifiedPayment.paymentReference}"
        booking.isPaid -> "Payment: PAID • ₹${booking.totalAmount.toInt()}"
        else -> "Payment: ${booking.paymentStatus} • Est. ₹${booking.totalAmount.toInt()}"
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(PrimaryCardSurface)
            .border(1.5.dp, HighlightBorder, RoundedCornerShape(20.dp))
            .clickable { onCardClick() }
            .padding(20.dp)
    ) {
        Column {
            // Header with Mall & Status
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = when {
                            isSamplePass -> "FASTPASS ENTRY PASS • SAMPLE PREVIEW"
                            isCheckedIn -> "ACTIVE PARKING ENTRY COMPLETED"
                            isQrAuthorized -> "FASTPASS AUTHORIZED ENTRY PASS"
                            else -> "RESERVATION • ENTRY AUTHORIZATION PENDING"
                        },
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isSamplePass) SecondaryAccent else if (isQrAuthorized || isCheckedIn) PrimaryAccent else ReservedParking,
                        letterSpacing = 1.sp
                    )
                    Text(
                        text = booking.mallName,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = PrimaryText
                    )
                }
                StatusBadge(status = booking.effectiveStatus)
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Bay & Vehicle Badge Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(ElevatedSurface)
                    .border(1.dp, SubtleBorders, RoundedCornerShape(12.dp))
                    .padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "ASSIGNED BAY",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = SecondaryText,
                        letterSpacing = 0.8.sp
                    )
                    Text(
                        text = booking.slotCode,
                        style = TabularNumberStyle.copy(
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = PrimaryAccent
                        )
                    )
                }

                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(30.dp)
                        .background(SubtleBorders)
                )

                Column {
                    Text(
                        text = "DECK LEVEL",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = SecondaryText,
                        letterSpacing = 0.8.sp
                    )
                    Text(
                        text = booking.floorCode,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = PrimaryText
                    )
                }

                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(30.dp)
                        .background(SubtleBorders)
                )

                Column {
                    Text(
                        text = "VEHICLE PLATE",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = SecondaryText,
                        letterSpacing = 0.8.sp
                    )
                    Text(
                        text = booking.vehiclePlate,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = PrimaryText
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // High-Contrast QR Code Surface ONLY when backend-authorized or explicit sample toggle
            if (isQrAuthorized) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White)
                        .clickable { onCardClick() }
                        .padding(18.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier.size(164.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.QrCode2,
                                contentDescription = "FastPass QR Code",
                                tint = Color.Black,
                                modifier = Modifier.size(152.dp)
                            )
                            BayPilotQrLaserScanner(
                                active = !isSamplePass,
                                accentColor = if (isSamplePass) Color(0xFFDC2626) else AvailableParking,
                                modifier = Modifier.size(160.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = booking.reservationCode,
                            style = TabularNumberStyle.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.Black,
                                letterSpacing = 1.sp
                            )
                        )
                        if (isSamplePass) {
                            Text(
                                text = "SAMPLE PREVIEW ONLY • NOT ACTIVE AT PHYSICAL GATE",
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFDC2626),
                                letterSpacing = 0.5.sp
                            )
                        } else {
                            Text(
                                text = "PRESENT AT GATE SCANNER • TAP FOR DETAILS",
                                fontSize = 8.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF16A34A),
                                letterSpacing = 0.5.sp
                            )
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(ElevatedSurface)
                        .border(1.dp, if (isCheckedIn) AvailableParking.copy(alpha = 0.45f) else ReservedParking.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                        .padding(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (isCheckedIn) Icons.Default.CheckCircle else Icons.Default.Lock,
                            contentDescription = null,
                            tint = if (isCheckedIn) AvailableParking else ReservedParking,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = if (isCheckedIn) "Gate Entry Completed" else "FastPass QR Not Available",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = PrimaryText
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = if (isCheckedIn) {
                                    "Vehicle is checked in (${booking.reservationCode}). View the live parking session timer below."
                                } else {
                                    "Gate QR is withheld until reservation status is CONFIRMED with verified PAID settlement and valid token."
                                },
                                fontSize = 11.sp,
                                color = SecondaryText,
                                lineHeight = 15.sp
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Time, Validity & Honest Payment State
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.AccessTime,
                        contentDescription = null,
                        tint = PrimaryAccent,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "${booking.startTime} – ${booking.endTime}",
                        fontSize = 11.5.sp,
                        color = SecondaryText
                    )
                }

                Text(
                    text = paymentLabel,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (booking.isPaid) AvailableParking else ReservedParking
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Direct Action Buttons — strictly authorized flows only
            if (isCheckedIn) {
                ParkSmartButton(
                    text = "View Live Session & Timer",
                    icon = Icons.Default.Timer,
                    onClick = onViewActiveSession,
                    modifier = Modifier.fillMaxWidth()
                )
            } else if (!isSamplePass && booking.hasAuthorizedQrPass) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ParkSmartButton(
                        text = "Simulate Smart Entrance",
                        icon = Icons.Default.Security,
                        onClick = onSimulateEntrance,
                        modifier = Modifier.fillMaxWidth()
                    )
                    ParkSmartSecondaryButton(
                        text = if (isCheckingIn) "Authorizing Gate Entry..." else "Check In at Gate",
                        icon = Icons.Default.QrCode2,
                        enabled = !isCheckingIn,
                        onClick = onCheckIn,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "SOFTWARE SIMULATION ONLY — No physical boom barrier or on-site hardware has been activated.",
                        fontSize = 10.sp,
                        color = SecondaryText,
                        lineHeight = 14.sp
                    )
                }
            } else if (isSamplePass) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ParkSmartButton(
                        text = "Simulate Smart Entrance (Sample)",
                        icon = Icons.Default.Security,
                        onClick = onSimulateEntrance,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "SOFTWARE SIMULATION ONLY — No physical boom barrier or on-site hardware has been activated.",
                        fontSize = 10.sp,
                        color = SecondaryText,
                        lineHeight = 14.sp
                    )
                }
            } else {
                ParkSmartSecondaryButton(
                    text = "View Booking Details",
                    icon = Icons.Default.Info,
                    onClick = onCardClick,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

/**
 * Past Completed Parking Session Row Card
 */
@Composable
fun PastSessionCard(
    session: ParkingSession,
    modifier: Modifier = Modifier
) {
    GlassCard(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = session.mallName,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = PrimaryText
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Bay ${session.slotCode} • Deck ${session.floorCode} • ${session.vehiclePlate}",
                    fontSize = 12.sp,
                    color = SecondaryText
                )
            }

            StatusBadge(status = session.status)
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(ElevatedSurface)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${session.entryTime} – ${session.exitTime ?: "Completed"}",
                fontSize = 11.sp,
                color = SecondaryText
            )

            Text(
                text = if (session.totalFee > 0) "Fee: ₹${session.totalFee.toInt()}" else "Settled",
                style = TabularNumberStyle.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = AvailableParking
                )
            )
        }
    }
}

/**
 * Past Completed Booking Row Card
 */
@Composable
fun PastBookingCard(
    booking: Booking,
    onCardClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    GlassCard(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onCardClick() }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = booking.mallName,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = PrimaryText
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Bay ${booking.slotCode} • Deck ${booking.floorCode} • ${booking.vehiclePlate}",
                    fontSize = 12.sp,
                    color = SecondaryText
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${booking.startTime} – ${booking.endTime}",
                    fontSize = 11.sp,
                    color = SecondaryText
                )
            }

            StatusBadge(status = booking.effectiveStatus)
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(SecondaryBackground)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Ref: ${booking.reservationCode} • ${booking.paymentStatus}",
                fontSize = 11.sp,
                color = SecondaryText
            )
            Text(
                text = "₹${booking.totalAmount.toInt()}.00",
                style = TabularNumberStyle.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = PrimaryText
                )
            )
        }
    }
}

@Composable
fun EmptyPassesState(
    onExplore: () -> Unit,
    showSampleToggle: Boolean = false,
    isSampleShowing: Boolean = false,
    onToggleSample: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(ElevatedSurface)
            .border(1.dp, SubtleBorders, RoundedCornerShape(16.dp))
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Default.DirectionsCar,
                contentDescription = null,
                tint = SecondaryText,
                modifier = Modifier.size(44.dp)
            )
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "No Active Parking Passes",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = PrimaryText
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Reserve a parking bay at any connected smart mall to generate your FastPass QR.",
                fontSize = 12.sp,
                color = SecondaryText,
                lineHeight = 16.sp,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            Spacer(modifier = Modifier.height(18.dp))
            ParkSmartButton(
                text = "Explore Available Hubs",
                onClick = onExplore,
                modifier = Modifier.fillMaxWidth()
            )

            if (showSampleToggle) {
                Spacer(modifier = Modifier.height(10.dp))
                ParkSmartSecondaryButton(
                    text = if (isSampleShowing) "Hide Sample FastPass" else "Preview Sample FastPass",
                    icon = Icons.Default.Visibility,
                    onClick = onToggleSample,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

/**
 * Pending Reservation Hold Pass Card with Expiry Countdown & Cancellation
 */
@Composable
fun HoldPassCard(
    booking: Booking,
    isCancelling: Boolean = false,
    onCancel: () -> Unit,
    onExpired: () -> Unit = {},
    onCardClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var showCancelConfirm by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(PrimaryCardSurface)
            .border(1.5.dp, ReservedParking.copy(alpha = 0.7f), RoundedCornerShape(18.dp))
            .clickable { onCardClick() }
            .padding(18.dp)
    ) {
        Column {
            // Header with Mall & Status
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = "TEMPORARY SLOT HOLD • UNPAID",
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = ReservedParking,
                        letterSpacing = 1.1.sp
                    )
                    Text(
                        text = booking.mallName,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = PrimaryText
                    )
                }
                StatusBadge(status = booking.effectiveStatus)
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Bay, Deck & Vehicle specs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(ElevatedSurface)
                    .border(1.dp, SubtleBorders, RoundedCornerShape(12.dp))
                    .padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "HELD BAY",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = SecondaryText,
                        letterSpacing = 0.8.sp
                    )
                    Text(
                        text = booking.slotCode,
                        style = TabularNumberStyle.copy(
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = ReservedParking
                        )
                    )
                }

                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(28.dp)
                        .background(SubtleBorders)
                )

                Column {
                    Text(
                        text = "DECK",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = SecondaryText,
                        letterSpacing = 0.8.sp
                    )
                    Text(
                        text = booking.floorCode,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = PrimaryText
                    )
                }

                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(28.dp)
                        .background(SubtleBorders)
                )

                Column {
                    Text(
                        text = "VEHICLE",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = SecondaryText,
                        letterSpacing = 0.8.sp
                    )
                    Text(
                        text = booking.vehiclePlate,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = PrimaryText
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Countdown Timer Card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFFFFFBEB))
                    .border(1.dp, ReservedParking.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                    .padding(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Timer,
                            contentDescription = null,
                            tint = ReservedParking,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Expiry Window:",
                            fontSize = 12.sp,
                            color = SecondaryText,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    CountdownTimerText(
                        expiresAtIso = booking.expiresAt,
                        onExpired = onExpired,
                        modifier = Modifier
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Explanatory Status Note (QR withheld until payment)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(ElevatedSurface)
                    .border(1.dp, SubtleBorders, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = ReservedParking,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Payment Status: ${booking.paymentStatus}. FastPass QR & gate check-in stay locked until payment completes.",
                        fontSize = 10.sp,
                        color = SecondaryText,
                        lineHeight = 13.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Cancel Hold & Details Actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = "Ref: ${booking.reservationCode} • #${booking.id}",
                        fontSize = 11.sp,
                        color = SecondaryText,
                        style = TabularNumberStyle
                    )
                    Text(
                        text = "${booking.durationHours.toInt()}h • Est. ₹${booking.totalAmount.toInt()}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = PrimaryText,
                        style = TabularNumberStyle
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .border(1.dp, SubtleBorders, RoundedCornerShape(8.dp))
                            .clickable { onCardClick() }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = "Details",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = PrimaryAccent
                        )
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .border(1.dp, OccupiedParking.copy(alpha = if (isCancelling) 0.4f else 1f), RoundedCornerShape(8.dp))
                            .clickable(enabled = !isCancelling) { showCancelConfirm = true }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = if (isCancelling) "Releasing..." else "Cancel Hold",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isCancelling) SecondaryText else OccupiedParking
                        )
                    }
                }
            }
        }
    }

    if (showCancelConfirm) {
        CancelHoldConfirmDialog(
            booking = booking,
            onConfirm = {
                showCancelConfirm = false
                onCancel()
            },
            onDismiss = { showCancelConfirm = false }
        )
    }
}

/**
 * High-Contrast Expanded FastPass Details Dialog Modal.
 */
@Composable
fun FastPassDetailsModal(
    booking: Booking,
    verifiedPayment: PaymentRecord? = null,
    isCheckingIn: Boolean = false,
    isCancelling: Boolean = false,
    onDismiss: () -> Unit,
    onSimulateEntrance: () -> Unit,
    onCheckIn: () -> Unit = {},
    onCancelHold: () -> Unit = {},
    onViewActiveSession: () -> Unit = {}
) {
    val isSamplePass = booking.reservationCode.startsWith("SAMPLE-")
    val isQrAuthorized = isSamplePass || booking.hasAuthorizedQrPass
    val effStatus = booking.effectiveStatus
    var showCancelConfirm by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(PrimaryCardSurface)
                .border(1.5.dp, if (isQrAuthorized) HighlightBorder else SubtleBorders, RoundedCornerShape(22.dp))
                .padding(20.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = when {
                                isSamplePass -> "SAMPLE FASTPASS PREVIEW"
                                isQrAuthorized -> "AUTHORIZED FASTPASS TICKET"
                                effStatus == "CHECKED_IN" -> "ACTIVE CHECKED-IN PASS"
                                effStatus in listOf("PENDING_PAYMENT", "PENDING") -> "TEMPORARY SLOT HOLD"
                                else -> "RESERVATION DETAILS"
                            },
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isQrAuthorized) PrimaryAccent else ReservedParking,
                            letterSpacing = 1.1.sp
                        )
                        Text(
                            text = booking.mallName,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = PrimaryText
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(ElevatedSurface)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = SecondaryText,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                if (isQrAuthorized) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.White)
                            .padding(14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                modifier = Modifier.size(136.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.QrCode2,
                                    contentDescription = "FastPass Full QR",
                                    tint = Color.Black,
                                    modifier = Modifier.size(124.dp)
                                )
                                BayPilotQrLaserScanner(
                                    active = !isSamplePass,
                                    accentColor = if (isSamplePass) Color(0xFFDC2626) else AvailableParking,
                                    modifier = Modifier.size(132.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = booking.reservationCode,
                                style = TabularNumberStyle.copy(
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.Black,
                                    letterSpacing = 1.sp
                                )
                            )
                            Text(
                                text = if (isSamplePass) "SAMPLE PREVIEW ONLY • NOT VALID AT GATE" else "AUTHORIZED GATE PASS",
                                fontSize = 8.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isSamplePass) Color(0xFFDC2626) else Color(0xFF16A34A),
                                letterSpacing = 0.6.sp
                            )
                        }
                    }
                } else {
                    val explanation = when (effStatus) {
                        "PENDING_PAYMENT", "PENDING" ->
                            "Payment is pending (${booking.paymentStatus}). FastPass QR and gate check-in stay locked until payment completes."
                        "CHECKED_IN" ->
                            "Your vehicle has already checked in with this reservation. Open Live Session to track active parking time and checkout."
                        "EXPIRED" ->
                            "This reservation hold expired before payment completion. The bay was released automatically."
                        "CANCELLED" ->
                            "This reservation was cancelled and its bay was released back to facility availability."
                        else ->
                            "FastPass QR requires a CONFIRMED reservation with verified PAID settlement."
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(ElevatedSurface)
                            .border(1.dp, SubtleBorders, RoundedCornerShape(12.dp))
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (effStatus == "CHECKED_IN") Icons.Default.CheckCircle else Icons.Default.Lock,
                            contentDescription = null,
                            tint = if (effStatus == "CHECKED_IN") AvailableParking else ReservedParking,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = explanation,
                            fontSize = 11.5.sp,
                            color = SecondaryText,
                            lineHeight = 16.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(ElevatedSurface)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BookingDetailRow("Reference", "${booking.reservationCode} (#${booking.id})", SecondaryText)
                    BookingDetailRow("Status", effStatus.replace('_', ' '), if (isQrAuthorized || effStatus == "CHECKED_IN") PrimaryAccent else PrimaryText)
                    BookingDetailRow("Bay & Deck", "${booking.floorCode} • ${booking.slotCode}", PrimaryAccent)
                    BookingDetailRow("Vehicle", booking.vehiclePlate, PrimaryText)
                    BookingDetailRow("Duration", "${booking.durationHours.toInt().coerceAtLeast(1)}h", PrimaryText)
                    BookingDetailRow("Schedule", "${booking.startTime} – ${booking.endTime}", PrimaryText)
                    if (booking.isHold && booking.expiresAt != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = "Hold Window", fontSize = 12.sp, color = SecondaryText)
                            CountdownTimerText(expiresAtIso = booking.expiresAt)
                        }
                    }
                    val paymentSummary = when {
                        isSamplePass -> "SAMPLE PAID"
                        verifiedPayment != null -> "PAID (${verifiedPayment.paymentReference})"
                        booking.isPaid -> "PAID"
                        else -> booking.paymentStatus
                    }
                    BookingDetailRow(
                        label = "Payment",
                        value = "$paymentSummary • ₹${booking.totalAmount.toInt()}",
                        valueColor = if (booking.isPaid || isSamplePass) AvailableParking else ReservedParking
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                if (effStatus == "CHECKED_IN") {
                    ParkSmartButton(
                        text = "View Live Session & Timer",
                        icon = Icons.Default.Timer,
                        onClick = onViewActiveSession,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else if (isQrAuthorized) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ParkSmartButton(
                            text = if (isSamplePass) "Simulate Smart Entrance (Sample)" else "Open Gate Scanner & Barrier",
                            icon = Icons.Default.Security,
                            onClick = onSimulateEntrance,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (!isSamplePass) {
                            ParkSmartSecondaryButton(
                                text = if (isCheckingIn) "Authorizing Gate Entry..." else "Check In at Gate",
                                icon = Icons.Default.QrCode2,
                                enabled = !isCheckingIn,
                                onClick = onCheckIn,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Text(
                            text = "SOFTWARE SIMULATION ONLY — No physical boom barrier or on-site hardware has been activated.",
                            fontSize = 10.sp,
                            color = SecondaryText,
                            lineHeight = 14.sp
                        )
                    }
                } else if (effStatus in listOf("PENDING_PAYMENT", "PENDING")) {
                    ParkSmartSecondaryButton(
                        text = if (isCancelling) "Releasing Temporary Hold..." else "Cancel Temporary Hold",
                        icon = Icons.Default.Close,
                        enabled = !isCancelling,
                        onClick = { showCancelConfirm = true },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }

    if (showCancelConfirm) {
        CancelHoldConfirmDialog(
            booking = booking,
            onConfirm = {
                showCancelConfirm = false
                onCancelHold()
            },
            onDismiss = { showCancelConfirm = false }
        )
    }
}

@Composable
private fun CancelHoldConfirmDialog(
    booking: Booking,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.bayPilotDialogReveal(),
        title = {
            Text(
                text = "Cancel Temporary Hold?",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = PrimaryText
            )
        },
        text = {
            Text(
                text = "Releasing temporary hold ${booking.reservationCode} at ${booking.mallName} will cancel your reservation and make Bay ${booking.slotCode} available to other drivers immediately.",
                fontSize = 13.sp,
                color = SecondaryText
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(text = "Release Slot", color = OccupiedParking, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = "Keep Hold", color = SecondaryText)
            }
        },
        containerColor = ElevatedSurface,
        tonalElevation = 6.dp
    )
}

@Composable
private fun BookingDetailRow(
    label: String,
    value: String,
    valueColor: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = SecondaryText,
            modifier = Modifier.padding(end = 12.dp)
        )
        Text(
            text = value,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = valueColor
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF080B12)
@Composable
fun BookingsScreenPreview() {
    ParkSmartTheme {
        BookingsScreen(onNavigateToHome = {})
    }
}
