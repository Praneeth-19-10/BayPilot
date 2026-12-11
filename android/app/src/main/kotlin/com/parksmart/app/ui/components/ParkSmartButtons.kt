package com.parksmart.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import com.parksmart.app.ui.theme.ParkSmartMotion
import com.parksmart.app.ui.theme.rememberReducedMotionEnabled
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.parksmart.app.ui.theme.DisabledBorder
import com.parksmart.app.ui.theme.DisabledSurface
import com.parksmart.app.ui.theme.DisabledText
import com.parksmart.app.ui.theme.ElevatedSurface
import com.parksmart.app.ui.theme.ErrorRed
import com.parksmart.app.ui.theme.GradientPrimary
import com.parksmart.app.ui.theme.HighlightBorder
import com.parksmart.app.ui.theme.MainBackground
import com.parksmart.app.ui.theme.ParkSmartShapes
import com.parksmart.app.ui.theme.ParkSmartSpacing
import com.parksmart.app.ui.theme.ParkSmartTheme
import com.parksmart.app.ui.theme.ParkSmartTypography
import com.parksmart.app.ui.theme.PrimaryAccent
import com.parksmart.app.ui.theme.PrimaryText
import com.parksmart.app.ui.theme.SubtleBorders

/**
 * Primary Call-to-Action Button with Automotive Gradient/Accent.
 * Dark high-contrast label on vibrant cyan surface for optimal visibility.
 */
@Composable
fun ParkSmartPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    shape: Shape = ParkSmartShapes.medium,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null
) {
    val reducedMotion = rememberReducedMotionEnabled()
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (!reducedMotion && isPressed && enabled && !loading) 0.968f else 1f,
        animationSpec = ParkSmartMotion.TactilePressSpring,
        label = "PrimaryButtonScale"
    )

    val backgroundBrush = if (enabled && !loading) {
        GradientPrimary
    } else if (loading) {
        Brush.linearGradient(listOf(PrimaryAccent.copy(alpha = 0.88f), SecondaryAccentColorOrPrimary(PrimaryAccent)))
    } else {
        Brush.linearGradient(listOf(DisabledSurface, DisabledSurface))
    }

    val contentColor = when {
        loading -> Color.White
        enabled -> Color.White
        else -> DisabledText
    }

    Box(
        modifier = modifier
            .scale(scale)
            .defaultMinSize(minHeight = 48.dp)
            .clip(shape)
            .background(brush = backgroundBrush)
            .clickable(
                enabled = enabled && !loading,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = ParkSmartSpacing.lg, vertical = ParkSmartSpacing.md),
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(
            targetState = loading,
            transitionSpec = {
                (fadeIn(tween(ParkSmartMotion.DurationFast)) + scaleIn(initialScale = 0.88f)) togetherWith
                    (fadeOut(tween(120)) + scaleOut(targetScale = 0.88f))
            },
            label = "PrimaryButtonLoadingMorph"
        ) { isLoading ->
            if (isLoading) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = contentColor,
                        strokeWidth = 2.2.dp
                    )
                    Spacer(modifier = Modifier.width(ParkSmartSpacing.sm))
                    Text(
                        text = "PROCESSING...",
                        style = ParkSmartTypography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = contentColor
                    )
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    if (leadingIcon != null) {
                        CompositionLocalProvider(LocalContentColor provides contentColor) {
                            leadingIcon()
                        }
                        Spacer(modifier = Modifier.width(ParkSmartSpacing.sm))
                    }

                    Text(
                        text = text,
                        style = ParkSmartTypography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = contentColor
                    )

                    if (trailingIcon != null) {
                        Spacer(modifier = Modifier.width(ParkSmartSpacing.sm))
                        CompositionLocalProvider(LocalContentColor provides contentColor) {
                            trailingIcon()
                        }
                    }
                }
            }
        }
    }
}

private fun SecondaryAccentColorOrPrimary(base: Color): Color = base.copy(alpha = 0.94f)

/**
 * Secondary Outlined Button with subtle surface fill and precision border.
 */
