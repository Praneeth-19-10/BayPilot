package com.parksmart.app.data.remote.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// --- Authentication DTOs ---

@Serializable
data class UserLoginRequest(
    @SerialName("email") val email: String,
    @SerialName("password") val password: String
)

@Serializable
data class UserRegisterRequest(
    @SerialName("email") val email: String,
    @SerialName("password") val password: String,
    @SerialName("full_name") val fullName: String,
    @SerialName("phone") val phone: String? = null,
    @SerialName("role") val role: String = "customer"
)

@Serializable
data class UserUpdateRequest(
    @SerialName("full_name") val fullName: String? = null,
    @SerialName("phone") val phone: String? = null
)

@Serializable
data class UserResponseDto(
    @SerialName("id") val id: Int,
    @SerialName("email") val email: String,
    @SerialName("full_name") val fullName: String,
    @SerialName("phone") val phone: String? = null,
    @SerialName("role") val role: String,
    @SerialName("created_at") val createdAt: String? = null
)

@Serializable
data class TokenDto(
    @SerialName("access_token") val accessToken: String,
    @SerialName("token_type") val tokenType: String = "bearer",
    @SerialName("user") val user: UserResponseDto
)

// --- Vehicle DTOs ---

@Serializable
data class VehicleCreateRequest(
    @SerialName("license_plate") val licensePlate: String,
    @SerialName("vehicle_type") val vehicleType: String = "car",
    @SerialName("make") val make: String? = null,
    @SerialName("model") val model: String? = null,
    @SerialName("color") val color: String? = null,
    @SerialName("is_default") val isDefault: Boolean = false
)

@Serializable
data class VehicleUpdateRequest(
    @SerialName("make") val make: String? = null,
    @SerialName("model") val model: String? = null,
    @SerialName("color") val color: String? = null,
    @SerialName("vehicle_type") val vehicleType: String? = null,
    @SerialName("is_default") val isDefault: Boolean? = null
)

@Serializable
data class VehicleResponseDto(
    @SerialName("id") val id: Int,
    @SerialName("user_id") val userId: Int? = null,
    @SerialName("license_plate") val licensePlate: String,
    @SerialName("vehicle_type") val vehicleType: String = "car",
    @SerialName("make") val make: String? = null,
    @SerialName("model") val model: String? = null,
    @SerialName("color") val color: String? = null,
    @SerialName("is_default") val isDefault: Boolean = false,
    @SerialName("created_at") val createdAt: String? = null
)

// --- Mall & Floor DTOs ---

@Serializable
data class MallResponseDto(
    @SerialName("id") val id: Int,
    @SerialName("name") val name: String,
    @SerialName("slug") val slug: String = "",
    @SerialName("address") val address: String = "",
    @SerialName("city") val city: String = "",
    @SerialName("latitude") val latitude: Double? = null,
    @SerialName("longitude") val longitude: Double? = null,
    @SerialName("image_url") val imageUrl: String? = null,
    @SerialName("description") val description: String? = null,
    @SerialName("total_floors") val totalFloors: Int = 1,
    @SerialName("ev_charging_available") val evChargingAvailable: Boolean = true,
    @SerialName("accessible_parking_available") val accessibleParkingAvailable: Boolean = true,
    @SerialName("base_hourly_rate") val baseHourlyRate: Double = 40.0,
    @SerialName("contact_number") val contactNumber: String? = null,
    @SerialName("total_capacity") val totalCapacity: Int = 0,
    @SerialName("available_count") val availableCount: Int = 0,
    @SerialName("is_active") val isActive: Boolean = true,
    @SerialName("currency") val currency: String = "INR"
)

