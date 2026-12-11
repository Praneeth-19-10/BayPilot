package com.parksmart.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.graphics.graphicsLayer
import com.parksmart.app.ui.theme.ParkSmartMotion
import com.parksmart.app.ui.theme.bayPilotNumericTransform
import com.parksmart.app.ui.theme.bayPilotPressDepth
import com.parksmart.app.ui.theme.rememberReducedMotionEnabled
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import java.time.DayOfWeek
import java.time.YearMonth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.parksmart.app.data.model.BookingPolicy
import com.parksmart.app.data.model.Floor
import com.parksmart.app.data.model.Mall
import com.parksmart.app.data.model.PriceBreakdown
import com.parksmart.app.data.model.ScheduleInterval
import com.parksmart.app.data.model.Slot
import com.parksmart.app.data.model.SlotAvailability
import com.parksmart.app.data.model.TimeSlotOption
import com.parksmart.app.data.model.Vehicle
import com.parksmart.app.data.model.VehicleCategoryFilter
import com.parksmart.app.data.model.VehicleCompatibilityResult
import com.parksmart.app.data.model.evaluateVehicleBayCompatibility
import com.parksmart.app.data.model.formatDateIst
import com.parksmart.app.data.model.formatDurationHuman
import com.parksmart.app.data.model.formatTimeIst
import com.parksmart.app.data.model.matchesVehicleCategoryFilter
import com.parksmart.app.data.model.todayIst
import com.parksmart.app.ui.theme.ParkingRefTokens
import com.parksmart.app.ui.theme.PrimaryText
import com.parksmart.app.ui.theme.SecondaryText
import com.parksmart.app.ui.theme.TabularNumberStyle
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Screen 2: Book Parking full-screen flow matching the reference design.
 * Integrates 2-wheeler/4-wheeler selection with real saved customer vehicles,
 * Asia/Kolkata DatePicker, interactive snap-scrolling StartTimeRuler,
 * DurationSelector validated against backend policy, calculated end time,
 * and backend-derived price summary.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookingConfirmationSheet(
    slot: Slot,
    floor: Floor?,
    mall: Mall?,
    zoneLabel: String?,
    bookingPolicy: BookingPolicy?,
    vehicles: List<Vehicle>,
    vehicleCategoryFilter: VehicleCategoryFilter,
    suggestedVehicle: Vehicle?,
    selectedVehicle: Vehicle?,
    vehicleCompatibility: VehicleCompatibilityResult?,
    selectedDateIst: LocalDate,
    selectedStartMinuteIst: Int,
    selectedDurationMinutes: Int,
    scheduleInterval: ScheduleInterval,
    timeSlotOptions: List<TimeSlotOption>,
    slotAvailability: SlotAvailability?,
    isCheckingAvailability: Boolean,
    priceBreakdown: PriceBreakdown,
    isReviewStep: Boolean,
    isSubmitting: Boolean,
    isReconcilingTimeout: Boolean,
    errorMessage: String?,
    onSelectCategoryFilter: (VehicleCategoryFilter) -> Unit,
    onSelectVehicle: (Vehicle) -> Unit,
    onSelectDate: (LocalDate) -> Unit,
    onSelectStartMinute: (Int) -> Unit,
    onSelectDurationMinutes: (Int) -> Unit,
    onAddVehicle: (String, String, () -> Unit) -> Unit,
    onManageVehicles: () -> Unit,
    onEnterReview: () -> Unit,
    onExitReview: () -> Unit,
    onConfirmHold: () -> Unit,
    onDismiss: () -> Unit
) {
    var showAddPlateDialog by remember { mutableStateOf(false) }
    var newPlateText by remember { mutableStateOf("") }
    var newVehicleType by remember { mutableStateOf("car") }
    var showDatePicker by remember { mutableStateOf(false) }
    var showStartTimeModal by remember { mutableStateOf(false) }
    var showVehicleMenu by remember { mutableStateOf(false) }

    val minDurationMin = bookingPolicy?.minDurationMinutes ?: 60
    val maxDurationMin = (bookingPolicy?.maxDurationMinutes ?: 1440).coerceAtLeast(minDurationMin)
    val sliderMaxMinutes = maxDurationMin.coerceAtMost(480) // Smooth 1h..8h primary slider; respects backend policy
    val stepDurationMin = (bookingPolicy?.durationStepMinutes ?: 30).coerceAtLeast(30)
    val isBusy = isSubmitting || isReconcilingTimeout
    val hasServerConflict = slotAvailability != null && !slotAvailability.isAvailableForInterval

    BackHandler(enabled = !isBusy) {
        onDismiss()
    }

    val effectiveVehicle = selectedVehicle
        ?: suggestedVehicle
        ?: vehicles.firstOrNull { it.isDefault }
        ?: vehicles.firstOrNull()

    val effectiveTotal = slotAvailability?.estimatedAmount ?: priceBreakdown.estimatedTotal
    val currencySymbol = if ((bookingPolicy?.currency ?: "INR").equals("INR", true)) "₹" else (bookingPolicy?.currency ?: "₹")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ParkingRefTokens.CanvasBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 20.dp)
    ) {
        // Header bar matching reference Screen 3: <- Booking details
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { if (!isBusy) onDismiss() },
                enabled = !isBusy,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back to Parking Map",
                    tint = ParkingRefTokens.PrimaryText,
                    modifier = Modifier.size(21.dp)
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Booking details",
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold,
                color = ParkingRefTokens.PrimaryText,
                maxLines = 1
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Concise facility/bay + Vehicle Selector Pill Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${mall?.name ?: "Facility"} · ${floor?.floorCode ?: "B1"} · ${slot.slotCode}",
                    fontSize = 12.sp,
                    color = ParkingRefTokens.SecondaryText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )

                Box {
                    Surface(
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { showVehicleMenu = true },
                        shape = CircleShape,
                        color = ParkingRefTokens.SurfaceCard,
                        border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (effectiveVehicle?.type?.lowercase() in listOf("motorcycle", "bike", "scooter")) {
                                    Icons.Default.TwoWheeler
                                } else {
                                    Icons.Default.DirectionsCar
                                },
                                contentDescription = null,
                                tint = ParkingRefTokens.PrimaryText,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = effectiveVehicle?.licensePlate ?: "Add Vehicle",
                                style = TabularNumberStyle.copy(
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = ParkingRefTokens.PrimaryText
                                ),
                                maxLines = 1
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowDown,
                                contentDescription = "Select Vehicle",
                                tint = ParkingRefTokens.SecondaryText,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = showVehicleMenu,
                        onDismissRequest = { showVehicleMenu = false },
                        modifier = Modifier.background(ParkingRefTokens.SurfaceCard)
                    ) {
                        vehicles.forEach { veh ->
                            val isCur = veh.id == effectiveVehicle?.id
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "${veh.licensePlate} (${veh.type.uppercase()})",
                                        fontSize = 13.sp,
                                        fontWeight = if (isCur) FontWeight.Bold else FontWeight.Normal,
                                        color = if (isCur) ParkingRefTokens.PrimaryText else ParkingRefTokens.SecondaryText
                                    )
                                },
                                onClick = {
                                    showVehicleMenu = false
                                    onSelectVehicle(veh)
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "+ Register Vehicle",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = ParkingRefTokens.BrightRouteBlue
                                )
                            },
                            onClick = {
                                showVehicleMenu = false
                                showAddPlateDialog = true
                            }
                        )
                    }
                }
            }

            // 1. Select Date + Inline Monthly Calendar
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Select date",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = ParkingRefTokens.PrimaryText
                )

                BookingMonthlyCalendar(
                    selectedDate = selectedDateIst,
                    minDate = todayIst(),
                    maxDate = todayIst().plusDays((bookingPolicy?.advanceBookingDays ?: 30).toLong()),
                    onSelectDate = onSelectDate
                )
            }

            // 2. Duration Slider with Floating Blue Pill ("Duration: 2 hours" + [2 hrs])
            DurationSliderWithIndicator(
                durationMinutes = selectedDurationMinutes.coerceIn(minDurationMin, sliderMaxMinutes),
                minDurationMinutes = minDurationMin,
                maxDurationMinutes = sliderMaxMinutes,
                stepMinutes = stepDurationMin,
                onDurationChangeMinutes = onSelectDurationMinutes
            )

            // 3. Side-by-side Start Time & End Time Selectors
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Start time",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = ParkingRefTokens.PrimaryText
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Button) { showStartTimeModal = true },
                        shape = RoundedCornerShape(12.dp),
                        color = ParkingRefTokens.SurfaceCard,
                        border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.AccessTime,
                                contentDescription = null,
                                tint = ParkingRefTokens.SecondaryText,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = formatTimeIst(scheduleInterval.startZonedIst),
                                style = TabularNumberStyle.copy(
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = ParkingRefTokens.PrimaryText
                                ),
                                maxLines = 1
                            )
                        }
                    }
                }

                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = null,
                    tint = ParkingRefTokens.SecondaryText,
                    modifier = Modifier
                        .padding(horizontal = 10.dp)
                        .padding(top = 24.dp)
                        .size(16.dp)
                )

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "End time",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = ParkingRefTokens.PrimaryText
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = ParkingRefTokens.SurfaceCard,
                        border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.AccessTime,
                                contentDescription = null,
                                tint = ParkingRefTokens.SecondaryText,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = buildString {
                                    append(formatTimeIst(scheduleInterval.endZonedIst))
                                    if (scheduleInterval.crossesMidnight) append(" (+1d)")
                                },
                                style = TabularNumberStyle.copy(
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = ParkingRefTokens.PrimaryText
                                ),
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // Availability / Vehicle feedback banner with restrained error shake
            val activeAlertMessage = when {
                errorMessage != null -> errorMessage
                hasServerConflict -> slotAvailability.reason ?: "Selected bay is unavailable for this time interval."
                vehicleCompatibility?.isCompatible == false -> vehicleCompatibility.note ?: "Selected vehicle is incompatible with this bay."
                vehicles.isEmpty() -> "Register a vehicle above to complete your reservation."
                else -> null
            }
            val reducedMotionAlert = rememberReducedMotionEnabled()
            val errorShakeX = remember(activeAlertMessage) { Animatable(0f) }
            LaunchedEffect(activeAlertMessage, reducedMotionAlert) {
                if (activeAlertMessage != null && !reducedMotionAlert && (errorMessage != null || hasServerConflict)) {
                    for (dx in listOf(-10f, 10f, -6f, 6f, 0f)) {
                        errorShakeX.animateTo(dx, tween(45))
                    }
                }
            }
            activeAlertMessage?.let { msg ->
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer { translationX = errorShakeX.value },
                    shape = RoundedCornerShape(10.dp),
                    color = if (vehicles.isEmpty() && errorMessage == null && !hasServerConflict) ParkingRefTokens.SurfaceCard else ParkingRefTokens.OccupiedFill,
                    border = BorderStroke(
                        1.dp,
                        if (vehicles.isEmpty() && errorMessage == null && !hasServerConflict) ParkingRefTokens.SubtleBorder else ParkingRefTokens.OccupiedRed.copy(alpha = 0.65f)
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = if (vehicles.isEmpty() && errorMessage == null && !hasServerConflict) ParkingRefTokens.UnknownAmber else ParkingRefTokens.OccupiedRed,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = msg,
                            fontSize = 12.5.sp,
                            color = ParkingRefTokens.PrimaryText
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
        }

        // Fixed Bottom Price Summary ("Total / ₹80 / 2 hours") & Confirm Booking CTA with Animated Total
        val reducedMotionPrice = rememberReducedMotionEnabled()
        val animatedTotalAmount by animateFloatAsState(
            targetValue = effectiveTotal.toFloat(),
            animationSpec = if (reducedMotionPrice) tween(1) else tween(ParkSmartMotion.DurationNormal, easing = ParkSmartMotion.FuturisticEase),
            label = "BookingPriceAnim"
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Total",
                        fontSize = 13.sp,
                        color = ParkingRefTokens.SecondaryText
                    )
                    if (isCheckingAvailability) {
                        Spacer(modifier = Modifier.width(8.dp))
                        CircularProgressIndicator(
                            modifier = Modifier.size(11.dp),
                            strokeWidth = 1.5.dp,
                            color = ParkingRefTokens.BrightRouteBlue
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = "$currencySymbol${formatPriceDigits(animatedTotalAmount.toDouble())}",
                        style = TabularNumberStyle.copy(
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = ParkingRefTokens.BrightRouteBlue
                        )
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    AnimatedContent(
                        targetState = formatDurationHuman(selectedDurationMinutes).lowercase(),
                        transitionSpec = { bayPilotNumericTransform(reducedMotionPrice) },
                        label = "BookingDurationLabel"
                    ) { durText ->
                        Text(
                            text = "/ $durText",
                            fontSize = 14.sp,
                            color = ParkingRefTokens.SecondaryText,
                            modifier = Modifier.padding(bottom = 2.dp)
                        )
                    }
                }
            }

            val canConfirm = !isBusy &&
                !hasServerConflict &&
                (vehicleCompatibility?.isCompatible != false) &&
                vehicles.isNotEmpty()
            val confirmInteraction = remember { MutableInteractionSource() }

            Surface(
                onClick = {
                    if (selectedVehicle == null && effectiveVehicle != null) {
                        onSelectVehicle(effectiveVehicle)
                    }
                    onConfirmHold()
                },
                enabled = canConfirm,
                interactionSource = confirmInteraction,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .bayPilotPressDepth(confirmInteraction, enabled = canConfirm),
                shape = RoundedCornerShape(12.dp),
                color = if (canConfirm) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.ElevatedControl
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = ParkingRefTokens.PrimaryActionFg
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                    }
                    Text(
                        text = when {
                            isReconcilingTimeout -> "Verifying Reservation..."
                            isBusy -> "Booking..."
                            else -> "Confirm booking"
                        },
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (canConfirm) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.MutedText
                    )
                }
            }
        }
    }

    if (showStartTimeModal) {
        ModalBottomSheet(
            onDismissRequest = { showStartTimeModal = false },
            containerColor = ParkingRefTokens.SecondaryBg
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                Text(
                    text = "Select Start Time (${formatDateIst(selectedDateIst)})",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ParkingRefTokens.PrimaryText
                )
                Spacer(modifier = Modifier.height(10.dp))
                LazyColumn(
                    modifier = Modifier.height(300.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(items = timeSlotOptions, key = { it.minuteOfDay }) { opt ->
                        val isCur = opt.minuteOfDay == selectedStartMinuteIst
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = opt.isSelectable) {
                                    onSelectStartMinute(opt.minuteOfDay)
                                    showStartTimeModal = false
                                },
                            shape = RoundedCornerShape(10.dp),
                            color = when {
                                isCur -> ParkingRefTokens.BlueFill
                                !opt.isSelectable -> ParkingRefTokens.CanvasBg
                                else -> ParkingRefTokens.SurfaceCard
                            },
                            border = BorderStroke(
                                1.dp,
                                when {
                                    isCur -> ParkingRefTokens.ActionBlue
                                    opt.isConflicting -> ParkingRefTokens.OccupiedRed.copy(alpha = 0.5f)
                                    else -> ParkingRefTokens.SubtleBorder
                                }
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val t = LocalTime.of((opt.minuteOfDay / 60).coerceIn(0, 23), (opt.minuteOfDay % 60).coerceIn(0, 59))
                                Text(
                                    text = t.format(DateTimeFormatter.ofPattern("hh:mm a", Locale.ENGLISH)),
                                    style = TabularNumberStyle.copy(
                                        fontSize = 14.5.sp,
                                        fontWeight = if (isCur) FontWeight.Bold else FontWeight.Medium,
                                        color = if (opt.isSelectable) ParkingRefTokens.PrimaryText else ParkingRefTokens.MutedText
                                    )
                                )
                                Text(
                                    text = when {
                                        isCur -> "Selected"
                                        opt.isConflicting -> "Reserved"
                                        opt.isPast -> "Past"
                                        else -> "Available"
                                    },
                                    fontSize = 12.sp,
                                    color = when {
                                        isCur -> ParkingRefTokens.BrightRouteBlue
                                        opt.isConflicting -> ParkingRefTokens.OccupiedRed
                                        opt.isPast -> ParkingRefTokens.MutedText
                                        else -> ParkingRefTokens.AvailableGreen
                                    }
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }

    if (showDatePicker) {
        val today = todayIst()
        val maxDate = today.plusDays((bookingPolicy?.advanceBookingDays ?: 90).toLong())
        val initialMillis = selectedDateIst.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = initialMillis,
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                    val d = Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate()
                    return !d.isBefore(today) && !d.isAfter(maxDate)
                }

                override fun isSelectableYear(year: Int): Boolean {
                    return year in today.year..maxDate.year
                }
            }
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { millis ->
                            val picked = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                            onSelectDate(picked)
                        }
                        showDatePicker = false
                    }
                ) {
                    Text("Confirm", color = ParkingRefTokens.PrimaryActionBg)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("Cancel", color = ParkingRefTokens.SecondaryText)
                }
            }
        ) {
            DatePicker(state = pickerState)
        }
    }

    if (showAddPlateDialog) {
        ParkSmartDialog(
            title = "Register Vehicle",
            onDismissRequest = { showAddPlateDialog = false },
            positiveButtonText = "Save Vehicle",
            onPositiveClick = {
                if (newPlateText.trim().length >= 4) {
                    onAddVehicle(newPlateText, newVehicleType) {
                        newPlateText = ""
                        showAddPlateDialog = false
                    }
                }
            },
            negativeButtonText = "Cancel",
            onNegativeClick = { showAddPlateDialog = false }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Select vehicle class and enter registration plate:",
                    fontSize = 13.sp,
                    color = SecondaryText
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("car" to "Car", "ev" to "EV", "suv" to "SUV", "motorcycle" to "2-Wheeler").forEach { (k, label) ->
                        val active = newVehicleType == k
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { newVehicleType = k },
                            shape = RoundedCornerShape(8.dp),
                            color = if (active) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SurfaceCard,
                            border = BorderStroke(1.dp, if (active) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SubtleBorder)
                        ) {
                            Text(
                                text = label,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (active) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.PrimaryText,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
                ParkSmartTextField(
                    value = newPlateText,
                    onValueChange = { newPlateText = it.uppercase() },
                    placeholder = "e.g. KA-01-MJ-5020",
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
fun VehicleTypeSelector(
    activeCategory: VehicleCategoryFilter,
    filteredVehicles: List<Vehicle>,
    allVehiclesCount: Int,
    selectedVehicle: Vehicle?,
    slot: Slot,
    vehicleCompatibility: VehicleCompatibilityResult?,
    onSelectCategory: (VehicleCategoryFilter) -> Unit,
    onSelectVehicle: (Vehicle) -> Unit,
    onQuickAdd: () -> Unit,
    onManageVehicles: () -> Unit
) {
    var vehicleMenuOpen by remember { mutableStateOf(false) }
    val activeVehicleDisplay = selectedVehicle
        ?: filteredVehicles.firstOrNull { it.isDefault }
        ?: filteredVehicles.firstOrNull()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Vehicle type",
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
                color = ParkingRefTokens.PrimaryText
            )

            Box {
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            if (filteredVehicles.isEmpty()) {
                                if (allVehiclesCount == 0) onManageVehicles() else onQuickAdd()
                            } else {
                                vehicleMenuOpen = true
                            }
                        },
                    shape = RoundedCornerShape(8.dp),
                    color = ParkingRefTokens.SurfaceCard,
                    border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = activeVehicleDisplay?.licensePlate ?: "+ Add Vehicle",
                            style = TabularNumberStyle.copy(
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (activeVehicleDisplay != null) {
                                    ParkingRefTokens.PrimaryText
                                } else {
                                    ParkingRefTokens.SecondaryText
                                }
                            )
                        )
                        if (filteredVehicles.isNotEmpty()) {
                            Spacer(modifier = Modifier.width(3.dp))
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowDown,
                                contentDescription = "Select Vehicle",
                                tint = ParkingRefTokens.SecondaryText,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }

                DropdownMenu(
                    expanded = vehicleMenuOpen,
                    onDismissRequest = { vehicleMenuOpen = false },
                    modifier = Modifier.background(ParkingRefTokens.SurfaceCard)
                ) {
                    filteredVehicles.forEach { v ->
                        val isChosen = selectedVehicle?.id == v.id
                        DropdownMenuItem(
                            text = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "${v.licensePlate} · ${v.type.uppercase()}",
                                        fontSize = 13.sp,
                                        fontWeight = if (isChosen) FontWeight.Bold else FontWeight.Normal,
                                        color = ParkingRefTokens.PrimaryText
                                    )
                                    if (isChosen) {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                            tint = ParkingRefTokens.AvailableGreen,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            },
                            onClick = {
                                vehicleMenuOpen = false
                                onSelectVehicle(v)
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "+ Add Vehicle",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = ParkingRefTokens.SecondaryText
                            )
                        },
                        onClick = {
                            vehicleMenuOpen = false
                            onQuickAdd()
                        }
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            listOf(
                VehicleCategoryFilter.TWO_WHEELER to "Two wheeler",
                VehicleCategoryFilter.FOUR_WHEELER to "Four wheeler"
            ).forEach { (cat, title) ->
                val isSelected = activeCategory == cat
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Tab) { onSelectCategory(cat) },
                    shape = CircleShape,
                    color = if (isSelected) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SurfaceCard,
                    border = if (isSelected) null else BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (cat == VehicleCategoryFilter.TWO_WHEELER) {
                                Icons.Default.TwoWheeler
                            } else {
                                Icons.Default.DirectionsCar
                            },
                            contentDescription = null,
                            tint = if (isSelected) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.PrimaryText,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = title,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (isSelected) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.PrimaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        if (vehicleCompatibility != null && !vehicleCompatibility.isCompatible) {
            Text(
                text = vehicleCompatibility.note ?: "Selected vehicle is incompatible with bay ${slot.slotCode}.",
                fontSize = 12.sp,
                color = ParkingRefTokens.OccupiedRed
            )
        }
    }
}

@Composable
fun BookingDateSelector(
    selectedDateIst: LocalDate,
    onClick: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "Date",
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Medium,
            color = ParkingRefTokens.PrimaryText
        )

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button, onClick = onClick),
            shape = RoundedCornerShape(12.dp),
            color = ParkingRefTokens.SurfaceCard,
            border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.CalendarToday,
                        contentDescription = null,
                        tint = ParkingRefTokens.SecondaryText,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = formatDateIst(selectedDateIst),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = ParkingRefTokens.PrimaryText
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "Choose Date",
                    tint = ParkingRefTokens.SecondaryText,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

/**
 * Interactive horizontal start-time ruler matching the center reference screen:
 * Floating centered white capsule pill, vertical white center indicator line,
 * smoothly scrolling tick marks aligned on 1dp-exact centers, hour labels,
 * and snap-to-valid-interval behavior backed by policy intervals.
 */
@Composable
fun StartTimeRuler(
    options: List<TimeSlotOption>,
    selectedMinuteOfDay: Int,
    onSelectMinute: (Int) -> Unit
) {
    val listState = rememberLazyListState()
    val flingBehavior = rememberSnapFlingBehavior(lazyListState = listState)
    val coroutineScope = rememberCoroutineScope()
    val stepWidthDp = 24.dp

    val selectedIndex = remember(options, selectedMinuteOfDay) {
        options.indexOfFirst { it.minuteOfDay == selectedMinuteOfDay }.coerceAtLeast(0)
    }

    // Track whichever tick is closest to horizontal viewport center during scrolling
    val centeredOption by remember(options) {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val visible = layoutInfo.visibleItemsInfo
            if (visible.isEmpty() || options.isEmpty()) {
                options.getOrNull(selectedIndex)
            } else {
                val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
                val closest = visible.minByOrNull { abs((it.offset + it.size / 2) - viewportCenter) }
                closest?.let { options.getOrNull(it.index) } ?: options.getOrNull(selectedIndex)
            }
        }
    }

    // Synchronize ruler scroll position when external selectedMinuteOfDay or options update
    LaunchedEffect(selectedIndex, options.size) {
        if (options.isNotEmpty() && selectedIndex in options.indices && !listState.isScrollInProgress) {
            listState.scrollToItem(selectedIndex)
        }
    }

    // Commit snapped tick when fling/scroll completes, rejecting past or conflicting slots cleanly
    LaunchedEffect(listState.isScrollInProgress) {
        if (!listState.isScrollInProgress && options.isNotEmpty()) {
            val centered = centeredOption ?: return@LaunchedEffect
            if (centered.minuteOfDay != selectedMinuteOfDay) {
                val targetOption = if (centered.isSelectable) {
                    centered
                } else {
                    val idx = options.indexOf(centered).coerceAtLeast(0)
                    options.drop(idx).firstOrNull { it.isSelectable }
                        ?: options.take(idx + 1).lastOrNull { it.isSelectable }
                }
                if (targetOption != null && targetOption.minuteOfDay != selectedMinuteOfDay) {
                    onSelectMinute(targetOption.minuteOfDay)
                } else {
                    listState.animateScrollToItem(selectedIndex)
                }
            }
        }
    }

    val badgeMinute = if (listState.isScrollInProgress) {
        centeredOption?.minuteOfDay ?: selectedMinuteOfDay
    } else {
        selectedMinuteOfDay
    }
    val pillLabel = remember(badgeMinute) {
        val t = LocalTime.of((badgeMinute / 60).coerceIn(0, 23), (badgeMinute % 60).coerceIn(0, 59))
        t.format(DateTimeFormatter.ofPattern("hh:mm a", Locale.ENGLISH))
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Start
        ) {
            Text(
                text = "Start time",
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = ParkingRefTokens.PrimaryText
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Highlighted centered primary black capsule pill above center indicator
        Surface(
            shape = CircleShape,
            color = ParkingRefTokens.PrimaryActionBg
        ) {
            Text(
                text = pillLabel,
                style = TabularNumberStyle.copy(
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = ParkingRefTokens.PrimaryActionFg
                ),
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp)
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
        ) {
            val sidePadding = ((maxWidth - stepWidthDp) / 2).coerceAtLeast(0.dp)

            LazyRow(
                state = listState,
                flingBehavior = flingBehavior,
                contentPadding = PaddingValues(horizontal = sidePadding),
                modifier = Modifier.fillMaxSize()
            ) {
                itemsIndexed(
                    items = options,
                    key = { _, opt -> opt.minuteOfDay }
                ) { index, opt ->
                    val isHour = opt.isHourMark
                    val isHalfHour = (opt.minuteOfDay % 60) == 30
                    val tickHeight = when {
                        isHour -> 28.dp
                        isHalfHour -> 18.dp
                        else -> 11.dp
                    }
                    val tickColor = when {
                        opt.isConflicting -> ParkingRefTokens.ReservedAmber
                        opt.isPast -> ParkingRefTokens.MutedText.copy(alpha = 0.35f)
                        isHour -> ParkingRefTokens.SecondaryText
                        else -> ParkingRefTokens.SubtleBorder.copy(alpha = 0.95f)
                    }
                    val hourText = if (isHour) {
                        val hr = opt.minuteOfDay / 60
                        "$hr:00"
                    } else {
                        null
                    }

                    Box(
                        modifier = Modifier
                            .width(stepWidthDp)
                            .height(64.dp)
                            .clickable(enabled = opt.isSelectable) {
                                onSelectMinute(opt.minuteOfDay)
                                coroutineScope.launch { listState.animateScrollToItem(index) }
                            }
                    ) {
                        // Top-aligned tick mark centered inside stepWidthDp
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 6.dp)
                                .width(if (isHour) 1.6.dp else 1.dp)
                                .height(tickHeight)
                                .background(tickColor)
                        )

                        // Bottom centered hour text without clipping
                        if (hourText != null) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = 2.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = hourText,
                                    style = TabularNumberStyle.copy(
                                        fontSize = 11.sp,
                                        color = if (opt.isPast) ParkingRefTokens.MutedText else ParkingRefTokens.SecondaryText
                                    ),
                                    softWrap = false,
                                    maxLines = 1,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.requiredWidth(44.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Fixed central crisp white vertical needle matching the center screen reference
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .width(2.5.dp)
                    .height(38.dp)
                    .clip(CircleShape)
                    .background(ParkingRefTokens.PureWhite)
            )

            // Soft edge fades so edge hour labels fade cleanly instead of half-character clipping
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(28.dp)
                    .fillMaxHeight()
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(ParkingRefTokens.CanvasBg, Color.Transparent)
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .width(28.dp)
                    .fillMaxHeight()
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(Color.Transparent, ParkingRefTokens.CanvasBg)
                        )
                    )
            )
        }
    }
}

