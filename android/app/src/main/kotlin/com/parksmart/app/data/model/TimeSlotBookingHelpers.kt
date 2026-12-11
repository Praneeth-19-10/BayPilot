package com.parksmart.app.data.model

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

val ASIA_KOLKATA_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")

enum class VehicleCategoryFilter(val label: String) {
    ALL("All Vehicles"),
    TWO_WHEELER("2-Wheeler"),
    FOUR_WHEELER("4-Wheeler")
}

data class TimeSlotOption(
    val minuteOfDay: Int,
    val label: String,
    val hourMarker: String,
    val isHourMark: Boolean,
    val isPast: Boolean,
    val isConflicting: Boolean
) {
    val isSelectable: Boolean
        get() = !isPast && !isConflicting
}

data class ScheduleInterval(
    val startZonedIst: ZonedDateTime,
    val endZonedIst: ZonedDateTime,
    val startIsoUtc: String,
    val endIsoUtc: String,
    val durationMinutes: Int,
    val crossesMidnight: Boolean
)

data class VehicleCompatibilityResult(
    val isCompatible: Boolean,
    val isPreferred: Boolean,
    val note: String? = null
)

data class PriceBreakdown(
    val hourlyRate: Double,
    val durationMinutes: Int,
    val baseCharge: Double,
    val additionalFees: Double = 0.0,
    val estimatedTotal: Double,
    val currency: String = "INR"
)

fun todayIst(clock: Clock = Clock.system(ASIA_KOLKATA_ZONE)): LocalDate =
    LocalDate.now(clock.withZone(ASIA_KOLKATA_ZONE))

fun nowIst(clock: Clock = Clock.system(ASIA_KOLKATA_ZONE)): ZonedDateTime =
    ZonedDateTime.now(clock.withZone(ASIA_KOLKATA_ZONE))

fun isDateSelectableIst(
    date: LocalDate,
    maxAdvanceDays: Int = 90,
    today: LocalDate = todayIst()
): Boolean {
    return !date.isBefore(today) && !date.isAfter(today.plusDays(maxAdvanceDays.toLong()))
}

fun snapMinuteToInterval(minuteOfDay: Int, intervalMinutes: Int): Int {
    val safeInterval = intervalMinutes.coerceIn(5, 60)
    val clamped = minuteOfDay.coerceIn(0, 24 * 60 - safeInterval)
    val snapped = ((clamped.toDouble() / safeInterval).roundToInt() * safeInterval)
    return snapped.coerceIn(0, 24 * 60 - safeInterval)
}

fun defaultNextValidStartMinute(
    selectedDate: LocalDate,
    nowZonedIst: ZonedDateTime = nowIst(),
    intervalMinutes: Int = 15
): Int {
    val safeInterval = intervalMinutes.coerceIn(5, 60)
    val today = nowZonedIst.toLocalDate()
    if (selectedDate.isAfter(today)) {
        // 10:00 AM IST default on future dates
        return snapMinuteToInterval(10 * 60, safeInterval)
    }
    val currentMinutes = nowZonedIst.hour * 60 + nowZonedIst.minute
    val nextSlot = (ceil(currentMinutes.toDouble() / safeInterval).toInt() * safeInterval)
    return nextSlot.coerceAtMost(24 * 60 - safeInterval)
}

fun computeScheduleInterval(
    selectedDate: LocalDate,
    startMinuteOfDay: Int,
    durationMinutes: Int
): ScheduleInterval {
    val clampedMin = startMinuteOfDay.coerceIn(0, 24 * 60 - 1)
    val safeDuration = durationMinutes.coerceIn(30, 24 * 60)
    val startTime = LocalTime.of(clampedMin / 60, clampedMin % 60)
    val startIst = ZonedDateTime.of(selectedDate, startTime, ASIA_KOLKATA_ZONE)
    val endIst = startIst.plusMinutes(safeDuration.toLong())
    val crossesMidnight = endIst.toLocalDate().isAfter(startIst.toLocalDate())
    val startUtc = startIst.withZoneSameInstant(ZoneOffset.UTC).format(DateTimeFormatter.ISO_INSTANT)
    val endUtc = endIst.withZoneSameInstant(ZoneOffset.UTC).format(DateTimeFormatter.ISO_INSTANT)
    return ScheduleInterval(
        startZonedIst = startIst,
        endZonedIst = endIst,
        startIsoUtc = startUtc,
        endIsoUtc = endUtc,
        durationMinutes = safeDuration,
        crossesMidnight = crossesMidnight
    )
}

