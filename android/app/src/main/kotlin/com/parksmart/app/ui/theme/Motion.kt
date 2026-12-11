package com.parksmart.app.ui.theme

import android.provider.Settings
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.navigation3.runtime.NavKey
import com.parksmart.app.ActiveSessionKey
import com.parksmart.app.AdminRestrictedKey
import com.parksmart.app.AuthKey
import com.parksmart.app.BookingsKey
import com.parksmart.app.CheckoutSummaryKey
import com.parksmart.app.EntranceSimulationKey
import com.parksmart.app.HomeKey
import com.parksmart.app.MallDetailKey
import com.parksmart.app.NotificationsKey
import com.parksmart.app.ParkingLayoutKey
import com.parksmart.app.PaymentHistoryKey
import com.parksmart.app.ProfileKey
import com.parksmart.app.SettingsKey
import com.parksmart.app.SplashKey
import com.parksmart.app.VehicleManagementKey
import kotlinx.coroutines.delay

/**
 * BayPilot Futuristic Automotive Motion Design System.
 *
 * Centralizes easing curves, springs, route-specific cinematic navigation choreography,
 * shared-element bounds hooks, lifecycle-paused telemetry visuals, and reduced-motion accessibility.
 */
object ParkSmartMotion {
    // Durations (ms)
    const val DurationFast = 180
    const val DurationNormal = 300
    const val DurationMedium = 420
    const val DurationSlow = 520
    const val DurationCinematic = 760
    const val StaggerStepMs = 55

    // Futuristic crisp deceleration & tactile easing curves
    val StandardEasing: Easing = FastOutSlowInEasing
    val EnterEasing: Easing = LinearOutSlowInEasing
    val ExitEasing: Easing = FastOutLinearInEasing
    val FuturisticEase: Easing = CubicBezierEasing(0.16f, 0.96f, 0.28f, 1.0f)
    val CinematicEase: Easing = CubicBezierEasing(0.20f, 0.90f, 0.22f, 1.0f)

    // Spring specifications
    val SnappySpring = spring<Float>(
        dampingRatio = 0.78f,
        stiffness = 420f
    )
    val TactilePressSpring = spring<Float>(
        dampingRatio = 0.70f,
        stiffness = 580f
    )
    val OccupancySpring = spring<Float>(
        dampingRatio = 0.74f,
        stiffness = 320f
    )
    val CornerPopSpring = spring<Float>(
        dampingRatio = 0.64f,
        stiffness = 500f
    )
    val DialogSpring = spring<Float>(
        dampingRatio = 0.76f,
        stiffness = 380f
    )

    fun <T> enterSpec(durationMs: Int = DurationMedium) = tween<T>(
        durationMillis = durationMs,
        easing = FuturisticEase
    )

    fun <T> exitSpec(durationMs: Int = DurationNormal) = tween<T>(
        durationMillis = durationMs,
        easing = ExitEasing
    )
}

@OptIn(ExperimentalSharedTransitionApi::class)
val LocalBayPilotSharedTransitionScope = compositionLocalOf<SharedTransitionScope?> { null }

val LocalBayPilotAnimatedVisibilityScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

/**
 * Checks whether the OS / user accessibility setting disables animator scale.
 * Safely defaults to false in unit-test/preview environments.
 */
@Composable
fun rememberReducedMotionEnabled(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        try {
            val scale = Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1.0f
            )
            scale <= 0f
        } catch (_: Throwable) {
            false
        }
    }
}

/**
 * True only when the enclosing LifecycleOwner is RESUMED so decorative or ambient
 * telemetry animations pause cleanly when screens move off-stage or are backgrounded.
 */
@Composable
fun rememberLifecycleActive(): Boolean {
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentState by lifecycleOwner.lifecycle.currentStateAsState()
    return currentState.isAtLeast(Lifecycle.State.RESUMED)
}