@Composable
fun DurationSelector(
    durationMinutes: Int,
    minDurationMinutes: Int,
    maxDurationMinutes: Int,
    stepMinutes: Int,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit
) {
    val canDecrease = durationMinutes > minDurationMinutes
    val canIncrease = durationMinutes < maxDurationMinutes

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "Duration",
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Medium,
            color = ParkingRefTokens.PrimaryText
        )

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            shape = RoundedCornerShape(12.dp),
            color = ParkingRefTokens.SurfaceCard,
            border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onDecrease,
                    enabled = canDecrease,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(
                            if (canDecrease) ParkingRefTokens.ElevatedControl
                            else ParkingRefTokens.ElevatedControl.copy(alpha = 0.45f)
                        )
                ) {
                    Icon(
                        imageVector = Icons.Default.Remove,
                        contentDescription = "Decrease Duration by $stepMinutes minutes",
                        tint = if (canDecrease) ParkingRefTokens.PrimaryText else ParkingRefTokens.MutedText,
                        modifier = Modifier.size(17.dp)
                    )
                }

                Text(
                    text = formatDurationHuman(durationMinutes),
                    style = TabularNumberStyle.copy(
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ParkingRefTokens.PrimaryText
                    )
                )

                IconButton(
                    onClick = onIncrease,
                    enabled = canIncrease,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(
                            if (canIncrease) ParkingRefTokens.ElevatedControl
                            else ParkingRefTokens.ElevatedControl.copy(alpha = 0.45f)
                        )
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Increase Duration by $stepMinutes minutes",
                        tint = if (canIncrease) ParkingRefTokens.PrimaryText else ParkingRefTokens.MutedText,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun BookingPriceSummary(
    scheduleInterval: ScheduleInterval,
    priceBreakdown: PriceBreakdown,
    slotAvailability: SlotAvailability?,
    isCheckingAvailability: Boolean
) {
    val hasConflict = slotAvailability != null && !slotAvailability.isAvailableForInterval

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // End Time Card Row
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = ParkingRefTokens.SurfaceCard,
            border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "End time",
                    fontSize = 14.sp,
                    color = ParkingRefTokens.SecondaryText
                )
                Text(
                    text = buildString {
                        append(formatTimeIst(scheduleInterval.endZonedIst))
                        if (scheduleInterval.crossesMidnight) append(" (+1d)")
                    },
                    style = TabularNumberStyle.copy(
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = ParkingRefTokens.PrimaryText
                    )
                )
            }
        }

        // Estimated Charge Card Row
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = ParkingRefTokens.SurfaceCard,
            border = BorderStroke(
                width = 1.dp,
                color = if (hasConflict) ParkingRefTokens.OccupiedRed.copy(alpha = 0.7f) else ParkingRefTokens.SubtleBorder
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Estimated charge",
                        fontSize = 14.sp,
                        color = ParkingRefTokens.SecondaryText
                    )
                    if (isCheckingAvailability) {
                        Spacer(modifier = Modifier.width(8.dp))
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 1.5.dp,
                            color = ParkingRefTokens.SecondaryText
                        )
                    } else if (hasConflict) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Unavailable",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ParkingRefTokens.OccupiedRed
                        )
                    }
                }
                Text(
                    text = formatSheetCurrency(priceBreakdown.estimatedTotal),
                    style = TabularNumberStyle.copy(
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ParkingRefTokens.PrimaryText
                    )
                )
            }
        }
    }
}

