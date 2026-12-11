package com.parksmart.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.parksmart.app.BuildConfig
import com.parksmart.app.data.model.EntranceValidationResult
import com.parksmart.app.ui.components.GlassCard
import com.parksmart.app.ui.components.ParkSmartButton
import com.parksmart.app.ui.components.ParkSmartSecondaryButton
import com.parksmart.app.ui.theme.AvailableParking
import com.parksmart.app.ui.theme.ElevatedSurface
import com.parksmart.app.ui.theme.ErrorRed
import com.parksmart.app.ui.theme.GradientPrimary
import com.parksmart.app.ui.theme.HighlightBorder
import com.parksmart.app.ui.theme.MainBackground
import com.parksmart.app.ui.theme.OccupiedParking
import com.parksmart.app.ui.theme.PrimaryAccent
import com.parksmart.app.ui.theme.PrimaryCardSurface
import com.parksmart.app.ui.theme.PrimaryText
import com.parksmart.app.ui.theme.ReservedParking
import com.parksmart.app.ui.theme.SecondaryAccent
import com.parksmart.app.ui.theme.SecondaryText
import com.parksmart.app.ui.theme.SubtleBorders
import com.parksmart.app.ui.theme.TabularNumberStyle
import com.parksmart.app.ui.theme.WarningAmber
import com.parksmart.app.ui.viewmodel.BarrierVisualState
import com.parksmart.app.ui.viewmodel.EntranceSimulationViewModel
import com.parksmart.app.ui.viewmodel.ViewModelFactory

/**
 * Phase 2D: Interactive Smart Parking Entrance & Simulated Boom Barrier Screen.
 * Demonstrates backend-authorized FastPass entry validation, duplicate scan prevention,
 * and realistic boom barrier physics.
 *
 * MANDATORY REQUIREMENT: Includes clear software simulation disclaimer.
 */