@Serializable
data class FloorSummaryDto(
    @SerialName("id") val id: Int,
    @SerialName("floor_code") val floorCode: String,
    @SerialName("name") val name: String,
    @SerialName("floor_level") val floorLevel: Int = 1,
    @SerialName("total_slots") val totalSlots: Int = 0,
    @SerialName("available_slots") val availableSlots: Int = 0,
    @SerialName("occupied_slots") val occupiedSlots: Int = 0,
    @SerialName("reserved_slots") val reservedSlots: Int = 0,
    @SerialName("maintenance_slots") val maintenanceSlots: Int = 0,
    @SerialName("ev_slots") val evSlots: Int = 0,
    @SerialName("accessible_slots") val accessibleSlots: Int = 0,
    @SerialName("is_active") val isActive: Boolean = true
)

@Serializable
data class BookingPolicyResponseDto(
    @SerialName("mall_id") val mallId: Int,
    @SerialName("base_hourly_rate") val baseHourlyRate: Double = 40.0,
    @SerialName("currency") val currency: String = "INR",
    @SerialName("interval_minutes") val intervalMinutes: Int = 15,
    @SerialName("min_duration_minutes") val minDurationMinutes: Int = 60,
    @SerialName("max_duration_minutes") val maxDurationMinutes: Int = 1440,
    @SerialName("duration_step_minutes") val durationStepMinutes: Int = 30,
    @SerialName("advance_booking_days") val advanceBookingDays: Int = 30,
    @SerialName("is_24_hours") val is24Hours: Boolean = true,
    @SerialName("opening_time") val openingTime: String = "00:00",
    @SerialName("closing_time") val closingTime: String = "23:59",
    @SerialName("timezone") val timezone: String = "Asia/Kolkata"
)

@Serializable
data class MallDetailResponseDto(
    @SerialName("id") val id: Int,
    @SerialName("name") val name: String,
    @SerialName("slug") val slug: String = "",
    @SerialName("address") val address: String = "",
    @SerialName("city") val city: String = "",
    @SerialName("latitude") val latitude: Double? = null,
    @SerialName("longitude") val longitude: Double? = null,
    @SerialName("image_url") val imageUrl: String? = null,
    @SerialName("description") val description: String? = null,
    @SerialName("total_floors") val totalFloors: Int = 1,
    @SerialName("ev_charging_available") val evChargingAvailable: Boolean = true,
    @SerialName("accessible_parking_available") val accessibleParkingAvailable: Boolean = true,
    @SerialName("base_hourly_rate") val baseHourlyRate: Double = 40.0,
    @SerialName("contact_number") val contactNumber: String? = null,
    @SerialName("total_capacity") val totalCapacity: Int = 0,
    @SerialName("available_count") val availableCount: Int = 0,
    @SerialName("is_active") val isActive: Boolean = true,
    @SerialName("currency") val currency: String = "INR",
    @SerialName("floors") val floors: List<FloorSummaryDto> = emptyList(),
    @SerialName("booking_policy") val bookingPolicy: BookingPolicyResponseDto? = null
)

// --- Parking Zone & Slot DTOs ---

@Serializable
data class ParkingZoneResponseDto(
    @SerialName("id") val id: Int,
    @SerialName("floor_id") val floorId: Int,
    @SerialName("code") val code: String,
    @SerialName("name") val name: String,
    @SerialName("zone_type") val zoneType: String = "standard"
)

@Serializable
data class SlotTimeWindowDto(
    @SerialName("start_time") val startTime: String,
    @SerialName("end_time") val endTime: String,
    @SerialName("is_own_booking") val isOwnBooking: Boolean = false,
    @SerialName("reservation_code") val reservationCode: String? = null
)

