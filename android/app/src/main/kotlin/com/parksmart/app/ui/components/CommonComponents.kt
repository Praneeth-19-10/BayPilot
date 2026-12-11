package com.parksmart.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import com.parksmart.app.ui.theme.BayPilotPulsingDot
import com.parksmart.app.ui.theme.ParkSmartMotion
import com.parksmart.app.ui.theme.bayPilotNumericTransform
import com.parksmart.app.ui.theme.bayPilotPressDepth
import com.parksmart.app.ui.theme.bayPilotSharedElement
import com.parksmart.app.ui.theme.rememberAnimatedIntCount
import com.parksmart.app.ui.theme.rememberLifecycleActive
import com.parksmart.app.ui.theme.rememberReducedMotionEnabled
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.parksmart.app.R
import com.parksmart.app.ui.theme.AvailableParking
import com.parksmart.app.ui.theme.ElevatedSurface
import com.parksmart.app.ui.theme.GradientPrimary
import com.parksmart.app.ui.theme.HighlightBorder
import com.parksmart.app.ui.theme.MainBackground
import com.parksmart.app.ui.theme.OccupiedParking
import com.parksmart.app.ui.theme.ParkSmartThemeTokens
import com.parksmart.app.ui.theme.PrimaryAccent
import com.parksmart.app.ui.theme.PrimaryCardSurface
import com.parksmart.app.ui.theme.PrimaryText
import com.parksmart.app.ui.theme.ReservedParking
import com.parksmart.app.ui.theme.SecondaryAccent
import com.parksmart.app.ui.theme.SecondaryBackground
import com.parksmart.app.ui.theme.SecondaryText
import com.parksmart.app.ui.theme.SubtleBorders
import com.parksmart.app.ui.theme.TabularNumberStyle
import com.parksmart.app.ui.theme.TertiaryText

/**
 * Refined BayPilot Wordmark with Automotive Mobility Styling.
 * Function symbol preserved for internal caller compatibility.
 */
@Composable
fun ParkSmartWordmark(
    modifier: Modifier = Modifier,
    showTagline: Boolean = true
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Unified BayPilot Emblem Icon
        Box(
            modifier = Modifier
                .bayPilotSharedElement("baypilot_hero_emblem")
                .size(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(PrimaryAccent)
                .border(1.dp, SubtleBorders, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_baypilot_mark),
                contentDescription = "BayPilot Logo",
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(24.dp)
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.bayPilotSharedElement("baypilot_hero_wordmark")
            ) {
                Text(
                    text = "BAY",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Black,
                    color = PrimaryText,
                    letterSpacing = 1.5.sp
                )
                Text(
                    text = "PILOT",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Medium,
                    color = SecondaryText,
                    letterSpacing = 1.5.sp
                )
            }
            if (showTagline) {
                Text(
                    text = "SMART PARKING & MOBILITY",
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = SecondaryText,
                    letterSpacing = 1.2.sp
                )
            }
        }
    }
}

/**
 * Premium Dark Surface Glass Card with Press-Scale Motion
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    borderGlow: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isPressed && onClick != null) 0.98f else 1f,
        animationSpec = spring(stiffness = 400f, dampingRatio = 0.75f),
        label = "card_scale"
    )

    val borderColor by animateColorAsState(
        targetValue = when {
            borderGlow -> HighlightBorder
            isPressed -> HighlightBorder
            else -> SubtleBorders
        },
        animationSpec = tween(durationMillis = 200),
        label = "card_border"
    )

    Box(
        modifier = modifier
            .scale(scale)
            .clip(RoundedCornerShape(16.dp))
            .background(PrimaryCardSurface)
            .border(1.dp, borderColor, RoundedCornerShape(16.dp))
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = onClick
                    )
                } else Modifier
            )
            .padding(16.dp)
    ) {
        Column(content = content)
    }
}

/**
 * Primary Gradient Action Button with Press Feedback and Loading State
 */
@Composable
fun ParkSmartButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isLoading: Boolean = false,
    icon: ImageVector? = null
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled && !isLoading) 0.97f else 1f,
        animationSpec = spring(stiffness = 500f, dampingRatio = 0.8f),
        label = "btn_scale"
    )

    val backgroundBrush = if (enabled && !isLoading) {
        GradientPrimary
    } else {
        Brush.horizontalGradient(listOf(Color(0xFFE5E5E5), Color(0xFFE5E5E5)))
    }

    Box(
        modifier = modifier
            .scale(scale)
            .height(52.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(backgroundBrush)
            .then(
                if (enabled && !isLoading) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = onClick
                    )
                } else Modifier
            ),
        contentAlignment = Alignment.Center
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                color = Color.White,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(24.dp)
            )
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.padding(horizontal = 20.dp)
            ) {
                if (icon != null) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (enabled) Color.White else SecondaryText,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (enabled) Color.White else SecondaryText,
                    letterSpacing = 0.5.sp
                )
            }
        }
    }
}

