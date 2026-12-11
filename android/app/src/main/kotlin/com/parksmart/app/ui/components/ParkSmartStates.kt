package com.parksmart.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.parksmart.app.ui.theme.ElevatedSurface
import com.parksmart.app.ui.theme.ErrorRed
import com.parksmart.app.ui.theme.HighlightBorder
import com.parksmart.app.ui.theme.ParkSmartShapes
import com.parksmart.app.ui.theme.ParkSmartSpacing
import com.parksmart.app.ui.theme.ParkSmartTheme
import com.parksmart.app.ui.theme.ParkSmartTypography
import com.parksmart.app.ui.theme.PrimaryAccent
import com.parksmart.app.ui.theme.PrimaryCardSurface
import com.parksmart.app.ui.theme.PrimaryText
import com.parksmart.app.ui.theme.SecondaryText
import com.parksmart.app.ui.theme.ShimmerBase
import com.parksmart.app.ui.theme.ShimmerHighlight
import com.parksmart.app.ui.theme.SubtleBorders
import com.parksmart.app.ui.theme.TertiaryText
import com.parksmart.app.ui.theme.WarningAmber

/**
 * Standardized Loading State Indicator
 */
@Composable
fun ParkSmartLoadingState(
    modifier: Modifier = Modifier,
    message: String = "Loading telemetry..."
) {
    Column(
        modifier = modifier.padding(ParkSmartSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(36.dp),
            color = PrimaryAccent,
            strokeWidth = 3.dp
        )
        Spacer(modifier = Modifier.height(ParkSmartSpacing.md))
        Text(
            text = message,
            style = ParkSmartTypography.bodyMedium,
            color = SecondaryText,
            textAlign = TextAlign.Center
        )
    }
}

/**
 * Reusable Shimmer modifier for skeleton loading placeholders
 */
fun Modifier.parkSmartShimmer(
    shape: Shape = ParkSmartShapes.medium,
    enabled: Boolean = true
): Modifier = composed {
    if (!enabled) return@composed this

    val transition = rememberInfiniteTransition(label = "ShimmerTransition")
    val translateAnim by transition.animateFloat(
        initialValue = -500f,
        targetValue = 1200f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ShimmerTranslate"
    )

    val shimmerBrush = Brush.linearGradient(
        colors = listOf(ShimmerBase, ShimmerHighlight, ShimmerBase),
        start = Offset(translateAnim, translateAnim),
        end = Offset(translateAnim + 400f, translateAnim + 400f)
    )

    this
        .clip(shape)
        .background(shimmerBrush)
}

/**
 * Convenient Composable Shimmer Box
 */
@Composable
fun ParkSmartShimmerBox(
    modifier: Modifier = Modifier,
    shape: Shape = ParkSmartShapes.medium
) {
    Box(
        modifier = modifier.parkSmartShimmer(shape = shape)
    )
}

/**
 * Empty State view for empty lists, bookings, or search results
 */
@Composable
fun ParkSmartEmptyState(
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Default.DirectionsCar,
    actionText: String? = null,
    onActionClick: (() -> Unit)? = null
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(ParkSmartSpacing.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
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
                imageVector = icon,
                contentDescription = null,
                tint = SecondaryText,
                modifier = Modifier.size(32.dp)
            )
        }

        Spacer(modifier = Modifier.height(ParkSmartSpacing.base))

        Text(
            text = title,
            style = ParkSmartTypography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = PrimaryText,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(ParkSmartSpacing.xs))

        Text(
            text = description,
            style = ParkSmartTypography.bodyMedium,
            color = SecondaryText,
            textAlign = TextAlign.Center
        )

        if (actionText != null && onActionClick != null) {
            Spacer(modifier = Modifier.height(ParkSmartSpacing.lg))
            ParkSmartSecondaryButton(
                text = actionText,
                onClick = onActionClick
            )
        }
    }
}

/**
 * Error State view with explicit retry button
 */
@Composable
fun ParkSmartErrorState(
    title: String = "Unable to load data",
    message: String = "A network or server error occurred. Please verify your connection.",
    modifier: Modifier = Modifier,
    retryText: String = "Retry",
    onRetry: (() -> Unit)? = null
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(ParkSmartSpacing.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(ErrorRed.copy(alpha = 0.12f))
                .border(1.dp, ErrorRed.copy(alpha = 0.35f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = ErrorRed,
                modifier = Modifier.size(32.dp)
            )
        }

        Spacer(modifier = Modifier.height(ParkSmartSpacing.base))

        Text(
            text = title,
            style = ParkSmartTypography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = PrimaryText,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(ParkSmartSpacing.xs))

        Text(
            text = message,
            style = ParkSmartTypography.bodyMedium,
            color = SecondaryText,
            textAlign = TextAlign.Center
        )

        if (onRetry != null) {
            Spacer(modifier = Modifier.height(ParkSmartSpacing.lg))
            ParkSmartPrimaryButton(
                text = retryText,
                onClick = onRetry,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null
                    )
                }
            )
        }
    }
}

/**
 * Offline Mode warning banner
 */
@Composable
fun ParkSmartOfflineBanner(
    modifier: Modifier = Modifier,
    message: String = "Offline Mode — Displaying cached telemetry",
    onReconnectClick: (() -> Unit)? = null
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = WarningAmber.copy(alpha = 0.12f),
        border = androidx.compose.foundation.BorderStroke(1.dp, WarningAmber.copy(alpha = 0.35f)),
        shape = ParkSmartShapes.medium
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = ParkSmartSpacing.base, vertical = ParkSmartSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f, fill = false)
            ) {
                Icon(
                    imageVector = Icons.Default.CloudOff,
                    contentDescription = null,
                    tint = WarningAmber,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(ParkSmartSpacing.sm))
                Text(
                    text = message,
                    style = ParkSmartTypography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = WarningAmber
                )
            }

            if (onReconnectClick != null) {
                Spacer(modifier = Modifier.width(ParkSmartSpacing.sm))
                Text(
                    text = "RECONNECT",
                    style = ParkSmartTypography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = PrimaryAccent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable(role = Role.Button, onClick = onReconnectClick)
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                )
            }
        }
    }
}

/**
 * Standardized Section Header
 */
@Composable
fun ParkSmartSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actionText: String? = null,
    onActionClick: (() -> Unit)? = null
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = ParkSmartTypography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = PrimaryText
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = ParkSmartTypography.bodySmall,
                    color = SecondaryText,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }

        if (actionText != null && onActionClick != null) {
            Text(
                text = actionText,
                style = ParkSmartTypography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = PrimaryAccent,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(role = Role.Button, onClick = onActionClick)
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            )
        }
    }
}

@Preview(name = "ParkSmart States Preview")
@Composable
fun ParkSmartStatesPreview() {
    ParkSmartTheme {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            ParkSmartSectionHeader(
                title = "Connected Mobility Hubs",
                subtitle = "Authorized commercial venues",
                actionText = "VIEW ALL",
                onActionClick = {}
            )

            ParkSmartOfflineBanner(onReconnectClick = {})

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ParkSmartShimmerBox(
                    modifier = Modifier
                        .weight(1f)
                        .height(60.dp)
                )
                ParkSmartShimmerBox(
                    modifier = Modifier
                        .weight(1f)
                        .height(60.dp)
                )
            }

            ParkSmartEmptyState(
                title = "No Active Bookings",
                description = "You do not have any active parking holds or ongoing sessions.",
                actionText = "Find Parking",
                onActionClick = {}
            )
        }
    }
}