@Composable
fun ParkSmartSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    shape: Shape = ParkSmartShapes.medium,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null
) {
    val reducedMotion = rememberReducedMotionEnabled()
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (!reducedMotion && isPressed && enabled && !loading) 0.972f else 1f,
        animationSpec = ParkSmartMotion.TactilePressSpring,
        label = "SecondaryButtonScale"
    )

    val surfaceColor = if (enabled && !loading) ElevatedSurface else DisabledSurface
    val borderColor = if (enabled && !loading) {
        if (isPressed) HighlightBorder else SubtleBorders
    } else {
        DisabledBorder
    }
    val contentColor = if (enabled && !loading) PrimaryText else DisabledText

    Surface(
        modifier = modifier
            .scale(scale)
            .defaultMinSize(minHeight = 48.dp)
            .clip(shape)
            .clickable(
                enabled = enabled && !loading,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick
            ),
        shape = shape,
        color = surfaceColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = ParkSmartSpacing.lg, vertical = ParkSmartSpacing.md),
            contentAlignment = Alignment.Center
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = PrimaryAccent,
                    strokeWidth = 2.dp
                )
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    if (leadingIcon != null) {
                        CompositionLocalProvider(LocalContentColor provides contentColor) {
                            leadingIcon()
                        }
                        Spacer(modifier = Modifier.width(ParkSmartSpacing.sm))
                    }

                    Text(
                        text = text,
                        style = ParkSmartTypography.labelLarge,
                        color = contentColor
                    )

                    if (trailingIcon != null) {
                        Spacer(modifier = Modifier.width(ParkSmartSpacing.sm))
                        CompositionLocalProvider(LocalContentColor provides contentColor) {
                            trailingIcon()
                        }
                    }
                }
            }
        }
    }
}

/**
 * Destructive / Danger Action Button (e.g. Cancel Hold, Release Bay, Remove Vehicle).
 */
@Composable
fun ParkSmartDangerButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    outlined: Boolean = false,
    shape: Shape = ParkSmartShapes.medium,
    leadingIcon: @Composable (() -> Unit)? = null
) {
    val reducedMotion = rememberReducedMotionEnabled()
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (!reducedMotion && isPressed && enabled && !loading) 0.972f else 1f,
        animationSpec = ParkSmartMotion.TactilePressSpring,
        label = "DangerButtonScale"
    )

    val backgroundColor = if (outlined) {
        Color.Transparent
    } else {
        if (enabled && !loading) ErrorRed.copy(alpha = 0.15f) else DisabledSurface
    }

    val borderColor = if (enabled && !loading) ErrorRed else DisabledBorder
    val contentColor = if (enabled && !loading) ErrorRed else DisabledText

    Surface(
        modifier = modifier
            .scale(scale)
            .defaultMinSize(minHeight = 48.dp)
            .clip(shape)
            .clickable(
                enabled = enabled && !loading,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick
            ),
        shape = shape,
        color = backgroundColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = ParkSmartSpacing.lg, vertical = ParkSmartSpacing.md),
            contentAlignment = Alignment.Center
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = ErrorRed,
                    strokeWidth = 2.dp
                )
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    if (leadingIcon != null) {
                        CompositionLocalProvider(LocalContentColor provides contentColor) {
                            leadingIcon()
                        }
                        Spacer(modifier = Modifier.width(ParkSmartSpacing.sm))
                    }

                    Text(
                        text = text,
                        style = ParkSmartTypography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = contentColor
                    )
                }
            }
        }
    }
}

@Preview(name = "ParkSmart Buttons Preview")
@Composable
fun ParkSmartButtonsPreview() {
    ParkSmartTheme {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ParkSmartPrimaryButton(
                text = "Primary Action (Confirm Hold)",
                onClick = {},
                modifier = Modifier.fillMaxWidth()
            )

            ParkSmartPrimaryButton(
                text = "Loading State",
                onClick = {},
                loading = true,
                modifier = Modifier.fillMaxWidth()
            )

            ParkSmartPrimaryButton(
                text = "Disabled State",
                onClick = {},
                enabled = false,
                modifier = Modifier.fillMaxWidth()
            )

            ParkSmartSecondaryButton(
                text = "Secondary Action (View Layout)",
                onClick = {},
                modifier = Modifier.fillMaxWidth()
            )

            ParkSmartDangerButton(
                text = "Cancel Reservation",
                onClick = {},
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