/**
 * Attaches a Compose SharedTransition `sharedBounds` morph when both [SharedTransitionScope]
 * and an [AnimatedVisibilityScope] (either Nav3 `LocalNavAnimatedContentScope` or local override)
 * are available. Safe no-op in isolated unit tests/previews.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
fun Modifier.bayPilotSharedBounds(
    key: String,
    cornerRadiusDp: Dp = 14.dp
): Modifier = composed {
    if (rememberReducedMotionEnabled()) return@composed this
    val sharedScope = LocalBayPilotSharedTransitionScope.current ?: return@composed this
    val visScope = LocalBayPilotAnimatedVisibilityScope.current ?: return@composed this

    with(sharedScope) {
        this@composed.sharedBounds(
            sharedContentState = rememberSharedContentState(key = key),
            animatedVisibilityScope = visScope,
            boundsTransform = { _, _ ->
                tween(
                    durationMillis = ParkSmartMotion.DurationSlow,
                    easing = ParkSmartMotion.CinematicEase
                )
            },
            clipInOverlayDuringTransition = OverlayClip(RoundedCornerShape(cornerRadiusDp))
        )
    }
}

/**
 * Attaches a Compose SharedTransition `sharedElement` morph when inside `MainNavigation()`.
 * Safe no-op in standalone unit tests.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
fun Modifier.bayPilotSharedElement(key: String): Modifier = composed {
    if (rememberReducedMotionEnabled()) return@composed this
    val sharedScope = LocalBayPilotSharedTransitionScope.current ?: return@composed this
    val visScope = LocalBayPilotAnimatedVisibilityScope.current ?: return@composed this

    with(sharedScope) {
        this@composed.sharedElement(
            sharedContentState = rememberSharedContentState(key = key),
            animatedVisibilityScope = visScope,
            boundsTransform = { _, _ ->
                tween(
                    durationMillis = ParkSmartMotion.DurationSlow,
                    easing = ParkSmartMotion.CinematicEase
                )
            }
        )
    }
}

/**
 * Smoothly counts integer KPI values using real authoritative backend data.
 */
@Composable
fun rememberAnimatedIntCount(
    targetValue: Int,
    durationMs: Int = ParkSmartMotion.DurationSlow,
    label: String = "KpiCounter"
): Int {
    val reduced = rememberReducedMotionEnabled()
    if (reduced) return targetValue
    val animated by animateIntAsState(
        targetValue = targetValue,
        animationSpec = tween(durationMillis = durationMs, easing = ParkSmartMotion.FuturisticEase),
        label = label
    )
    return animated
}

/**
 * Staggered initial-mount entrance modifier (fade + layered vertical glide + subtle scale),
 * executed once per composition key without re-triggering on scroll recomposition.
 */
fun Modifier.bayPilotStaggerEntrance(
    index: Int,
    stepDelayMs: Int = ParkSmartMotion.StaggerStepMs,
    slidePx: Float = 44f,
    initialScale: Float = 0.96f,
    durationMs: Int = ParkSmartMotion.DurationMedium
): Modifier = composed {
    val reduced = rememberReducedMotionEnabled()
    if (reduced) return@composed this

    val progress = remember(index) { Animatable(0f) }
    LaunchedEffect(index) {
        val cappedDelay = (index.coerceAtLeast(0).coerceAtMost(9) * stepDelayMs).toLong()
        if (cappedDelay > 0L) delay(cappedDelay)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = durationMs, easing = ParkSmartMotion.FuturisticEase)
        )
    }

    graphicsLayer {
        val p = progress.value
        val s = initialScale + (1f - initialScale) * p
        alpha = p
        translationY = (1f - p) * slidePx
        scaleX = s
        scaleY = s
    }
}

/**
 * Reusable press-depth feedback modifier driven by an existing InteractionSource.
 */
fun Modifier.bayPilotPressDepth(
    interactionSource: InteractionSource,
    enabled: Boolean = true,
    pressedScale: Float = 0.964f
): Modifier = composed {
    val reduced = rememberReducedMotionEnabled()
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (!reduced && isPressed && enabled) pressedScale else 1f,
        animationSpec = ParkSmartMotion.TactilePressSpring,
        label = "PressDepth"
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Dynamic tactile card modifier combining spring press compression and elevated shadow lift.
 */
fun Modifier.bayPilotInteractiveCard(
    interactionSource: InteractionSource,
    enabled: Boolean = true,
    cornerRadius: Dp = 14.dp,
    restElevation: Dp = 2.dp,
    pressedElevation: Dp = 8.dp
): Modifier = composed {
    val reduced = rememberReducedMotionEnabled()
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (!reduced && isPressed && enabled) 0.972f else 1f,
        animationSpec = ParkSmartMotion.TactilePressSpring,
        label = "InteractiveCardScale"
    )
    val elev by animateDpAsState(
        targetValue = if (!reduced && isPressed && enabled) pressedElevation else restElevation,
        animationSpec = tween(160, easing = ParkSmartMotion.FuturisticEase),
        label = "InteractiveCardElevation"
    )
    this
        .shadow(elevation = elev, shape = RoundedCornerShape(cornerRadius), clip = false)
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
}

