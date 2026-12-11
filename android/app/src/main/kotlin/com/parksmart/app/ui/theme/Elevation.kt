package com.parksmart.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Standardized Elevation Tokens for ParkSmart
 * In dark mobility themes, surface separation is primarily achieved through
 * subtle 1dp borders and background luminance differences, supplemented by restrained elevation.
 */
@Immutable
data class ElevationTokens(
    val level0: Dp = 0.dp,   // Flat with subtle 1dp border
    val level1: Dp = 2.dp,   // Standard card
    val level2: Dp = 4.dp,   // Dropdown, floating action
    val level3: Dp = 8.dp,   // Dialogs, modals
    val level4: Dp = 16.dp   // Elevated bottom sheet
)

val LocalParkSmartElevation = staticCompositionLocalOf { ElevationTokens() }

object ParkSmartElevation {
    val level0: Dp = 0.dp
    val level1: Dp = 2.dp
    val level2: Dp = 4.dp
    val level3: Dp = 8.dp
    val level4: Dp = 16.dp

    val current: ElevationTokens
        @Composable
        @ReadOnlyComposable
        get() = LocalParkSmartElevation.current
}
