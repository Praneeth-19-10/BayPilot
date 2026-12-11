package com.parksmart.app.data.model

import com.parksmart.app.data.remote.dto.UserResponseDto
import kotlinx.serialization.Serializable

enum class UserAccountRole {
    CUSTOMER,
    ADMIN,
    UNKNOWN;

    companion object {
        fun fromServerRole(rawRole: String?): UserAccountRole = when (rawRole?.trim()?.lowercase()) {
            "customer" -> CUSTOMER
            "admin" -> ADMIN
            else -> UNKNOWN
        }
    }
}

fun UserResponseDto?.resolvedRole(): UserAccountRole = UserAccountRole.fromServerRole(this?.role)
fun UserResponseDto?.isVerifiedAdmin(): Boolean = resolvedRole() == UserAccountRole.ADMIN
fun UserResponseDto?.isVerifiedCustomer(): Boolean = resolvedRole() == UserAccountRole.CUSTOMER

@Serializable
data class SlotGeometry(
    val xPos: Double,
    val yPos: Double,
    val width: Double,
    val height: Double,
    val rotation: Double = 0.0
)

@Serializable
data class AisleBand(
    val yStart: Double,
    val height: Double
)

@Serializable
data class FloorSpatialBounds(
    val minX: Double,
    val minY: Double,
    val maxX: Double,
    val maxY: Double,
    val contentWidth: Double,
    val contentHeight: Double,
    val aisleBands: List<AisleBand> = emptyList()
)

fun computeFloorSpatialBounds(slots: List<Slot>): FloorSpatialBounds? {
    if (slots.isEmpty()) return null
    val geometries = slots.mapNotNull { it.geometry }
    if (geometries.size != slots.size) return null

    if (geometries.size > 1) {
        val distinctCoords = geometries.map { Pair(it.xPos, it.yPos) }.toSet()
        if (distinctCoords.size != geometries.size) return null
    }

    val minX = geometries.minOf { it.xPos }
    val minY = geometries.minOf { it.yPos }
    val maxX = geometries.maxOf { it.xPos + it.width }
    val maxY = geometries.maxOf { it.yPos + it.height }
    val contentWidth = (maxX - minX).coerceAtLeast(1.0)
    val contentHeight = (maxY - minY).coerceAtLeast(1.0)

    // Detect central driving corridor(s) matching backend floor layout Y gaps
    val sortedY = geometries
        .map { it.yPos to (it.yPos + it.height) }
        .sortedBy { it.first }
    val aisles = mutableListOf<AisleBand>()
    var currentBottom = sortedY.first().second
    for (i in 1 until sortedY.size) {
        val (y1, y2) = sortedY[i]
        val gap = y1 - currentBottom
        if (gap >= 50.0) {
            aisles.add(AisleBand(yStart = currentBottom, height = gap))
        }
        currentBottom = maxOf(currentBottom, y2)
    }

    return FloorSpatialBounds(
        minX = minX,
        minY = minY,
        maxX = maxX,
        maxY = maxY,
        contentWidth = contentWidth,
        contentHeight = contentHeight,
        aisleBands = aisles
    )
}

@Serializable
data class BookingPolicy(
    val mallId: Int,
    val baseHourlyRate: Double = 40.0,
    val currency: String = "INR",
    val intervalMinutes: Int = 15,
    val minDurationMinutes: Int = 60,
    val maxDurationMinutes: Int = 1440,
    val durationStepMinutes: Int = 30,
    val advanceBookingDays: Int = 30,
    val is24Hours: Boolean = true,
    val openingTime: String = "00:00",
    val closingTime: String = "23:59",
    val timezone: String = "Asia/Kolkata"
)

@Serializable
data class ParkingZone(
    val id: Int,
    val floorId: Int,
    val code: String,
    val name: String,
    val zoneType: String = "standard"
)

@Serializable
data class ReservedWindow(
    val startTimeIso: String,
    val endTimeIso: String,
    val isOwnBooking: Boolean = false,
    val reservationCode: String? = null
)