/**
 * Restrained spring-scale entrance for AlertDialogs, Modal Sheets, and Bay Inspectors.
 */
fun Modifier.bayPilotDialogReveal(): Modifier = composed {
    if (rememberReducedMotionEnabled()) return@composed this
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, ParkSmartMotion.DialogSpring)
    }
    graphicsLayer {
        val p = progress.value.coerceIn(0f, 1.15f)
        val sc = 0.88f + 0.12f * p
        scaleX = sc
        scaleY = sc
        alpha = p.coerceIn(0f, 1f)
        translationY = (1f - p.coerceIn(0f, 1f)) * 28f
    }
}

/**
 * Restrained futuristic live-telemetry dot that pulses only while visible/active.
 */
@Composable
fun BayPilotPulsingDot(
    color: Color,
    active: Boolean = true,
    size: Dp = 7.dp,
    modifier: Modifier = Modifier
) {
    val reduced = rememberReducedMotionEnabled()
    val lifecycleActive = rememberLifecycleActive()
    val animateNow = active && lifecycleActive && !reduced

    val haloScale: Float
    val haloAlpha: Float
    if (animateNow) {
        val transition = rememberInfiniteTransition(label = "TelemetryPulse")
        val s by transition.animateFloat(
            initialValue = 1.0f,
            targetValue = 1.95f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1500, easing = ParkSmartMotion.FuturisticEase),
                repeatMode = RepeatMode.Restart
            ),
            label = "TelemetryHaloScale"
        )
        val a by transition.animateFloat(
            initialValue = 0.48f,
            targetValue = 0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1500, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "TelemetryHaloAlpha"
        )
        haloScale = s
        haloAlpha = a
    } else {
        haloScale = 1f
        haloAlpha = 0f
    }

    Box(
        modifier = modifier.size(size * 2.1f),
        contentAlignment = Alignment.Center
    ) {
        if (haloAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .size(size)
                    .graphicsLayer {
                        scaleX = haloScale
                        scaleY = haloScale
                        alpha = haloAlpha
                    }
                    .clip(CircleShape)
                    .background(color)
            )
        }
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(color)
        )
    }
}

/**
 * Futuristic subtle scanning perimeter overlay for active uploads, AI discovery, or Automatic tracking.
 * Pauses automatically when inactive, offscreen, or under reduced motion.
 */
@Composable
fun BayPilotScanningOverlay(
    active: Boolean,
    accentColor: Color = ParkingRefTokens.SelectedGold,
    cornerRadius: Dp = 14.dp,
    modifier: Modifier = Modifier
) {
    val reduced = rememberReducedMotionEnabled()
    val lifecycleActive = rememberLifecycleActive()
    if (!active) return

    val sweepProgress = if (lifecycleActive && !reduced) {
        val transition = rememberInfiniteTransition(label = "ScanPerimeter")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1800, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "ScanOffset"
        )
        value
    } else {
        0.35f
    }

    Canvas(modifier = modifier) {
        val r = cornerRadius.toPx()
        val scanX = -size.width * 0.25f + (size.width * 1.5f) * sweepProgress
        drawRoundRect(
            brush = Brush.linearGradient(
                colors = listOf(
                    accentColor.copy(alpha = 0.16f),
                    accentColor.copy(alpha = 0.85f),
                    accentColor.copy(alpha = 0.16f)
                ),
                start = Offset(scanX - 96f, 0f),
                end = Offset(scanX + 96f, size.height)
            ),
            topLeft = Offset(1f, 1f),
            size = Size((size.width - 2f).coerceAtLeast(1f), (size.height - 2f).coerceAtLeast(1f)),
            cornerRadius = CornerRadius(r, r),
            style = Stroke(width = 2.4f)
        )
    }
}

