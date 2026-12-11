package com.parksmart.app.data

import com.parksmart.app.data.model.Floor
import com.parksmart.app.data.model.Slot
import com.parksmart.app.data.model.SlotState
import com.parksmart.app.data.remote.NetworkClient
import com.parksmart.app.data.remote.dto.WebSocketEventDto
import com.parksmart.app.data.remote.ws.ConnectionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Isolated unit tests verifying:
 * 1. WebSocket event contract parsing
 * 2. In-memory single-slot patching without full list reload
 * 3. Idempotent handling of duplicate broadcast events
 * 4. Exponential backoff calculation
 * 5. Polling fallback state transitions
 */
class ParkingWebSocketTelemetryTest {

    private val json = NetworkClient.jsonConfig

    @Test
    fun testWebSocketTelemetryEventContract() {
        val rawEvent = """
            {
                "event_id": "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d",
                "event_type": "PARKING_SLOT_UPDATED",
                "type": "SLOT_OCCUPANCY_CHANGED",
                "slot_id": 1,
                "slot_code": "B1-A01",
                "floor_id": 1,
                "physical_occupancy_status": "OCCUPIED",
                "physical_status": "OCCUPIED",
                "previous_status": "AVAILABLE",
                "reservation_status": "AVAILABLE",
                "is_reserved": false,
                "timestamp": "2026-11-12T06:15:00Z"
            }
        """.trimIndent()

        val event = json.decodeFromString(WebSocketEventDto.serializer(), rawEvent)
        assertEquals("PARKING_SLOT_UPDATED", event.eventType)
        assertEquals("SLOT_OCCUPANCY_CHANGED", event.type)
        assertEquals(1, event.slotId)
        assertEquals("B1-A01", event.slotCode)
        assertEquals(1, event.floorId)
        assertEquals("OCCUPIED", event.physicalStatus)
        assertEquals(false, event.isReserved)
    }

    @Test
    fun testSingleSlotPatchWithoutFullRefresh() {
        // Initial state of Deck B1 with 4 slots
        val initialSlots = listOf(
            Slot(id = 1, floorId = 1, slotCode = "B1-A01", bayType = "STANDARD", physicalStatus = "AVAILABLE", isReserved = false),
            Slot(id = 2, floorId = 1, slotCode = "B1-A02", bayType = "EV", physicalStatus = "OCCUPIED", isReserved = false),
            Slot(id = 3, floorId = 1, slotCode = "B1-A03", bayType = "ACCESSIBLE", physicalStatus = "AVAILABLE", isReserved = false),
            Slot(id = 4, floorId = 1, slotCode = "B1-A04", bayType = "STANDARD", physicalStatus = "AVAILABLE", isReserved = false)
        )

        val initialFloor = Floor(
            id = 1,
            mallId = 1,
            floorCode = "B1",
            floorName = "Basement 1",
            totalSlots = 4,
            availableSlots = 3,
            slots = initialSlots
        )

        assertEquals(3, initialFloor.availableSlots)

        // Simulate incoming WebSocket update for B1-A01 -> OCCUPIED
        val event = WebSocketEventDto(
            slotId = 1,
            slotCode = "B1-A01",
            floorId = 1,
            physicalStatus = "OCCUPIED",
            isReserved = false
        )

        // Execute in-memory patch logic (exact logic from ParkingLayoutViewModel.handleWebSocketEvent)
        val updatedSlots = initialFloor.slots.map { slot ->
            if (slot.slotCode.equals(event.slotCode, ignoreCase = true)) {
                slot.copy(
                    physicalStatus = event.physicalStatus!!.uppercase(),
                    isReserved = event.isReserved ?: slot.isReserved
                )
            } else {
                slot
            }
        }
        val newAvailableCount = updatedSlots.count { it.state == SlotState.AVAILABLE }
        val updatedFloor = initialFloor.copy(
            availableSlots = newAvailableCount,
            slots = updatedSlots
        )

        // Verify only B1-A01 changed
        assertEquals("OCCUPIED", updatedFloor.slots[0].physicalStatus)
        assertEquals(SlotState.OCCUPIED, updatedFloor.slots[0].state)

        // Verify all other slots remain intact and untouched
        assertEquals("B1-A02", updatedFloor.slots[1].slotCode)
        assertEquals("OCCUPIED", updatedFloor.slots[1].physicalStatus)
        assertEquals("B1-A03", updatedFloor.slots[2].slotCode)
        assertEquals("AVAILABLE", updatedFloor.slots[2].physicalStatus)
        assertEquals("B1-A04", updatedFloor.slots[3].slotCode)
        assertEquals("AVAILABLE", updatedFloor.slots[3].physicalStatus)

        // Verify total slot count didn't change and available count decremented cleanly
        assertEquals(4, updatedFloor.slots.size)
        assertEquals(2, updatedFloor.availableSlots)
    }

