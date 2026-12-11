package com.parksmart.app.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.parksmart.app.ui.theme.AvailableParking
import com.parksmart.app.ui.theme.DisabledBorder
import com.parksmart.app.ui.theme.DisabledText
import com.parksmart.app.ui.theme.ErrorRed
import com.parksmart.app.ui.theme.OccupiedParking
import com.parksmart.app.ui.theme.ParkSmartShapes
import com.parksmart.app.ui.theme.ParkSmartSpacing
import com.parksmart.app.ui.theme.ParkSmartTheme
import com.parksmart.app.ui.theme.ParkSmartTypography
import com.parksmart.app.ui.theme.PrimaryAccent
import com.parksmart.app.ui.theme.ReservedParking
import com.parksmart.app.ui.theme.SecondaryBackground
import com.parksmart.app.ui.theme.SuccessGreen
import com.parksmart.app.ui.theme.WarningAmber

enum class ParkSmartStatusType {
    AVAILABLE,
    OCCUPIED,
    RESERVED,
    ACTIVE,
    PENDING,
    SUCCESS,
    WARNING,
    ERROR,
    OFFLINE
}

/**
 * Standardized Status Badge with Glowing Indicator Dot
 */
@Composable
fun ParkSmartStatusBadge(
    status: ParkSmartStatusType,
    modifier: Modifier = Modifier,
    label: String? = null,
    isPulsing: Boolean = false
) {
    val (color, defaultText) = when (status) {
        ParkSmartStatusType.AVAILABLE -> AvailableParking to "AVAILABLE"
        ParkSmartStatusType.OCCUPIED -> OccupiedParking to "OCCUPIED"
        ParkSmartStatusType.RESERVED -> ReservedParking to "RESERVED"
        ParkSmartStatusType.ACTIVE -> PrimaryAccent to "ACTIVE"
        ParkSmartStatusType.PENDING -> WarningAmber to "HOLD PENDING"
        ParkSmartStatusType.SUCCESS -> SuccessGreen to "CONFIRMED"
        ParkSmartStatusType.WARNING -> WarningAmber to "WARNING"
        ParkSmartStatusType.ERROR -> ErrorRed to "OVERSTAY"
        ParkSmartStatusType.OFFLINE -> DisabledText to "OFFLINE"
    }

    val displayText = label ?: defaultText

    val pulseTransition = rememberInfiniteTransition(label = "StatusPulse")
    val dotAlpha by if (isPulsing || status == ParkSmartStatusType.ACTIVE) {
        pulseTransition.animateFloat(
            initialValue = 0.4f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(800, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "StatusDotAlpha"
        )
    } else {
        androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(1f) }
    }

    val containerBg = color.copy(alpha = 0.12f)
    val borderColor = color.copy(alpha = 0.35f)

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(containerBg)
            .border(1.dp, borderColor, RoundedCornerShape(6.dp))
            .padding(horizontal = ParkSmartSpacing.sm, vertical = ParkSmartSpacing.xs),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(color.copy(alpha = dotAlpha))
            )

            Spacer(modifier = Modifier.width(ParkSmartSpacing.xs))

            Text(
                text = displayText,
                style = ParkSmartTypography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = color
            )
        }
    }
}

@Preview(name = "ParkSmart Status Badges Preview")
@Composable
fun ParkSmartStatusBadgePreview() {
    ParkSmartTheme {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ParkSmartStatusBadge(status = ParkSmartStatusType.AVAILABLE)
            ParkSmartStatusBadge(status = ParkSmartStatusType.OCCUPIED)
            ParkSmartStatusBadge(status = ParkSmartStatusType.RESERVED)
            ParkSmartStatusBadge(status = ParkSmartStatusType.ACTIVE, isPulsing = true)
        }
    }
}
