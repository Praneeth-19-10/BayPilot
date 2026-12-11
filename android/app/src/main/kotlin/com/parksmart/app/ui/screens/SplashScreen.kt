package com.parksmart.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import com.parksmart.app.ui.theme.ParkingRefTokens
import com.parksmart.app.ui.theme.bayPilotSharedElement
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.parksmart.app.BuildConfig
import com.parksmart.app.R
import com.parksmart.app.data.remote.NetworkClient
import com.parksmart.app.data.remote.dto.UserResponseDto
import com.parksmart.app.ui.components.ParkSmartPrimaryButton
import com.parksmart.app.ui.components.ParkSmartSecondaryButton
import com.parksmart.app.ui.theme.AvailableParking
import com.parksmart.app.ui.theme.ElevatedSurface
import com.parksmart.app.ui.theme.MainBackground
import com.parksmart.app.ui.theme.ParkSmartMotion
import com.parksmart.app.ui.theme.ParkSmartShapes
import com.parksmart.app.ui.theme.ParkSmartSpacing
import com.parksmart.app.ui.theme.ParkSmartTheme
import com.parksmart.app.ui.theme.ParkSmartTypography
import com.parksmart.app.ui.theme.PrimaryAccent
import com.parksmart.app.ui.theme.PrimaryText
import com.parksmart.app.ui.theme.SecondaryAccent
import com.parksmart.app.ui.theme.SecondaryText
import com.parksmart.app.ui.theme.SubtleBorders
import com.parksmart.app.ui.theme.WarningAmber
import com.parksmart.app.ui.theme.bayPilotStaggerEntrance
import com.parksmart.app.ui.theme.rememberLifecycleActive
import com.parksmart.app.ui.theme.rememberReducedMotionEnabled
import com.parksmart.app.ui.viewmodel.SplashUiState
import com.parksmart.app.ui.viewmodel.SplashViewModel
import com.parksmart.app.ui.viewmodel.ViewModelFactory
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Enterprise Automotive Splash Screen with Intelligent Session Restoration.
 * Automatically restores verified sessions, handles network faults gracefully,
 * and eliminates mandatory button clicking.
 */