@Serializable
data class ParkingSlotResponseDto(
    @SerialName("id") val id: Int,
    @SerialName("floor_id") val floorId: Int,
    @SerialName("zone_id") val zoneId: Int? = null,
    @SerialName("slot_code") val slotCode: String,
    @SerialName("bay_type") val bayType: String = "standard",
    @SerialName("physical_status") val physicalStatus: String = "AVAILABLE",
    @SerialName("is_reserved") val isReserved: Boolean = false,
    @SerialName("active_reservation_id") val activeReservationId: Int? = null,
    @SerialName("reserved_windows") val reservedWindows: List<SlotTimeWindowDto> = emptyList(),
    @SerialName("distance_to_entrance") val distanceToEntrance: Double? = null,
    @SerialName("x_pos") val xPos: Double? = null,
    @SerialName("y_pos") val yPos: Double? = null,
    @SerialName("width") val width: Double? = null,
    @SerialName("height") val height: Double? = null,
    @SerialName("rotation") val rotation: Double? = null,
    @SerialName("is_active") val isActive: Boolean = true,
    @SerialName("polygon_coordinates") val polygonCoordinates: List<List<Double>>? = null
)

@Serializable
data class FloorSlotsResponseDto(
    @SerialName("floor") val floor: FloorSummaryDto,
    @SerialName("slots") val slots: List<ParkingSlotResponseDto> = emptyList(),
    @SerialName("zones") val zones: List<ParkingZoneResponseDto> = emptyList()
)

@Serializable
data class SlotAvailabilityResponseDto(
    @SerialName("slot_id") val slotId: Int,
    @SerialName("slot_code") val slotCode: String,
    @SerialName("floor_id") val floorId: Int,
    @SerialName("mall_id") val mallId: Int,
    @SerialName("physical_status") val physicalStatus: String,
    @SerialName("is_available_for_interval") val isAvailableForInterval: Boolean,
    @SerialName("reason") val reason: String? = null,
    @SerialName("start_time") val startTime: String,
    @SerialName("end_time") val endTime: String,
    @SerialName("duration_minutes") val durationMinutes: Int,
    @SerialName("hourly_rate") val hourlyRate: Double,
    @SerialName("estimated_amount") val estimatedAmount: Double,
    @SerialName("currency") val currency: String = "INR",
    @SerialName("conflicting_intervals_count") val conflictingIntervalsCount: Int = 0,
    @SerialName("reserved_windows") val reservedWindows: List<SlotTimeWindowDto> = emptyList()
)

// --- Smart Parking Recommendation DTOs ---

@Serializable
data class RecommendedSlotDto(
    @SerialName("slot") val slot: ParkingSlotResponseDto,
    @SerialName("score") val score: Double,
    @SerialName("distance") val distance: Double,
    @SerialName("reasons") val reasons: List<String> = emptyList()
)

@Serializable
data class RecommendationResponseDto(
    @SerialName("recommended_slot") val recommendedSlot: RecommendedSlotDto? = null,
    @SerialName("alternative_slots") val alternativeSlots: List<RecommendedSlotDto> = emptyList(),
    @SerialName("total_available_evaluated") val totalAvailableEvaluated: Int = 0
)

// --- Reservation & FastPass DTOs ---

@Serializable
data class ReservationCreateRequest(
    @SerialName("slot_id") val slotId: Int,
    @SerialName("start_time") val startTime: String? = null,
    @SerialName("end_time") val endTime: String? = null,
    @SerialName("duration_hours") val durationHours: Int = 2,
    @SerialName("vehicle_id") val vehicleId: Int? = null,
    @SerialName("license_plate") val licensePlate: String? = null,
    @SerialName("status") val status: String = "PENDING_PAYMENT",
    @SerialName("mall_id") val mallId: Int? = null,
    @SerialName("floor_id") val floorId: Int? = null
)