/**
 * Outlined Secondary Button with Sleek Automotive Border
 */
@Composable
fun ParkSmartSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.97f else 1f,
        label = "sec_btn_scale"
    )

    Box(
        modifier = modifier
            .scale(scale)
            .height(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (enabled) PrimaryCardSurface else ElevatedSurface.copy(alpha = 0.5f))
            .border(1.dp, if (enabled) SubtleBorders else SubtleBorders.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 16.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = PrimaryAccent,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(
                text = text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = PrimaryText
            )
        }
    }
}

/**
 * Status Badge Component with Dot Indicator and Semantic Color
 */
@Composable
fun StatusBadge(
    status: String,
    modifier: Modifier = Modifier
) {
    val (bgColor, textColor, label) = when (status.uppercase()) {
        "AVAILABLE" -> Triple(AvailableParking.copy(alpha = 0.15f), AvailableParking, "Available")
        "OCCUPIED" -> Triple(OccupiedParking.copy(alpha = 0.15f), OccupiedParking, "Occupied")
        "RESERVED" -> Triple(ReservedParking.copy(alpha = 0.15f), ReservedParking, "Reserved")
        "CONFIRMED" -> Triple(PrimaryAccent.copy(alpha = 0.15f), PrimaryAccent, "Confirmed")
        "ACTIVE" -> Triple(AvailableParking.copy(alpha = 0.15f), AvailableParking, "Active")
        "CHECKED_IN" -> Triple(AvailableParking.copy(alpha = 0.15f), AvailableParking, "Checked In")
        "PENDING_PAYMENT", "PENDING", "HOLD" -> Triple(ReservedParking.copy(alpha = 0.14f), ReservedParking, "Pending Hold")
        "COMPLETED" -> Triple(Color(0xFFF5F5F5), SecondaryText, "Completed")
        "CANCELLED" -> Triple(Color(0xFFF5F5F5), SecondaryText, "Cancelled")
        "EXPIRED" -> Triple(OccupiedParking.copy(alpha = 0.12f), OccupiedParking, "Expired")
        else -> Triple(Color(0xFFF5F5F5), SecondaryText, status)
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bgColor)
            .border(0.5.dp, textColor.copy(alpha = 0.3f), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (status.uppercase() in setOf("AVAILABLE", "ACTIVE", "CHECKED_IN")) {
            BayPilotPulsingDot(
                color = textColor,
                active = true,
                size = 5.5.dp
            )
        } else {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(textColor)
            )
        }
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label.uppercase(),
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = textColor,
            letterSpacing = 0.5.sp
        )
    }
}

fun computeRemainingSeconds(iso: String?): Long {
    if (iso.isNullOrBlank()) return 0L
    return try {
        val cleanIso = iso.replace("Z", "+00:00")
        val parsedIso = if (cleanIso.contains("+") || cleanIso.endsWith("Z")) cleanIso else "${cleanIso}Z"
        val instant = java.time.Instant.parse(parsedIso)
        val now = java.time.Instant.now()
        val diff = java.time.Duration.between(now, instant).seconds
        maxOf(0L, diff)
    } catch (e: Exception) {
        try {
            val parser = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US).apply {
                timeZone = java.util.TimeZone.getTimeZone("UTC")
            }
            val date = parser.parse(iso.substringBefore(".").substringBefore("+"))
            val nowMs = System.currentTimeMillis()
            val diffMs = (date?.time ?: nowMs) - nowMs
            maxOf(0L, diffMs / 1000)
        } catch (e2: Exception) {
            0L
        }
    }
}

@Composable
fun CountdownTimerText(
    expiresAtIso: String?,
    modifier: Modifier = Modifier,
    onExpired: (() -> Unit)? = null
) {
    var remainingSeconds by remember(expiresAtIso) {
        mutableStateOf(computeRemainingSeconds(expiresAtIso))
    }

    LaunchedEffect(expiresAtIso) {
        while (remainingSeconds > 0) {
            kotlinx.coroutines.delay(1000)
            remainingSeconds = computeRemainingSeconds(expiresAtIso)
            if (remainingSeconds <= 0) {
                onExpired?.invoke()
            }
        }
    }

    val minutes = remainingSeconds / 60
    val seconds = remainingSeconds % 60
    val timeFormatted = String.format(java.util.Locale.US, "%02d:%02d", minutes, seconds)
    val isExpiringSoon = remainingSeconds < 180

    Text(
        text = if (remainingSeconds > 0) "Hold expires in $timeFormatted" else "Hold expired",
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        color = if (isExpiringSoon) OccupiedParking else ReservedParking,
        style = TabularNumberStyle,
        modifier = modifier
    )
}

/**
 * Metric Stat Card with Tabular Numbers
 */