/**
 * Refined QR pass laser scan overlay with corner reticle brackets and horizontal scan beam.
 */
@Composable
fun BayPilotQrLaserScanner(
    active: Boolean = true,
    accentColor: Color = ParkingRefTokens.AvailableGreen,
    modifier: Modifier = Modifier
) {
    val reduced = rememberReducedMotionEnabled()
    val lifecycleActive = rememberLifecycleActive()
    val scanYRatio = if (active && lifecycleActive && !reduced) {
        val transition = rememberInfiniteTransition(label = "QrLaser")
        val v by transition.animateFloat(
            initialValue = 0.08f,
            targetValue = 0.92f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1750, easing = ParkSmartMotion.StandardEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "QrLaserY"
        )
        v
    } else {
        0.5f
    }

    Canvas(modifier = modifier) {
        val arm = 18f
        val inset = 4f
        val right = size.width - inset
        val bottom = size.height - inset

        // Four corner scanner brackets
        val corners = Path().apply {
            moveTo(inset, inset + arm); lineTo(inset, inset); lineTo(inset + arm, inset)
            moveTo(right - arm, inset); lineTo(right, inset); lineTo(right, inset + arm)
            moveTo(inset, bottom - arm); lineTo(inset, bottom); lineTo(inset + arm, bottom)
            moveTo(right - arm, bottom); lineTo(right, bottom); lineTo(right, bottom - arm)
        }
        drawPath(
            path = corners,
            color = accentColor.copy(alpha = 0.85f),
            style = Stroke(width = 2.6f, cap = StrokeCap.Round)
        )

        if (active) {
            val y = size.height * scanYRatio
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.Transparent, accentColor.copy(alpha = 0.22f), Color.Transparent),
                    startY = y - 16f,
                    endY = y + 16f
                ),
                topLeft = Offset(inset + 4f, (y - 16f).coerceAtLeast(inset)),
                size = Size((size.width - (inset + 4f) * 2f).coerceAtLeast(1f), 32f)
            )
            drawLine(
                color = accentColor.copy(alpha = 0.95f),
                start = Offset(inset + 6f, y),
                end = Offset(right - 6f, y),
                strokeWidth = 2.4f,
                cap = StrokeCap.Round
            )
        }
    }
}

/**
 * Animated circular occupancy gauge that sweeps cleanly from zero to the live occupancy ratio.
 */
@Composable
fun BayPilotOccupancyRing(
    occupied: Int,
    available: Int,
    total: Int,
    size: Dp = 56.dp,
    strokeWidth: Dp = 5.dp,
    modifier: Modifier = Modifier
) {
    val reduced = rememberReducedMotionEnabled()
    val safeTotal = total.coerceAtLeast(1)
    val occTarget = (occupied.toFloat() / safeTotal.toFloat()).coerceIn(0f, 1f)
    val availTarget = (available.toFloat() / safeTotal.toFloat()).coerceIn(0f, 1f)

    val occSweep by animateFloatAsState(
        targetValue = occTarget,
        animationSpec = if (reduced) tween(0) else tween(ParkSmartMotion.DurationCinematic, easing = ParkSmartMotion.FuturisticEase),
        label = "OccRingSweep"
    )
    val availSweep by animateFloatAsState(
        targetValue = availTarget,
        animationSpec = if (reduced) tween(0) else tween(ParkSmartMotion.DurationCinematic, easing = ParkSmartMotion.FuturisticEase),
        label = "AvailRingSweep"
    )

    val occColor = ParkingRefTokens.OccupiedRed
    val availColor = ParkingRefTokens.AvailableGreen
    val trackColor = ParkingRefTokens.ElevatedControl

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val stroke = strokeWidth.toPx()
            val inset = stroke / 2f
            val arcSize = Size(this.size.width - stroke, this.size.height - stroke)
            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
            if (occSweep > 0.005f) {
                drawArc(
                    color = occColor,
                    startAngle = -90f,
                    sweepAngle = occSweep * 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
            }
            if (availSweep > 0.005f) {
                drawArc(
                    color = availColor,
                    startAngle = -90f + occSweep * 360f,
                    sweepAngle = availSweep * 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
            }
        }
    }
}

