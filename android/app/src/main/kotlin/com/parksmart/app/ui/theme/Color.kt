package com.parksmart.app.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/**
 * BayPilot Midnight Graphite + Platinum + Ice Teal Design System Color Palette.
 */
val MidnightGraphite = Color(0xFF101720)     // Primary dark background
val GraphiteSurface = Color(0xFF151C25)      // Graphite card / surface
val DeepObsidian = Color(0xFF0B1018)         // Deep Obsidian CTAs & contrast layer

val MainBackground = Color(0xFFE9EDF2)       // Platinum background
val SecondaryBackground = Color(0xFFF4F6F8)  // Secondary background
val PrimaryCardSurface = Color(0xFFFFFFFF)   // White card surface
val ElevatedSurface = Color(0xFFFFFFFF)
val DarkSurface = GraphiteSurface
val PrimaryBlack = DeepObsidian

// Brand & Accent Tokens (Midnight Graphite + Deep Obsidian + Ice Teal)
val AccentTeal = Color(0xFF168C89)           // Accent teal
val SoftTeal = Color(0xFFDDF2F0)             // Soft teal highlight fill
val PrimaryAccent = DeepObsidian             // Primary CTA ink & Obsidian base
val SecondaryAccent = AccentTeal             // Refined Ice Teal secondary accent
val AccentGlow = Color(0x22168C89)

// Typography Colors
val PrimaryText = Color(0xFF17212B)          // Primary text
val SecondaryText = Color(0xFF657383)        // Secondary text
val TertiaryText = Color(0xFF8A96A3)         // Muted caption slate

// Borders and Dividers
val SubtleBorders = Color(0xFFD8E0E8)        // Borders
val HighlightBorder = AccentTeal             // Active Ice Teal focus/selection border

// Domain-Specific Parking Status Colors
val AvailableParking = Color(0xFF16A34A)     // Emerald green
val OccupiedParking = Color(0xFFEF4444)      // Refined coral red
val ReservedParking = Color(0xFFF59E0B)      // Warm amber
val SelectedParking = AccentTeal

// Functional / Semantic Status Tokens
val SuccessGreen = Color(0xFF16A34A)
val ErrorRed = Color(0xFFEF4444)
val WarningAmber = Color(0xFFD97706)         // Muted amber (UNKNOWN / alerts)
val InfoCyan = AccentTeal

// Disabled State Colors
val DisabledSurface = Color(0xFFE2E7EE)
val DisabledText = Color(0xFF8A96A3)
val DisabledBorder = Color(0xFFD0D8E0)

// Overlay and Scrim
val OverlayDim = Color(0x990B1018)

// Shimmer Skeleton Tokens
val ShimmerBase = Color(0xFFDDE3EC)
val ShimmerHighlight = Color(0xFFF4F6F8)

// Layered Surface Brushes
val GradientPrimary = Brush.horizontalGradient(
    colors = listOf(DeepObsidian, MidnightGraphite)
)

val GradientGraphiteHero = Brush.verticalGradient(
    colors = listOf(MidnightGraphite, DeepObsidian)
)

val GradientTealAccent = Brush.horizontalGradient(
    colors = listOf(AccentTeal, Color(0xFF1CA39F))
)

val GradientCard = Brush.verticalGradient(
    colors = listOf(Color(0xFFFFFFFF), Color(0xFFF8FAFC))
)

val GradientHero = Brush.linearGradient(
    colors = listOf(Color(0xFFFFFFFF), MainBackground)
)

val GradientGlow = Brush.radialGradient(
    colors = listOf(Color(0x18168C89), Color(0x00E9EDF2))
)
