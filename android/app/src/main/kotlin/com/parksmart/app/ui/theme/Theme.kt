package com.parksmart.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
data class ExtendedColors(
    val mainBackground: Color = MainBackground,
    val secondaryBackground: Color = SecondaryBackground,
    val cardSurface: Color = PrimaryCardSurface,
    val elevatedSurface: Color = ElevatedSurface,
    val primaryAccent: Color = PrimaryAccent,
    val secondaryAccent: Color = AccentTeal,
    val midnightGraphite: Color = MidnightGraphite,
    val graphiteSurface: Color = GraphiteSurface,
    val deepObsidian: Color = DeepObsidian,
    val accentTeal: Color = AccentTeal,
    val softTeal: Color = SoftTeal,
    val textPrimary: Color = PrimaryText,
    val textSecondary: Color = SecondaryText,
    val textTertiary: Color = TertiaryText,
    val subtleBorder: Color = SubtleBorders,
    val highlightBorder: Color = HighlightBorder,
    val statusAvailable: Color = AvailableParking,
    val statusOccupied: Color = OccupiedParking,
    val statusReserved: Color = ReservedParking,
    val statusSelected: Color = SelectedParking,
    val statusSuccess: Color = SuccessGreen,
    val statusError: Color = ErrorRed,
    val statusWarning: Color = WarningAmber,
    val statusInfo: Color = InfoCyan,
    val disabledSurface: Color = DisabledSurface,
    val disabledText: Color = DisabledText,
    val disabledBorder: Color = DisabledBorder,
    val overlayDim: Color = OverlayDim
)

val LocalExtendedColors = staticCompositionLocalOf { ExtendedColors() }

private val LightMonochromeColorScheme = lightColorScheme(
    primary = PrimaryAccent,
    onPrimary = Color.White,
    primaryContainer = ElevatedSurface,
    onPrimaryContainer = PrimaryText,
    secondary = SecondaryAccent,
    onSecondary = Color.White,
    secondaryContainer = SecondaryBackground,
    onSecondaryContainer = PrimaryText,
    tertiary = AvailableParking,
    onTertiary = Color.White,
    background = MainBackground,
    onBackground = PrimaryText,
    surface = PrimaryCardSurface,
    onSurface = PrimaryText,
    surfaceVariant = ElevatedSurface,
    onSurfaceVariant = SecondaryText,
    outline = SubtleBorders,
    outlineVariant = HighlightBorder,
    error = OccupiedParking,
    onError = Color.White
)

@Composable
fun ParkSmartTheme(
    content: @Composable () -> Unit
) {
    val extendedColors = ExtendedColors()
    val spacing = SpacingTokens()
    val shapes = ShapeTokens()
    val elevation = ElevationTokens()

    CompositionLocalProvider(
        LocalExtendedColors provides extendedColors,
        LocalSpacing provides spacing,
        LocalParkSmartShapes provides shapes,
        LocalParkSmartElevation provides elevation
    ) {
        MaterialTheme(
            colorScheme = LightMonochromeColorScheme,
            typography = ParkSmartTypography,
            content = content
        )
    }
}

object ParkSmartThemeTokens {
    val colors: ExtendedColors
        @Composable
        get() = LocalExtendedColors.current

    val spacing: SpacingTokens
        @Composable
        get() = LocalSpacing.current

    val shapes: ShapeTokens
        @Composable
        get() = LocalParkSmartShapes.current

    val elevation: ElevationTokens
        @Composable
        get() = LocalParkSmartElevation.current
}