@Composable
fun StatCard(
    value: String,
    label: String,
    icon: ImageVector,
    accentColor: Color = PrimaryAccent,
    modifier: Modifier = Modifier
) {
    val parsedNumeric = value.toIntOrNull()
    val animatedNum = if (parsedNumeric != null) {
        rememberAnimatedIntCount(targetValue = parsedNumeric, label = "StatCardCount_$label")
    } else null
    val displayText = animatedNum?.toString() ?: value

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(ElevatedSurface)
            .border(1.dp, SubtleBorders, RoundedCornerShape(12.dp))
            .padding(12.dp)
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = label.uppercase(),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = SecondaryText,
                    letterSpacing = 0.8.sp
                )
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(16.dp)
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = displayText,
                style = TabularNumberStyle.copy(
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = PrimaryText
                )
            )
        }
    }
}

/**
 * Search Input Field with Futuristic Dark Styling
 */
@Composable
fun SearchInputField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String = "Search malls, locations, or bays...",
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(50.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(ElevatedSurface)
            .border(1.dp, SubtleBorders, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = "Search",
                tint = SecondaryText,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Box(modifier = Modifier.weight(1f)) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        fontSize = 14.sp,
                        color = SecondaryText.copy(alpha = 0.7f)
                    )
                }
                TextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedTextColor = PrimaryText,
                        unfocusedTextColor = PrimaryText,
                        cursorColor = PrimaryAccent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (value.isNotEmpty()) {
                IconButton(
                    onClick = { onValueChange("") },
                    modifier = Modifier.size(24.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Clear",
                        tint = SecondaryText,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

/**
 * Shimmering Skeleton Loader Placeholder for Smooth Loading States
 */
@Composable
fun SkeletonPlaceholder(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 10.dp
) {
    val lifecycleActive = rememberLifecycleActive()
    val reducedMotion = rememberReducedMotionEnabled()
    val translateAnim: Float = if (lifecycleActive && !reducedMotion) {
        val transition = rememberInfiniteTransition(label = "shimmer")
        val v by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1000f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "shimmer_anim"
        )
        v
    } else {
        400f
    }

    val shimmerBrush = Brush.linearGradient(
        colors = listOf(
            Color(0xFFEEEEEE),
            Color(0xFFF9F9F9),
            Color(0xFFEEEEEE)
        ),
        start = Offset(translateAnim - 500f, translateAnim - 500f),
        end = Offset(translateAnim, translateAnim)
    )

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(shimmerBrush)
    )
}

/**
 * Premium Monochrome Bottom Navigation Bar with Active Pill Indicator
 */
@Composable
fun ParkSmartBottomBar(
    currentTab: String,
    onTabSelected: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val tabs = listOf(
        Triple("home", "Home", Icons.Default.Home),
        Triple("bookings", "Bookings", Icons.Default.Bookmark),
        Triple("profile", "Profile", Icons.Default.Person)
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(PrimaryCardSurface)
            .border(
                width = 1.dp,
                color = SubtleBorders,
                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
            )
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val reducedMotion = rememberReducedMotionEnabled()
            tabs.forEach { (route, title, icon) ->
                val isSelected = currentTab == route
                val tabInteraction = remember { MutableInteractionSource() }

                val iconColor by animateColorAsState(
                    targetValue = if (isSelected) PrimaryAccent else SecondaryText,
                    animationSpec = tween(260),
                    label = "tab_icon_color"
                )

                val chipBgColor by animateColorAsState(
                    targetValue = if (isSelected) PrimaryAccent.copy(alpha = 0.08f) else Color.Transparent,
                    animationSpec = tween(260),
                    label = "tab_chip_bg"
                )

                val iconScale by animateFloatAsState(
                    targetValue = if (!reducedMotion && isSelected) 1.15f else 1.0f,
                    animationSpec = ParkSmartMotion.CornerPopSpring,
                    label = "tab_icon_scale"
                )

                val pillWidth by animateDpAsState(
                    targetValue = if (isSelected) 38.dp else 0.dp,
                    animationSpec = spring(stiffness = 420f, dampingRatio = 0.68f),
                    label = "tab_pill_width"
                )

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .bayPilotPressDepth(tabInteraction, pressedScale = 0.92f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(chipBgColor)
                        .clickable(
                            interactionSource = tabInteraction,
                            indication = null
                        ) { onTabSelected(route) }
                        .padding(horizontal = 18.dp, vertical = 7.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = title,
                        tint = iconColor,
                        modifier = Modifier
                            .size(24.dp)
                            .graphicsLayer {
                                scaleX = iconScale
                                scaleY = iconScale
                                translationY = if (!reducedMotion && isSelected) -2f else 0f
                            }
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = title,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = iconColor
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    // Active Pill Indicator
                    Box(
                        modifier = Modifier
                            .height(2.8.dp)
                            .width(pillWidth)
                            .clip(RoundedCornerShape(2.dp))
                            .background(GradientPrimary)
                    )
                }
            }
        }
    }
}