@Serializable
data class ReservationResponseDto(
    @SerialName("id") val id: Int,
    @SerialName("reservation_code") val reservationCode: String,
    @SerialName("user_id") val userId: Int? = null,
    @SerialName("slot_id") val slotId: Int,
    @SerialName("slot_code") val slotCode: String = "N/A",
    @SerialName("floor_code") val floorCode: String = "N/A",
    @SerialName("mall_name") val mallName: String = "Mall Parking",
    @SerialName("vehicle_id") val vehicleId: Int? = null,
    @SerialName("vehicle_plate") val vehiclePlate: String? = null,
    @SerialName("start_time") val startTime: String? = null,
    @SerialName("end_time") val endTime: String? = null,
    @SerialName("status") val status: String,
    @SerialName("payment_status") val paymentStatus: String? = null,
    @SerialName("qr_token") val qrToken: String? = null,
    @SerialName("total_amount") val totalAmount: Double = 0.0,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("expires_at") val expiresAt: String? = null,
    @SerialName("hold_duration_minutes") val holdDurationMinutes: Int? = null
)

// --- Parking Session & Check-In DTOs ---

@Serializable
data class EntranceValidationRequestDto(
    @SerialName("qr_token") val qrToken: String,
    @SerialName("gate_id") val gateId: String? = "MAIN_GATE_01",
    @SerialName("mall_id") val mallId: Int? = null
)

@Serializable
data class EntranceValidationResponseDto(
    @SerialName("decision") val decision: String,
    @SerialName("authorized") val authorized: Boolean,
    @SerialName("barrier_action") val barrierAction: String,
    @SerialName("reason") val reason: String,
    @SerialName("reservation_code") val reservationCode: String? = null,
    @SerialName("slot_code") val slotCode: String? = null,
    @SerialName("floor_code") val floorCode: String? = null,
    @SerialName("mall_name") val mallName: String? = null,
    @SerialName("vehicle_plate") val vehiclePlate: String? = null,
    @SerialName("customer_name") val customerName: String? = null,
    @SerialName("valid_from") val validFrom: String? = null,
    @SerialName("valid_until") val validUntil: String? = null,
    @SerialName("server_timestamp") val serverTimestamp: String,
    @SerialName("disclaimer") val disclaimer: String = "SOFTWARE SIMULATION ONLY — No physical boom barrier or on-site hardware has been activated."
)

@Serializable
data class CheckInRequestDto(
    @SerialName("qr_token") val qrToken: String,
    @SerialName("gate_id") val gateId: String = "MAIN_GATE_01"
)

@Serializable
data class CheckInResponseDto(
    @SerialName("success") val success: Boolean,
    @SerialName("message") val message: String,
    @SerialName("barrier_open") val barrierOpen: Boolean = false,
    @SerialName("session_id") val sessionId: Int,
    @SerialName("session_code") val sessionCode: String,
    @SerialName("slot_code") val slotCode: String,
    @SerialName("floor_code") val floorCode: String,
    @SerialName("mall_name") val mallName: String,
    @SerialName("entry_time") val entryTime: String,
    @SerialName("disclaimer") val disclaimer: String = "SOFTWARE SIMULATION ONLY — No physical boom barrier or on-site hardware has been activated."
)

@Serializable
data class CheckOutRequestDto(
    @SerialName("session_id") val sessionId: Int? = null,
    @SerialName("session_code") val sessionCode: String? = null,
    @SerialName("slot_code") val slotCode: String? = null
)

@Serializable
data class CheckOutResponseDto(
    @SerialName("success") val success: Boolean,
    @SerialName("message") val message: String,
    @SerialName("session_id") val sessionId: Int,
    @SerialName("duration_minutes") val durationMinutes: Int,
    @SerialName("total_fee") val totalFee: Double,
    @SerialName("payment_status") val paymentStatus: String,
    @SerialName("exit_time") val exitTime: String,
    @SerialName("is_late_departure") val isLateDeparture: Boolean = false,
    @SerialName("is_within_grace") val isWithinGrace: Boolean = false,
    @SerialName("is_overstay") val isOverstay: Boolean = false,
    @SerialName("overstay_penalty_fee") val overstayPenaltyFee: Double = 0.0,
    @SerialName("session_code") val sessionCode: String? = null,
    @SerialName("slot_code") val slotCode: String? = null,
    @SerialName("base_fee") val baseFee: Double = 0.0,
    @SerialName("checkout_payment_status") val checkoutPaymentStatus: String = "NOT_REQUIRED",
    @SerialName("exit_barrier_status") val exitBarrierStatus: String = "SIMULATED_OPENED",
    @SerialName("disclaimer") val disclaimer: String = "SOFTWARE SIMULATION ONLY — No physical boom barrier or on-site hardware has been activated."
)

