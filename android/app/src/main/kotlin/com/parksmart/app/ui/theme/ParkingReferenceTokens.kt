package com.parksmart.app.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * BayPilot Midnight Graphite + Platinum + Ice Teal Unified Reference Tokens.
 */
object ParkingRefTokens {
    // Core Surfaces
    val MidnightGraphiteBg = Color(0xFF101720)
    val GraphiteSurface = Color(0xFF151C25)
    val DeepObsidian = Color(0xFF0B1018)

    val CanvasBg = Color(0xFFE9EDF2)            // Platinum background
    val SecondaryBg = Color(0xFFF4F6F8)         // Secondary background
    val SurfaceCard = Color(0xFFFFFFFF)         // White card surface
    val ElevatedControl = Color(0xFFE2E7EE)
    val SubtleBorder = Color(0xFFD8E0E8)        // Borders
    val DividerLine = Color(0xFFD8E0E8)

    // Typography
    val PrimaryText = Color(0xFF17212B)
    val SecondaryText = Color(0xFF657383)
    val MutedText = Color(0xFF8A96A3)

    val PureWhite = Color(0xFFFFFFFF)
    val DarkInk = Color(0xFF17212B)

    // Interactive Accents & Dark Surfaces
    val AccentTeal = Color(0xFF168C89)
    val SoftTeal = Color(0xFFDDF2F0)
    val PrimaryActionBg = DeepObsidian
    val PrimaryActionFg = PureWhite
    val BayMapCanvasBg = MidnightGraphiteBg
    val BayMapCardSurface = GraphiteSurface

    // Parking Semantic Status Colors
    val AvailableGreen = Color(0xFF16A34A)
    val AvailableRecommendedGreen = Color(0xFF22C55E)
    val AvailableFill = Color(0xFFECFDF3)

    val OccupiedRed = Color(0xFFEF4444)         // Refined coral red
    val OccupiedFill = Color(0xFFFEF2F2)

    val ReservedAmber = Color(0xFFF59E0B)       // Warm amber
    val ReservedFill = Color(0xFFFFFBEB)

    val UnknownAmber = Color(0xFFD97706)        // Muted amber
    val UnknownFill = Color(0xFFFFFBEB)

    val MaintenanceGrey = Color(0xFF64748B)     // Slate grey
    val MaintenanceFill = Color(0xFFF1F5F9)

    val SelectedGold = Color(0xFFF59E0B)
    val SelectedFill = Color(0xFFFEF9C3)

    // Ice Teal accents (replacing stark flat black vectors/accents where highlighted)
    val ActionBlue = AccentTeal
    val BrightRouteBlue = AccentTeal
    val BlueFill = SoftTeal

    // Clean architectural map tones for MallDetailScreen
    val MapCanvasBg = Color(0xFFE9EDF2)
    val MapRoadMajor = Color(0xFFC8D2DC)
    val MapRoadMinor = Color(0xFFD8E0E8)
    val MapRoadLabel = Color(0xFF657383)

    // Realistic top-down vehicle silhouette tones
    val VehicleBodyBase = Color(0xFFE5E7EB)
    val VehicleBodyHighlight = Color(0xFFF8FAFC)
    val VehicleGlassDark = Color(0xFF151C25)
    val VehicleShadow = Color(0xFF0B1018)
}