@Serializable
data class SlotAvailability(
    val slotId: Int,
    val slotCode: String,
    val isAvailableForInterval: Boolean,
    val reason: String? = null,
    val startTimeIso: String,
    val endTimeIso: String,
    val durationMinutes: Int,
    val hourlyRate: Double,
    val estimatedAmount: Double,
    val currency: String = "INR",
    val conflictingIntervalsCount: Int = 0,
    val reservedWindows: List<ReservedWindow> = emptyList()
)

@Serializable
data class Mall(
    val id: Int,
    val name: String,
    val tagline: String = "",
    val address: String = "",
    val city: String = "Bangalore",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val distanceKm: Double? = null,
    val baseHourlyRate: Double = 40.0,
    val totalSpots: Int = 0,
    val availableSpots: Int = 0,
    val rating: Double? = null,
    val amenities: List<String> = emptyList(),
    val imageUrl: String? = null,
    val evChargingAvailable: Boolean = false,
    val accessibleParkingAvailable: Boolean = false,
    val contactNumber: String? = null,
    val floors: List<Floor> = emptyList(),
    val bookingPolicy: BookingPolicy? = null
)

@Serializable
data class Floor(
    val id: Int,
    val mallId: Int,
    val floorCode: String,
    val floorName: String,
    val totalSlots: Int = 0,
    val availableSlots: Int = 0,
    val occupiedSlots: Int = 0,
    val reservedSlots: Int = 0,
    val maintenanceSlots: Int = 0,
    val evSlots: Int = 0,
    val accessibleSlots: Int = 0,
    val slots: List<Slot> = emptyList(),
    val zones: List<ParkingZone> = emptyList()
)

enum class SlotBayType(val label: String) {
    STANDARD("Standard Bay"),
    EV("EV Fast Charge"),
    ACCESSIBLE("Accessible Bay"),
    COMPACT("Compact Bay")
}

enum class SlotState {
    AVAILABLE,
    OCCUPIED,
    RESERVED,
    MAINTENANCE,
    UNKNOWN,
    SELECTED
}

@Serializable
data class Slot(
    val id: Int,
    val floorId: Int,
    val slotCode: String,
    val bayType: String = "STANDARD",
    val physicalStatus: String = "AVAILABLE",
    val isReserved: Boolean = false,
    val hourlyRate: Double = 40.0,
    val xPos: Double? = null,
    val yPos: Double? = null,
    val width: Double? = null,
    val height: Double? = null,
    val rotation: Double? = null,
    val zoneId: Int? = null,
    val reservedWindows: List<ReservedWindow> = emptyList(),
    val polygonCoordinates: List<List<Double>>? = null
) {
    val geometry: SlotGeometry?
        get() {
            val x = xPos ?: return null
            val y = yPos ?: return null
            val w = width ?: return null
            val h = height ?: return null
            val r = rotation ?: 0.0
            if (!x.isFinite() || !y.isFinite() || !w.isFinite() || !h.isFinite() || !r.isFinite()) {
                return null
            }
            if (w <= 0.0 || h <= 0.0) return null
            return SlotGeometry(xPos = x, yPos = y, width = w, height = h, rotation = r)
        }

    val hasValidGeometry: Boolean
        get() = geometry != null

    val state: SlotState
        get() = when {
            physicalStatus == "OCCUPIED" -> SlotState.OCCUPIED
            physicalStatus == "MAINTENANCE" -> SlotState.MAINTENANCE
            physicalStatus == "UNKNOWN" -> SlotState.UNKNOWN
            isReserved -> SlotState.RESERVED
            else -> SlotState.AVAILABLE
        }
}