private fun customerTabIndex(key: NavKey?): Int = when (key) {
    is HomeKey -> 0
    is BookingsKey -> 1
    is ProfileKey -> 2
    else -> -1
}

/**
 * Route-specific cinematic transition choreographer for Navigation3 [NavDisplay].
 * Maps every route pair to an intentional motion category:
 * - App opening (`Splash -> Auth/Home/Admin`): Obsidian aperture scale + dramatic curtain reveal
 * - Bottom navigation (`Home <-> Bookings <-> Profile`): Direction-aware full-width deck glide
 * - Facility card drill-down (`Home -> MallDetail`): Hero container elevation & scale morph
 * - Floor -> BayMap (`MallDetail -> ParkingLayout`): Spatial depth zoom + slide
 * - FastPass & Session (`* -> EntranceSimulation / ActiveSession / Checkout`): Vertical pass elevation
 * - Settings / Inventory pushes: Full spatial slide with underlying screen depth shrink (`0.93f`)
 * - Back navigation (`isPop = true`): True spatial reversal of the push choreography
 */
fun bayPilotRouteTransition(
    fromKey: NavKey?,
    toKey: NavKey?,
    isPop: Boolean,
    reducedMotion: Boolean
): ContentTransform {
    if (reducedMotion) {
        return fadeIn(tween(1)) togetherWith fadeOut(tween(1))
    }

    val ease = ParkSmartMotion.CinematicEase
    val exitEase = ParkSmartMotion.ExitEasing

    // 1. Splash opening aperture transition
    if (fromKey is SplashKey) {
        return (scaleIn(
            initialScale = 0.86f,
            animationSpec = tween(ParkSmartMotion.DurationSlow, easing = ease)
        ) + slideInVertically(
            tween(ParkSmartMotion.DurationSlow, easing = ease)
        ) { it / 5 } + fadeIn(tween(420, easing = ease))) togetherWith
            (scaleOut(
                targetScale = 1.14f,
                animationSpec = tween(380, easing = exitEase)
            ) + fadeOut(tween(340, easing = exitEase)))
    }

    // 2. Auth -> Home / Admin Dashboard horizon wipe
    if (fromKey is AuthKey && (toKey is HomeKey || toKey is AdminRestrictedKey)) {
        return (scaleIn(
            initialScale = 0.88f,
            animationSpec = tween(ParkSmartMotion.DurationSlow, easing = ease)
        ) + slideInVertically(
            tween(ParkSmartMotion.DurationSlow, easing = ease)
        ) { it / 4 } + fadeIn(tween(440, easing = ease))) togetherWith
            (scaleOut(
                targetScale = 1.12f,
                animationSpec = tween(320, easing = exitEase)
            ) + fadeOut(tween(280, easing = exitEase)))
    }

    // 3. Sign out / return to Auth
    if (toKey is AuthKey) {
        return (scaleIn(
            initialScale = 0.92f,
            animationSpec = tween(ParkSmartMotion.DurationMedium, easing = ease)
        ) + slideInVertically(
            tween(ParkSmartMotion.DurationMedium, easing = ease)
        ) { -it / 6 } + fadeIn(tween(340))) togetherWith
            (scaleOut(
                targetScale = 0.90f,
                animationSpec = tween(320, easing = exitEase)
            ) + slideOutVertically(
                tween(320, easing = exitEase)
            ) { it / 4 } + fadeOut(tween(280, easing = exitEase)))
    }

    // 4. Customer bottom navigation tabs (direction-aware lateral deck glide)
    val fromTab = customerTabIndex(fromKey)
    val toTab = customerTabIndex(toKey)
    if (fromTab >= 0 && toTab >= 0 && fromTab != toTab) {
        val dir = if (toTab > fromTab) 1 else -1
        return (slideInHorizontally(
            tween(ParkSmartMotion.DurationMedium, easing = ease)
        ) { full -> dir * (full * 0.72f).toInt() } +
            scaleIn(initialScale = 0.95f, animationSpec = tween(ParkSmartMotion.DurationMedium, easing = ease)) +
            fadeIn(tween(320, easing = ease))) togetherWith
            (slideOutHorizontally(
                tween(340, easing = exitEase)
            ) { full -> -dir * (full * 0.38f).toInt() } +
                scaleOut(targetScale = 0.95f, animationSpec = tween(340, easing = exitEase)) +
                fadeOut(tween(260, easing = exitEase)))
    }

    // 5. Home -> MallDetail card expansion & reverse contraction
    if ((fromKey is HomeKey && toKey is MallDetailKey) || (isPop && fromKey is MallDetailKey && toKey is HomeKey)) {
        return if (!isPop) {
            (scaleIn(
                initialScale = 0.84f,
                animationSpec = tween(ParkSmartMotion.DurationSlow, easing = ease)
            ) + slideInVertically(
                tween(ParkSmartMotion.DurationSlow, easing = ease)
            ) { it / 5 } + fadeIn(tween(380, easing = ease))) togetherWith
                (scaleOut(
                    targetScale = 0.92f,
                    animationSpec = tween(340, easing = exitEase)
                ) + fadeOut(tween(280, easing = exitEase)))
        } else {
            (scaleIn(
                initialScale = 0.92f,
                animationSpec = tween(ParkSmartMotion.DurationMedium, easing = ease)
            ) + fadeIn(tween(340, easing = ease))) togetherWith
                (scaleOut(
                    targetScale = 0.84f,
                    animationSpec = tween(340, easing = exitEase)
                ) + slideOutVertically(
                    tween(340, easing = exitEase)
                ) { it / 5 } + fadeOut(tween(280, easing = exitEase)))
        }
    }

    // 6. MallDetail -> ParkingLayout (Blueprint Zoom-In & Depth)
    if ((fromKey is MallDetailKey && toKey is ParkingLayoutKey) || (isPop && fromKey is ParkingLayoutKey && toKey is MallDetailKey)) {
        return if (!isPop) {
            (slideInHorizontally(
                tween(ParkSmartMotion.DurationSlow, easing = ease)
            ) { (it * 0.65f).toInt() } +
                scaleIn(initialScale = 0.88f, animationSpec = tween(ParkSmartMotion.DurationSlow, easing = ease)) +
                fadeIn(tween(360, easing = ease))) togetherWith
                (slideOutHorizontally(
                    tween(360, easing = exitEase)
                ) { -(it * 0.30f).toInt() } +
                    scaleOut(targetScale = 0.92f, animationSpec = tween(360, easing = exitEase)) +
                    fadeOut(tween(260, easing = exitEase)))
        } else {
            (slideInHorizontally(
                tween(ParkSmartMotion.DurationMedium, easing = ease)
            ) { -(it * 0.35f).toInt() } +
                scaleIn(initialScale = 0.92f, animationSpec = tween(ParkSmartMotion.DurationMedium, easing = ease)) +
                fadeIn(tween(320, easing = ease))) togetherWith
                (slideOutHorizontally(
                    tween(360, easing = exitEase)
                ) { (it * 0.72f).toInt() } +
                    scaleOut(targetScale = 0.88f, animationSpec = tween(360, easing = exitEase)) +
                    fadeOut(tween(280, easing = exitEase)))
        }
    }

    // 7. FastPass / Entrance Simulation / Active Session vertical sheet elevation
    val isPassRoute = toKey is EntranceSimulationKey || toKey is ActiveSessionKey || toKey is CheckoutSummaryKey ||
        fromKey is EntranceSimulationKey || fromKey is ActiveSessionKey || fromKey is CheckoutSummaryKey
    if (isPassRoute) {
        return if (!isPop) {
            (slideInVertically(
                tween(ParkSmartMotion.DurationSlow, easing = ease)
            ) { (it * 0.55f).toInt() } +
                scaleIn(initialScale = 0.92f, animationSpec = tween(ParkSmartMotion.DurationSlow, easing = ease)) +
                fadeIn(tween(340, easing = ease))) togetherWith
                (scaleOut(
                    targetScale = 0.93f,
                    animationSpec = tween(340, easing = exitEase)
                ) + fadeOut(tween(260, easing = exitEase)))
        } else {
            (scaleIn(
                initialScale = 0.93f,
                animationSpec = tween(ParkSmartMotion.DurationMedium, easing = ease)
            ) + fadeIn(tween(320, easing = ease))) togetherWith
                (slideOutVertically(
                    tween(340, easing = exitEase)
                ) { (it * 0.55f).toInt() } +
                    scaleOut(targetScale = 0.92f, animationSpec = tween(340, easing = exitEase)) +
                    fadeOut(tween(260, easing = exitEase)))
        }
    }

    // 8. Standard spatial push / pop (Profile -> Settings, Vehicles, Notifications, Payments, etc.)
    return if (!isPop) {
        (slideInHorizontally(
            tween(ParkSmartMotion.DurationMedium, easing = ease)
        ) { it } + fadeIn(tween(300, easing = ease))) togetherWith
            (slideOutHorizontally(
                tween(340, easing = exitEase)
            ) { -(it * 0.28f).toInt() } +
                scaleOut(targetScale = 0.93f, animationSpec = tween(340, easing = exitEase)) +
                fadeOut(tween(260, easing = exitEase)))
    } else {
        (slideInHorizontally(
            tween(ParkSmartMotion.DurationMedium, easing = ease)
        ) { -(it * 0.28f).toInt() } +
            scaleIn(initialScale = 0.93f, animationSpec = tween(ParkSmartMotion.DurationMedium, easing = ease)) +
            fadeIn(tween(300, easing = ease))) togetherWith
            (slideOutHorizontally(
                tween(320, easing = exitEase)
            ) { it } + fadeOut(tween(260, easing = exitEase)))
    }
}

