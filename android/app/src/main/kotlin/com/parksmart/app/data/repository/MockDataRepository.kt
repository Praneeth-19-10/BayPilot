package com.parksmart.app.data.repository

import com.parksmart.app.data.model.Booking
import com.parksmart.app.data.model.Floor
import com.parksmart.app.data.model.Mall
import com.parksmart.app.data.model.Slot
import com.parksmart.app.data.model.UserProfile
import com.parksmart.app.data.model.Vehicle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

object MockDataRepository {

    private fun generateSlots(floorId: Int, prefix: String, count: Int = 12): List<Slot> {
        val slots = mutableListOf<Slot>()
        for (i in 1..count) {
            val code = String.format("%s-%02d", prefix, i)
            val bayType = when {
                i in 1..2 -> "EV"
                i == 3 -> "ACCESSIBLE"
                i in 4..9 -> "STANDARD"
                else -> "COMPACT"
            }
            val physicalStatus = when {
                i in listOf(2, 5, 8, 11) -> "OCCUPIED"
                else -> "AVAILABLE"
            }
            val isReserved = (i == 7)

            slots.add(
                Slot(
                    id = floorId * 100 + i,
                    floorId = floorId,
                    slotCode = code,
                    bayType = bayType,
                    physicalStatus = physicalStatus,
                    isReserved = isReserved,
                    hourlyRate = 40.0
                )
            )
        }
        return slots
    }

    private val sampleFloorsPhoenix = listOf(
        Floor(
            id = 1,
            mallId = 1,
            floorCode = "P1",
            floorName = "Ground Level - Direct Mall Access",
            totalSlots = 12,
            availableSlots = 7,
            slots = generateSlots(1, "P1-A", 12)
        ),
        Floor(
            id = 2,
            mallId = 1,
            floorCode = "P2",
            floorName = "Level 2 - Cinema & Dining Access",
            totalSlots = 12,
            availableSlots = 8,
            slots = generateSlots(2, "P2-B", 12)
        ),
        Floor(
            id = 3,
            mallId = 1,
            floorCode = "P3",
            floorName = "Level 3 - Express Rooftop Deck",
            totalSlots = 12,
            availableSlots = 9,
            slots = generateSlots(3, "P3-C", 12)
        ),
        Floor(
            id = 4,
            mallId = 1,
            floorCode = "B1",
            floorName = "Basement B1 - EV Supercharging Hub",
            totalSlots = 12,
            availableSlots = 6,
            slots = generateSlots(4, "B1-E", 12)
        )
    )

    private val sampleFloorsOrion = listOf(
        Floor(
            id = 5,
            mallId = 2,
            floorCode = "L1",
            floorName = "Lakeside Ground Floor",
            totalSlots = 12,
            availableSlots = 6,
            slots = generateSlots(5, "L1-A", 12)
        ),
        Floor(
            id = 6,
            mallId = 2,
            floorCode = "L2",
            floorName = "Lakeside Level 2",
            totalSlots = 12,
            availableSlots = 9,
            slots = generateSlots(6, "L2-B", 12)
        )
    )

    private val sampleMalls = listOf(
        Mall(
            id = 1,
            name = "Phoenix MarketCity",
            tagline = "Smart Mobility Superhub",
            address = "Whitefield Main Rd, Devasandra Industrial Estate, Bengaluru",
            distanceKm = 1.2,
            baseHourlyRate = 40.0,
            totalSpots = 144,
            availableSpots = 48,
            rating = 4.9,
            amenities = listOf("EV Fast Charging", "Automated ANPR Gates", "Covered Bays", "Valet Service", "24/7 Security"),
            floors = sampleFloorsPhoenix
        ),
        Mall(
            id = 2,
            name = "Orion Mall",
            tagline = "Lakeside Premium Parking",
            address = "Dr Rajkumar Rd, Rajajinagar, Bengaluru",
            distanceKm = 4.8,
            baseHourlyRate = 50.0,
            totalSpots = 160,
            availableSpots = 62,
            rating = 4.8,
            amenities = listOf("EV Charging", "Camera Occupancy AI", "Covered Bays", "Car Wash"),
            floors = sampleFloorsOrion
        ),
        Mall(
            id = 3,
            name = "Forum South Bangalore",
            tagline = "Express Transit & Mall Parking",
            address = "Konanakunte Cross, Kanakapura Rd, Bengaluru",
            distanceKm = 8.5,
            baseHourlyRate = 35.0,
            totalSpots = 120,
            availableSpots = 41,
            rating = 4.7,
            amenities = listOf("ANPR Gates", "Covered Bays", "Accessible Ramps"),
            floors = emptyList()
        )
    )

