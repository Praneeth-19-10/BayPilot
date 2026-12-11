package com.parksmart.app.ui.screens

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.parksmart.app.data.model.PaymentVerificationState
import com.parksmart.app.ui.components.GlassCard
import com.parksmart.app.ui.components.ParkSmartButton
import com.parksmart.app.ui.components.ParkSmartSecondaryButton
import com.parksmart.app.ui.components.SkeletonPlaceholder
import com.parksmart.app.ui.components.StatusBadge
import com.parksmart.app.ui.theme.AvailableParking
import com.parksmart.app.ui.theme.ElevatedSurface
import com.parksmart.app.ui.theme.MainBackground
import com.parksmart.app.ui.theme.OccupiedParking
import com.parksmart.app.ui.theme.PrimaryAccent
import com.parksmart.app.ui.theme.PrimaryText
import com.parksmart.app.ui.theme.ReservedParking
import com.parksmart.app.ui.theme.SecondaryText
import com.parksmart.app.ui.theme.SubtleBorders
import com.parksmart.app.ui.theme.TabularNumberStyle
import com.parksmart.app.ui.viewmodel.ParkingSessionViewModel
import com.parksmart.app.ui.viewmodel.ViewModelFactory
import java.util.Locale

@Composable
fun CheckoutSummaryScreen(
    onBack: () -> Unit,
    onNavigateToBookings: () -> Unit = {},
    onNavigateToHome: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: ParkingSessionViewModel = viewModel(factory = ViewModelFactory.getInstance(LocalContext.current))
) {
    val state by viewModel.uiState.collectAsState()
    val session = state.activeSession
    val lifecycleOwner = LocalLifecycleOwner.current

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

    val elapsedH = state.elapsedSeconds / 3600
    val elapsedM = (state.elapsedSeconds % 3600) / 60
    val elapsedS = state.elapsedSeconds % 60
    val formattedDuration = String.format(Locale.US, "%02d:%02d:%02d", elapsedH, elapsedM, elapsedS)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MainBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // 1. Fixed Top App Bar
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

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "FINANCIAL ESTIMATE",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = PrimaryAccent,
                    letterSpacing = 1.2.sp
                )
                Text(
                    text = "Checkout Summary",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = PrimaryText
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
                    contentDescription = "Refresh summary",
                    tint = PrimaryText,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // 2. Scrollable Body
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            contentPadding = PaddingValues(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Mandatory Read-Only Notice & Paused Razorpay Disclosure
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFFFFFBEB))
                        .border(1.dp, ReservedParking.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
                        .padding(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = ReservedParking,
                            modifier = Modifier
                                .size(20.dp)
                                .padding(top = 1.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "ESTIMATE PREVIEW & CHECKOUT — Online Razorpay collection remains paused.",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = ReservedParking,
                                lineHeight = 16.sp
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Review your server-derived charges below. Confirming Check Out completes your active session via the backend and simulates exit barrier release.",
                                fontSize = 10.5.sp,
                                color = SecondaryText,
                                lineHeight = 15.sp
                            )
                        }
                    }
                }
            }

            if (state.isOffline || state.isRebootDetectedOffline) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(ReservedParking.copy(alpha = 0.14f))
                            .border(1.dp, ReservedParking.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.CloudOff,
                            contentDescription = null,
                            tint = ReservedParking,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "OFFLINE / STALE ESTIMATE — Showing locally preserved values until central server sync resumes.",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = PrimaryText,
                            lineHeight = 14.sp
                        )
                    }
                }
            }

            if (state.isLoading && session == null) {
                item {
                    SkeletonPlaceholder(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                            .clip(RoundedCornerShape(16.dp))
                    )
                }
            } else if (session == null && state.errorMessage != null) {
                item {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.fillMaxWidth().padding(20.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = OccupiedParking,
                                modifier = Modifier.size(32.dp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "Summary Unavailable",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = PrimaryText
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = state.errorMessage ?: "Unable to sync session estimate.",
                                fontSize = 12.sp,
                                color = SecondaryText,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            ParkSmartButton(
                                text = "Retry Summary Sync",
                                onClick = { viewModel.loadActiveSession() },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            } else if (session == null) {
                item {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp)
                        ) {
                            Text(
                                text = "No Active Session To Evaluate",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = PrimaryText
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "An active parking session is required to preview itemized parking duration, grace, and overstay estimates.",
                                fontSize = 12.sp,
                                color = SecondaryText,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            } else {
                // 3. Session Parameters Card
                item {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "SESSION PARAMETERS",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = PrimaryAccent,
                                    letterSpacing = 1.sp
                                )
                                StatusBadge(status = session.status)
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(ElevatedSurface)
                                    .border(1.dp, SubtleBorders, RoundedCornerShape(10.dp))
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(text = "FACILITY • FLOOR • BAY", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = SecondaryText)
                                    Text(
                                        text = "${session.mallName} • ${session.floorCode} • ${session.slotCode}",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = PrimaryText
                                    )
                                    Text(
                                        text = "Ref: ${session.sessionCode}",
                                        fontSize = 10.sp,
                                        color = SecondaryText,
                                        style = TabularNumberStyle
                                    )
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(text = "VEHICLE", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = SecondaryText)
                                    Text(
                                        text = session.vehiclePlate,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = PrimaryAccent
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(text = "ENTRY TIME", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = SecondaryText)
                                    Text(text = session.entryTimeFormatted, fontSize = 11.5.sp, color = PrimaryText)
                                }
                                Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                                    Text(text = "SCHEDULED END", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = SecondaryText)
                                    Text(text = session.bookedEndTimeFormatted ?: "Not scheduled", fontSize = 11.5.sp, color = PrimaryText)
                                }
                            }
                        }
                    }
                }

                // 4. Itemized Breakdown Card
                item {
                    val baseFeeEstimate = state.baseFeeEstimate
                    val overstayMinutes = state.liveOverstayRawMinutes
                    val chargeableMins = state.liveChargeableOverstayMinutes
                    val verifiedRecord = state.verifiedPaymentRecord
                    val isVerifiedPaid = state.paymentVerificationState == PaymentVerificationState.VERIFIED_PAID

                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = "ITEMIZED CHARGES PREVIEW",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = PrimaryAccent,
                                letterSpacing = 1.sp
                            )

                            Spacer(modifier = Modifier.height(12.dp))

                            ChargeLineItem(
                                label = "Parking Duration",
                                subtext = if (state.bookedDurationHours > 0.0) {
                                    "Booked window: ${String.format(Locale.US, "%.1f", state.bookedDurationHours)} hrs"
                                } else {
                                    "Live elapsed session time"
                                },
                                amountText = formattedDuration,
                                isAccent = true
                            )

                            Spacer(modifier = Modifier.height(10.dp))

                            ChargeLineItem(
                                label = "Base Hourly Rate",
                                subtext = "Facility standard tariff",
                                amountText = "₹${String.format(Locale.US, "%.2f", session.baseHourlyRate)} / hr"
                            )

                            Spacer(modifier = Modifier.height(10.dp))

                            when {
                                isVerifiedPaid && verifiedRecord != null -> {
                                    ChargeLineItem(
                                        label = "Base Fee",
                                        subtext = "Settled via ${verifiedRecord.gateway} (${verifiedRecord.paymentReference})",
                                        amountText = "₹${String.format(Locale.US, "%.2f", verifiedRecord.amount)}",
                                        isPaid = true
                                    )
                                }
                                baseFeeEstimate != null -> {
                                    ChargeLineItem(
                                        label = "Base Fee Estimate",
                                        subtext = "No settled payment ledger record found",
                                        amountText = "₹${String.format(Locale.US, "%.2f", baseFeeEstimate)}",
                                        statusTag = "ESTIMATE / UNPAID"
                                    )
                                }
                                else -> {
                                    ChargeLineItem(
                                        label = "Base Fee Estimate",
                                        subtext = "Calculated from hourly tariff at exit",
                                        amountText = "₹${String.format(Locale.US, "%.2f", session.baseHourlyRate)}/hr",
                                        statusTag = "OPEN DURATION"
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            ChargeLineItem(
                                label = "Grace Period",
                                subtext = if (state.isWithinGrace) {
                                    val gm = state.graceRemainingSeconds / 60
                                    val gs = state.graceRemainingSeconds % 60
                                    String.format(Locale.US, "Active (%02d:%02d remaining of %dm buffer)", gm, gs, session.gracePeriodMinutes)
                                } else {
                                    "${session.gracePeriodMinutes} mins free post-expiry buffer"
                                },
                                amountText = "₹0.00",
                                isAccent = state.isWithinGrace
                            )

                            Spacer(modifier = Modifier.height(10.dp))

                            ChargeLineItem(
                                label = "Overstay Duration",
                                subtext = when {
                                    state.isOverstay -> "$overstayMinutes mins past end ($chargeableMins mins chargeable)"
                                    state.isWithinGrace -> "$overstayMinutes mins past end (within grace buffer)"
                                    else -> "On schedule"
                                },
                                amountText = "$chargeableMins mins",
                                isWarning = state.isOverstay
                            )

                            Spacer(modifier = Modifier.height(10.dp))

                            ChargeLineItem(
                                label = "Overstay Charge Estimate",
                                subtext = "Rate: ₹${String.format(Locale.US, "%.2f", session.overstayPenaltyRate)} per ${session.overstayIntervalMinutes} mins",
                                amountText = "₹${String.format(Locale.US, "%.2f", state.overstayFeeEstimate)}",
                                isWarning = state.isOverstay,
                                isBold = true,
                                statusTag = if (state.overstayFeeEstimate > 0.0) "NOT BILLED" else null
                            )

                            Spacer(modifier = Modifier.height(14.dp))
                            HorizontalDivider(color = SubtleBorders)
                            Spacer(modifier = Modifier.height(14.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        text = if (isVerifiedPaid) "ESTIMATED BALANCE DUE" else "TOTAL ESTIMATE",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = PrimaryText
                                    )
                                    Text(
                                        text = "Estimate only — payment paused",
                                        fontSize = 10.sp,
                                        color = SecondaryText
                                    )
                                }

                                Text(
                                    text = "₹${String.format(Locale.US, "%.2f", state.totalEstimatedDue)}",
                                    style = TabularNumberStyle.copy(
                                        fontSize = 24.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (state.isOverstay) OccupiedParking else AvailableParking
                                    )
                                )
                            }

                            Spacer(modifier = Modifier.height(12.dp))
                            HorizontalDivider(color = SubtleBorders)
                            Spacer(modifier = Modifier.height(10.dp))

                            val verificationLabel = when (state.paymentVerificationState) {
                                PaymentVerificationState.VERIFIED_PAID ->
                                    "Base booking verified PAID (${verifiedRecord?.paymentReference}); overstay unsettled"
                                PaymentVerificationState.UNPAID_SIMULATED ->
                                    "NOT PAID — No payment transaction recorded on ledger"
                                PaymentVerificationState.UNVERIFIED ->
                                    "UNVERIFIED — Payment ledger unavailable offline"
                                PaymentVerificationState.PENDING_CHECK ->
                                    "Checking payment ledger..."
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(text = "Payment Status", fontSize = 11.sp, color = SecondaryText)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = verificationLabel,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isVerifiedPaid) AvailableParking else ReservedParking,
                                    textAlign = TextAlign.End,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. Pinned Action Footer (never clipped by system navigation)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = ElevatedSurface,
            shadowElevation = 8.dp
        ) {
            val isBusy = state.isCheckingOut || state.isReconcilingCheckout
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(width = 1.dp, color = SubtleBorders)
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (session != null) {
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
                }
                ParkSmartSecondaryButton(
                    text = "Return to Active Session",
                    enabled = !isBusy,
                    onClick = onBack,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun ChargeLineItem(
    label: String,
    subtext: String,
    amountText: String,
    isPaid: Boolean = false,
    isAccent: Boolean = false,
    isWarning: Boolean = false,
    isBold: Boolean = false,
    statusTag: String? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = if (isBold) FontWeight.Bold else FontWeight.SemiBold,
                color = PrimaryText
            )
            Text(
                text = subtext,
                fontSize = 10.sp,
                color = SecondaryText
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = amountText,
                style = TabularNumberStyle.copy(
                    fontSize = 13.sp,
                    fontWeight = if (isBold) FontWeight.Bold else FontWeight.SemiBold,
                    color = when {
                        isWarning -> OccupiedParking
                        isPaid -> AvailableParking
                        isAccent -> PrimaryAccent
                        else -> PrimaryText
                    }
                )
            )
            if (isPaid) {
                Text(
                    text = "VERIFIED PAID",
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    color = AvailableParking
                )
            } else if (statusTag != null) {
                Text(
                    text = statusTag,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    color = ReservedParking
                )
            }
        }
    }
}