@Composable
fun ConfirmReservationButton(
    isBusy: Boolean,
    isReconcilingTimeout: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val active = enabled && !isBusy
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = active, role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (active) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.ElevatedControl
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isBusy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = ParkingRefTokens.PrimaryActionFg
                )
                Spacer(modifier = Modifier.width(10.dp))
            }
            Text(
                text = when {
                    isReconcilingTimeout -> "Verifying Reservation..."
                    isBusy -> "Reserving..."
                    else -> "Confirm Reservation"
                },
                fontSize = 15.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (active) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.MutedText
            )
        }
    }
}

@Composable
fun BookingMonthlyCalendar(
    selectedDate: LocalDate,
    minDate: LocalDate,
    maxDate: LocalDate,
    onSelectDate: (LocalDate) -> Unit
) {
    var displayedMonth by remember(selectedDate) { mutableStateOf(YearMonth.from(selectedDate)) }
    val firstDay = displayedMonth.atDay(1)
    val leadingBlanks = (firstDay.dayOfWeek.value - DayOfWeek.MONDAY.value).let { if (it < 0) it + 7 else it }
    val daysInMonth = displayedMonth.lengthOfMonth()
    val totalCells = ((leadingBlanks + daysInMonth + 6) / 7) * 7
    val canPrevMonth = displayedMonth.isAfter(YearMonth.from(minDate))
    val canNextMonth = displayedMonth.isBefore(YearMonth.from(maxDate))

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = ParkingRefTokens.SurfaceCard,
        border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = displayedMonth.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ParkingRefTokens.PrimaryText
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    IconButton(
                        onClick = { if (canPrevMonth) displayedMonth = displayedMonth.minusMonths(1) },
                        enabled = canPrevMonth,
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                            contentDescription = "Previous Month",
                            tint = if (canPrevMonth) ParkingRefTokens.PrimaryText else ParkingRefTokens.MutedText,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(
                        onClick = { if (canNextMonth) displayedMonth = displayedMonth.plusMonths(1) },
                        enabled = canNextMonth,
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "Next Month",
                            tint = if (canNextMonth) ParkingRefTokens.PrimaryText else ParkingRefTokens.MutedText,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(modifier = Modifier.fillMaxWidth()) {
                listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").forEach { dow ->
                    Text(
                        text = dow,
                        fontSize = 11.sp,
                        color = ParkingRefTokens.MutedText,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            val reducedMotionCal = rememberReducedMotionEnabled()
            AnimatedContent(
                targetState = displayedMonth,
                transitionSpec = {
                    if (reducedMotionCal) {
                        fadeIn(tween(1)) togetherWith fadeOut(tween(1))
                    } else {
                        val forward = targetState.isAfter(initialState)
                        (slideInHorizontally(tween(220, easing = ParkSmartMotion.FuturisticEase)) { if (forward) it / 4 else -it / 4 } + fadeIn(tween(200))) togetherWith
                            (slideOutHorizontally(tween(140)) { if (forward) -it / 4 else it / 4 } + fadeOut(tween(120)))
                    }
                },
                label = "BookingCalendarMonth"
            ) { activeMonth ->
                val activeFirstDay = activeMonth.atDay(1)
                val activeLeading = activeFirstDay.dayOfWeek.value - 1
                val activeDaysInMonth = activeMonth.lengthOfMonth()
                val activeTotalCells = ((activeLeading + activeDaysInMonth + 6) / 7) * 7
                Column {
                    for (weekStart in 0 until activeTotalCells step 7) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            for (offset in 0 until 7) {
                                val cellIdx = weekStart + offset
                                val dayNum = cellIdx - activeLeading + 1
                                if (dayNum in 1..activeDaysInMonth) {
                                    val date = activeMonth.atDay(dayNum)
                                    val isSelected = date == selectedDate
                                    val isEnabled = !date.isBefore(minDate) && !date.isAfter(maxDate)
                                    val dayBg by animateColorAsState(
                                        targetValue = if (isSelected) ParkingRefTokens.ActionBlue else Color.Transparent,
                                        animationSpec = tween(if (reducedMotionCal) 1 else 160),
                                        label = "CalDayBg_$dayNum"
                                    )
                                    val dayScale by animateFloatAsState(
                                        targetValue = if (!reducedMotionCal && isSelected) 1.08f else 1f,
                                        animationSpec = ParkSmartMotion.CornerPopSpring,
                                        label = "CalDayScale_$dayNum"
                                    )
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(27.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(26.dp)
                                                .graphicsLayer {
                                                    scaleX = dayScale
                                                    scaleY = dayScale
                                                }
                                                .clip(CircleShape)
                                                .background(dayBg)
                                                .clickable(enabled = isEnabled) { onSelectDate(date) },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = "$dayNum",
                                                style = TabularNumberStyle.copy(
                                                    fontSize = 12.5.sp,
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                    color = when {
                                                        isSelected -> ParkingRefTokens.PureWhite
                                                        isEnabled -> ParkingRefTokens.PrimaryText
                                                        else -> ParkingRefTokens.MutedText.copy(alpha = 0.45f)
                                                    }
                                                )
                                            )
                                        }
                                    }
                                } else {
                                    Spacer(modifier = Modifier.weight(1f).height(27.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DurationSliderWithIndicator(
    durationMinutes: Int,
    minDurationMinutes: Int,
    maxDurationMinutes: Int,
    stepMinutes: Int,
    onDurationChangeMinutes: (Int) -> Unit
) {
    val reducedMotionDur = rememberReducedMotionEnabled()
    val safeMax = maxDurationMinutes.coerceAtLeast(minDurationMinutes + stepMinutes)
    val rawFraction = ((durationMinutes - minDurationMinutes).toFloat() / (safeMax - minDurationMinutes).toFloat())
        .coerceIn(0f, 1f)
    val fraction by animateFloatAsState(
        targetValue = rawFraction,
        animationSpec = if (reducedMotionDur) tween(1) else ParkSmartMotion.SnappySpring,
        label = "DurationPillSlide"
    )
    val badgeText = if (durationMinutes % 60 == 0) {
        val h = durationMinutes / 60
        if (h == 1) "1 hr" else "$h hrs"
    } else {
        val h = durationMinutes / 60.0
        String.format(Locale.US, "%.1f hrs", h)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "Duration: ${formatDurationHuman(durationMinutes).lowercase()}",
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = ParkingRefTokens.PrimaryText
        )
        Spacer(modifier = Modifier.height(6.dp))

        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val pillWidthDp = 56.dp
            val travelDp = (maxWidth - pillWidthDp).coerceAtLeast(0.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(26.dp)
            ) {
                Surface(
                    modifier = Modifier
                        .padding(start = travelDp * fraction)
                        .width(pillWidthDp)
                        .height(24.dp),
                    shape = RoundedCornerShape(8.dp),
                    color = ParkingRefTokens.ActionBlue
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = badgeText,
                            style = TabularNumberStyle.copy(
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = ParkingRefTokens.PureWhite
                            ),
                            maxLines = 1
                        )
                    }
                }
            }
        }

        val stepsCount = (((safeMax - minDurationMinutes) / stepMinutes) - 1).coerceAtLeast(0)
        Slider(
            value = durationMinutes.toFloat(),
            onValueChange = { raw ->
                val snapped = ((((raw - minDurationMinutes) / stepMinutes).roundToInt()) * stepMinutes + minDurationMinutes)
                    .coerceIn(minDurationMinutes, safeMax)
                if (snapped != durationMinutes) {
                    onDurationChangeMinutes(snapped)
                }
            },
            valueRange = minDurationMinutes.toFloat()..safeMax.toFloat(),
            steps = stepsCount,
            thumb = {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(ParkingRefTokens.PureWhite)
                        .border(2.5.dp, ParkingRefTokens.ActionBlue, CircleShape)
                )
            },
            colors = SliderDefaults.colors(
                thumbColor = ParkingRefTokens.PureWhite,
                activeTrackColor = ParkingRefTokens.ActionBlue,
                inactiveTrackColor = ParkingRefTokens.ElevatedControl,
                activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent
            ),
            modifier = Modifier.height(34.dp)
        )
    }
}

private fun formatPriceDigits(amount: Double): String {
    val rounded = (amount * 100.0).roundToInt() / 100.0
    return if (rounded % 1.0 == 0.0) {
        rounded.toInt().toString()
    } else {
        String.format(Locale.US, "%.2f", rounded)
    }
}

@Composable
fun FacilityMiniVectorThumbnail(modifier: Modifier = Modifier) {
    // Original minimalist architectural light map & parking block vector matching B&W system
    Canvas(modifier = modifier.background(ParkingRefTokens.MapCanvasBg)) {
        val w = size.width
        val h = size.height
        // Ground strip
        drawRect(
            color = ParkingRefTokens.SecondaryBg,
            topLeft = Offset(0f, h * 0.78f),
            size = Size(w, h * 0.22f)
        )
        // Architectural multi-deck block
        drawRect(
            color = ParkingRefTokens.PrimaryActionBg,
            topLeft = Offset(w * 0.08f, h * 0.22f),
            size = Size(w * 0.84f, h * 0.56f)
        )
        // Lit interior parking horizontal bands
        listOf(0.32f, 0.52f).forEach { yFrac ->
            drawRect(
                color = ParkingRefTokens.PureWhite.copy(alpha = 0.85f),
                topLeft = Offset(w * 0.14f, h * yFrac),
                size = Size(w * 0.46f, h * 0.10f)
            )
            drawRect(
                color = ParkingRefTokens.MutedText.copy(alpha = 0.65f),
                topLeft = Offset(w * 0.66f, h * yFrac),
                size = Size(w * 0.20f, h * 0.10f)
            )
        }
        // Clean structural vertical mullions
        listOf(0.30f, 0.62f).forEach { xFrac ->
            drawLine(
                color = ParkingRefTokens.PrimaryActionBg,
                start = Offset(w * xFrac, h * 0.22f),
                end = Offset(w * xFrac, h * 0.78f),
                strokeWidth = 2f
            )
        }
    }
}

private fun formatSheetCurrency(amount: Double): String {
    val rounded = (amount * 100.0).roundToInt() / 100.0
    return if (rounded % 1.0 == 0.0) {
        "₹${rounded.toInt()}"
    } else {
        String.format(Locale.US, "₹%.2f", rounded)
    }
}