@Serializable
data class ParkingSessionDto(
    @SerialName("id") val id: Int,
    @SerialName("session_code") val sessionCode: String,
    @SerialName("reservation_id") val reservationId: Int? = null,
    @SerialName("slot_id") val slotId: Int,
    @SerialName("slot_code") val slotCode: String = "N/A",
    @SerialName("floor_code") val floorCode: String = "N/A",
    @SerialName("mall_name") val mallName: String = "Mall Parking",
    @SerialName("user_id") val userId: Int,
    @SerialName("entry_time") val entryTime: String,
    @SerialName("exit_time") val exitTime: String? = null,
    @SerialName("status") val status: String,
    @SerialName("total_duration_minutes") val totalDurationMinutes: Int = 0,
    @SerialName("total_fee") val totalFee: Double = 0.0,
    @SerialName("payment_status") val paymentStatus: String = "PENDING",
    @SerialName("overstay_raw_minutes") val overstayRawMinutes: Int = 0,
    @SerialName("grace_period_applied_minutes") val gracePeriodAppliedMinutes: Int = 0,
    @SerialName("chargeable_overstay_minutes") val chargeableOverstayMinutes: Int = 0,
    @SerialName("overstay_penalty_fee") val overstayPenaltyFee: Double = 0.0,
    @SerialName("checkout_payment_status") val checkoutPaymentStatus: String = "NOT_REQUIRED",
    @SerialName("exit_barrier_status") val exitBarrierStatus: String = "LOCKED",
    @SerialName("actual_exit_time") val actualExitTime: String? = null,
    @SerialName("is_late_departure") val isLateDeparture: Boolean = false,
    @SerialName("is_within_grace") val isWithinGrace: Boolean = false,
    @SerialName("is_overstay") val isOverstay: Boolean = false,
    @SerialName("vehicle_plate") val vehiclePlate: String? = null
)

@Serializable
data class ActiveSessionDetailDto(
    @SerialName("id") val id: Int,
    @SerialName("session_code") val sessionCode: String,
    @SerialName("reservation_id") val reservationId: Int? = null,
    @SerialName("slot_id") val slotId: Int,
    @SerialName("slot_code") val slotCode: String = "N/A",
    @SerialName("floor_code") val floorCode: String = "N/A",
    @SerialName("mall_name") val mallName: String = "Mall Parking",
    @SerialName("user_id") val userId: Int,
    @SerialName("entry_time") val entryTime: String,
    @SerialName("exit_time") val exitTime: String? = null,
    @SerialName("status") val status: String,
    @SerialName("total_duration_minutes") val totalDurationMinutes: Int = 0,
    @SerialName("total_fee") val totalFee: Double = 0.0,
    @SerialName("payment_status") val paymentStatus: String = "PENDING",
    @SerialName("overstay_raw_minutes") val overstayRawMinutes: Int = 0,
    @SerialName("grace_period_applied_minutes") val gracePeriodAppliedMinutes: Int = 0,
    @SerialName("chargeable_overstay_minutes") val chargeableOverstayMinutes: Int = 0,
    @SerialName("overstay_penalty_fee") val overstayPenaltyFee: Double = 0.0,
    @SerialName("checkout_payment_status") val checkoutPaymentStatus: String = "NOT_REQUIRED",
    @SerialName("exit_barrier_status") val exitBarrierStatus: String = "LOCKED",
    @SerialName("actual_exit_time") val actualExitTime: String? = null,
    @SerialName("is_late_departure") val isLateDeparture: Boolean = false,
    @SerialName("is_within_grace") val isWithinGrace: Boolean = false,
    @SerialName("is_overstay") val isOverstay: Boolean = false,
    @SerialName("vehicle_plate") val vehiclePlate: String? = null,
    @SerialName("booked_end_time") val bookedEndTime: String? = null,
    @SerialName("scheduled_start_time") val scheduledStartTime: String? = null,
    @SerialName("server_current_time") val serverCurrentTime: String = "",
    @SerialName("grace_period_minutes") val gracePeriodMinutes: Int = 15,
    @SerialName("overstay_penalty_rate") val overstayPenaltyRate: Double = 30.0,
    @SerialName("overstay_interval_minutes") val overstayIntervalMinutes: Int = 15,
    @SerialName("base_hourly_rate") val baseHourlyRate: Double = 40.0
)

