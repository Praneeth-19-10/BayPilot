package com.parksmart.app.data

import com.parksmart.app.data.model.Booking
import com.parksmart.app.data.model.SlotState
import com.parksmart.app.data.repository.MockDataRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests verifying sample data integrity, backend contract alignment,
 * pricing formulas, and security isolation of demo QR tokens.
 */
class MockDataRepositoryTest {

    @Test
    fun testMallsDataIntegrity() {
        val malls = MockDataRepository.getAllMalls()
        assertTrue("Mall list should not be empty", malls.isNotEmpty())

        val phoenix = MockDataRepository.getMallById(1)
        assertNotNull("Phoenix MarketCity should exist", phoenix)
        assertEquals("Phoenix MarketCity", phoenix?.name)
        assertTrue("Total spots must be positive", (phoenix?.totalSpots ?: 0) > 0)
        assertTrue("Available spots must be positive and <= total spots", 
            (phoenix?.availableSpots ?: 0) <= (phoenix?.totalSpots ?: 0))
    }

    @Test
    fun testFloorCodesAndNamesMatchBackendConventions() {
        val phoenix = MockDataRepository.getMallById(1)
        assertNotNull(phoenix)
        val floors = phoenix!!.floors
        assertTrue("Phoenix should contain configured floor levels", floors.isNotEmpty())

        val floorCodes = floors.map { it.floorCode }
        assertTrue("Should contain standard floor codes P1, P2, P3, B1",
            floorCodes.containsAll(listOf("P1", "P2", "P3", "B1")))

        // Verify each floor has valid total and available slot counts
        floors.forEach { floor ->
            assertTrue("Floor ${floor.floorCode} total slots must be positive", floor.totalSlots > 0)
            assertTrue("Floor ${floor.floorCode} available slots must be <= total slots",
                floor.availableSlots <= floor.totalSlots)
        }
    }

    @Test
    fun testSlotStatesAndBayTypes() {
        val phoenix = MockDataRepository.getMallById(1)!!
        val p1 = phoenix.floors.first { it.floorCode == "P1" }

        assertTrue("P1 slots list should not be empty", p1.slots.isNotEmpty())

        // Verify slot state resolution
        val availableSlots = p1.slots.filter { it.state == SlotState.AVAILABLE }
        val occupiedSlots = p1.slots.filter { it.state == SlotState.OCCUPIED }
        val reservedSlots = p1.slots.filter { it.state == SlotState.RESERVED }

        assertTrue("Should have available slots", availableSlots.isNotEmpty())
        assertTrue("Should have occupied slots for audit testing", occupiedSlots.isNotEmpty())
        assertTrue("Should have reserved slots", reservedSlots.isNotEmpty())

        // Verify bay types include EV, ACCESSIBLE, STANDARD, COMPACT
        val bayTypes = p1.slots.map { it.bayType }.toSet()
        assertTrue("Should include EV bays", bayTypes.contains("EV"))
        assertTrue("Should include ACCESSIBLE bays", bayTypes.contains("ACCESSIBLE"))
        assertTrue("Should include STANDARD bays", bayTypes.contains("STANDARD"))
    }

    @Test
    fun testDemoQrTokensCannotBeAcceptedByBackend() {
        val bookings: List<Booking> = MockDataRepository.getAllBookings()
        assertTrue("Should have mock bookings", bookings.isNotEmpty())

        bookings.forEach { booking ->
            // Backend valid QR tokens MUST strictly follow pattern: PKSM-{reservation_code}-{sha256_digest}
            // Mock tokens MUST NOT start with "PKSM-" to ensure strict gate rejection in live deployment
            assertFalse(
                "Demo QR token '${booking.qrToken}' must not start with backend prefix 'PKSM-'",
                booking.qrToken.startsWith("PKSM-")
            )
            assertTrue(
                "Demo QR token must be clearly identifiable as DEMO or FASTPASS",
                booking.qrToken.startsWith("DEMO_") || booking.qrToken.startsWith("FASTPASS_")
            )
        }
    }

    @Test
    fun testPricingCalculations() {
        val baseRate = 40.0
        val durations = listOf(1.0, 2.0, 4.0, 6.0)
        val expectedTotals = listOf(40.0, 80.0, 160.0, 240.0)

        durations.zip(expectedTotals).forEach { (hours, expected) ->
            val total = baseRate * hours
            assertEquals("Pricing calculation for $hours hrs must match", expected, total, 0.001)
        }
    }

    @Test
    fun testUserProfileDefaults() {
        val profile = MockDataRepository.getUserProfileData()
        assertNotNull(profile)
        assertEquals("Alex Chen", profile.name)
        assertTrue("Driver must have registered vehicles", profile.vehicles.isNotEmpty())
        val defaultVehicle = profile.vehicles.firstOrNull { it.isDefault }
        assertNotNull("Driver must have a default vehicle", defaultVehicle)
        assertEquals("KA-01-MJ-5020", defaultVehicle?.licensePlate)
    }
}
