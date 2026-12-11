package com.parksmart.app.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.model.Slot
import com.parksmart.app.data.model.computeFloorSpatialBounds
import com.parksmart.app.data.remote.NetworkClient
import com.parksmart.app.data.remote.dto.FloorSlotsResponseDto
import com.parksmart.app.data.remote.dto.FloorSummaryDto
import com.parksmart.app.data.remote.dto.MallResponseDto
import com.parksmart.app.data.remote.dto.ParkingSlotResponseDto
import com.parksmart.app.data.remote.dto.ReservationResponseDto
import com.parksmart.app.data.remote.dto.TokenDto
import com.parksmart.app.data.remote.dto.UserResponseDto
import com.parksmart.app.data.remote.dto.WebSocketEventDto
import com.parksmart.app.data.repository.ParkSmartRepository
import com.parksmart.app.notifications.NotificationScheduler
import com.parksmart.app.ui.auth.FakeBaseApiService
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import retrofit2.Response

/**
 * Unit tests verifying exact serialization/deserialization alignment
 * between Android Retrofit DTOs, spatial domain mapping, and the live FastAPI backend contracts.
 */
@RunWith(RobolectricTestRunner::class)
class NetworkDtoSerializationTest {

    private val json = NetworkClient.jsonConfig
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        try {
            WorkManagerTestInitHelper.initializeTestWorkManager(context)
        } catch (_: IllegalStateException) {}
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
    }

    @After
    fun tearDown() {
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
    }

    @Test
    fun testMallResponseDtoDeserialization() {
        val rawJson = """
            {
                "id": 1,
                "name": "Nexus Grand Mall & Commercial Towers",
                "slug": "nexus-grand-mall",
                "city": "Bengaluru",
                "address": "Koramangala 7th Block",
                "total_capacity": 54,
                "available_count": 40,
                "base_hourly_rate": 40.0,
                "ev_charging_available": true,
                "accessible_parking_available": true,
                "description": "Central flagship smart mobility facility",
                "created_at": "2026-11-12T04:00:00"
            }
        """.trimIndent()

        val mall = json.decodeFromString(MallResponseDto.serializer(), rawJson)
        assertEquals(1, mall.id)
        assertEquals("Nexus Grand Mall & Commercial Towers", mall.name)
        assertEquals("Bengaluru", mall.city)
        assertEquals(54, mall.totalCapacity)
        assertEquals(40, mall.availableCount)
        assertEquals(40.0, mall.baseHourlyRate, 0.001)
        assertTrue(mall.evChargingAvailable)
        assertTrue(mall.accessibleParkingAvailable)
    }

    @Test
    fun testFloorSlotsResponseDtoDeserialization() {
        val rawJson = """
            {
                "floor": {
                    "id": 1,
                    "mall_id": 1,
                    "floor_code": "B1",
                    "name": "Basement 1 (Premium / EV Hub)",
                    "level_index": 1,
                    "total_slots": 20,
                    "available_slots": 11
                },
                "slots": [
                    {
                        "id": 1,
                        "floor_id": 1,
                        "slot_code": "B1-A01",
                        "bay_type": "standard",
                        "physical_status": "AVAILABLE",
                        "is_reserved": false,
                        "is_operational": true,
                        "sensor_id": "SNS-001"
                    },
                    {
                        "id": 2,
                        "floor_id": 1,
                        "slot_code": "B1-A02",
                        "bay_type": "ev",
                        "physical_status": "OCCUPIED",
                        "is_reserved": true,
                        "is_operational": true,
                        "sensor_id": "SNS-002"
                    }
                ]
            }
        """.trimIndent()

        val response = json.decodeFromString(FloorSlotsResponseDto.serializer(), rawJson)
        assertEquals("B1", response.floor.floorCode)
        assertEquals(20, response.floor.totalSlots)
        assertEquals(11, response.floor.availableSlots)
        assertEquals(2, response.slots.size)

        val s1 = response.slots[0]
        assertEquals("B1-A01", s1.slotCode)
        assertEquals("AVAILABLE", s1.physicalStatus)
        assertFalse(s1.isReserved)

        val s2 = response.slots[1]
        assertEquals("B1-A02", s2.slotCode)
        assertEquals("OCCUPIED", s2.physicalStatus)
        assertTrue(s2.isReserved)
    }

    @Test
    fun testTokenDtoDeserialization() {
        val rawJson = """
            {
                "access_token": "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.dummy",
                "token_type": "bearer",
                "user": {
                    "id": 2,
                    "email": "demo@parksmart.com",
                    "full_name": "Rahul Sharma",
                    "role": "customer",
                    "phone": "+919876543210"
                }
            }
        """.trimIndent()

        val tokenDto = json.decodeFromString(TokenDto.serializer(), rawJson)
        assertEquals("eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.dummy", tokenDto.accessToken)
        assertEquals("bearer", tokenDto.tokenType)
        assertEquals("Rahul Sharma", tokenDto.user.fullName)
        assertEquals("customer", tokenDto.user.role)
    }

    @Test
    fun testReservationResponseDtoDeserialization() {
        val rawJson = """
            {
                "id": 22,
                "reservation_code": "RES-0165B0CD",
                "user_id": 2,
                "slot_id": 1,
                "slot_code": "B1-A01",
                "floor_code": "B1",
                "mall_name": "Nexus Grand Mall & Commercial Towers",
                "vehicle_id": 1,
                "vehicle_plate": "KA 03 MH 4921",
                "start_time": "2026-11-12T04:07:50.069943",
                "end_time": "2026-11-12T06:07:50.069943",
                "status": "COMPLETED",
                "payment_status": "PAID",
                "qr_token": null,
                "total_amount": 80.0,
                "created_at": "2026-11-12T04:07:50.091874"
            }
        """.trimIndent()

        val res = json.decodeFromString(ReservationResponseDto.serializer(), rawJson)
        assertEquals(22, res.id)
        assertEquals("RES-0165B0CD", res.reservationCode)
        assertEquals("B1-A01", res.slotCode)
        assertEquals("Nexus Grand Mall & Commercial Towers", res.mallName)
        assertEquals(80.0, res.totalAmount, 0.001)
        assertEquals("COMPLETED", res.status)
        assertEquals("PAID", res.paymentStatus)
    }

    @Test
    fun testWebSocketEventDtoDeserialization() {
        val rawEventJson = """
            {
                "event_type": "SLOT_OCCUPANCY_CHANGED",
                "slot_id": 2,
                "slot_code": "B1-A02",
                "floor_id": 1,
                "physical_status": "OCCUPIED",
                "timestamp": "2026-11-12T05:30:00Z"
            }
        """.trimIndent()

        val event = json.decodeFromString(WebSocketEventDto.serializer(), rawEventJson)
        assertEquals("SLOT_OCCUPANCY_CHANGED", event.eventType)
        assertEquals("B1-A02", event.slotCode)
        assertEquals(1, event.floorId)
        assertEquals("OCCUPIED", event.physicalStatus)
    }

    @Test
    fun testSlotGeometryDtoMappingAndFloorBoundsComputation() = runTest {
        val rawJson = """
            {
                "floor": {
                    "id": 1,
                    "floor_code": "B1",
                    "name": "Basement 1",
                    "floor_level": 1,
                    "total_slots": 2,
                    "available_slots": 2
                },
                "slots": [
                    {
                        "id": 1,
                        "floor_id": 1,
                        "slot_code": "B1-A01",
                        "bay_type": "standard",
                        "physical_status": "AVAILABLE",
                        "is_reserved": false,
                        "x_pos": 80.0,
                        "y_pos": 60.0,
                        "width": 55.0,
                        "height": 95.0,
                        "rotation": 0.0
                    },
                    {
                        "id": 11,
                        "floor_id": 1,
                        "slot_code": "B1-B01",
                        "bay_type": "ev",
                        "physical_status": "AVAILABLE",
                        "is_reserved": false,
                        "x_pos": 80.0,
                        "y_pos": 280.0,
                        "width": 55.0,
                        "height": 95.0,
                        "rotation": 180.0
                    }
                ]
            }
        """.trimIndent()

        val dto = json.decodeFromString(FloorSlotsResponseDto.serializer(), rawJson)
        val fakeApi = object : FakeBaseApiService() {
            override suspend fun getSlotsByFloor(floorId: Int): Response<FloorSlotsResponseDto> {
                return Response.success(dto)
            }
        }
        val repo = ParkSmartRepository(context, api = fakeApi)
        val floor = repo.getFloorSlots(mallId = 1, floorId = 1, baseHourlyRate = 50.0).getOrThrow()

        assertEquals(2, floor.slots.size)
        val s1 = floor.slots[0]
        assertTrue(s1.hasValidGeometry)
        assertEquals(80.0, s1.geometry!!.xPos, 0.001)
        assertEquals(60.0, s1.geometry!!.yPos, 0.001)
        assertEquals(55.0, s1.geometry!!.width, 0.001)
        assertEquals(95.0, s1.geometry!!.height, 0.001)
        assertEquals(0.0, s1.geometry!!.rotation, 0.001)

        val s2 = floor.slots[1]
        assertEquals(180.0, s2.geometry!!.rotation, 0.001)

        val bounds = computeFloorSpatialBounds(floor.slots)
        assertNotNull(bounds)
        assertEquals(80.0, bounds!!.minX, 0.001)
        assertEquals(60.0, bounds.minY, 0.001)
        assertEquals(135.0, bounds.maxX, 0.001)
        assertEquals(375.0, bounds.maxY, 0.001)
        assertEquals(1, bounds.aisleBands.size)
        assertEquals(155.0, bounds.aisleBands[0].yStart, 0.001)
        assertEquals(125.0, bounds.aisleBands[0].height, 0.001)
    }

    @Test
    fun testMissingOrDegenerateGeometryFailsClosedWithoutInventingCoordinates() = runTest {
        val missingGeomSlot = Slot(
            id = 1,
            floorId = 1,
            slotCode = "B1-A01",
            xPos = null,
            yPos = null,
            width = null,
            height = null,
            rotation = null
        )
        assertFalse(missingGeomSlot.hasValidGeometry)
        assertNull(missingGeomSlot.geometry)
        assertNull(computeFloorSpatialBounds(listOf(missingGeomSlot)))

        val zeroDimSlot = Slot(
            id = 2,
            floorId = 1,
            slotCode = "B1-A02",
            xPos = 10.0,
            yPos = 20.0,
            width = 0.0,
            height = 95.0,
            rotation = 0.0
        )
        assertFalse(zeroDimSlot.hasValidGeometry)
        assertNull(zeroDimSlot.geometry)

        // Duplicate identical (0,0) coordinates across multiple bays indicate unmapped rows
        val duplicateA = Slot(id = 3, floorId = 2, slotCode = "L1-01", xPos = 0.0, yPos = 0.0, width = 50.0, height = 90.0)
        val duplicateB = Slot(id = 4, floorId = 2, slotCode = "L1-02", xPos = 0.0, yPos = 0.0, width = 50.0, height = 90.0)
        assertNull(computeFloorSpatialBounds(listOf(duplicateA, duplicateB)))
    }
}
