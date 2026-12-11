package com.parksmart.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.parksmart.app.ui.theme.ParkSmartMotion
import com.parksmart.app.ui.theme.rememberReducedMotionEnabled
import com.parksmart.app.ui.theme.ElevatedSurface
import com.parksmart.app.ui.theme.HighlightBorder
import com.parksmart.app.ui.theme.ParkSmartElevation
import com.parksmart.app.ui.theme.ParkSmartShapes
import com.parksmart.app.ui.theme.ParkSmartSpacing
import com.parksmart.app.ui.theme.ParkSmartTheme
import com.parksmart.app.ui.theme.ParkSmartTypography
import com.parksmart.app.ui.theme.PrimaryCardSurface
import com.parksmart.app.ui.theme.PrimaryText
import com.parksmart.app.ui.theme.SecondaryText
import com.parksmart.app.ui.theme.SubtleBorders

/**
 * Standardized ParkSmart Card Container
 * Features a dark automotive surface, precision 1dp border, and consistent rounded corners.
 */
@Composable
fun ParkSmartCard(
    modifier: Modifier = Modifier,
    shape: Shape = ParkSmartShapes.card,
    backgroundColor: Color = PrimaryCardSurface,
    borderColor: Color = SubtleBorders,
    borderWidth: Dp = 1.dp,
    contentPadding: PaddingValues = PaddingValues(ParkSmartSpacing.base),
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val reducedMotion = rememberReducedMotionEnabled()
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (!reducedMotion && onClick != null && isPressed && enabled) 0.985f else 1f,
        animationSpec = ParkSmartMotion.TactilePressSpring,
        label = "CardPressScale"
    )
    val animatedElevation by animateDpAsState(
        targetValue = if (!reducedMotion && onClick != null && isPressed && enabled) 6.dp else if (onClick != null) 2.dp else ParkSmartElevation.level0,
        label = "CardElevation"
    )
    val animatedBorder by animateColorAsState(
        targetValue = if (onClick != null && isPressed && enabled) HighlightBorder else borderColor,
        label = "CardBorder"
    )

    val clickModifier = if (onClick != null) {
        Modifier
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .clip(shape)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = androidx.compose.material3.ripple(),
                role = Role.Button,
                onClick = onClick
            )
    } else {
        Modifier.clip(shape)
    }

    Surface(
        modifier = modifier.then(clickModifier),
        shape = shape,
        color = backgroundColor,
        border = if (borderWidth > 0.dp) BorderStroke(borderWidth, animatedBorder) else null,
        shadowElevation = animatedElevation
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            content = content
        )
    }
}

/**
 * Elevated variant for prominent content (e.g. Active Sessions, Selected Bay Card)
 */
@Composable
fun ParkSmartElevatedCard(
    modifier: Modifier = Modifier,
    shape: Shape = ParkSmartShapes.card,
    backgroundColor: Color = ElevatedSurface,
    borderColor: Color = HighlightBorder,
    borderWidth: Dp = 1.dp,
    contentPadding: PaddingValues = PaddingValues(ParkSmartSpacing.base),
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    ParkSmartCard(
        modifier = modifier,
        shape = shape,
        backgroundColor = backgroundColor,
        borderColor = borderColor,
        borderWidth = borderWidth,
        contentPadding = contentPadding,
        enabled = enabled,
        onClick = onClick,
        content = content
    )
}

@Preview(name = "ParkSmartCard Preview")
@Composable
fun ParkSmartCardPreview() {
    ParkSmartTheme {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            ParkSmartCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Standard Card Surface",
                    style = ParkSmartTypography.titleMedium,
                    color = PrimaryText
                )
                Text(
                    text = "Precision 1dp border with consistent 14dp rounded corners.",
                    style = ParkSmartTypography.bodyMedium,
                    color = SecondaryText,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            ParkSmartElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                onClick = {}
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Interactive Elevated Card",
                            style = ParkSmartTypography.titleMedium,
                            color = PrimaryText
                        )
                        Text(
                            text = "Clickable with tactile ripple and highlighted border",
                            style = ParkSmartTypography.bodySmall,
                            color = SecondaryText
                        )
                    }
                }
            }
        }
    }
}
