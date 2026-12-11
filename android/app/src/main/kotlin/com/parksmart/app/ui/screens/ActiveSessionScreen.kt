package com.parksmart.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.LocalParking
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SyncProblem
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.parksmart.app.data.model.ActiveSessionDetail
import com.parksmart.app.data.model.PaymentRecord
import com.parksmart.app.data.model.PaymentVerificationState
import com.parksmart.app.ui.components.GlassCard
import com.parksmart.app.ui.components.ParkSmartButton
import com.parksmart.app.ui.components.ParkSmartSecondaryButton
import com.parksmart.app.ui.components.SkeletonPlaceholder
import com.parksmart.app.ui.components.StatusBadge
import com.parksmart.app.ui.theme.AvailableParking
import com.parksmart.app.ui.theme.ElevatedSurface
import com.parksmart.app.ui.theme.HighlightBorder
import com.parksmart.app.ui.theme.MainBackground
import com.parksmart.app.ui.theme.OccupiedParking
import com.parksmart.app.ui.theme.PrimaryAccent
import com.parksmart.app.ui.theme.PrimaryCardSurface
import com.parksmart.app.ui.theme.PrimaryText
import com.parksmart.app.ui.theme.ReservedParking
import com.parksmart.app.ui.theme.SecondaryText
import com.parksmart.app.ui.theme.SubtleBorders
import com.parksmart.app.ui.theme.TabularNumberStyle
import com.parksmart.app.ui.viewmodel.ParkingSessionViewModel
import com.parksmart.app.ui.viewmodel.ViewModelFactory
import java.util.Locale