@Composable
fun EntranceSimulationScreen(
    initialQrToken: String? = null,
    onBack: () -> Unit,
    onNavigateToActiveSession: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    viewModel: EntranceSimulationViewModel = viewModel(
        factory = ViewModelFactory.getInstance(LocalContext.current)
    ),
    showDebugPresets: Boolean = BuildConfig.DEBUG
) {
    val state by viewModel.uiState.collectAsState()
    val scrollState = rememberScrollState()
    val debugPresetsEnabled = BuildConfig.DEBUG && showDebugPresets

    LaunchedEffect(initialQrToken) {
        if (!initialQrToken.isNullOrBlank()) {
            viewModel.initializeToken(initialQrToken)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MainBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(scrollState)
            .padding(horizontal = 20.dp)
    ) {
        Spacer(modifier = Modifier.height(16.dp))

        // 1. Top Header Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(36.dp)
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

                Spacer(modifier = Modifier.width(12.dp))

                Column {
                    Text(
                        text = "GATE 01 • MAIN ENTRANCE",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = PrimaryAccent,
                        letterSpacing = 1.2.sp
                    )
                    Text(
                        text = "Smart Barrier Simulation",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = PrimaryText
                    )
                }
            }

            // Live Simulator Badge
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(ElevatedSurface)
                    .border(1.dp, SubtleBorders, RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "SIMULATOR",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = PrimaryText,
                    letterSpacing = 0.8.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // 2. Mandatory Software Simulation Disclaimer
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFFFFFBEB))
                .border(1.dp, WarningAmber.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                .padding(12.dp)
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = "Simulation Notice",
                    tint = WarningAmber,
                    modifier = Modifier
                        .size(18.dp)
                        .offset(y = 2.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "SOFTWARE SIMULATION ONLY",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = WarningAmber,
                        letterSpacing = 0.8.sp
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "No physical boom barrier or on-site hardware has been activated. FastPass validation is executed against the authoritative backend.",
                        fontSize = 11.sp,
                        color = PrimaryText,
                        lineHeight = 15.sp
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // 3. Boom Barrier Visualizer
        BoomBarrierVisualizer(
            barrierState = state.barrierState,
            onReset = { viewModel.resetBarrier() }
        )

        Spacer(modifier = Modifier.height(20.dp))

        // 4. FastPass QR Scanner / Input Controls
        GlassCard(
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "FASTPASS TOKEN SCANNER",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = SecondaryText,
                        letterSpacing = 1.sp
                    )
                    Icon(
                        imageVector = Icons.Default.QrCodeScanner,
                        contentDescription = null,
                        tint = PrimaryAccent,
                        modifier = Modifier.size(16.dp)
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Editable Token Field
                OutlinedTextField(
                    value = state.qrTokenInput,
                    onValueChange = { viewModel.onTokenChange(it) },
                    placeholder = {
                        Text(
                            text = "Enter or scan FastPass QR token...",
                            fontSize = 13.sp,
                            color = SecondaryText.copy(alpha = 0.7f)
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = PrimaryAccent,
                        unfocusedBorderColor = SubtleBorders,
                        focusedContainerColor = ElevatedSurface,
                        unfocusedContainerColor = ElevatedSurface,
                        focusedTextColor = PrimaryText,
                        unfocusedTextColor = PrimaryText
                    ),
                    singleLine = true,
                    textStyle = TabularNumberStyle.copy(fontSize = 13.sp)
                )

                if (debugPresetsEnabled) {
                    Spacer(modifier = Modifier.height(12.dp))

                    // Debug-Only Quick-Select Test Token Chips (for testing scenarios on emulator)
                    Text(
                        text = "Test Presets:",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = SecondaryText
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!initialQrToken.isNullOrBlank()) {
                            PresetChip(
                                label = "My FastPass",
                                isSelected = state.qrTokenInput == initialQrToken,
                                onClick = { viewModel.selectPreset(initialQrToken) }
                            )
                        }
                        PresetChip(
                            label = "Duplicate Scan Test",
                            isSelected = state.qrTokenInput == "QR-TEST-DUPLICATE",
                            onClick = { viewModel.selectPreset("QR-TEST-DUPLICATE") }
                        )
                        PresetChip(
                            label = "Pending Hold (Unpaid)",
                            isSelected = state.qrTokenInput == "UNPAID_HOLD_TOKEN",
                            onClick = { viewModel.selectPreset("UNPAID_HOLD_TOKEN") }
                        )
                        PresetChip(
                            label = "Cancelled Pass",
                            isSelected = state.qrTokenInput == "QR-CANCELLED-TEST",
                            onClick = { viewModel.selectPreset("QR-CANCELLED-TEST") }
                        )
                        PresetChip(
                            label = "Expired Pass",
                            isSelected = state.qrTokenInput == "QR-EXPIRED-TEST",
                            onClick = { viewModel.selectPreset("QR-EXPIRED-TEST") }
                        )
                        PresetChip(
                            label = "Invalid / Tampered",
                            isSelected = state.qrTokenInput == "TAMPERED_INVALID_QR",
                            onClick = { viewModel.selectPreset("TAMPERED_INVALID_QR") }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Action Button: Validate FastPass & Simulate Entry
                ParkSmartButton(
                    text = when (state.barrierState) {
                        BarrierVisualState.VALIDATING -> "Validating FastPass Token..."
                        BarrierVisualState.ACCESS_GRANTED, BarrierVisualState.OPENING, BarrierVisualState.OPEN -> "Boom Barrier Open — Vehicle Entering"
                        BarrierVisualState.CLOSING -> "Barrier Lowering..."
                        else -> "Scan & Authorize Barrier Entry"
                    },
                    icon = when (state.barrierState) {
                        BarrierVisualState.OPEN, BarrierVisualState.OPENING -> Icons.Default.LockOpen
                        else -> Icons.Default.Security
                    },
                    enabled = !state.isLoading && state.barrierState != BarrierVisualState.OPENING && state.barrierState != BarrierVisualState.OPEN,
                    onClick = { viewModel.validateEntrance() },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // 5. Backend Authorization Decision Breakdown
        state.result?.let { result ->
            DecisionDetailsCard(result = result)
            Spacer(modifier = Modifier.height(16.dp))

            if (result.authorized && onNavigateToActiveSession != null) {
                ParkSmartButton(
                    text = "View Active Parking Session",
                    icon = Icons.Default.DirectionsCar,
                    onClick = onNavigateToActiveSession,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(16.dp))
            }
        }

        // Error Banner if network/validation failed without result
        state.errorMessage?.let { error ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFFFEF2F2))
                    .border(1.dp, ErrorRed.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                    .padding(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = ErrorRed,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = error,
                        fontSize = 12.sp,
                        color = ErrorRed
                    )
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

/**
 * Animated Boom Barrier Visualizer with realistic physics, traffic lights, and hazard stripes.
 */
@Composable
fun BoomBarrierVisualizer(
    barrierState: BarrierVisualState,
    onReset: () -> Unit,
    modifier: Modifier = Modifier
) {
    // Rotation angle: 0deg = horizontal (closed), -85deg = raised (open)
    val targetAngle = when (barrierState) {
        BarrierVisualState.CLOSED, BarrierVisualState.REJECTED -> 0f
        BarrierVisualState.VALIDATING -> 0f
        BarrierVisualState.ACCESS_GRANTED -> 0f
        BarrierVisualState.OPENING -> -45f
        BarrierVisualState.OPEN -> -85f
        BarrierVisualState.CLOSING -> -30f
    }

    val animatedAngle by animateFloatAsState(
        targetValue = targetAngle,
        animationSpec = tween(durationMillis = 700, easing = FastOutSlowInEasing),
        label = "barrier_rotation"
    )

    val barrierColor by animateColorAsState(
        targetValue = when (barrierState) {
            BarrierVisualState.OPEN, BarrierVisualState.OPENING, BarrierVisualState.ACCESS_GRANTED -> AvailableParking
            BarrierVisualState.VALIDATING, BarrierVisualState.CLOSING -> WarningAmber
            BarrierVisualState.REJECTED -> ErrorRed
            BarrierVisualState.CLOSED -> Color(0xFF6B7280)
        },
        label = "barrier_glow"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(PrimaryCardSurface)
            .border(1.5.dp, SubtleBorders, RoundedCornerShape(20.dp))
            .padding(18.dp)
    ) {
        Column {
            // Visualizer Header: Traffic Status & Quick Reset
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TrafficLightIndicator(barrierState = barrierState)
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "AUTOMATED GATE",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = SecondaryText,
                            letterSpacing = 1.sp
                        )
                        Text(
                            text = when (barrierState) {
                                BarrierVisualState.CLOSED -> "BARRIER CLOSED (LOCKED)"
                                BarrierVisualState.VALIDATING -> "VALIDATING FASTPASS..."
                                BarrierVisualState.ACCESS_GRANTED -> "AUTHORIZED • OPENING"
                                BarrierVisualState.OPENING -> "BOOM ARM RAISING..."
                                BarrierVisualState.OPEN -> "ENTRY OPEN • DRIVE THROUGH"
                                BarrierVisualState.CLOSING -> "CLOSING GATE..."
                                BarrierVisualState.REJECTED -> "ACCESS DENIED (LOCKED)"
                            },
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = barrierColor
                        )
                    }
                }

                if (barrierState != BarrierVisualState.CLOSED) {
                    IconButton(
                        onClick = onReset,
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(ElevatedSurface)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Reset Barrier",
                            tint = SecondaryText,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Canvas Scene: Pedestal, Boom Arm, Road Surface
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(160.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF090D15))
                    .border(1.dp, SubtleBorders.copy(alpha = 0.5f), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.BottomStart
            ) {
                // Road Asphalt and Lane Markings
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val roadHeight = 35.dp.toPx()
                    val roadY = size.height - roadHeight

                    // Asphalt
                    drawRect(
                        color = Color(0xFF161B24),
                        topLeft = Offset(0f, roadY),
                        size = Size(size.width, roadHeight)
                    )

                    // Dashed Lane Center Line
                    val dashWidth = 24.dp.toPx()
                    val dashGap = 16.dp.toPx()
                    var currentX = 0f
                    val lineY = roadY + (roadHeight / 2)
                    while (currentX < size.width) {
                        drawLine(
                            color = Color(0xFFE2E8F0).copy(alpha = 0.35f),
                            start = Offset(currentX, lineY),
                            end = Offset(currentX + dashWidth, lineY),
                            strokeWidth = 3.dp.toPx()
                        )
                        currentX += dashWidth + dashGap
                    }

                    // Stop Line before barrier
                    val stopLineX = 85.dp.toPx()
                    drawLine(
                        color = Color(0xFFFFD54F).copy(alpha = 0.7f),
                        start = Offset(stopLineX, roadY),
                        end = Offset(stopLineX, size.height),
                        strokeWidth = 5.dp.toPx()
                    )
                }

                // Pedestal / Barrier Housing Column (on left)
                Box(
                    modifier = Modifier
                        .padding(start = 24.dp, bottom = 25.dp)
                        .width(32.dp)
                        .height(85.dp)
                        .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                        .background(
                            Brush.verticalGradient(
                                listOf(Color(0xFF2A374F), Color(0xFF162032))
                            )
                        )
                        .border(1.dp, HighlightBorder, RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                ) {
                    // Pedestal status indicator light
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 8.dp)
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(barrierColor)
                    )
                }

                // Rotating Boom Arm (pivots from pedestal top-center)
                Box(
                    modifier = Modifier
                        .offset(x = 40.dp, y = (-78).dp)
                        .graphicsLayer {
                            rotationZ = animatedAngle
                            transformOrigin = TransformOrigin(0f, 0.5f)
                        }
                ) {
                    BoomArmGraphic(barrierColor = barrierColor)
                }

                // Car Icon indicating vehicle waiting or passing
                Icon(
                    imageVector = Icons.Default.DirectionsCar,
                    contentDescription = null,
                    tint = if (barrierState == BarrierVisualState.OPEN) AvailableParking else SecondaryText,
                    modifier = Modifier
                        .padding(start = 120.dp, bottom = 28.dp)
                        .size(36.dp)
                )
            }
        }
    }
}

/**
 * High-visibility hazard-striped Boom Arm with active LED illumination strip.
 */
@Composable
fun BoomArmGraphic(
    barrierColor: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .width(220.dp)
            .height(14.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(Color.White)
            .border(1.dp, Color.Black.copy(alpha = 0.3f), RoundedCornerShape(4.dp))
    ) {
        // Red hazard stripes across the boom arm
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stripeWidth = 18.dp.toPx()
            var x = 12.dp.toPx()
            while (x < size.width) {
                val path = Path().apply {
                    moveTo(x, 0f)
                    lineTo(x + stripeWidth, 0f)
                    lineTo(x + stripeWidth - 8.dp.toPx(), size.height)
                    lineTo(x - 8.dp.toPx(), size.height)
                    close()
                }
                drawPath(path = path, color = Color(0xFFE53935))
                x += stripeWidth * 2
            }
        }

        // LED Neon Strip running through the center of the arm
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth(0.92f)
                .height(3.dp)
                .clip(RoundedCornerShape(1.dp))
                .background(barrierColor)
        )
    }
}

/**
 * 3-State Traffic Light (Red, Amber, Green) with active bloom glow.
 */
@Composable
fun TrafficLightIndicator(
    barrierState: BarrierVisualState,
    modifier: Modifier = Modifier
) {
    val isRed = barrierState == BarrierVisualState.CLOSED || barrierState == BarrierVisualState.REJECTED
    val isAmber = barrierState == BarrierVisualState.VALIDATING || barrierState == BarrierVisualState.CLOSING
    val isGreen = barrierState == BarrierVisualState.ACCESS_GRANTED || barrierState == BarrierVisualState.OPENING || barrierState == BarrierVisualState.OPEN

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF111111))
            .border(1.dp, SubtleBorders, RoundedCornerShape(16.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Red Light
        Box(
            modifier = Modifier
                .size(12.dp)
                .clip(CircleShape)
                .background(if (isRed) ErrorRed else Color(0xFF3A1D1D))
                .then(if (isRed) Modifier.border(1.dp, Color(0xFFFCA5A5), CircleShape) else Modifier)
        )
        // Amber Light
        Box(
            modifier = Modifier
                .size(12.dp)
                .clip(CircleShape)
                .background(if (isAmber) WarningAmber else Color(0xFF3A2E14))
                .then(if (isAmber) Modifier.border(1.dp, Color(0xFFFDE68A), CircleShape) else Modifier)
        )
        // Green Light
        Box(
            modifier = Modifier
                .size(12.dp)
                .clip(CircleShape)
                .background(if (isGreen) AvailableParking else Color(0xFF143524))
                .then(if (isGreen) Modifier.border(1.dp, Color(0xFF86EFAC), CircleShape) else Modifier)
        )
    }
}

/**
 * Test Token Preset Selector Chip.
 */
@Composable
fun PresetChip(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (isSelected) PrimaryAccent.copy(alpha = 0.2f) else ElevatedSurface)
            .border(
                1.dp,
                if (isSelected) PrimaryAccent else SubtleBorders,
                RoundedCornerShape(8.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            color = if (isSelected) PrimaryAccent else SecondaryText
        )
    }
}

