package com.parksmart.app.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * Standardized Corner Radius & Shape Tokens for ParkSmart
 * Automotive Mobility aesthetic: subtle chamfers & rounded corners.
 */
@Immutable
data class ShapeTokens(
    val extraSmall: Shape = RoundedCornerShape(4.dp),
    val small: Shape = RoundedCornerShape(8.dp),        // Chips, status badges, tags
    val medium: Shape = RoundedCornerShape(12.dp),      // Buttons, text inputs
    val card: Shape = RoundedCornerShape(14.dp),        // Standard card containers
    val large: Shape = RoundedCornerShape(18.dp),       // Dialogs, elevated sheets
    val bottomSheet: Shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    val full: Shape = CircleShape
)

val LocalParkSmartShapes = staticCompositionLocalOf { ShapeTokens() }

object ParkSmartShapes {
    val extraSmall: Shape = RoundedCornerShape(4.dp)
    val small: Shape = RoundedCornerShape(8.dp)
    val medium: Shape = RoundedCornerShape(12.dp)
    val card: Shape = RoundedCornerShape(14.dp)
    val large: Shape = RoundedCornerShape(18.dp)
    val bottomSheet: Shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    val full: Shape = CircleShape

    val current: ShapeTokens
        @Composable
        @ReadOnlyComposable
        get() = LocalParkSmartShapes.current
}
