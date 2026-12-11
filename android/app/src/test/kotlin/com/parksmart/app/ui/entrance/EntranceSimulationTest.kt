package com.parksmart.app.ui.entrance

import com.parksmart.app.data.model.EntranceValidationResult
import com.parksmart.app.data.remote.NetworkClient
import com.parksmart.app.data.remote.dto.EntranceValidationRequestDto
import com.parksmart.app.data.remote.dto.EntranceValidationResponseDto
import com.parksmart.app.ui.viewmodel.BarrierVisualState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 2D Unit Tests:
 * Verifies Entrance Validation DTO serialization, barrier state logic,
 * and compliance with Phase 2D boundary requirements.
 */
class EntranceSimulationTest {

    private val json = NetworkClient.jsonConfig

    @Test
    fun testEntranceValidationRequestDtoSerialization() {
        val request = EntranceValidationRequestDto(
            qrToken = "QR-PASS-1001",
            gateId = "MAIN_GATE_01",
            mallId = 1
        )
        val raw = json.encodeToString(EntranceValidationRequestDto.serializer(), request)
        assertTrue(raw.contains("QR-PASS-1001"))
        assertTrue(raw.contains("MAIN_GATE_01"))
        assertTrue(raw.contains("\"mall_id\":1"))
    }

    @Test
    fun testEntranceValidationResponseDtoDeserializationAuthorized() {
        val rawJson = """
            {
                "decision": "AUTHORIZED",
                "authorized": true,
                "barrier_action": "OPEN",
                "reason": "FastPass verified. Entry authorized for slot B1-A01.",
                "reservation_code": "RES-20261121-001",
                "slot_code": "B1-A01",
                "floor_code": "B1",
                "mall_name": "Nexus Grand Mall & Commercial Towers",
                "vehicle_plate": "KA-01-MJ-5020",
                "customer_name": "John Doe",
                "valid_from": "2026-11-21T10:00:00",
                "valid_until": "2026-11-21T12:00:00",
                "server_timestamp": "2026-11-21T10:15:00",
                "disclaimer": "SOFTWARE SIMULATION ONLY — No physical boom barrier or on-site hardware has been activated."
            }
        """.trimIndent()

        val dto = json.decodeFromString(EntranceValidationResponseDto.serializer(), rawJson)
        assertEquals("AUTHORIZED", dto.decision)
        assertTrue(dto.authorized)
        assertEquals("OPEN", dto.barrierAction)
        assertEquals("B1-A01", dto.slotCode)
        assertEquals("KA-01-MJ-5020", dto.vehiclePlate)
        assertTrue(dto.disclaimer.contains("SOFTWARE SIMULATION ONLY"))
    }

    @Test
    fun testEntranceValidationResponseDtoDeserializationDuplicateScan() {
        val rawJson = """
            {
                "decision": "DUPLICATE_SCAN",
                "authorized": false,
                "barrier_action": "KEEP_CLOSED",
                "reason": "FastPass token has already been validated for entry. Duplicate scan rejected.",
                "reservation_code": "RES-20261121-001",
                "slot_code": "B1-A01",
                "floor_code": "B1",
                "mall_name": "Nexus Grand Mall & Commercial Towers",
                "vehicle_plate": "KA-01-MJ-5020",
                "customer_name": "John Doe",
                "server_timestamp": "2026-11-21T10:16:00",
                "disclaimer": "SOFTWARE SIMULATION ONLY — No physical boom barrier or on-site hardware has been activated."
            }
        """.trimIndent()

        val dto = json.decodeFromString(EntranceValidationResponseDto.serializer(), rawJson)
        assertEquals("DUPLICATE_SCAN", dto.decision)
        assertFalse(dto.authorized)
        assertEquals("KEEP_CLOSED", dto.barrierAction)
        assertTrue(dto.reason.contains("Duplicate scan rejected"))
    }

    @Test
    fun testEntranceValidationResultDomainModelIntegrity() {
        val result = EntranceValidationResult(
            decision = "AUTHORIZED",
            authorized = true,
            barrierAction = "OPEN",
            reason = "Entry approved",
            reservationCode = "RES-999",
            slotCode = "A-12",
            floorCode = "G",
            mallName = "Orion Mall",
            vehiclePlate = "KA 05 AB 1234",
            customerName = "Driver One",
            serverTimestamp = "2026-11-21T10:00:00"
        )

        assertEquals("AUTHORIZED", result.decision)
        assertTrue(result.authorized)
        assertEquals("SOFTWARE SIMULATION ONLY — No physical boom barrier or on-site hardware has been activated.", result.disclaimer)
    }

    @Test
    fun testBarrierVisualStatesValues() {
        val states = BarrierVisualState.values().map { it.name }
        assertTrue(states.contains("CLOSED"))
        assertTrue(states.contains("VALIDATING"))
        assertTrue(states.contains("ACCESS_GRANTED"))
        assertTrue(states.contains("OPENING"))
        assertTrue(states.contains("OPEN"))
        assertTrue(states.contains("CLOSING"))
        assertTrue(states.contains("REJECTED"))
    }
}