fun parseIsoInstantSafe(iso: String?): Instant? {
    if (iso.isNullOrBlank()) return null
    val trimmed = iso.trim()
    return try {
        Instant.parse(trimmed)
    } catch (_: Exception) {
        try {
            ZonedDateTime.parse(trimmed).toInstant()
        } catch (_: Exception) {
            try {
                // Naive ISO from backend without offset -> treat as UTC
                val clean = trimmed.substringBefore(".").substringBefore("+")
                val ldt = java.time.LocalDateTime.parse(clean)
                ldt.toInstant(ZoneOffset.UTC)
            } catch (_: Exception) {
                null
            }
        }
    }
}

fun doesIntervalOverlapReservedWindows(
    startInstant: Instant,
    endInstant: Instant,
    reservedWindows: List<ReservedWindow>
): Boolean {
    return reservedWindows.any { win ->
        val wStart = parseIsoInstantSafe(win.startTimeIso) ?: return@any false
        val wEnd = parseIsoInstantSafe(win.endTimeIso) ?: return@any false
        startInstant.isBefore(wEnd) && endInstant.isAfter(wStart)
    }
}

fun generateStartTimeOptions(
    selectedDate: LocalDate,
    nowZonedIst: ZonedDateTime = nowIst(),
    policy: BookingPolicy? = null,
    reservedWindows: List<ReservedWindow> = emptyList(),
    durationMinutes: Int = 120
): List<TimeSlotOption> {
    val interval = (policy?.intervalMinutes ?: 15).coerceIn(5, 60)
    val is24Hours = policy?.is24Hours ?: true
    val openMin = if (is24Hours || policy == null) 0 else parseHhMmToMinutes(policy.openingTime, 0)
    val closeMin = if (is24Hours || policy == null) (24 * 60 - interval) else parseHhMmToMinutes(policy.closingTime, 24 * 60 - interval)
    val cutoffInstant = nowZonedIst.toInstant().minusSeconds(5 * 60L)

    val timeFmt = DateTimeFormatter.ofPattern("hh:mm a", Locale.ENGLISH)
    val hourFmt = DateTimeFormatter.ofPattern("h a", Locale.ENGLISH)

    val options = mutableListOf<TimeSlotOption>()
    var min = openMin
    while (min <= closeMin && min < 24 * 60) {
        val localTime = LocalTime.of(min / 60, min % 60)
        val slotStartIst = ZonedDateTime.of(selectedDate, localTime, ASIA_KOLKATA_ZONE)
        val slotStartInstant = slotStartIst.toInstant()
        val slotEndInstant = slotStartIst.plusMinutes(durationMinutes.toLong()).toInstant()

        val isPast = slotStartInstant.isBefore(cutoffInstant)
        val isConflicting = doesIntervalOverlapReservedWindows(slotStartInstant, slotEndInstant, reservedWindows)
        val isHourMark = (min % 60) == 0

        options.add(
            TimeSlotOption(
                minuteOfDay = min,
                label = slotStartIst.format(timeFmt),
                hourMarker = slotStartIst.format(hourFmt),
                isHourMark = isHourMark,
                isPast = isPast,
                isConflicting = isConflicting
            )
        )
        min += interval
    }
    return options
}