/**
 * Backend Authorization Decision Breakdown Card.
 */
@Composable
fun DecisionDetailsCard(
    result: EntranceValidationResult,
    modifier: Modifier = Modifier
) {
    val isAuth = result.authorized

    GlassCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            // Decision Header Badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (isAuth) Icons.Default.CheckCircle else Icons.Default.Warning,
                        contentDescription = null,
                        tint = if (isAuth) AvailableParking else ErrorRed,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "BACKEND DECISION",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = SecondaryText,
                        letterSpacing = 1.sp
                    )
                }

                // Decision Tag
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (isAuth) Color(0xFFECFDF3) else Color(0xFFFEF2F2))
                        .border(
                            1.dp,
                            if (isAuth) AvailableParking else ErrorRed,
                            RoundedCornerShape(6.dp)
                        )
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = result.decision,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isAuth) AvailableParking else ErrorRed
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Reason Text
            Text(
                text = result.reason,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = PrimaryText,
                lineHeight = 18.sp
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Reservation Meta Information Grid (if available)
            if (result.reservationCode != null || result.slotCode != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(ElevatedSurface)
                        .padding(12.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(text = "Assigned Bay", fontSize = 11.sp, color = SecondaryText)
                            Text(
                                text = "${result.floorCode ?: "Floor"} • ${result.slotCode ?: "N/A"}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = PrimaryAccent
                            )
                        }

                        result.vehiclePlate?.let { plate ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(text = "Authorized Plate", fontSize = 11.sp, color = SecondaryText)
                                Text(
                                    text = plate,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = PrimaryText
                                )
                            }
                        }

                        result.mallName?.let { mall ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(text = "Facility", fontSize = 11.sp, color = SecondaryText)
                                Text(
                                    text = mall,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = PrimaryText
                                )
                            }
                        }

                        result.reservationCode?.let { code ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(text = "Reservation Code", fontSize = 11.sp, color = SecondaryText)
                                Text(
                                    text = code,
                                    style = TabularNumberStyle.copy(
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = SecondaryText
                                    )
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
            }

            // Phase 2E Boundary Confirmation Notice
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = null,
                    tint = SecondaryText,
                    modifier = Modifier.size(13.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Phase 2D Boundary: Authorization validated. Active parking session is NOT created.",
                    fontSize = 10.sp,
                    color = SecondaryText
                )
            }
        }
    }
}