    private val sampleBookings = listOf(
        Booking(
            id = 101,
            reservationCode = "RES-BLR-8924",
            mallName = "Phoenix MarketCity",
            floorCode = "P1",
            slotCode = "P1-A04",
            startTime = "Today, 10:30 AM",
            endTime = "Today, 12:30 PM",
            durationHours = 2.0,
            totalAmount = 80.0,
            status = "CONFIRMED",
            qrToken = "DEMO_FASTPASS_RES_BLR_8924_SIMULATION_ONLY",
            vehiclePlate = "KA-01-MJ-5020"
        ),
        Booking(
            id = 102,
            reservationCode = "RES-BLR-7412",
            mallName = "Orion Mall",
            floorCode = "L1",
            slotCode = "L1-A02",
            startTime = "Yesterday, 04:00 PM",
            endTime = "Yesterday, 06:30 PM",
            durationHours = 2.5,
            totalAmount = 125.0,
            status = "COMPLETED",
            qrToken = "DEMO_FASTPASS_RES_BLR_7412_COMPLETED",
            vehiclePlate = "KA-01-MJ-5020"
        ),
        Booking(
            id = 103,
            reservationCode = "RES-BLR-6109",
            mallName = "Phoenix MarketCity",
            floorCode = "B1",
            slotCode = "B1-E01",
            startTime = "08 Nov 2026, 02:15 PM",
            endTime = "08 Nov 2026, 05:15 PM",
            durationHours = 3.0,
            totalAmount = 120.0,
            status = "COMPLETED",
            qrToken = "DEMO_FASTPASS_RES_BLR_6109_COMPLETED",
            vehiclePlate = "KA-05-EV-9912"
        )
    )

    private val sampleProfile = UserProfile(
        id = 2,
        name = "Alex Chen",
        email = "alex.chen@parksmart.com",
        membershipTier = "ParkSmart Gold",
        totalTrips = 18,
        hoursSaved = 34.5,
        rewardPoints = 450,
        defaultVehiclePlate = "KA-01-MJ-5020",
        vehicles = listOf(
            Vehicle(id = 1, licensePlate = "KA-01-MJ-5020", model = "BMW i4 Gran Coupe", type = "EV", isDefault = true),
            Vehicle(id = 2, licensePlate = "KA-05-EV-9912", model = "Tesla Model 3", type = "EV", isDefault = false)
        )
    )

    private val _malls = MutableStateFlow(sampleMalls)
    val malls: Flow<List<Mall>> = _malls.asStateFlow()

    private val _bookings = MutableStateFlow(sampleBookings)
    val bookings: Flow<List<Booking>> = _bookings.asStateFlow()

    private val _userProfile = MutableStateFlow(sampleProfile)
    val userProfile: Flow<UserProfile> = _userProfile.asStateFlow()

    fun getAllMalls(): List<Mall> = sampleMalls

    fun getAllBookings(): List<Booking> = _bookings.value

    fun getUserProfileData(): UserProfile = _userProfile.value

    fun getMallById(mallId: Int): Mall? {
        return sampleMalls.find { it.id == mallId }
    }

    fun getActiveBooking(): Booking? {
        return _bookings.value.firstOrNull { it.status == "CONFIRMED" || it.status == "ACTIVE" }
    }
}