// --- WebSocket Event DTO ---

@Serializable
data class WebSocketEventDto(
    @SerialName("event_id") val eventId: String? = null,
    @SerialName("event_type") val eventType: String? = null,
    @SerialName("type") val type: String? = null,
    @SerialName("message") val message: String? = null,
    @SerialName("slot_id") val slotId: Int? = null,
    @SerialName("slot_code") val slotCode: String? = null,
    @SerialName("mall_id") val mallId: Int? = null,
    @SerialName("floor_id") val floorId: Int? = null,
    @SerialName("floor_code") val floorCode: String? = null,
    @SerialName("physical_status") val physicalStatus: String? = null,
    @SerialName("physical_occupancy_status") val physicalOccupancyStatus: String? = null,
    @SerialName("previous_status") val previousStatus: String? = null,
    @SerialName("reservation_status") val reservationStatus: String? = null,
    @SerialName("is_reserved") val isReserved: Boolean? = null,
    @SerialName("start_time") val startTime: String? = null,
    @SerialName("end_time") val endTime: String? = null,
    @SerialName("timestamp") val timestamp: String? = null
)

// --- Payment History DTOs ---

@Serializable
data class PaymentHistoryItemDto(
    @SerialName("id") val id: Int,
    @SerialName("payment_reference") val paymentReference: String,
    @SerialName("payment_purpose") val paymentPurpose: String,
    @SerialName("amount") val amount: Double,
    @SerialName("currency") val currency: String = "INR",
    @SerialName("gateway") val gateway: String = "RAZORPAY",
    @SerialName("gateway_order_id") val gatewayOrderId: String? = null,
    @SerialName("gateway_payment_id") val gatewayPaymentId: String? = null,
    @SerialName("status") val status: String,
    @SerialName("payment_time") val paymentTime: String? = null,
    @SerialName("reservation_id") val reservationId: Int? = null,
    @SerialName("reservation_code") val reservationCode: String? = null,
    @SerialName("created_at") val createdAt: String? = null
)

@Serializable
data class PaymentHistoryResponseDto(
    @SerialName("items") val items: List<PaymentHistoryItemDto> = emptyList(),
    @SerialName("total") val total: Int = 0
)

// --- Notification DTOs ---

@Serializable
data class NotificationDto(
    @SerialName("id") val id: Int,
    @SerialName("user_id") val userId: Int,
    @SerialName("title") val title: String,
    @SerialName("message") val message: String,
    @SerialName("notification_type") val notificationType: String = "info",
    @SerialName("is_read") val isRead: Boolean = false,
    @SerialName("created_at") val createdAt: String? = null
)

@Serializable
data class NotificationReadUpdateRequest(
    @SerialName("is_read") val isRead: Boolean = true
)

// --- Generic API Response ---

@Serializable
data class GenericMessageResponseDto(
    @SerialName("success") val success: Boolean = true,
    @SerialName("message") val message: String? = null,
    @SerialName("updated_count") val updatedCount: Int? = null,
    @SerialName("vehicle_id") val vehicleId: Int? = null
)