@Composable
fun SplashScreen(
    onNavigateToAuthenticated: (UserResponseDto) -> Unit,
    onNavigateToAuth: (sessionExpiredMessage: String?) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SplashViewModel = viewModel(factory = ViewModelFactory.getInstance(LocalContext.current))
) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var hasNavigated by remember { mutableStateOf(false) }

    val reducedMotion = rememberReducedMotionEnabled()
    val lifecycleActive = rememberLifecycleActive()

    // Choreographed Deep Obsidian Automotive Premiere:
    // 1. Lane lines draw across Obsidian canvas (0..550ms)
    // 2. White vehicle silhouette with headlamp beam glides & locks into emerald Bay 01 (150..900ms)
    // 3. BayPilot emblem enters with scale + Y-rotation + specular light sweep & settles up (180..950ms)
    // 4. Tagline & Obsidian telemetry pill reveal cleanly (600..1150ms)
    val emblemScale = remember { Animatable(if (reducedMotion) 1f else 0.52f) }
    val emblemRotY = remember { Animatable(if (reducedMotion) 0f else -28f) }
    val emblemAlpha = remember { Animatable(if (reducedMotion) 1f else 0f) }
    val emblemLiftY = remember { Animatable(if (reducedMotion) 0f else 28f) }
    val laneProgress = remember { Animatable(if (reducedMotion) 1f else 0f) }
    val carProgress = remember { Animatable(if (reducedMotion) 1f else 0f) }
    val lightSweep = remember { Animatable(if (reducedMotion) 1.4f else -0.5f) }
    var introShowcaseDone by remember(reducedMotion) { mutableStateOf(reducedMotion) }

    LaunchedEffect(reducedMotion) {
        if (reducedMotion) {
            introShowcaseDone = true
            return@LaunchedEffect
        }
        launch {
            laneProgress.animateTo(1f, tween(560, easing = ParkSmartMotion.CinematicEase))
        }
        launch {
            delay(140)
            carProgress.animateTo(1f, tween(760, easing = ParkSmartMotion.CinematicEase))
        }
        launch {
            delay(160)
            emblemAlpha.animateTo(1f, tween(420, easing = ParkSmartMotion.FuturisticEase))
        }
        launch {
            delay(160)
            emblemScale.animateTo(1f, ParkSmartMotion.CornerPopSpring)
        }
        launch {
            delay(160)
            emblemRotY.animateTo(0f, tween(580, easing = ParkSmartMotion.CinematicEase))
        }
        launch {
            delay(460)
            lightSweep.animateTo(1.5f, tween(520, easing = LinearEasing))
        }
        launch {
            delay(540)
            emblemLiftY.animateTo(0f, tween(460, easing = ParkSmartMotion.CinematicEase))
        }
        delay(1280)
        introShowcaseDone = true
    }

    LaunchedEffect(state, introShowcaseDone) {
        if (!hasNavigated && introShowcaseDone) {
            when (val s = state) {
                is SplashUiState.ValidSession -> {
                    hasNavigated = true
                    onNavigateToAuthenticated(s.user)
                }
                is SplashUiState.NoSession -> {
                    hasNavigated = true
                    onNavigateToAuth(null)
                }
                is SplashUiState.ExpiredSession -> {
                    hasNavigated = true
                    onNavigateToAuth(s.message)
                }
                is SplashUiState.Checking,
                is SplashUiState.NetworkUnavailable -> {
                    // Do not auto-navigate; user can retry or choose action
                }
            }
        }
    }

    val pulseScale: Float = if (lifecycleActive && !reducedMotion) {
        val infiniteTransition = rememberInfiniteTransition(label = "pulse")
        val value by infiniteTransition.animateFloat(
            initialValue = 0.96f,
            targetValue = 1.06f,
            animationSpec = infiniteRepeatable(
                animation = tween(1600, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "pulse_scale"
        )
        value
    } else {
        1f
    }

    val obsidianBg = ParkingRefTokens.MidnightGraphiteBg // Deep #101720 Midnight Graphite
    val accentTeal = ParkingRefTokens.AccentTeal
    val density = LocalDensity.current.density

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(obsidianBg),
        contentAlignment = Alignment.Center
    ) {
        // Subtle architectural lane grid + Ice Teal radial spotlight on Midnight Graphite canvas
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        accentTeal.copy(alpha = 0.22f),
                        Color(0xFF151C25).copy(alpha = 0.65f),
                        obsidianBg
                    ),
                    center = Offset(size.width * 0.5f, size.height * 0.38f),
                    radius = size.maxDimension * 0.68f
                )
            )
            val laneReveal = laneProgress.value
            val midY = size.height * 0.49f
            val span = size.width * laneReveal
            if (span > 4f) {
                // Edge-to-edge twin highway lane telemetry guides
                drawLine(
                    color = accentTeal.copy(alpha = 0.24f),
                    start = Offset(0f, midY - 34f),
                    end = Offset(span, midY - 34f),
                    strokeWidth = 1.8f
                )
                drawLine(
                    color = accentTeal.copy(alpha = 0.24f),
                    start = Offset(size.width, midY + 34f),
                    end = Offset(size.width - span, midY + 34f),
                    strokeWidth = 1.8f
                )
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = ParkSmartSpacing.xl)
        ) {
            // Obsidian Emblem Container with Scale + 3D Y-Rotation + Light Sweep + Settle Lift
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .bayPilotSharedElement("baypilot_hero_emblem")
                    .size(124.dp)
                    .graphicsLayer {
                        scaleX = emblemScale.value
                        scaleY = emblemScale.value
                        rotationY = emblemRotY.value
                        translationY = emblemLiftY.value
                        alpha = emblemAlpha.value
                        cameraDistance = 12f * density
                    }
            ) {
                Box(
                    modifier = Modifier
                        .size(120.dp)
                        .scale(pulseScale)
                        .border(
                            width = 1.2.dp,
                            color = Color.White.copy(alpha = 0.16f),
                            shape = CircleShape
                        )
                )

                Box(
                    modifier = Modifier
                        .size(92.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color(0xFF151C2C))
                        .border(1.2.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(24.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_baypilot_mark),
                        contentDescription = "BayPilot Logo",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(50.dp)
                    )

                    if (lightSweep.value in -0.45f..1.45f) {
                        val s = lightSweep.value
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .background(
                                    Brush.linearGradient(
                                        colors = listOf(
                                            Color.Transparent,
                                            Color.White.copy(alpha = 0.34f),
                                            Color.Transparent
                                        ),
                                        start = Offset(s * 260f - 85f, 0f),
                                        end = Offset(s * 260f + 45f, 240f)
                                    )
                                )
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(ParkSmartSpacing.lg))

            // Animated Illuminated Parking Lane + Vehicle Silhouette with Headlamp Cone
            Canvas(
                modifier = Modifier
                    .width(260.dp)
                    .height(42.dp)
            ) {
                val laneDraw = laneProgress.value
                val roadTop = 4f
                val roadBottom = size.height - 4f
                val midY = size.height / 2f

                // Outer luminous aisle boundary lines drawing progressively
                val spanW = size.width * laneDraw
                if (spanW > 2f) {
                    drawLine(
                        color = Color.White.copy(alpha = 0.24f),
                        start = Offset(0f, roadTop),
                        end = Offset(spanW, roadTop),
                        strokeWidth = 2.2f
                    )
                    drawLine(
                        color = Color.White.copy(alpha = 0.24f),
                        start = Offset(0f, roadBottom),
                        end = Offset(spanW, roadBottom),
                        strokeWidth = 2.2f
                    )
                    drawLine(
                        color = accentTeal.copy(alpha = 0.72f),
                        start = Offset(0f, midY),
                        end = Offset(spanW * 0.78f, midY),
                        strokeWidth = 1.8f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f), 0f)
                    )
                }

                // Target illuminated bay on the right end of lane
                val bayW = 50f
                val bayH = size.height - 10f
                val bayX = size.width - bayW - 4f
                val bayY = 5f
                val baySettled = carProgress.value >= 0.92f
                if (laneDraw > 0.45f) {
                    val bayAlpha = ((laneDraw - 0.45f) / 0.55f).coerceIn(0f, 1f)
                    val bayCol = if (baySettled) AvailableParking else Color.White.copy(alpha = 0.75f)
                    drawRoundRect(
                        color = bayCol.copy(alpha = (if (baySettled) 0.28f else 0.08f) * bayAlpha),
                        topLeft = Offset(bayX, bayY),
                        size = Size(bayW, bayH),
                        cornerRadius = CornerRadius(7f, 7f)
                    )
                    drawRoundRect(
                        color = bayCol.copy(alpha = bayAlpha),
                        topLeft = Offset(bayX, bayY),
                        size = Size(bayW, bayH),
                        cornerRadius = CornerRadius(7f, 7f),
                        style = Stroke(width = if (baySettled) 2.6f else 1.6f)
                    )
                }

                // Moving white vehicle silhouette + forward beam cone gliding cleanly into bay
                val carW = 32f
                val carH = 16f
                val targetCarX = bayX + (bayW - carW) / 2f
                val startCarX = 6f
                val curCarX = startCarX + (targetCarX - startCarX) * carProgress.value
                val carY = midY - carH / 2f
                if (carProgress.value > 0.02f) {
                    val beamFade = (1f - (carProgress.value - 0.85f).coerceAtLeast(0f) / 0.15f).coerceIn(0f, 1f)
                    if (beamFade > 0.05f) {
                        val beam = Path().apply {
                            moveTo(curCarX + carW, carY + 3f)
                            lineTo(curCarX + carW + 34f, carY - 5f)
                            lineTo(curCarX + carW + 34f, carY + carH + 5f)
                            lineTo(curCarX + carW, carY + carH - 3f)
                            close()
                        }
                        drawPath(
                            path = beam,
                            brush = Brush.horizontalGradient(
                                colors = listOf(Color.White.copy(alpha = 0.28f * beamFade), Color.Transparent),
                                startX = curCarX + carW,
                                endX = curCarX + carW + 34f
                            )
                        )
                    }
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(curCarX, carY),
                        size = Size(carW, carH),
                        cornerRadius = CornerRadius(5f, 5f)
                    )
                    drawRoundRect(
                        color = obsidianBg.copy(alpha = 0.85f),
                        topLeft = Offset(curCarX + carW * 0.56f, carY + 3f),
                        size = Size(carW * 0.24f, carH - 6f),
                        cornerRadius = CornerRadius(2f, 2f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(ParkSmartSpacing.md))

            // High-Contrast Wordmark on Deep Obsidian
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .bayPilotSharedElement("baypilot_hero_wordmark")
                    .bayPilotStaggerEntrance(index = 2, stepDelayMs = 90)
            ) {
                Text(
                    text = "BAY",
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Black,
                    color = Color.White,
                    letterSpacing = 2.4.sp
                )
                Text(
                    text = "PILOT",
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Light,
                    color = Color(0xFFCBD5E1),
                    letterSpacing = 2.4.sp
                )
            }

            Spacer(modifier = Modifier.height(ParkSmartSpacing.xs))

            Text(
                text = "SMART PARKING & AUTONOMOUS BAY GUIDANCE",
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFF94A3B8),
                letterSpacing = 2.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.bayPilotStaggerEntrance(index = 3, stepDelayMs = 95)
            )

            Spacer(modifier = Modifier.height(ParkSmartSpacing.xxl))

            // Dynamic State Displays on Obsidian canvas
            when (val s = state) {
                is SplashUiState.Checking,
                is SplashUiState.ValidSession,
                is SplashUiState.NoSession,
                is SplashUiState.ExpiredSession -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .bayPilotStaggerEntrance(index = 4, stepDelayMs = 100)
                            .clip(ParkSmartShapes.small)
                            .background(Color(0xFF151C2C))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), ParkSmartShapes.small)
                            .padding(horizontal = ParkSmartSpacing.base, vertical = ParkSmartSpacing.sm)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = accentTeal,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(ParkSmartSpacing.sm))
                        Text(
                            text = if (state is SplashUiState.Checking) "INITIALIZING BAYPILOT..." else "ENTERING BAYPILOT...",
                            style = ParkSmartTypography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = Color.White,
                            letterSpacing = 0.9.sp
                        )
                    }
                }

                is SplashUiState.NetworkUnavailable -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(ParkSmartShapes.card)
                                .background(WarningAmber.copy(alpha = 0.14f))
                                .border(1.dp, WarningAmber.copy(alpha = 0.40f), ParkSmartShapes.card)
                                .padding(ParkSmartSpacing.base)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.CloudOff,
                                    contentDescription = null,
                                    tint = WarningAmber,
                                    modifier = Modifier.size(24.dp)
                                )
                                Spacer(modifier = Modifier.width(ParkSmartSpacing.md))
                                Column {
                                    Text(
                                        text = "BayPilot Server Unreachable",
                                        style = ParkSmartTypography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        color = WarningAmber
                                    )
                                    val endpointLabel = remember(context) {
                                        NetworkClient.getEffectiveEndpointDisplay(context)
                                    }
                                    Text(
                                        text = "Unable to reach $endpointLabel. Stored credentials preserved.",
                                        style = ParkSmartTypography.bodySmall,
                                        color = Color(0xFFCBD5E1)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(ParkSmartSpacing.lg))

                        ParkSmartPrimaryButton(
                            text = "Retry Connection",
                            onClick = { viewModel.checkSession() },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = null
                                )
                            },
                            modifier = Modifier.fillMaxWidth()
                        )

                        if (s.cachedUser != null) {
                            Spacer(modifier = Modifier.height(ParkSmartSpacing.sm))
                            ParkSmartSecondaryButton(
                                text = "Continue with Cached Profile",
                                onClick = { viewModel.continueOffline() },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        Spacer(modifier = Modifier.height(ParkSmartSpacing.sm))
                        ParkSmartSecondaryButton(
                            text = "Go to Sign In",
                            onClick = {
                                hasNavigated = true
                                onNavigateToAuth(null)
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(ParkSmartSpacing.xxl))

            Text(
                text = "Version ${BuildConfig.VERSION_NAME} · Smart Mobility Client",
                style = ParkSmartTypography.bodySmall,
                color = Color.White.copy(alpha = 0.45f)
            )
        }
    }
}

@Preview(name = "Splash Checking Preview", showBackground = true, backgroundColor = 0xFFFFFFFF)
@Composable
fun SplashScreenCheckingPreview() {
    ParkSmartTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MainBackground),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.padding(24.dp)
            ) {
                Text(
                    text = "BAYPILOT",
                    style = ParkSmartTypography.displayLarge,
                    color = PrimaryAccent
                )
                Spacer(modifier = Modifier.height(16.dp))
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = PrimaryAccent,
                    strokeWidth = 2.dp
                )
            }
        }
    }
}