@Serializable
data class Booking(
    val id: Int,
    val reservationCode: String,
    val mallName: String,
    val floorCode: String,
    val slotCode: String,
    val startTime: String,
    val endTime: String,
    val durationHours: Double,
    val totalAmount: Double,
    val status: String, // CONFIRMED, ACTIVE, COMPLETED, CANCELLED, PENDING_PAYMENT
    val qrToken: String,
    val vehiclePlate: String,
    val paymentStatus: String = "PENDING",
    val expiresAt: String? = null,
    val holdDurationMinutes: Int? = null,
    val slotId: Int? = null,
    val vehicleId: Int? = null,
    val userId: Int? = null,
    val startTimeIso: String? = null,
    val endTimeIso: String? = null
) {
    val isHold: Boolean
        get() = status.uppercase() in listOf("PENDING_PAYMENT", "PENDING")

    val normalizedStatus: String
        get() = status.uppercase()

    val effectiveStatus: String
        get() = if (isHold && isExpired) "EXPIRED" else normalizedStatus

    val isPaid: Boolean
        get() = paymentStatus.equals("PAID", ignoreCase = true)

    val hasAuthorizedQrPass: Boolean
        get() = effectiveStatus == "CONFIRMED" && isPaid && qrToken.isNotBlank() && !qrToken.startsWith("UNPAID_")

    val canCheckIn: Boolean
        get() = hasAuthorizedQrPass

    val isExpired: Boolean
        get() {
            val exp = expiresAt ?: return false
            return try {
                val cleanIso = exp.replace("Z", "+00:00")
                val parsedIso = if (cleanIso.contains("+") || cleanIso.endsWith("Z")) cleanIso else "${cleanIso}Z"
                val expInstant = java.time.Instant.parse(parsedIso)
                !java.time.Instant.now().isBefore(expInstant)
            } catch (e: Exception) {
                try {
                    val parser = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US).apply {
                        timeZone = java.util.TimeZone.getTimeZone("UTC")
                    }
                    val clean = exp.substringBefore(".").substringBefore("+")
                    val expMillis = parser.parse(clean)?.time ?: return false
                    System.currentTimeMillis() >= expMillis
                } catch (e2: Exception) {
                    false
                }
            }
        }
}

@Serializable
data class Vehicle(
    val id: Int,
    val licensePlate: String,
    val model: String,
    val type: String, // CAR, EV, SUV, MOTORCYCLE
    val make: String? = null,
    val color: String? = null,
    val isDefault: Boolean = false,
    val modelName: String? = null
) {
    val displayMakeModel: String
        get() = listOfNotNull(
            make?.trim()?.takeIf { it.isNotBlank() },
            modelName?.trim()?.takeIf { it.isNotBlank() }
                ?: model.trim().takeIf { it.isNotBlank() && !it.equals("Vehicle", ignoreCase = true) }
        ).distinct().joinToString(" ")
}

@Serializable
data class UserProfile(
    val id: Int,
    val name: String,
    val email: String,
    val phone: String? = null,
    val createdAt: String? = null,
    val role: String = "customer",
    val membershipTier: String = "",
    val totalTrips: Int = 0,
    val hoursSaved: Double = 0.0,
    val rewardPoints: Int = 0,
    val defaultVehiclePlate: String = "",
    val vehicles: List<Vehicle> = emptyList()
)

@Serializable
data class ParkingSession(
    val id: Int,
    val sessionCode: String,
    val reservationId: Int? = null,
    val slotId: Int,
    val slotCode: String,
    val floorCode: String,
    val mallName: String,
    val userId: Int,
    val entryTime: String,
    val exitTime: String? = null,
    val status: String,
    val totalDurationMinutes: Int = 0,
    val totalFee: Double = 0.0,
    val paymentStatus: String = "PENDING",
    val vehiclePlate: String = "Not assigned",
    val overstayPenaltyFee: Double = 0.0,
    val isOverstay: Boolean = false
)

@Serializable
data class ActiveSessionDetail(
    val id: Int,
    val sessionCode: String,
    val reservationId: Int? = null,
    val slotId: Int,
    val slotCode: String,
    val floorCode: String,
    val mallName: String,
    val userId: Int,
    val entryTimeIso: String,
    val entryTimeFormatted: String,
    val exitTimeIso: String? = null,
    val status: String,
    val totalDurationMinutes: Int = 0,
    val totalFee: Double = 0.0,
    val paymentStatus: String = "PENDING",
    val vehiclePlate: String = "Not assigned",
    val bookedEndTimeIso: String? = null,
    val bookedEndTimeFormatted: String? = null,
    val scheduledStartTimeIso: String? = null,
    val serverCurrentTimeIso: String,
    val gracePeriodMinutes: Int = 15,
    val overstayPenaltyRate: Double = 30.0,
    val overstayIntervalMinutes: Int = 15,
    val baseHourlyRate: Double = 40.0,
    val isLateDeparture: Boolean = false,
    val isWithinGrace: Boolean = false,
    val isOverstay: Boolean = false,
    val overstayRawMinutes: Int = 0,
    val gracePeriodAppliedMinutes: Int = 0,
    val chargeableOverstayMinutes: Int = 0,
    val overstayPenaltyFee: Double = 0.0,
    val checkoutPaymentStatus: String = "NOT_REQUIRED",
    val exitBarrierStatus: String = "LOCKED",
    val actualExitTimeIso: String? = null
)