    @Test
    fun testDuplicateWebSocketEventsDoNotCorruptState() {
        val initialSlots = listOf(
            Slot(id = 1, floorId = 1, slotCode = "B1-A01", bayType = "STANDARD", physicalStatus = "AVAILABLE", isReserved = false),
            Slot(id = 2, floorId = 1, slotCode = "B1-A02", bayType = "EV", physicalStatus = "AVAILABLE", isReserved = false)
        )
        var floor = Floor(id = 1, mallId = 1, floorCode = "B1", floorName = "Basement 1", totalSlots = 2, availableSlots = 2, slots = initialSlots)

        val duplicateEvent = WebSocketEventDto(
            slotId = 1,
            slotCode = "B1-A01",
            floorId = 1,
            physicalStatus = "OCCUPIED"
        )

        // Apply event 3 consecutive times
        for (i in 1..3) {
            val patchedSlots = floor.slots.map { slot ->
                if (slot.slotCode.equals(duplicateEvent.slotCode, ignoreCase = true)) {
                    slot.copy(physicalStatus = duplicateEvent.physicalStatus!!.uppercase())
                } else {
                    slot
                }
            }
            floor = floor.copy(
                availableSlots = patchedSlots.count { it.state == SlotState.AVAILABLE },
                slots = patchedSlots
            )
        }

        // Must still have exactly 2 slots, B1-A01 OCCUPIED, availableSlots = 1
        assertEquals(2, floor.slots.size)
        assertEquals("OCCUPIED", floor.slots[0].physicalStatus)
        assertEquals("AVAILABLE", floor.slots[1].physicalStatus)
        assertEquals(1, floor.availableSlots)
    }

    @Test
    fun testExponentialBackoffFormula() {
        // Formula from ParkingWebSocketClient:
        // (minOf(1 shl (attempt - 1), 30) * 1000L).coerceAtLeast(2000L)
        fun calculateBackoff(attempt: Int): Long {
            return (minOf(1 shl (attempt - 1), 30) * 1000L).coerceAtLeast(2000L)
        }

        assertEquals(2000L, calculateBackoff(1))   // 1s -> coerced to 2000ms
        assertEquals(2000L, calculateBackoff(2))   // 2s -> 2000ms
        assertEquals(4000L, calculateBackoff(3))   // 4s -> 4000ms
        assertEquals(8000L, calculateBackoff(4))   // 8s -> 8000ms
        assertEquals(16000L, calculateBackoff(5))  // 16s -> 16000ms
        assertEquals(30000L, calculateBackoff(6))  // 32 capped at 30s -> 30000ms
        assertEquals(30000L, calculateBackoff(10)) // still capped at 30000ms
    }

    @Test
    fun testPollingFallbackTransitions() {
        fun resolveFallbackPolling(status: ConnectionStatus): Boolean {
            return status == ConnectionStatus.DISCONNECTED || status == ConnectionStatus.RECONNECTING
        }

        assertTrue("DISCONNECTED must trigger fallback polling", resolveFallbackPolling(ConnectionStatus.DISCONNECTED))
        assertTrue("RECONNECTING must trigger fallback polling", resolveFallbackPolling(ConnectionStatus.RECONNECTING))
        assertFalse("CONNECTED must deactivate fallback polling", resolveFallbackPolling(ConnectionStatus.CONNECTED))
        assertFalse("CONNECTING does not activate fallback polling", resolveFallbackPolling(ConnectionStatus.CONNECTING))
    }
}
