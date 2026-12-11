package com.parksmart.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.parksmart.app.data.model.Booking
import com.parksmart.app.data.model.BookingPolicy
import com.parksmart.app.data.model.Floor
import com.parksmart.app.data.model.Mall
import com.parksmart.app.data.model.ParkingZone
import com.parksmart.app.data.model.PriceBreakdown
import com.parksmart.app.data.model.RecommendedBay
import com.parksmart.app.data.model.ScheduleInterval
import com.parksmart.app.data.model.Slot
import com.parksmart.app.data.model.SlotAvailability
import com.parksmart.app.data.model.SlotState
import com.parksmart.app.data.model.TimeSlotOption
import com.parksmart.app.data.model.Vehicle
import com.parksmart.app.data.model.VehicleCategoryFilter
import com.parksmart.app.data.model.VehicleCompatibilityResult
import com.parksmart.app.data.model.calculateEstimatedPriceBreakdown
import com.parksmart.app.data.model.computeScheduleInterval
import com.parksmart.app.data.model.defaultNextValidStartMinute
import com.parksmart.app.data.model.doesIntervalOverlapReservedWindows
import com.parksmart.app.data.model.evaluateVehicleBayCompatibility
import com.parksmart.app.data.model.generateStartTimeOptions
import com.parksmart.app.data.model.isDateSelectableIst
import com.parksmart.app.data.model.matchesVehicleCategoryFilter
import com.parksmart.app.data.model.nowIst
import com.parksmart.app.data.model.parseIsoInstantSafe
import com.parksmart.app.data.model.snapMinuteToInterval
import com.parksmart.app.data.model.todayIst
import com.parksmart.app.data.remote.dto.WebSocketEventDto
import com.parksmart.app.data.remote.ws.ConnectionStatus
import com.parksmart.app.data.repository.ApiException
import com.parksmart.app.data.repository.ParkSmartRepository
import com.parksmart.app.data.repository.ReservationTimeoutException
import com.parksmart.app.notifications.NotificationScheduler
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.math.roundToInt

data class ParkingLayoutUiState(
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val mall: Mall? = null,
    val bookingPolicy: BookingPolicy? = null,
    val floors: List<Floor> = emptyList(),
    val activeFloor: Floor? = null,
    val zones: List<ParkingZone> = emptyList(),
    val selectedZoneId: Int? = null,
    val selectedSlot: Slot? = null,
    val selectedDurationHours: Double = 2.0,
    val selectedDurationMinutes: Int = 120,
    val selectedDateIst: LocalDate = todayIst(),
    val selectedStartMinuteIst: Int = defaultNextValidStartMinute(todayIst(), nowIst(), 15),
    val isTimeSlotFilterActive: Boolean = false,
    val scheduleInterval: ScheduleInterval = computeScheduleInterval(
        todayIst(),
        defaultNextValidStartMinute(todayIst(), nowIst(), 15),
        120
    ),
    val timeSlotOptions: List<TimeSlotOption> = emptyList(),
    val slotAvailability: SlotAvailability? = null,
    val isCheckingSlotAvailability: Boolean = false,
    val estimatedPrice: Double = 80.0,
    val priceBreakdown: PriceBreakdown = calculateEstimatedPriceBreakdown(40.0, 120),
    val vehicles: List<Vehicle> = emptyList(),
    val vehicleCategoryFilter: VehicleCategoryFilter = VehicleCategoryFilter.ALL,
    val suggestedVehicle: Vehicle? = null,
    val selectedVehicle: Vehicle? = null,
    val vehicleCompatibility: VehicleCompatibilityResult? = null,
    val showBookingSheet: Boolean = false,
    val isReviewStep: Boolean = false,
    val isSubmittingHold: Boolean = false,
    val isReconcilingTimeout: Boolean = false,
    val createdPendingHold: Booking? = null,
    val showPendingHoldDetails: Boolean = false,
    val isCancellingHold: Boolean = false,
    val errorFeedbackMessage: String? = null,
    val errorMessage: String? = null,
    val connectionStatus: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val isPollingActive: Boolean = false,
    val isLiveBackendData: Boolean = false,
    val isStaleData: Boolean = false,
    val lastSyncedAtMillis: Long? = null,
    val recommendationVehicleType: String = "car",
    val recommendationNeedEv: Boolean = false,
    val recommendationNeedAccessible: Boolean = false,
    val isLoadingRecommendations: Boolean = false,
    val topRecommendedBay: RecommendedBay? = null,
    val alternativeRecommendedBays: List<RecommendedBay> = emptyList(),
    val recommendationsEvaluatedCount: Int = 0,
    val recommendationErrorMessage: String? = null
) {
    val visibleSlots: List<Slot>
        get() {
            val floorSlots = activeFloor?.slots ?: return emptyList()
            val zid = selectedZoneId ?: return floorSlots
            return floorSlots.filter { it.zoneId == zid }
        }

    val selectedSlotZoneName: String?
        get() {
            val zid = selectedSlot?.zoneId ?: return null
            return zones.find { it.id == zid }?.let { "${it.code} • ${it.name}" }
        }

    val filteredVehicles: List<Vehicle>
        get() = vehicles.filter { matchesVehicleCategoryFilter(it.type, vehicleCategoryFilter) }
}