@Composable
fun ActiveSessionScreen(
    onBack: () -> Unit,
    onViewCheckoutSummary: () -> Unit,
    onNavigateToBookings: () -> Unit,
    onNavigateToHome: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ParkingSessionViewModel = viewModel(factory = ViewModelFactory.getInstance(LocalContext.current))
) {
    val state by viewModel.uiState.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(Unit) {
        viewModel.loadActiveSession()
    }

    CheckoutFlowDialogs(
        state = state,
        viewModel = viewModel,
        onNavigateToBookings = onNavigateToBookings,
        onNavigateToHome = onNavigateToHome
    )

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onAppForegrounded()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Barrier Simulation Modal when newly checked in
    if (state.showBarrierAnimation) {
        val checkIn = state.checkInResult
        AlertDialog(
            onDismissRequest = { viewModel.dismissBarrierAnimation() },
            containerColor = PrimaryCardSurface,
            shape = RoundedCornerShape(20.dp),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(AvailableParking.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = AvailableParking,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "Gate Barrier OPEN",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = PrimaryText
                    )
                }
            },
            text = {
                Column {
                    Text(
                        text = checkIn?.message ?: "Check-in verified. Virtual gate access authorized. No physical barrier hardware was activated.",
                        fontSize = 13.sp,
                        color = SecondaryText,
                        lineHeight = 18.sp
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(ElevatedSurface)
                            .border(1.dp, SubtleBorders, RoundedCornerShape(10.dp))
                            .padding(12.dp)
                    ) {
                        Column {
                            Text(
                                text = "ASSIGNED PARKING SPOT",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = PrimaryAccent,
                                letterSpacing = 1.sp
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Bay ${checkIn?.slotCode ?: "N/A"} • Deck ${checkIn?.floorCode ?: "N/A"}",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = PrimaryText
                            )
                            Text(
                                text = checkIn?.mallName ?: "Facility",
                                fontSize = 11.sp,
                                color = SecondaryText
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "SOFTWARE SIMULATION ONLY — No physical boom barrier or on-site hardware has been activated.",
                        fontSize = 9.sp,
                        color = SecondaryText,
                        lineHeight = 13.sp
                    )
                }
            },
            confirmButton = {
                ParkSmartButton(
                    text = "Proceed to Active Session",
                    onClick = { viewModel.dismissBarrierAnimation() },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MainBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // 1. Fixed Top Navigation Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(ElevatedSurface)
                    .border(1.dp, SubtleBorders, CircleShape)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = PrimaryText,
                    modifier = Modifier.size(18.dp)
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "LIVE PARKING SESSION",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = PrimaryAccent,
                    letterSpacing = 1.2.sp
                )
                Text(
                    text = state.activeSession?.sessionCode ?: "Session Monitor",
                    style = TabularNumberStyle.copy(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = PrimaryText
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = { viewModel.loadActiveSession() },
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(ElevatedSurface)
                    .border(1.dp, SubtleBorders, CircleShape)
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Refresh session",
                    tint = PrimaryText,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // 2. Scrollable Session Dashboard Body
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            contentPadding = PaddingValues(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Offline / Reboot / Stale Clock Notice
            if (state.isRebootDetectedOffline) {
                item {
                    SessionStatusBanner(
                        icon = Icons.Default.SyncProblem,
                        accent = OccupiedParking,
                        text = "DEVICE REBOOTED WHILE OFFLINE — Timer held at last server-verified snapshot until connection restores."
                    )
                }
            } else if (state.isOffline && state.activeSession != null) {
                item {
                    SessionStatusBanner(
                        icon = Icons.Default.CloudOff,
                        accent = ReservedParking,
                        text = "OFFLINE / STALE — Monotonic timer continues from last server sync. Reconnecting for live penalty & clock updates..."
                    )
                }
            } else if (state.isStaleData && state.activeSession != null) {
                item {
                    SessionStatusBanner(
                        icon = Icons.Default.SyncProblem,
                        accent = ReservedParking,
                        text = "RESTORED SNAPSHOT — Syncing latest server clock and charges..."
                    )
                }
            }

            // Inline reconciliation notice during timeout recovery
            if (state.isReconcilingCheckout || state.checkoutReconciliationMessage != null) {
                item {
                    SessionStatusBanner(
                        icon = Icons.Default.SyncProblem,
                        accent = ReservedParking,
                        text = state.checkoutReconciliationMessage ?: "Verifying checkout outcome with server..."
                    )
                }
            }

            // Inline error notice when session exists but refresh/checkout failed cleanly
            if (state.errorMessage != null && state.activeSession != null) {
                item {
                    SessionStatusBanner(
                        icon = Icons.Default.Warning,
                        accent = OccupiedParking,
                        text = state.errorMessage ?: "Unable to refresh session"
                    )
                }
            }

            if (state.isLoading && state.activeSession == null) {
                item {
                    SkeletonPlaceholder(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(250.dp)
                            .clip(RoundedCornerShape(20.dp))
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    SkeletonPlaceholder(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(170.dp)
                            .clip(RoundedCornerShape(20.dp))
                    )
                }
            } else if (state.activeSession == null && state.errorMessage != null) {
                item {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp)
                        ) {
                            Icon(
                                imageVector = if (state.isOffline) Icons.Default.CloudOff else Icons.Default.Warning,
                                contentDescription = null,
                                tint = OccupiedParking,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = if (state.isOffline) "Session Unavailable Offline" else "Session Access Unavailable",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = PrimaryText
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = state.errorMessage ?: "Could not load your active session.",
                                fontSize = 12.sp,
                                color = SecondaryText,
                                textAlign = TextAlign.Center,
                                lineHeight = 18.sp
                            )
                            Spacer(modifier = Modifier.height(18.dp))
                            ParkSmartButton(
                                text = "Retry Server Sync",
                                onClick = { viewModel.loadActiveSession() },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            ParkSmartSecondaryButton(
                                text = "View My Reservations",
                                onClick = onNavigateToBookings,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            } else if (state.activeSession == null) {
                item {
                    Spacer(modifier = Modifier.height(24.dp))
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(ElevatedSurface)
                                    .border(1.dp, SubtleBorders, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.LocalParking,
                                    contentDescription = null,
                                    tint = SecondaryText,
                                    modifier = Modifier.size(32.dp)
                                )
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            Text(
                                text = "No Active Parking Session",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = PrimaryText
                            )

                            Spacer(modifier = Modifier.height(6.dp))

                            Text(
                                text = "You do not have a checked-in vehicle at any BayPilot facility. Check in with a confirmed FastPass or explore nearby hubs.",
                                fontSize = 12.sp,
                                color = SecondaryText,
                                lineHeight = 18.sp,
                                textAlign = TextAlign.Center
                            )

                            Spacer(modifier = Modifier.height(22.dp))

                            ParkSmartButton(
                                text = "View My Reservations",
                                onClick = onNavigateToBookings,
                                modifier = Modifier.fillMaxWidth()
                            )

                            Spacer(modifier = Modifier.height(10.dp))

                            ParkSmartSecondaryButton(
                                text = "Explore Parking Hubs",
                                onClick = onNavigateToHome,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            } else {
                val session = state.activeSession!!

                item {
                    ActiveTimerCard(
                        elapsedSeconds = state.elapsedSeconds,
                        bookedDurationSeconds = state.bookedDurationSeconds,
                        remainingSeconds = state.remainingSeconds,
                        isWithinGrace = state.isWithinGrace,
                        isOverstay = state.isOverstay,
                        graceRemainingSeconds = state.graceRemainingSeconds,
                        chargeableOverstayMinutes = state.liveChargeableOverstayMinutes,
                        overstayFeeEstimate = state.overstayFeeEstimate,
                        isTimeSynchronized = state.isTimeSynchronized,
                        isStaleOrOffline = state.isOffline || state.isStaleData || state.isRebootDetectedOffline,
                        session = session
                    )
                }

                item {
                    SessionDetailsCard(
                        session = session,
                        paymentState = state.paymentVerificationState,
                        verifiedPayment = state.verifiedPaymentRecord,
                        baseFeeEstimate = state.baseFeeEstimate,
                        overstayFeeEstimate = state.overstayFeeEstimate
                    )
                }
            }
        }

        // 3. Pinned Bottom CTAs when active session exists (always reachable above Android nav bar)
        if (state.activeSession != null) {
            val isBusy = state.isCheckingOut || state.isReconcilingCheckout
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = ElevatedSurface,
                shadowElevation = 8.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(width = 1.dp, color = SubtleBorders)
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ParkSmartButton(
                        text = when {
                            state.isReconcilingCheckout -> "Reconciling with Server..."
                            state.isCheckingOut -> "Completing Check Out..."
                            else -> "Check Out & Exit"
                        },
                        icon = Icons.AutoMirrored.Filled.ExitToApp,
                        enabled = !isBusy,
                        onClick = { viewModel.requestCheckoutConfirmation() },
                        modifier = Modifier.fillMaxWidth()
                    )
                    ParkSmartSecondaryButton(
                        text = "View Itemized Charge Summary",
                        icon = Icons.Default.Receipt,
                        enabled = !isBusy,
                        onClick = onViewCheckoutSummary,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "SOFTWARE SIMULATION ONLY — Razorpay remains paused; checkout updates backend session & releases bay.",
                        fontSize = 10.sp,
                        color = SecondaryText,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

/**
 * Shared backend-authoritative Check-Out Confirmation & Completed Receipt modals
 * used by both ActiveSessionScreen and CheckoutSummaryScreen.
 */
@Composable
internal fun CheckoutFlowDialogs(
    state: com.parksmart.app.ui.viewmodel.ParkingSessionUiState,
    viewModel: ParkingSessionViewModel,
    onNavigateToBookings: () -> Unit,
    onNavigateToHome: () -> Unit
) {
    val active = state.activeSession
    if (state.showCheckoutConfirmDialog && active != null) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissCheckoutConfirmation() },
            containerColor = PrimaryCardSurface,
            shape = RoundedCornerShape(20.dp),
            title = {
                Text(
                    text = "Confirm Parking Check Out",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = PrimaryText
                )
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Confirm exit for Bay ${active.slotCode} (${active.floorCode}) at ${active.mallName}. Final charges will be calculated authoritatively by the BayPilot server.",
                        fontSize = 12.5.sp,
                        color = SecondaryText,
                        lineHeight = 18.sp
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = ElevatedSurface,
                        border = BorderStroke(1.dp, SubtleBorders)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            SessionMetaRow("Session Code", active.sessionCode)
                            SessionMetaRow("Vehicle", active.vehiclePlate)
                            SessionMetaRow(
                                "Estimated Due",
                                "₹${String.format(Locale.US, "%.2f", state.totalEstimatedDue)}"
                            )
                            if (state.isOverstay) {
                                SessionMetaRow(
                                    "Overstay Estimate",
                                    "₹${String.format(Locale.US, "%.2f", state.overstayFeeEstimate)}"
                                )
                            }
                        }
                    }
                    Text(
                        text = "SOFTWARE SIMULATION ONLY — Online Razorpay settlement remains paused; any overstay penalty records as PENDING until settlement.",
                        fontSize = 10.sp,
                        color = ReservedParking,
                        lineHeight = 14.sp
                    )
                }
            },
            confirmButton = {
                ParkSmartButton(
                    text = "Confirm Check Out",
                    enabled = !state.isCheckingOut && !state.isReconcilingCheckout,
                    onClick = { viewModel.checkOut() },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            dismissButton = {
                ParkSmartSecondaryButton(
                    text = "Keep Parking",
                    enabled = !state.isCheckingOut && !state.isReconcilingCheckout,
                    onClick = { viewModel.dismissCheckoutConfirmation() },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        )
    }

    val receipt = state.checkOutResult
    if (state.showCheckoutCompletedModal && receipt != null) {
        val hours = receipt.durationMinutes / 60
        val mins = receipt.durationMinutes % 60
        val durLabel = if (hours > 0) "${hours}h ${mins}m (${receipt.durationMinutes} min)" else "${receipt.durationMinutes} min"
        val isPendingPayment = !receipt.paymentStatus.equals("PAID", ignoreCase = true)

        AlertDialog(
            onDismissRequest = { viewModel.dismissCheckoutCompletedModal() },
            containerColor = PrimaryCardSurface,
            shape = RoundedCornerShape(20.dp),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(AvailableParking.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = AvailableParking,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "Checkout Completed",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = PrimaryText
                        )
                        Text(
                            text = receipt.sessionCode ?: "Session #${receipt.sessionId}",
                            style = TabularNumberStyle.copy(fontSize = 11.sp, color = PrimaryAccent)
                        )
                    }
                }
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = receipt.message,
                        fontSize = 12.sp,
                        color = SecondaryText,
                        lineHeight = 17.sp
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = ElevatedSurface,
                        border = BorderStroke(1.dp, SubtleBorders)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            SessionMetaRow("Bay", receipt.slotCode ?: "Assigned Bay")
                            SessionMetaRow("Duration", durLabel)
                            SessionMetaRow("Base Fee", "₹${String.format(Locale.US, "%.2f", receipt.baseFee)}")
                            if (receipt.isOverstay || receipt.overstayPenaltyFee > 0.0) {
                                SessionMetaRow(
                                    "Overstay Penalty",
                                    "₹${String.format(Locale.US, "%.2f", receipt.overstayPenaltyFee)}"
                                )
                            }
                            HorizontalDivider(color = SubtleBorders)
                            SessionMetaRow("Authoritative Total", "₹${String.format(Locale.US, "%.2f", receipt.totalFee)}")
                            SessionMetaRow("Payment Status", receipt.paymentStatus)
                            SessionMetaRow("Checkout Settlement", receipt.checkoutPaymentStatus)
                            SessionMetaRow("Exit Barrier", receipt.exitBarrierStatus)
                        }
                    }
                    if (isPendingPayment) {
                        Text(
                            text = "Any pending overstay charges remain unpaid while Razorpay processing is paused.",
                            fontSize = 10.5.sp,
                            color = ReservedParking,
                            lineHeight = 14.sp
                        )
                    }
                    Text(
                        text = receipt.disclaimer,
                        fontSize = 9.5.sp,
                        color = SecondaryText,
                        lineHeight = 13.sp
                    )
                }
            },
            confirmButton = {
                ParkSmartButton(
                    text = "Done (Explore Hubs)",
                    onClick = {
                        viewModel.dismissCheckoutCompletedModal()
                        onNavigateToHome()
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            dismissButton = {
                ParkSmartSecondaryButton(
                    text = "View Bookings",
                    onClick = {
                        viewModel.dismissCheckoutCompletedModal()
                        onNavigateToBookings()
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        )
    }
}

@Composable
private fun SessionStatusBanner(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accent: Color,
    text: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(accent.copy(alpha = 0.14f))
            .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = PrimaryText,
            lineHeight = 15.sp
        )
    }
}

@Composable
fun ActiveTimerCard(
    elapsedSeconds: Long,
    bookedDurationSeconds: Long,
    remainingSeconds: Long,
    isWithinGrace: Boolean,
    isOverstay: Boolean,
    graceRemainingSeconds: Long,
    chargeableOverstayMinutes: Int,
    overstayFeeEstimate: Double,
    isTimeSynchronized: Boolean,
    isStaleOrOffline: Boolean,
    session: ActiveSessionDetail,
    modifier: Modifier = Modifier
) {
    val timerHours = elapsedSeconds / 3600
    val timerMinutes = (elapsedSeconds % 3600) / 60
    val timerSecs = elapsedSeconds % 60
    val formattedElapsed = String.format(Locale.US, "%02d:%02d:%02d", timerHours, timerMinutes, timerSecs)

    val phaseColor = when {
        isOverstay -> OccupiedParking
        isWithinGrace -> ReservedParking
        else -> PrimaryAccent
    }
    val phaseLabel = when {
        isOverstay -> "OVERSTAY ACTIVE"
        isWithinGrace -> "GRACE PERIOD"
        else -> "NORMAL PARKING"
    }

    val progress = if (bookedDurationSeconds > 0) {
        (elapsedSeconds.toFloat() / bookedDurationSeconds.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(
                if (isOverstay) Color(0xFFFEF2F2) else PrimaryCardSurface
            )
            .border(1.5.dp, phaseColor.copy(alpha = 0.7f), RoundedCornerShape(22.dp))
            .padding(20.dp)
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (isOverstay) OccupiedParking else if (isWithinGrace) ReservedParking else AvailableParking)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = phaseLabel,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isOverstay) OccupiedParking else if (isWithinGrace) ReservedParking else AvailableParking,
                        letterSpacing = 1.sp
                    )
                }

                StatusBadge(status = session.status)
            }

            Spacer(modifier = Modifier.height(18.dp))

            Text(
                text = "ELAPSED DURATION",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = SecondaryText,
                letterSpacing = 1.2.sp
            )

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = formattedElapsed,
                style = TabularNumberStyle.copy(
                    fontSize = 44.sp,
                    fontWeight = FontWeight.Bold,
                    color = phaseColor,
                    letterSpacing = 2.sp
                )
            )

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = when {
                    isStaleOrOffline -> "Monotonic timer • Last server sync cached"
                    isTimeSynchronized -> "Server-calibrated monotonic timer"
                    else -> "Active timer"
                },
                fontSize = 10.sp,
                color = if (isStaleOrOffline) ReservedParking else SecondaryText
            )

            if (bookedDurationSeconds > 0) {
                Spacer(modifier = Modifier.height(12.dp))
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = phaseColor,
                    trackColor = ElevatedSurface
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            if (isOverstay) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(OccupiedParking.copy(alpha = 0.14f))
                        .border(1.dp, OccupiedParking.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                        .padding(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = OccupiedParking,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "OVERSTAY PENALTY ACCRUING ($chargeableOverstayMinutes min chargeable)",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = OccupiedParking
                            )
                            Text(
                                text = "Estimated Charge (Not Paid): ₹${String.format(Locale.US, "%.2f", overstayFeeEstimate)} • Rate ₹${session.overstayPenaltyRate.toInt()}/${session.overstayIntervalMinutes}m",
                                fontSize = 11.sp,
                                color = PrimaryText
                            )
                        }
                    }
                }
            } else if (isWithinGrace) {
                val graceMins = graceRemainingSeconds / 60
                val graceSecs = graceRemainingSeconds % 60
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(ReservedParking.copy(alpha = 0.14f))
                        .border(1.dp, ReservedParking.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                        .padding(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Schedule,
                            contentDescription = null,
                            tint = ReservedParking,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "GRACE PERIOD ACTIVE (${session.gracePeriodMinutes}-min Allowance)",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = ReservedParking
                            )
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "Remaining without penalty: %02d:%02d • Thereafter ₹%.0f/%dm",
                                    graceMins,
                                    graceSecs,
                                    session.overstayPenaltyRate,
                                    session.overstayIntervalMinutes
                                ),
                                fontSize = 11.sp,
                                color = PrimaryText
                            )
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(ElevatedSurface)
                        .border(1.dp, SubtleBorders, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (session.bookedEndTimeFormatted != null) {
                            val remHours = remainingSeconds / 3600
                            val remMins = (remainingSeconds % 3600) / 60
                            val remSecs = remainingSeconds % 60
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Remaining Scheduled Time:",
                                    fontSize = 11.sp,
                                    color = SecondaryText
                                )
                                Text(
                                    text = String.format(Locale.US, "%02dh %02dm %02ds", remHours, remMins, remSecs),
                                    style = TabularNumberStyle.copy(
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = AvailableParking
                                    )
                                )
                            }
                        }
                        Text(
                            text = "Facility Grace Policy: ${session.gracePeriodMinutes} mins free after booked end • Overstay ₹${session.overstayPenaltyRate.toInt()}/${session.overstayIntervalMinutes}m",
                            fontSize = 10.sp,
                            color = SecondaryText
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = "ENTRY TIME",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = SecondaryText
                    )
                    Text(
                        text = session.entryTimeFormatted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = PrimaryText
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.End
                ) {
                    Text(
                        text = "SCHEDULED END",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = SecondaryText
                    )
                    Text(
                        text = session.bookedEndTimeFormatted ?: "Not scheduled",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = PrimaryText
                    )
                }
            }
        }
    }
}