@Serializable
data class EntranceValidationResult(
    val decision: String,
    val authorized: Boolean,
    val barrierAction: String,
    val reason: String,
    val reservationCode: String? = null,
    val slotCode: String? = null,
    val floorCode: String? = null,
    val mallName: String? = null,
    val vehiclePlate: String? = null,
    val customerName: String? = null,
    val validFrom: String? = null,
    val validUntil: String? = null,
    val serverTimestamp: String,
    val disclaimer: String = "SOFTWARE SIMULATION ONLY — No physical boom barrier or on-site hardware has been activated."
)

@Serializable
data class CheckInResult(
    val success: Boolean,
    val message: String,
    val barrierOpen: Boolean,
    val sessionId: Int,
    val sessionCode: String,
    val slotCode: String,
    val floorCode: String,
    val mallName: String,
    val entryTime: String
)

@Serializable
data class CheckOutResult(
    val success: Boolean,
    val message: String,
    val sessionId: Int,
    val durationMinutes: Int,
    val totalFee: Double,
    val paymentStatus: String,
    val exitTime: String,
    val isLateDeparture: Boolean = false,
    val isWithinGrace: Boolean = false,
    val isOverstay: Boolean = false,
    val overstayPenaltyFee: Double = 0.0,
    val sessionCode: String? = null,
    val slotCode: String? = null,
    val baseFee: Double = 0.0,
    val checkoutPaymentStatus: String = "NOT_REQUIRED",
    val exitBarrierStatus: String = "SIMULATED_OPENED",
    val disclaimer: String = "SOFTWARE SIMULATION ONLY — No physical boom barrier or on-site hardware has been activated."
)

@Serializable
data class RecommendedBay(
    val slot: Slot,
    val score: Double,
    val distanceMeters: Double,
    val reasons: List<String> = emptyList()
)

@Serializable
data class ParkingRecommendations(
    val topRecommendation: RecommendedBay? = null,
    val alternatives: List<RecommendedBay> = emptyList(),
    val totalAvailableEvaluated: Int = 0
)

@Serializable
data class PaymentRecord(
    val id: Int,
    val paymentReference: String,
    val paymentPurpose: String,
    val amount: Double,
    val currency: String = "INR",
    val gateway: String = "RAZORPAY",
    val status: String,
    val paymentTime: String? = null,
    val reservationId: Int? = null,
    val reservationCode: String? = null,
    val gatewayOrderId: String? = null,
    val gatewayPaymentId: String? = null,
    val createdAt: String? = null
)

enum class PaymentVerificationState {
    PENDING_CHECK,
    VERIFIED_PAID,
    UNPAID_SIMULATED,
    UNVERIFIED
}

// --- Notification Domain Models ---

@Serializable
data class NotificationItem(
    val id: Int,
    val userId: Int,
    val title: String,
    val message: String,
    val type: NotificationCategory = NotificationCategory.SYSTEM,
    val isRead: Boolean = false,
    val createdAt: String? = null
) {
    val referenceCode: String?
        get() = Regex("\\b((?:RES|SES)-[A-Z0-9-]+)\\b", RegexOption.IGNORE_CASE)
            .find("$title $message")
            ?.groupValues
            ?.getOrNull(1)
            ?.uppercase()
}

enum class NotificationCategory {
    RESERVATION,
    SESSION,
    ALERT,
    SYSTEM;

    companion object {
        fun fromString(type: String?): NotificationCategory = when (type?.lowercase()) {
            "reservation", "booking" -> RESERVATION
            "session", "parking" -> SESSION
            "alert", "warning", "overstay", "grace", "penalty" -> ALERT
            else -> SYSTEM
        }
    }
}