class ParkingLayoutViewModel(
    private val repository: ParkSmartRepository,
    private val enablePolling: Boolean = true
) : ViewModel() {

    private val _uiState = MutableStateFlow(ParkingLayoutUiState())
    val uiState: StateFlow<ParkingLayoutUiState> = _uiState.asStateFlow()

    private var pollingJob: Job? = null
    private var statusJob: Job? = null
    private var webSocketJob: Job? = null
    private var reconnectSnapshotJob: Job? = null
    private var recommendationJob: Job? = null
    private var availabilityCheckJob: Job? = null
    private var currentMallId: Int = 1
    private var currentFloorId: Int = 1
    private var initializedMallId: Int? = null
    private var boundUserId: Int? = repository.currentUser.value?.id

    init {
        statusJob = viewModelScope.launch {
            repository.connectionStatus.collect { status ->
                _uiState.update { state ->
                    val staleNow = when (status) {
                        ConnectionStatus.DISCONNECTED, ConnectionStatus.RECONNECTING -> state.activeFloor != null
                        ConnectionStatus.CONNECTED -> false
                        ConnectionStatus.CONNECTING -> state.isStaleData
                    }
                    state.copy(connectionStatus = status, isStaleData = staleNow)
                }
                if (status == ConnectionStatus.DISCONNECTED || status == ConnectionStatus.RECONNECTING) {
                    startFallbackPolling()
                    reconnectSnapshotJob?.cancel()
                    reconnectSnapshotJob = null
                } else if (status == ConnectionStatus.CONNECTED) {
                    reconnectSnapshotJob?.cancel()
                    val capturedMallId = currentMallId
                    val capturedFloorId = currentFloorId
                    reconnectSnapshotJob = viewModelScope.launch {
                        if (_uiState.value.activeFloor != null) {
                            val baseRate = _uiState.value.mall?.baseHourlyRate ?: 40.0
                            val (startQ, endQ) = currentQueryWindow()
                            val result = repository.getFloorSlots(
                                capturedMallId,
                                capturedFloorId,
                                baseHourlyRate = baseRate,
                                startTimeIso = startQ,
                                endTimeIso = endQ
                            )
                            result.fold(
                                onSuccess = { freshFloor ->
                                    if (currentFloorId == capturedFloorId && currentMallId == capturedMallId) {
                                        _uiState.update { state ->
                                            applyFreshFloorSnapshot(state, freshFloor, markLive = true)
                                        }
                                        stopFallbackPolling()
                                    }
                                },
                                onFailure = {
                                    _uiState.update { it.copy(isStaleData = true) }
                                }
                            )
                        } else {
                            stopFallbackPolling()
                        }
                    }
                }
            }
        }

        webSocketJob = viewModelScope.launch {
            repository.webSocketEvents.collect { event ->
                handleWebSocketEvent(event)
            }
        }

        loadVehicles()
    }

    private fun currentQueryWindow(): Pair<String?, String?> {
        val state = _uiState.value
        return if (state.isTimeSlotFilterActive) {
            state.scheduleInterval.startIsoUtc to state.scheduleInterval.endIsoUtc
        } else {
            null to null
        }
    }

    fun initialize(mallId: Int, initialFloorId: Int?) {
        if (initializedMallId == mallId && _uiState.value.mall != null && _uiState.value.activeFloor != null) {
            onScreenResumed()
            return
        }

        currentMallId = mallId
        initializedMallId = mallId
        boundUserId = repository.currentUser.value?.id
        repository.ensureWebSocketConnected()

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }

            val mallResult = repository.getMallDetail(mallId)
            mallResult.fold(
                onSuccess = { mall ->
                    val targetFloor = if (initialFloorId != null) {
                        mall.floors.find { it.id == initialFloorId } ?: mall.floors.firstOrNull()
                    } else {
                        mall.floors.firstOrNull()
                    }
                    val policy = mall.bookingPolicy ?: BookingPolicy(
                        mallId = mall.id,
                        baseHourlyRate = mall.baseHourlyRate
                    )
                    val today = todayIst()
                    val startMin = defaultNextValidStartMinute(today, nowIst(), policy.intervalMinutes)
                    val interval = computeScheduleInterval(today, startMin, _uiState.value.selectedDurationMinutes)
                    val pricing = calculateEstimatedPriceBreakdown(
                        mall.baseHourlyRate,
                        _uiState.value.selectedDurationMinutes,
                        policy.currency
                    )

                    _uiState.update {
                        it.copy(
                            mall = mall,
                            bookingPolicy = policy,
                            floors = mall.floors,
                            activeFloor = targetFloor,
                            selectedZoneId = null,
                            selectedDateIst = today,
                            selectedStartMinuteIst = startMin,
                            scheduleInterval = interval,
                            timeSlotOptions = generateStartTimeOptions(
                                selectedDate = today,
                                policy = policy,
                                durationMinutes = it.selectedDurationMinutes
                            ),
                            estimatedPrice = pricing.estimatedTotal,
                            priceBreakdown = pricing,
                            isLiveBackendData = true
                        )
                    }

                    targetFloor?.let { floor ->
                        currentFloorId = floor.id
                        loadFloorSlots(mallId, floor.id)
                    } ?: run {
                        _uiState.update {
                            it.copy(isLoading = false, errorMessage = "No floors found for this facility")
                        }
                    }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = error.message,
                            isLiveBackendData = false,
                            isStaleData = it.activeFloor != null
                        )
                    }
                }
            )
        }
    }

    fun onScreenResumed() {
        loadVehicles()
        if (_uiState.value.activeFloor != null) {
            loadFloorSlots(currentMallId, currentFloorId, isRefresh = true)
        }
    }

    fun reconnectAndRefresh() {
        repository.ensureWebSocketConnected()
        refreshFloor()
    }

    fun selectFloor(floor: Floor) {
        if (_uiState.value.activeFloor?.id == floor.id) return
        currentFloorId = floor.id
        _uiState.update {
            it.copy(
                activeFloor = floor,
                zones = floor.zones,
                selectedZoneId = null,
                selectedSlot = null,
                slotAvailability = null,
                showBookingSheet = false,
                isReviewStep = false,
                topRecommendedBay = null,
                alternativeRecommendedBays = emptyList(),
                recommendationErrorMessage = null,
                errorFeedbackMessage = null
            )
        }
        loadFloorSlots(currentMallId, floor.id)
    }

    fun selectZone(zoneId: Int?) {
        _uiState.update { state ->
            val currentSelected = state.selectedSlot
            val keepSelected = currentSelected != null && (zoneId == null || currentSelected.zoneId == zoneId)
            state.copy(
                selectedZoneId = zoneId,
                selectedSlot = if (keepSelected) currentSelected else null,
                showBookingSheet = if (keepSelected) state.showBookingSheet else false,
                isReviewStep = if (keepSelected) state.isReviewStep else false,
                errorFeedbackMessage = null
            )
        }
    }

    fun refreshFloor() {
        _uiState.update { it.copy(isRefreshing = true, errorFeedbackMessage = null) }
        loadFloorSlots(currentMallId, currentFloorId, isRefresh = true)
    }

    fun loadFloorSlots(mallId: Int, floorId: Int, isRefresh: Boolean = false) {
        viewModelScope.launch {
            val baseRate = _uiState.value.mall?.baseHourlyRate ?: 40.0
            val (startQ, endQ) = currentQueryWindow()
            val result = repository.getFloorSlots(
                mallId = mallId,
                floorId = floorId,
                baseHourlyRate = baseRate,
                startTimeIso = startQ,
                endTimeIso = endQ
            )
            result.fold(
                onSuccess = { fullFloor ->
                    if (currentMallId == mallId && currentFloorId == floorId) {
                        _uiState.update { state ->
                            applyFreshFloorSnapshot(
                                state = state,
                                freshFloor = fullFloor,
                                markLive = state.connectionStatus == ConnectionStatus.CONNECTED
                            )
                        }
                        loadRecommendations(floorId)
                    }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isRefreshing = false,
                            isStaleData = it.activeFloor != null,
                            errorMessage = if (it.activeFloor == null) error.message else null,
                            errorFeedbackMessage = if (it.activeFloor != null) error.message else null
                        )
                    }
                }
            )
        }
    }

    private fun applyFreshFloorSnapshot(
        state: ParkingLayoutUiState,
        freshFloor: Floor,
        markLive: Boolean
    ): ParkingLayoutUiState {
        val syncedFloor = if (freshFloor.slots.isNotEmpty()) {
            freshFloor.copy(
                availableSlots = freshFloor.slots.count { it.state == SlotState.AVAILABLE },
                occupiedSlots = freshFloor.slots.count { it.state == SlotState.OCCUPIED },
                reservedSlots = freshFloor.slots.count { it.state == SlotState.RESERVED },
                maintenanceSlots = freshFloor.slots.count { it.state == SlotState.MAINTENANCE }
            )
        } else {
            freshFloor
        }
        val updatedFloors = state.floors.map { f ->
            if (f.id == syncedFloor.id) syncedFloor else f
        }
        val validZoneIds = syncedFloor.zones.map { it.id }.toSet()
        val preservedZoneId = state.selectedZoneId?.takeIf { it in validZoneIds }

        val rate = state.mall?.baseHourlyRate ?: 40.0
        val currency = state.bookingPolicy?.currency ?: "INR"
        val pricing = calculateEstimatedPriceBreakdown(rate, state.selectedDurationMinutes, currency)

        val previousSelected = state.selectedSlot
        val refreshedSelected = previousSelected?.let { sel ->
            syncedFloor.slots.find { it.id == sel.id }
        }
        val selectedBecameUnavailable = previousSelected != null &&
            (refreshedSelected == null || refreshedSelected.state != SlotState.AVAILABLE)

        val (reconciledTop, reconciledAlts) = reconcileRecommendationsWithSlots(
            rawTop = state.topRecommendedBay,
            rawAlternatives = state.alternativeRecommendedBays,
            liveSlots = syncedFloor.slots
        )

        val refreshedWindows = refreshedSelected?.reservedWindows ?: emptyList()
        val options = generateStartTimeOptions(
            selectedDate = state.selectedDateIst,
            policy = state.bookingPolicy,
            reservedWindows = state.slotAvailability?.reservedWindows ?: refreshedWindows,
            durationMinutes = state.selectedDurationMinutes
        )

        return state.copy(
            isLoading = false,
            isRefreshing = false,
            floors = updatedFloors,
            activeFloor = syncedFloor,
            zones = syncedFloor.zones,
            selectedZoneId = preservedZoneId,
            selectedSlot = if (selectedBecameUnavailable) null else refreshedSelected,
            showBookingSheet = if (selectedBecameUnavailable) false else state.showBookingSheet,
            isReviewStep = if (selectedBecameUnavailable) false else state.isReviewStep,
            timeSlotOptions = options,
            topRecommendedBay = reconciledTop,
            alternativeRecommendedBays = reconciledAlts,
            estimatedPrice = pricing.estimatedTotal,
            priceBreakdown = pricing,
            errorMessage = null,
            errorFeedbackMessage = if (selectedBecameUnavailable && previousSelected != null) {
                "Bay ${previousSelected.slotCode} is no longer available. Please select another bay."
            } else {
                state.errorFeedbackMessage
            },
            isLiveBackendData = true,
            isStaleData = !markLive && state.connectionStatus != ConnectionStatus.CONNECTED,
            lastSyncedAtMillis = System.currentTimeMillis()
        )
    }

    fun onSlotSelected(slot: Slot) {
        if (slot.state == SlotState.AVAILABLE) {
            val baseRate = _uiState.value.mall?.baseHourlyRate ?: 40.0
            val currency = _uiState.value.bookingPolicy?.currency ?: "INR"
            val pricing = calculateEstimatedPriceBreakdown(baseRate, _uiState.value.selectedDurationMinutes, currency)

            _uiState.update { state ->
                val compat = state.selectedVehicle?.let { evaluateVehicleBayCompatibility(it.type, slot.bayType) }
                val options = generateStartTimeOptions(
                    selectedDate = state.selectedDateIst,
                    policy = state.bookingPolicy,
                    reservedWindows = slot.reservedWindows,
                    durationMinutes = state.selectedDurationMinutes
                )
                state.copy(
                    selectedSlot = slot,
                    estimatedPrice = pricing.estimatedTotal,
                    priceBreakdown = pricing,
                    timeSlotOptions = options,
                    vehicleCompatibility = compat,
                    slotAvailability = null,
                    isReviewStep = false,
                    errorFeedbackMessage = null
                )
            }
        } else {
            val reason = when (slot.state) {
                SlotState.MAINTENANCE -> "under maintenance"
                SlotState.OCCUPIED -> "currently occupied"
                SlotState.RESERVED -> {
                    val ownWin = slot.reservedWindows.firstOrNull { it.isOwnBooking }
                    if (ownWin != null) "reserved by you for that window" else "reserved for the selected time window"
                }
                SlotState.UNKNOWN -> "sensor offline (status unknown)"
                else -> slot.physicalStatus.lowercase()
            }
            _uiState.update {
                it.copy(
                    showBookingSheet = false,
                    isReviewStep = false,
                    errorFeedbackMessage = "Bay ${slot.slotCode} is $reason and cannot be reserved."
                )
            }
        }
    }

    fun clearSelectedSlot() {
        _uiState.update {
            it.copy(
                selectedSlot = null,
                slotAvailability = null,
                showBookingSheet = false,
                isReviewStep = false
            )
        }
    }

    fun selectScheduleDate(date: LocalDate) {
        val maxDays = _uiState.value.bookingPolicy?.advanceBookingDays ?: 90
        if (!isDateSelectableIst(date, maxAdvanceDays = maxDays)) {
            _uiState.update {
                it.copy(errorFeedbackMessage = "Past dates or dates beyond $maxDays days cannot be booked.")
            }
            return
        }
        val policy = _uiState.value.bookingPolicy
        val intervalMin = policy?.intervalMinutes ?: 15
        val nowZoned = nowIst()
        val targetStartMin = if (date == nowZoned.toLocalDate()) {
            val earliest = defaultNextValidStartMinute(date, nowZoned, intervalMin)
            maxOf(_uiState.value.selectedStartMinuteIst, earliest)
        } else {
            snapMinuteToInterval(_uiState.value.selectedStartMinuteIst, intervalMin)
        }
        applyScheduleSelection(date = date, startMinute = targetStartMin, durationMinutes = _uiState.value.selectedDurationMinutes)
    }

    fun selectStartMinute(minuteOfDay: Int) {
        val intervalMin = _uiState.value.bookingPolicy?.intervalMinutes ?: 15
        val snapped = snapMinuteToInterval(minuteOfDay, intervalMin)
        val currentState = _uiState.value
        val candidate = computeScheduleInterval(currentState.selectedDateIst, snapped, currentState.selectedDurationMinutes)
        if (candidate.startZonedIst.toInstant().isBefore(nowIst().toInstant().minusSeconds(5 * 60L))) {
            _uiState.update {
                it.copy(errorFeedbackMessage = "Selected start time is in the past. Please choose an upcoming time slot.")
            }
            return
        }
        applyScheduleSelection(
            date = currentState.selectedDateIst,
            startMinute = snapped,
            durationMinutes = currentState.selectedDurationMinutes
        )
    }

    fun onDurationSelected(hours: Double) {
        val mins = (hours * 60.0).roundToInt().coerceIn(60, 24 * 60)
        onDurationMinutesSelected(mins)
    }

    fun onDurationMinutesSelected(durationMinutes: Int) {
        val policy = _uiState.value.bookingPolicy
        val minDur = policy?.minDurationMinutes ?: 60
        val maxDur = policy?.maxDurationMinutes ?: 1440
        val clamped = durationMinutes.coerceIn(minDur, maxDur)
        val baseRate = _uiState.value.mall?.baseHourlyRate ?: 40.0
        val currency = policy?.currency ?: "INR"
        val pricing = calculateEstimatedPriceBreakdown(baseRate, clamped, currency)
        val state = _uiState.value
        val nextInterval = computeScheduleInterval(state.selectedDateIst, state.selectedStartMinuteIst, clamped)
        val options = generateStartTimeOptions(
            selectedDate = state.selectedDateIst,
            policy = policy,
            reservedWindows = state.slotAvailability?.reservedWindows ?: state.selectedSlot?.reservedWindows.orEmpty(),
            durationMinutes = clamped
        )

        _uiState.update {
            it.copy(
                selectedDurationHours = clamped / 60.0,
                selectedDurationMinutes = clamped,
                scheduleInterval = nextInterval,
                timeSlotOptions = options,
                estimatedPrice = pricing.estimatedTotal,
                priceBreakdown = pricing,
                errorFeedbackMessage = null
            )
        }
        if (_uiState.value.isTimeSlotFilterActive) {
            loadFloorSlots(currentMallId, currentFloorId, isRefresh = true)
            refreshSelectedSlotAvailability()
        }
    }

    private fun applyScheduleSelection(date: LocalDate, startMinute: Int, durationMinutes: Int) {
        val state = _uiState.value
        val policy = state.bookingPolicy
        val interval = computeScheduleInterval(date, startMinute, durationMinutes)
        val pricing = calculateEstimatedPriceBreakdown(
            state.mall?.baseHourlyRate ?: 40.0,
            durationMinutes,
            policy?.currency ?: "INR"
        )
        val options = generateStartTimeOptions(
            selectedDate = date,
            policy = policy,
            reservedWindows = state.slotAvailability?.reservedWindows ?: state.selectedSlot?.reservedWindows.orEmpty(),
            durationMinutes = durationMinutes
        )

        _uiState.update {
            it.copy(
                selectedDateIst = date,
                selectedStartMinuteIst = startMinute,
                selectedDurationMinutes = durationMinutes,
                selectedDurationHours = durationMinutes / 60.0,
                isTimeSlotFilterActive = true,
                scheduleInterval = interval,
                timeSlotOptions = options,
                estimatedPrice = pricing.estimatedTotal,
                priceBreakdown = pricing,
                errorFeedbackMessage = null
            )
        }
        if (state.activeFloor != null) {
            loadFloorSlots(currentMallId, currentFloorId, isRefresh = true)
        }
        refreshSelectedSlotAvailability()
    }

    fun resetScheduleToLiveNow() {
        val policy = _uiState.value.bookingPolicy
        val today = todayIst()
        val startMin = defaultNextValidStartMinute(today, nowIst(), policy?.intervalMinutes ?: 15)
        val interval = computeScheduleInterval(today, startMin, _uiState.value.selectedDurationMinutes)
        _uiState.update {
            it.copy(
                selectedDateIst = today,
                selectedStartMinuteIst = startMin,
                isTimeSlotFilterActive = false,
                scheduleInterval = interval,
                slotAvailability = null,
                errorFeedbackMessage = null
            )
        }
        if (_uiState.value.activeFloor != null) {
            loadFloorSlots(currentMallId, currentFloorId, isRefresh = true)
        }
    }

    fun refreshSelectedSlotAvailability() {
        val state = _uiState.value
        val slot = state.selectedSlot ?: return
        val interval = state.scheduleInterval

        availabilityCheckJob?.cancel()
        availabilityCheckJob = viewModelScope.launch {
            _uiState.update { it.copy(isCheckingSlotAvailability = true) }
            val result = repository.getSlotAvailability(
                slotId = slot.id,
                startTimeIso = interval.startIsoUtc,
                endTimeIso = interval.endIsoUtc
            )
            result.fold(
                onSuccess = { avail ->
                    _uiState.update { current ->
                        val options = generateStartTimeOptions(
                            selectedDate = current.selectedDateIst,
                            policy = current.bookingPolicy,
                            reservedWindows = avail.reservedWindows,
                            durationMinutes = current.selectedDurationMinutes
                        )
                        val updatedBreakdown = calculateEstimatedPriceBreakdown(
                            avail.hourlyRate,
                            avail.durationMinutes,
                            avail.currency
                        ).copy(estimatedTotal = avail.estimatedAmount)
                        current.copy(
                            isCheckingSlotAvailability = false,
                            slotAvailability = avail,
                            timeSlotOptions = options,
                            estimatedPrice = avail.estimatedAmount,
                            priceBreakdown = updatedBreakdown,
                            errorFeedbackMessage = if (!avail.isAvailableForInterval && current.showBookingSheet) {
                                avail.reason ?: "Bay ${slot.slotCode} has a conflict in this interval."
                            } else {
                                current.errorFeedbackMessage
                            }
                        )
                    }
                },
                onFailure = {
                    _uiState.update { it.copy(isCheckingSlotAvailability = false) }
                }
            )
        }
    }

    fun setVehicleCategoryFilter(filter: VehicleCategoryFilter) {
        _uiState.update { state ->
            val current = state.selectedVehicle
            val keepCurrent = current != null && matchesVehicleCategoryFilter(current.type, filter)
            state.copy(
                vehicleCategoryFilter = filter,
                selectedVehicle = if (keepCurrent) current else null,
                vehicleCompatibility = if (keepCurrent) state.vehicleCompatibility else null,
                errorFeedbackMessage = null
            )
        }
    }

    fun loadVehicles() {
        viewModelScope.launch {
            val res = repository.getMyVehicles()
            res.fold(
                onSuccess = { list ->
                    val defaultV = list.firstOrNull { it.isDefault } ?: list.firstOrNull()
                    val derivedType = normalizeVehicleTypeForRecommendation(
                        _uiState.value.selectedVehicle?.type ?: defaultV?.type
                    )
                    val derivedNeedEv = derivedType == "ev" || _uiState.value.recommendationNeedEv
                    _uiState.update { state ->
                        val preserved = state.selectedVehicle?.let { curr -> list.find { it.id == curr.id } }
                        val compat = if (preserved != null && state.selectedSlot != null) {
                            evaluateVehicleBayCompatibility(preserved.type, state.selectedSlot.bayType)
                        } else null
                        state.copy(
                            vehicles = list,
                            suggestedVehicle = defaultV,
                            recommendationVehicleType = derivedType,
                            recommendationNeedEv = derivedNeedEv,
                            selectedVehicle = preserved,
                            vehicleCompatibility = compat
                        )
                    }
                    _uiState.value.activeFloor?.let { floor ->
                        loadRecommendations(floor.id)
                    }
                },
                onFailure = { }
            )
        }
    }

    fun startBookingFlow() {
        val selected = _uiState.value.selectedSlot ?: return
        val currentLive = _uiState.value.activeFloor?.slots?.find { it.id == selected.id } ?: selected
        if (currentLive.state != SlotState.AVAILABLE) {
            _uiState.update {
                it.copy(
                    selectedSlot = null,
                    showBookingSheet = false,
                    isReviewStep = false,
                    errorFeedbackMessage = "Bay ${selected.slotCode} is no longer available. Please select another bay."
                )
            }
            return
        }
        loadVehicles()
        val state = _uiState.value
        val intervalMin = state.bookingPolicy?.intervalMinutes ?: 15
        val nowZoned = nowIst()
        val safeStartMin = if (state.selectedDateIst == nowZoned.toLocalDate()) {
            maxOf(state.selectedStartMinuteIst, defaultNextValidStartMinute(state.selectedDateIst, nowZoned, intervalMin))
        } else {
            snapMinuteToInterval(state.selectedStartMinuteIst, intervalMin)
        }
        val nextInterval = computeScheduleInterval(state.selectedDateIst, safeStartMin, state.selectedDurationMinutes)
        val options = generateStartTimeOptions(
            selectedDate = state.selectedDateIst,
            policy = state.bookingPolicy,
            reservedWindows = currentLive.reservedWindows,
            durationMinutes = state.selectedDurationMinutes
        )

        _uiState.update {
            it.copy(
                selectedStartMinuteIst = safeStartMin,
                scheduleInterval = nextInterval,
                timeSlotOptions = options,
                isTimeSlotFilterActive = true,
                showBookingSheet = true,
                isReviewStep = false,
                errorFeedbackMessage = null
            )
        }
        refreshSelectedSlotAvailability()
    }

    fun enterReviewStep() {
        val state = _uiState.value
        val slot = state.selectedSlot ?: return
        val liveSlot = state.activeFloor?.slots?.find { it.id == slot.id }
        if (liveSlot == null || liveSlot.state != SlotState.AVAILABLE) {
            _uiState.update {
                it.copy(
                    selectedSlot = null,
                    showBookingSheet = false,
                    isReviewStep = false,
                    errorFeedbackMessage = "Bay ${slot.slotCode} is no longer available. Please select another bay."
                )
            }
            return
        }
        val vehicle = state.selectedVehicle
        if (vehicle == null) {
            _uiState.update {
                it.copy(errorFeedbackMessage = "Please select a vehicle before confirming your reservation hold.")
            }
            return
        }
        val compat = evaluateVehicleBayCompatibility(vehicle.type, liveSlot.bayType)
        if (!compat.isCompatible) {
            _uiState.update {
                it.copy(errorFeedbackMessage = compat.note ?: "Selected vehicle is incompatible with bay ${liveSlot.slotCode}.")
            }
            return
        }
        val avail = state.slotAvailability
        if (avail != null && !avail.isAvailableForInterval) {
            _uiState.update {
                it.copy(errorFeedbackMessage = avail.reason ?: "Selected time interval conflicts with an existing booking.")
            }
            return
        }
        val startInst = parseIsoInstantSafe(state.scheduleInterval.startIsoUtc)
        val endInst = parseIsoInstantSafe(state.scheduleInterval.endIsoUtc)
        val windows = avail?.reservedWindows ?: liveSlot.reservedWindows
        if (startInst != null && endInst != null && doesIntervalOverlapReservedWindows(startInst, endInst, windows)) {
            _uiState.update {
                it.copy(errorFeedbackMessage = "This bay already has a reservation overlapping your selected interval.")
            }
            return
        }
        _uiState.update { it.copy(isReviewStep = true, errorFeedbackMessage = null) }
    }

    fun exitReviewStep() {
        if (_uiState.value.isSubmittingHold || _uiState.value.isReconcilingTimeout) return
        _uiState.update { it.copy(isReviewStep = false, errorFeedbackMessage = null) }
    }

    fun dismissBookingSheet() {
        if (_uiState.value.isSubmittingHold || _uiState.value.isReconcilingTimeout) return
        _uiState.update { it.copy(showBookingSheet = false, isReviewStep = false) }
    }

    fun clearErrorFeedback() {
        _uiState.update { it.copy(errorFeedbackMessage = null) }
    }

    fun onVehicleSelected(vehicle: Vehicle) {
        val nextType = normalizeVehicleTypeForRecommendation(vehicle.type)
        _uiState.update { state ->
            val compat = state.selectedSlot?.let { evaluateVehicleBayCompatibility(vehicle.type, it.bayType) }
            state.copy(
                selectedVehicle = vehicle,
                vehicleCompatibility = compat,
                recommendationVehicleType = nextType,
                recommendationNeedEv = if (nextType == "ev") true else state.recommendationNeedEv,
                errorFeedbackMessage = null
            )
        }
        _uiState.value.activeFloor?.let { loadRecommendations(it.id) }
    }

    fun toggleRecommendationEv() {
        _uiState.update { it.copy(recommendationNeedEv = !it.recommendationNeedEv) }
        _uiState.value.activeFloor?.let { loadRecommendations(it.id) }
    }

    fun toggleRecommendationAccessible() {
        _uiState.update { it.copy(recommendationNeedAccessible = !it.recommendationNeedAccessible) }
        _uiState.value.activeFloor?.let { loadRecommendations(it.id) }
    }

    fun setRecommendationVehicleType(vehicleType: String) {
        val normalized = normalizeVehicleTypeForRecommendation(vehicleType)
        _uiState.update {
            it.copy(
                recommendationVehicleType = normalized,
                recommendationNeedEv = if (normalized == "ev") true else it.recommendationNeedEv
            )
        }
        _uiState.value.activeFloor?.let { loadRecommendations(it.id) }
    }

    fun selectRecommendedBay(bay: RecommendedBay) {
        val liveSlot = _uiState.value.activeFloor?.slots?.find { it.id == bay.slot.id } ?: bay.slot
        if (liveSlot.state != SlotState.AVAILABLE) {
            refreshRecommendations()
            onSlotSelected(liveSlot)
            return
        }
        onSlotSelected(liveSlot)
    }

    fun refreshRecommendations() {
        _uiState.value.activeFloor?.let { loadRecommendations(it.id) }
    }

    fun loadRecommendations(floorId: Int = currentFloorId) {
        val snapshot = _uiState.value
        val activeFloor = snapshot.activeFloor
        if (activeFloor != null && activeFloor.id != floorId) return
        val baseRate = snapshot.mall?.baseHourlyRate ?: 40.0
        val vehicleType = snapshot.recommendationVehicleType
        val needEv = snapshot.recommendationNeedEv
        val needAccessible = snapshot.recommendationNeedAccessible

        recommendationJob?.cancel()
        recommendationJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingRecommendations = true, recommendationErrorMessage = null) }
            val res = repository.getParkingRecommendations(
                floorId = floorId,
                vehicleType = vehicleType,
                needEv = needEv,
                needAccessible = needAccessible,
                baseHourlyRate = baseRate
            )
            if (currentFloorId != floorId) return@launch
            val liveSlots = _uiState.value.activeFloor?.slots.orEmpty()
            res.fold(
                onSuccess = { recs ->
                    val (safeTop, safeAlts) = reconcileRecommendationsWithSlots(
                        rawTop = recs.topRecommendation,
                        rawAlternatives = recs.alternatives,
                        liveSlots = liveSlots
                    )
                    _uiState.update {
                        it.copy(
                            isLoadingRecommendations = false,
                            topRecommendedBay = safeTop,
                            alternativeRecommendedBays = safeAlts,
                            recommendationsEvaluatedCount = recs.totalAvailableEvaluated,
                            recommendationErrorMessage = null
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingRecommendations = false,
                            recommendationErrorMessage = err.message ?: "Recommendations currently unavailable."
                        )
                    }
                }
            )
        }
    }

    private fun normalizeVehicleTypeForRecommendation(rawType: String?): String {
        return when (rawType?.trim()?.lowercase()) {
            "ev" -> "ev"
            "motorcycle" -> "motorcycle"
            "suv" -> "suv"
            else -> "car"
        }
    }

    companion object {
        /**
         * Ensures Android never recommends UNKNOWN, OCCUPIED, MAINTENANCE, or RESERVED bays
         * even if live availability changed after the recommendation response returned.
         */
        internal fun reconcileRecommendationsWithSlots(
            rawTop: RecommendedBay?,
            rawAlternatives: List<RecommendedBay>,
            liveSlots: List<Slot>
        ): Pair<RecommendedBay?, List<RecommendedBay>> {
            val allRaw = buildList {
                if (rawTop != null) add(rawTop)
                addAll(rawAlternatives)
            }.distinctBy { it.slot.id }

            val eligible = allRaw.mapNotNull { rec ->
                val live = if (liveSlots.isNotEmpty()) liveSlots.find { it.id == rec.slot.id } else rec.slot
                if (live != null && live.state == SlotState.AVAILABLE && rec.slot.state == SlotState.AVAILABLE) {
                    rec.copy(slot = live)
                } else {
                    null
                }
            }

            return eligible.firstOrNull() to eligible.drop(1)
        }
    }

    fun onAddVehicle(
        licensePlate: String,
        vehicleType: String = "car",
        onAdded: (() -> Unit)? = null
    ) {
        val trimmed = licensePlate.trim().uppercase()
        if (trimmed.length < 4) {
            _uiState.update {
                it.copy(errorFeedbackMessage = "Please enter a valid license plate (at least 4 characters).")
            }
            return
        }
        viewModelScope.launch {
            val res = repository.addVehicle(licensePlate = trimmed, vehicleType = vehicleType)
            res.fold(
                onSuccess = { newV ->
                    loadVehicles()
                    val compat = _uiState.value.selectedSlot?.let {
                        evaluateVehicleBayCompatibility(newV.type, it.bayType)
                    }
                    _uiState.update {
                        it.copy(
                            selectedVehicle = newV,
                            vehicleCompatibility = compat,
                            errorFeedbackMessage = null
                        )
                    }
                    onAdded?.invoke()
                },
                onFailure = { err ->
                    _uiState.update { it.copy(errorFeedbackMessage = err.message) }
                }
            )
        }
    }

    fun confirmCreateHold() {
        val snapshot = _uiState.value
        if (snapshot.isSubmittingHold || snapshot.isReconcilingTimeout) return

        val slot = snapshot.selectedSlot ?: return
        val liveSlot = snapshot.activeFloor?.slots?.find { it.id == slot.id }
        if (liveSlot == null || liveSlot.state != SlotState.AVAILABLE) {
            _uiState.update {
                it.copy(
                    selectedSlot = null,
                    showBookingSheet = false,
                    isReviewStep = false,
                    errorFeedbackMessage = "Bay ${slot.slotCode} is no longer available. Please select another bay."
                )
            }
            return
        }

        val vehicle = snapshot.selectedVehicle
        if (vehicle == null) {
            _uiState.update {
                it.copy(errorFeedbackMessage = "Please select a vehicle before confirming your reservation hold.")
            }
            return
        }

        val compat = evaluateVehicleBayCompatibility(vehicle.type, liveSlot.bayType)
        if (!compat.isCompatible) {
            _uiState.update {
                it.copy(errorFeedbackMessage = compat.note ?: "Selected vehicle is incompatible with bay ${liveSlot.slotCode}.")
            }
            return
        }

        val duration = kotlin.math.ceil(snapshot.selectedDurationMinutes / 60.0).toInt().coerceIn(1, 24)
        val activeFloorId = snapshot.activeFloor.id
        val activeMallId = snapshot.mall?.id
        val startIso = if (snapshot.isTimeSlotFilterActive) snapshot.scheduleInterval.startIsoUtc else null
        val endIso = if (snapshot.isTimeSlotFilterActive) snapshot.scheduleInterval.endIsoUtc else null

        _uiState.update { it.copy(isSubmittingHold = true, errorFeedbackMessage = null) }

        viewModelScope.launch {
            val result = repository.createPendingReservation(
                slotId = slot.id,
                floorId = activeFloorId,
                mallId = activeMallId,
                durationHours = duration,
                vehicleId = vehicle.id,
                licensePlate = vehicle.licensePlate,
                startTimeIso = startIso,
                endTimeIso = endIso
            )

            result.fold(
                onSuccess = { booking ->
                    scheduleHoldNotificationsSafely(booking)
                    _uiState.update {
                        it.copy(
                            isSubmittingHold = false,
                            showBookingSheet = false,
                            isReviewStep = false,
                            createdPendingHold = booking,
                            showPendingHoldDetails = true,
                            selectedSlot = null,
                            slotAvailability = null,
                            errorFeedbackMessage = null
                        )
                    }
                    _uiState.value.activeFloor?.let { floor ->
                        loadFloorSlots(currentMallId, floor.id)
                    }
                },
                onFailure = { err ->
                    when {
                        err is ReservationTimeoutException -> {
                            reconcileTimedOutReservation(slot = slot, vehicle = vehicle)
                        }
                        err is ApiException && err.code == 409 -> {
                            val rawMsg = err.message.orEmpty()
                            val feedback = if (
                                rawMsg.contains("UNKNOWN", ignoreCase = true) ||
                                rawMsg.contains("expired", ignoreCase = true) ||
                                rawMsg.contains("offline", ignoreCase = true)
                            ) {
                                rawMsg
                            } else {
                                "This parking bay was just taken. Please select another bay."
                            }
                            _uiState.update {
                                it.copy(
                                    isSubmittingHold = false,
                                    showBookingSheet = false,
                                    isReviewStep = false,
                                    selectedSlot = null,
                                    slotAvailability = null,
                                    errorFeedbackMessage = feedback
                                )
                            }
                            _uiState.value.activeFloor?.let { floor ->
                                loadFloorSlots(currentMallId, floor.id)
                            }
                        }
                        else -> {
                            _uiState.update {
                                it.copy(
                                    isSubmittingHold = false,
                                    isReviewStep = false,
                                    errorFeedbackMessage = err.message ?: "Failed to create reservation hold."
                                )
                            }
                            _uiState.value.activeFloor?.let { floor ->
                                loadFloorSlots(currentMallId, floor.id)
                            }
                        }
                    }
                }
            )
        }
    }

    private suspend fun reconcileTimedOutReservation(slot: Slot, vehicle: Vehicle) {
        _uiState.update {
            it.copy(
                isSubmittingHold = false,
                isReconcilingTimeout = true,
                errorFeedbackMessage = "Confirmation timed out. Checking server for hold status..."
            )
        }

        val checkResult = repository.getMyReservations()
        checkResult.fold(
            onSuccess = { bookings ->
                val matchedHold = bookings.firstOrNull { b ->
                    b.isHold &&
                        !b.isExpired &&
                        (b.slotId == slot.id || b.slotCode.equals(slot.slotCode, ignoreCase = true)) &&
                        (b.vehicleId == vehicle.id || b.vehiclePlate.equals(vehicle.licensePlate, ignoreCase = true))
                }
                if (matchedHold != null) {
                    scheduleHoldNotificationsSafely(matchedHold)
                    _uiState.update {
                        it.copy(
                            isReconcilingTimeout = false,
                            showBookingSheet = false,
                            isReviewStep = false,
                            createdPendingHold = matchedHold,
                            showPendingHoldDetails = true,
                            selectedSlot = null,
                            errorFeedbackMessage = null
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isReconcilingTimeout = false,
                            isReviewStep = false,
                            errorFeedbackMessage = "Request timed out. Verified with server that no hold was created — please try again."
                        )
                    }
                }
            },
            onFailure = {
                _uiState.update {
                    it.copy(
                        isReconcilingTimeout = false,
                        isReviewStep = false,
                        errorFeedbackMessage = "Network timeout — could not verify hold outcome. Check My Reservations before retrying."
                    )
                }
            }
        )

        _uiState.value.activeFloor?.let { floor ->
            loadFloorSlots(currentMallId, floor.id)
        }
    }

    private fun scheduleHoldNotificationsSafely(booking: Booking) {
        try {
            val userId = repository.currentUser.value?.id ?: return
            NotificationScheduler.getInstance(repository.appContext)
                .scheduleHoldReminders(booking, userId)
        } catch (_: Exception) {
        }
    }

    fun cancelCreatedHold(onDone: () -> Unit) {
        val hold = _uiState.value.createdPendingHold ?: return
        if (_uiState.value.isCancellingHold) return
        viewModelScope.launch {
            _uiState.update { it.copy(isCancellingHold = true) }
            val result = repository.cancelReservation(hold.id)
            result.fold(
                onSuccess = {
                    try {
                        NotificationScheduler.getInstance(repository.appContext)
                            .cancelBookingReminders(hold.id)
                    } catch (_: Exception) { }
                    _uiState.update {
                        it.copy(
                            isCancellingHold = false,
                            createdPendingHold = null,
                            showPendingHoldDetails = false,
                            errorFeedbackMessage = "Reservation hold cancelled. Bay is now available."
                        )
                    }
                    _uiState.value.activeFloor?.let { floor ->
                        loadFloorSlots(currentMallId, floor.id)
                    }
                    onDone()
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isCancellingHold = false,
                            errorFeedbackMessage = err.message ?: "Failed to cancel hold"
                        )
                    }
                }
            )
        }
    }

    fun dismissPendingHoldDetails() {
        _uiState.update { it.copy(showPendingHoldDetails = false, createdPendingHold = null) }
    }

    fun handleWebSocketEvent(event: WebSocketEventDto) {
        val currentUserId = repository.currentUser.value?.id
        if (!repository.isLoggedIn() || (boundUserId != null && currentUserId != boundUserId)) {
            return
        }
        val activeFloor = _uiState.value.activeFloor ?: return

        val eventMallId = event.mallId ?: return
        if (eventMallId != currentMallId) return

        val eventFloorId = event.floorId ?: return
        if (eventFloorId != activeFloor.id) return

        val slotCode = event.slotCode ?: return
        val eventSlotId = event.slotId ?: return
        val targetSlot = activeFloor.slots.find { slot ->
            slot.id == eventSlotId && slot.slotCode.equals(slotCode, ignoreCase = true)
        } ?: return

        val newPhysicalStatus = event.physicalStatus ?: event.physicalOccupancyStatus
        val currentState = _uiState.value

        if (newPhysicalStatus != null || event.isReserved != null) {
            val resolvedPhysical = (newPhysicalStatus ?: targetSlot.physicalStatus).uppercase()
            val scheduleFilterActive = currentState.isTimeSlotFilterActive

            // If user is inspecting a scheduled interval, check whether WS reservation event overlaps it
            val eventStart = parseIsoInstantSafe(event.startTime)
            val eventEnd = parseIsoInstantSafe(event.endTime)
            val schedStart = parseIsoInstantSafe(currentState.scheduleInterval.startIsoUtc)
            val schedEnd = parseIsoInstantSafe(currentState.scheduleInterval.endIsoUtc)
            val eventOverlapsSelectedSchedule = if (scheduleFilterActive && eventStart != null && eventEnd != null && schedStart != null && schedEnd != null) {
                schedStart.isBefore(eventEnd) && schedEnd.isAfter(eventStart)
            } else {
                true
            }

            val updatedSlots = activeFloor.slots.map { slot ->
                if (slot.id == targetSlot.id) {
                    val isNowReserved = when {
                        event.isReserved == null -> slot.isReserved
                        scheduleFilterActive && !eventOverlapsSelectedSchedule -> slot.isReserved
                        else -> event.isReserved
                    }
                    // Keep physical occupancy strictly separate from reservation state
                    slot.copy(
                        physicalStatus = resolvedPhysical,
                        isReserved = isNowReserved
                    )
                } else {
                    slot
                }
            }

            val availableCount = updatedSlots.count { it.state == SlotState.AVAILABLE }
            val occupiedCount = updatedSlots.count { it.state == SlotState.OCCUPIED }
            val reservedCount = updatedSlots.count { it.state == SlotState.RESERVED }
            val maintenanceCount = updatedSlots.count { it.state == SlotState.MAINTENANCE }

            val updatedFloor = activeFloor.copy(
                availableSlots = availableCount,
                occupiedSlots = occupiedCount,
                reservedSlots = reservedCount,
                maintenanceSlots = maintenanceCount,
                slots = updatedSlots
            )

            _uiState.update { state ->
                val updatedFloors = state.floors.map { f ->
                    if (f.id == updatedFloor.id) updatedFloor else f
                }
                val updatedTarget = updatedSlots.find { it.id == targetSlot.id }
                val isSlotNowUnavailable = updatedTarget != null && updatedTarget.state != SlotState.AVAILABLE
                val wasSelectedDeselected = state.selectedSlot?.id == targetSlot.id && isSlotNowUnavailable
                val newSelected = if (wasSelectedDeselected) null else updatedTarget?.takeIf { state.selectedSlot?.id == it.id } ?: state.selectedSlot
                val newFeedback = if (wasSelectedDeselected) {
                    "Bay $slotCode was taken and is no longer available. Please select another bay."
                } else {
                    state.errorFeedbackMessage
                }
                val (safeTop, safeAlts) = reconcileRecommendationsWithSlots(
                    rawTop = state.topRecommendedBay,
                    rawAlternatives = state.alternativeRecommendedBays,
                    liveSlots = updatedSlots
                )

                state.copy(
                    floors = updatedFloors,
                    activeFloor = updatedFloor,
                    selectedSlot = newSelected,
                    topRecommendedBay = safeTop,
                    alternativeRecommendedBays = safeAlts,
                    showBookingSheet = if (wasSelectedDeselected) false else state.showBookingSheet,
                    isReviewStep = if (wasSelectedDeselected) false else state.isReviewStep,
                    errorFeedbackMessage = newFeedback,
                    isStaleData = false,
                    lastSyncedAtMillis = System.currentTimeMillis()
                )
            }
            loadRecommendations(activeFloor.id)
            if (scheduleFilterActive && event.slotId == currentState.selectedSlot?.id) {
                refreshSelectedSlotAvailability()
            }
        }
    }

    fun startFallbackPolling() {
        if (!enablePolling) return
        if (pollingJob?.isActive == true) return
        _uiState.update { it.copy(isPollingActive = true) }
        pollingJob = viewModelScope.launch {
            while (isActive) {
                delay(8_000)
                if (_uiState.value.activeFloor != null) {
                    loadFloorSlots(currentMallId, currentFloorId)
                }
            }
        }
    }

    fun stopFallbackPolling() {
        pollingJob?.cancel()
        pollingJob = null
        _uiState.update { it.copy(isPollingActive = false) }
    }

    override fun onCleared() {
        super.onCleared()
        stopFallbackPolling()
        statusJob?.cancel()
        webSocketJob?.cancel()
        reconnectSnapshotJob?.cancel()
        recommendationJob?.cancel()
        availabilityCheckJob?.cancel()
    }
}