/**
 * Direction-aware animated transition for Admin Portal workspace tabs:
 * Dashboard <-> New Map <-> Map Bays <-> BayMap <-> Monitor <-> Floor & Cams.
 */
fun bayPilotAdminTabTransform(
    fromOrdinal: Int,
    toOrdinal: Int,
    reducedMotion: Boolean
): ContentTransform {
    if (reducedMotion) return fadeIn(tween(1)) togetherWith fadeOut(tween(1))
    val ease = ParkSmartMotion.CinematicEase
    val exitEase = ParkSmartMotion.ExitEasing
    val dir = if (toOrdinal >= fromOrdinal) 1 else -1

    // Zoom-expand when entering Monitor, New Map, or BayMap studio from Dashboard (ordinal 0)
    if (fromOrdinal == 0 && toOrdinal != 0) {
        return (scaleIn(
            initialScale = 0.88f,
            animationSpec = tween(ParkSmartMotion.DurationSlow, easing = ease)
        ) + slideInHorizontally(
            tween(ParkSmartMotion.DurationSlow, easing = ease)
        ) { (it * 0.45f).toInt() } + fadeIn(tween(380, easing = ease))) togetherWith
            (scaleOut(
                targetScale = 0.93f,
                animationSpec = tween(300, easing = exitEase)
            ) + slideOutHorizontally(
                tween(300, easing = exitEase)
            ) { -(it * 0.22f).toInt() } + fadeOut(tween(240, easing = exitEase)))
    }

    return (slideInHorizontally(
        tween(ParkSmartMotion.DurationMedium, easing = ease)
    ) { full -> dir * (full * 0.68f).toInt() } +
        scaleIn(initialScale = 0.95f, animationSpec = tween(ParkSmartMotion.DurationMedium, easing = ease)) +
        fadeIn(tween(320, easing = ease))) togetherWith
        (slideOutHorizontally(
            tween(320, easing = exitEase)
        ) { full -> -dir * (full * 0.35f).toInt() } +
            scaleOut(targetScale = 0.95f, animationSpec = tween(320, easing = exitEase)) +
            fadeOut(tween(240, easing = exitEase)))
}

/**
 * Legacy helper retained for compatibility; forwards to standard spatial transition.
 */
fun bayPilotForwardTransition(reducedMotion: Boolean): ContentTransform =
    bayPilotRouteTransition(fromKey = null, toKey = null, isPop = false, reducedMotion = reducedMotion)

fun bayPilotNumericTransform(reducedMotion: Boolean): ContentTransform {
    if (reducedMotion) return fadeIn(tween(1)) togetherWith fadeOut(tween(1))
    return (slideInVertically(tween(220, easing = ParkSmartMotion.FuturisticEase)) { it / 2 } + fadeIn(tween(180))) togetherWith
        (slideOutVertically(tween(150, easing = ParkSmartMotion.ExitEasing)) { -it / 2 } + fadeOut(tween(130)))
}