@Composable
fun SessionDetailsCard(
    session: ActiveSessionDetail,
    paymentState: PaymentVerificationState,
    verifiedPayment: PaymentRecord?,
    baseFeeEstimate: Double?,
    overstayFeeEstimate: Double,
    modifier: Modifier = Modifier
) {
    GlassCard(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(18.dp)) {
            Text(
                text = "FACILITY & VEHICLE ASSIGNMENT",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = PrimaryAccent,
                letterSpacing = 1.sp
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = session.mallName,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = PrimaryText
            )

            Spacer(modifier = Modifier.height(10.dp))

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
                    Text(text = "PARKING BAY", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = SecondaryText)
                    Text(
                        text = session.slotCode,
                        style = TabularNumberStyle.copy(
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            color = PrimaryAccent
                        )
                    )
                }

                Box(modifier = Modifier.width(1.dp).height(30.dp).background(SubtleBorders))

                Column {
                    Text(text = "FLOOR / DECK", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = SecondaryText)
                    Text(
                        text = session.floorCode,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = PrimaryText
                    )
                }

                Box(modifier = Modifier.width(1.dp).height(30.dp).background(SubtleBorders))

                Column(horizontalAlignment = Alignment.End) {
                    Text(text = "VEHICLE", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = SecondaryText)
                    Text(
                        text = session.vehiclePlate,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = PrimaryText
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = SubtleBorders)
            Spacer(modifier = Modifier.height(10.dp))

            SessionMetaRow("Session Ref", "${session.sessionCode} (#${session.id})")
            Spacer(modifier = Modifier.height(6.dp))
            SessionMetaRow("Hourly Rate", "₹${String.format(Locale.US, "%.2f", session.baseHourlyRate)} / hr")
            if (baseFeeEstimate != null || overstayFeeEstimate > 0.0) {
                Spacer(modifier = Modifier.height(6.dp))
                val isBasePaid = paymentState == PaymentVerificationState.VERIFIED_PAID
                val estLabel = when {
                    overstayFeeEstimate > 0.0 -> "Est. Overstay (Not Paid)"
                    isBasePaid -> "Base Fee (Verified Paid)"
                    else -> "Est. Base Fee (Not Paid)"
                }
                val estVal = if (overstayFeeEstimate > 0.0) overstayFeeEstimate else (baseFeeEstimate ?: 0.0)
                SessionMetaRow(estLabel, "₹${String.format(Locale.US, "%.2f", estVal)}")
            }
            Spacer(modifier = Modifier.height(6.dp))
            val payStatusText = when (paymentState) {
                PaymentVerificationState.VERIFIED_PAID -> "Verified Paid (${verifiedPayment?.paymentReference ?: "Ledger"})"
                PaymentVerificationState.UNPAID_SIMULATED -> "Unpaid (Simulation / Estimate)"
                PaymentVerificationState.UNVERIFIED -> "Unverified (Offline)"
                PaymentVerificationState.PENDING_CHECK -> session.paymentStatus
            }
            SessionMetaRow("Payment Ledger", payStatusText)
        }
    }
}

@Composable
private fun SessionMetaRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, fontSize = 11.5.sp, color = SecondaryText)
        Text(
            text = value,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = PrimaryText,
            style = TabularNumberStyle
        )
    }
}
