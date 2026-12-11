package com.parksmart.app.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests verifying design system token integrity, scales, and theme contracts.
 */
class DesignSystemTokensTest {

    @Test
    fun testSpacingScaleHierarchy() {
        val spacing = SpacingTokens()
        assertTrue(spacing.xxs < spacing.xs)
        assertTrue(spacing.xs < spacing.sm)
        assertTrue(spacing.sm < spacing.md)
        assertTrue(spacing.md < spacing.base)
        assertTrue(spacing.base < spacing.lg)
        assertTrue(spacing.lg < spacing.xl)
        assertTrue(spacing.xl < spacing.xxl)
        assertTrue(spacing.xxl < spacing.xxxl)
    }

    @Test
    fun testElevationScaleHierarchy() {
        val elevation = ElevationTokens()
        assertTrue(elevation.level0 < elevation.level1)
        assertTrue(elevation.level1 < elevation.level2)
        assertTrue(elevation.level2 < elevation.level3)
        assertTrue(elevation.level3 < elevation.level4)
    }

    @Test
    fun testMotionDurationsHierarchy() {
        assertTrue(ParkSmartMotion.DurationFast < ParkSmartMotion.DurationNormal)
        assertTrue(ParkSmartMotion.DurationNormal < ParkSmartMotion.DurationMedium)
        assertTrue(ParkSmartMotion.DurationMedium < ParkSmartMotion.DurationSlow)
        assertNotNull(ParkSmartMotion.StandardEasing)
        assertNotNull(ParkSmartMotion.EnterEasing)
        assertNotNull(ParkSmartMotion.ExitEasing)
    }

    @Test
    fun testColorTokensIntegrity() {
        val colors = ExtendedColors()
        assertEquals(MainBackground, colors.mainBackground)
        assertEquals(SecondaryBackground, colors.secondaryBackground)
        assertEquals(PrimaryCardSurface, colors.cardSurface)
        assertEquals(ElevatedSurface, colors.elevatedSurface)
        assertEquals(PrimaryAccent, colors.primaryAccent)
        assertEquals(SecondaryAccent, colors.secondaryAccent)
        assertEquals(AvailableParking, colors.statusAvailable)
        assertEquals(OccupiedParking, colors.statusOccupied)
        assertEquals(ReservedParking, colors.statusReserved)
        assertEquals(SuccessGreen, colors.statusSuccess)
        assertEquals(ErrorRed, colors.statusError)
        assertEquals(WarningAmber, colors.statusWarning)
        assertEquals(InfoCyan, colors.statusInfo)
        assertEquals(DisabledSurface, colors.disabledSurface)
        assertEquals(DisabledText, colors.disabledText)
        assertEquals(DisabledBorder, colors.disabledBorder)
    }

    @Test
    fun testShapeTokensIntegrity() {
        val shapes = ShapeTokens()
        assertNotNull(shapes.extraSmall)
        assertNotNull(shapes.small)
        assertNotNull(shapes.medium)
        assertNotNull(shapes.card)
        assertNotNull(shapes.large)
        assertNotNull(shapes.bottomSheet)
        assertNotNull(shapes.full)
    }
}