private fun parseHhMmToMinutes(raw: String?, fallback: Int): Int {
    if (raw.isNullOrBlank()) return fallback
    val parts = raw.trim().split(":")
    if (parts.size != 2) return fallback
    val h = parts[0].toIntOrNull()?.coerceIn(0, 23) ?: return fallback
    val m = parts[1].toIntOrNull()?.coerceIn(0, 59) ?: return fallback
    return h * 60 + m
}

fun matchesVehicleCategoryFilter(vehicleType: String, filter: VehicleCategoryFilter): Boolean {
    val norm = vehicleType.trim().lowercase()
    return when (filter) {
        VehicleCategoryFilter.ALL -> true
        VehicleCategoryFilter.TWO_WHEELER -> norm == "motorcycle" || norm == "bike" || norm == "two_wheeler"
        VehicleCategoryFilter.FOUR_WHEELER -> norm != "motorcycle" && norm != "bike" && norm != "two_wheeler"
    }
}

fun evaluateVehicleBayCompatibility(vehicleType: String, bayType: String): VehicleCompatibilityResult {
    val vType = vehicleType.trim().lowercase()
    val bType = bayType.trim().lowercase()

    return when {
        vType == "motorcycle" && bType == "ev" -> VehicleCompatibilityResult(
            isCompatible = false,
            isPreferred = false,
            note = "EV charging bays are reserved for electric four-wheelers."
        )
        vType == "suv" && bType == "compact" -> VehicleCompatibilityResult(
            isCompatible = false,
            isPreferred = false,
            note = "Compact bays are too narrow for SUVs."
        )
        vType == "ev" && bType == "ev" -> VehicleCompatibilityResult(
            isCompatible = true,
            isPreferred = true,
            note = "Dedicated EV charging bay match."
        )
        vType == "motorcycle" && (bType == "compact" || bType == "standard") -> VehicleCompatibilityResult(
            isCompatible = true,
            isPreferred = bType == "compact",
            note = if (bType == "compact") "Compact bay ideal for two-wheelers." else null
        )
        else -> VehicleCompatibilityResult(isCompatible = true, isPreferred = false, note = null)
    }
}

fun calculateEstimatedPriceBreakdown(
    hourlyRate: Double,
    durationMinutes: Int,
    currency: String = "INR"
): PriceBreakdown {
    val hours = durationMinutes.coerceAtLeast(0) / 60.0
    val base = ((hourlyRate * hours) * 100.0).roundToInt() / 100.0
    return PriceBreakdown(
        hourlyRate = hourlyRate,
        durationMinutes = durationMinutes,
        baseCharge = base,
        additionalFees = 0.0,
        estimatedTotal = base,
        currency = currency
    )
}

fun formatTimeIst(zonedDateTime: ZonedDateTime): String =
    zonedDateTime.withZoneSameInstant(ASIA_KOLKATA_ZONE)
        .format(DateTimeFormatter.ofPattern("hh:mm a", Locale.ENGLISH))

fun formatDateIst(date: LocalDate): String =
    date.format(DateTimeFormatter.ofPattern("EEE, dd MMM yyyy", Locale.ENGLISH))

fun formatDurationHuman(durationMinutes: Int): String {
    val hrs = durationMinutes / 60
    val mins = durationMinutes % 60
    return when {
        hrs > 0 && mins > 0 -> "${hrs}h ${mins}m"
        hrs > 0 -> "${hrs} Hour${if (hrs == 1) "" else "s"}"
        else -> "${mins}m"
    }
}

fun formatReservedWindowSummaryIst(window: ReservedWindow): String {
    val s = parseIsoInstantSafe(window.startTimeIso)?.atZone(ASIA_KOLKATA_ZONE)
    val e = parseIsoInstantSafe(window.endTimeIso)?.atZone(ASIA_KOLKATA_ZONE)
    if (s == null || e == null) return "Reserved"
    val fmt = DateTimeFormatter.ofPattern("hh:mm a", Locale.ENGLISH)
    return "${s.format(fmt)} – ${e.format(fmt)} IST"
}
