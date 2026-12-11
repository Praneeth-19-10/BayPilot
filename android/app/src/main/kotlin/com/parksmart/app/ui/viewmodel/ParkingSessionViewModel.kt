package com.parksmart.app.ui.viewmodel

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.parksmart.app.data.model.ActiveSessionDetail
import com.parksmart.app.data.model.CheckInResult
import com.parksmart.app.data.model.CheckOutResult
import com.parksmart.app.data.model.ParkingSession
import com.parksmart.app.data.model.PaymentRecord
import com.parksmart.app.data.model.PaymentVerificationState
import com.parksmart.app.data.remote.NetworkClient
import com.parksmart.app.data.remote.ws.ConnectionStatus
import com.parksmart.app.data.repository.ApiException
import com.parksmart.app.data.repository.CheckoutTimeoutException
import com.parksmart.app.data.repository.ParkSmartRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.ceil
import kotlin.math.max

interface SessionClock {
    fun elapsedRealtimeMillis(): Long
    fun wallClockMillis(): Long
}

object SystemSessionClock : SessionClock {
    override fun elapsedRealtimeMillis(): Long = SystemClock.elapsedRealtime()
    override fun wallClockMillis(): Long = System.currentTimeMillis()
}

@Serializable
data class ActiveSessionSnapshot(
    val userId: Int,
    val session: ActiveSessionDetail,
    val savedServerEpochMs: Long,
    val savedElapsedRealtimeMs: Long,
    val savedWallClockMs: Long
)

class ActiveSessionSnapshotStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("parksmart_session_cache", Context.MODE_PRIVATE)
    private val json = NetworkClient.jsonConfig

    fun save(snapshot: ActiveSessionSnapshot) {
        runCatching {
            val encoded = json.encodeToString(ActiveSessionSnapshot.serializer(), snapshot)
            prefs.edit().putString(keyForUser(snapshot.userId), encoded).apply()
        }
    }

    fun load(userId: Int): ActiveSessionSnapshot? {
        val raw = prefs.getString(keyForUser(userId), null) ?: return null
        return runCatching {
            json.decodeFromString(ActiveSessionSnapshot.serializer(), raw)
        }.getOrNull()
    }

    fun clear(userId: Int) {
        prefs.edit().remove(keyForUser(userId)).apply()
    }

    private fun keyForUser(userId: Int): String = "active_snapshot_$userId"
}

data class ParkingSessionUiState(
    val isLoading: Boolean = false,
    val isCheckingIn: Boolean = false,
    val isCheckingOut: Boolean = false,
    val isReconcilingCheckout: Boolean = false,
    val showCheckoutConfirmDialog: Boolean = false,
    val checkoutReconciliationMessage: String? = null,
    val activeSession: ActiveSessionDetail? = null,
    val sessionHistory: List<ParkingSession> = emptyList(),
    val checkInResult: CheckInResult? = null,
    val checkOutResult: CheckOutResult? = null,
    val showBarrierAnimation: Boolean = false,
    val showCheckoutCompletedModal: Boolean = false,
    val elapsedSeconds: Long = 0L,
    val bookedDurationSeconds: Long = 0L,
    val bookedDurationHours: Double = 0.0,
    val remainingSeconds: Long = 0L,
    val isLateDeparture: Boolean = false,
    val isWithinGrace: Boolean = false,
    val isOverstay: Boolean = false,
    val graceRemainingSeconds: Long = 0L,
    val liveOverstayRawMinutes: Int = 0,
    val liveGracePeriodAppliedMinutes: Int = 0,
    val liveChargeableOverstayMinutes: Int = 0,
    val overstayFeeEstimate: Double = 0.0,
    val baseFeeEstimate: Double? = null,
    val totalEstimatedDue: Double = 0.0,
    val paymentVerificationState: PaymentVerificationState = PaymentVerificationState.PENDING_CHECK,
    val verifiedPaymentRecord: PaymentRecord? = null,
    val errorMessage: String? = null,
    val actionSuccessMessage: String? = null,
    val isOffline: Boolean = false,
    val isStaleData: Boolean = false,
    val isTimeSynchronized: Boolean = false,
    val isRebootDetectedOffline: Boolean = false,
    val lastSyncedServerTimeIso: String? = null,
    val isLiveBackendData: Boolean = false
)

class ParkingSessionViewModel(
    private val repository: ParkSmartRepository,
    private val enablePeriodicResync: Boolean = true,
    private val clock: SessionClock = SystemSessionClock
) : ViewModel() {

    private val tag = "ParkingSessionVM"
    private val snapshotStore = ActiveSessionSnapshotStore(repository.appContext)
    private val _uiState = MutableStateFlow(ParkingSessionUiState())
    val uiState: StateFlow<ParkingSessionUiState> = _uiState.asStateFlow()

    private var timerJob: Job? = null
    private var resyncJob: Job? = null
    private var serverDeltaMillis: Long = 0L
    private var entryEpochMillis: Long = 0L
    private var scheduledStartEpochMillis: Long? = null
    private var bookedEndEpochMillis: Long? = null
    private var lastObservedConnectionStatus: ConnectionStatus = repository.connectionStatus.value
    private var boundUserId: Int? = repository.currentUser.value?.id

    init {
        restoreFromSnapshotIfAvailable()
        loadActiveSession()
        loadSessionHistory()
        observeAccountChanges()
        observeWebSocketEvents()
        observeConnectionReconnect()
        if (enablePeriodicResync) {
            startPeriodicResync()
        }
    }

    private fun observeAccountChanges() {
        viewModelScope.launch {
            repository.currentUser.collect { user ->
                val incomingUserId = user?.id
                if (incomingUserId != boundUserId) {
                    boundUserId = incomingUserId
                    timerJob?.cancel()
                    _uiState.update {
                        it.copy(
                            activeSession = null,
                            sessionHistory = emptyList(),
                            verifiedPaymentRecord = null,
                            checkOutResult = null,
                            showCheckoutCompletedModal = false,
                            showCheckoutConfirmDialog = false,
                            isCheckingOut = false,
                            isReconcilingCheckout = false,
                            checkoutReconciliationMessage = null
                        )
                    }
                    if (incomingUserId != null) {
                        restoreFromSnapshotIfAvailable()
                        loadActiveSession()
                        loadSessionHistory()
                    }
                }
            }
        }
    }

    private fun restoreFromSnapshotIfAvailable() {
        val currentUserId = repository.currentUser.value?.id ?: return
        val snapshot = snapshotStore.load(currentUserId) ?: return
        if (snapshot.session.userId != currentUserId || !snapshot.session.status.equals("ACTIVE", ignoreCase = true)) {
            snapshotStore.clear(currentUserId)
            return
        }

        val currentElapsed = clock.elapsedRealtimeMillis()
        val sameBoot = currentElapsed >= snapshot.savedElapsedRealtimeMs

        entryEpochMillis = parseIsoToEpochMillis(snapshot.session.entryTimeIso) ?: snapshot.savedServerEpochMs
        scheduledStartEpochMillis = parseIsoToEpochMillis(snapshot.session.scheduledStartTimeIso)
        bookedEndEpochMillis = parseIsoToEpochMillis(snapshot.session.bookedEndTimeIso)

        if (sameBoot) {
            serverDeltaMillis = snapshot.savedServerEpochMs - snapshot.savedElapsedRealtimeMs
            _uiState.update {
                it.copy(
                    activeSession = snapshot.session,
                    isStaleData = true,
                    isTimeSynchronized = false,
                    isRebootDetectedOffline = false,
                    lastSyncedServerTimeIso = snapshot.session.serverCurrentTimeIso
                )
            }
            updateTimerTick()
            startTimer()
        } else {
            // Device rebooted: previous boot's SystemClock.elapsedRealtime() cannot extrapolate current time.
            // Anchor conservatively to last verified server epoch without wall-clock extrapolation until synced.
            serverDeltaMillis = snapshot.savedServerEpochMs - currentElapsed
            _uiState.update {
                it.copy(
                    activeSession = snapshot.session,
                    isStaleData = true,
                    isTimeSynchronized = false,
                    isRebootDetectedOffline = true,
                    lastSyncedServerTimeIso = snapshot.session.serverCurrentTimeIso
                )
            }
            applyClockTick(snapshot.savedServerEpochMs, snapshot.session)
        }
    }

    fun onAppForegrounded() {
        loadActiveSession()
    }

    fun loadActiveSession() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            refreshActiveSessionInternal()
        }
    }

    private suspend fun refreshActiveSessionInternal() {
        val currentUserId = repository.currentUser.value?.id
        val result = repository.getActiveSession()
        result.fold(
            onSuccess = { session ->
                if (session != null) {
                    if (currentUserId != null && session.userId != currentUserId) {
                        clearActiveSessionState(currentUserId, "Session ownership verification failed.")
                        return
                    }
                    val parsedServerEpoch = parseIsoToEpochMillis(session.serverCurrentTimeIso)
                    val syncedAtClock = parsedServerEpoch != null
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            activeSession = session,
                            isOffline = false,
                            isStaleData = !syncedAtClock,
                            isTimeSynchronized = syncedAtClock,
                            isRebootDetectedOffline = false,
                            lastSyncedServerTimeIso = session.serverCurrentTimeIso.takeIf { s -> s.isNotBlank() },
                            errorMessage = null,
                            isLiveBackendData = true
                        )
                    }
                    synchronizeTimer(session, parsedServerEpoch)
                    if (currentUserId != null && parsedServerEpoch != null) {
                        snapshotStore.save(
                            ActiveSessionSnapshot(
                                userId = currentUserId,
                                session = session,
                                savedServerEpochMs = parsedServerEpoch,
                                savedElapsedRealtimeMs = clock.elapsedRealtimeMillis(),
                                savedWallClockMs = clock.wallClockMillis()
                            )
                        )
                    }
                    verifyPaymentForSession(session)
                    com.parksmart.app.notifications.NotificationScheduler
                        .getInstance(repository.appContext)
                        .checkSessionAlerts(session)
                } else {
                    if (currentUserId != null) {
                        snapshotStore.clear(currentUserId)
                    }
                    stopTimer()
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            activeSession = null,
                            isOffline = false,
                            isStaleData = false,
                            isTimeSynchronized = false,
                            isRebootDetectedOffline = false,
                            paymentVerificationState = PaymentVerificationState.PENDING_CHECK,
                            verifiedPaymentRecord = null,
                            isLiveBackendData = true,
                            errorMessage = null
                        )
                    }
                }
            },
            onFailure = { error ->
                Log.w(tag, "Failed to fetch active session: ${error.message}")
                if (error is ApiException && error.code in listOf(401, 403, 404)) {
                    clearActiveSessionState(
                        currentUserId,
                        error.message ?: "Active session is no longer accessible."
                    )
                    return
                }
                _uiState.update { state ->
                    state.copy(
                        isLoading = false,
                        isOffline = true,
                        isStaleData = state.activeSession != null,
                        errorMessage = if (state.activeSession == null) error.message else null
                    )
                }
            }
        )
    }

    private fun clearActiveSessionState(userId: Int?, message: String?) {
        if (userId != null) {
            snapshotStore.clear(userId)
        }
        stopTimer()
        _uiState.update {
            it.copy(
                isLoading = false,
                activeSession = null,
                isOffline = false,
                isStaleData = false,
                isTimeSynchronized = false,
                isRebootDetectedOffline = false,
                paymentVerificationState = PaymentVerificationState.PENDING_CHECK,
                verifiedPaymentRecord = null,
                errorMessage = message
            )
        }
    }

    private suspend fun verifyPaymentForSession(session: ActiveSessionDetail) {
        val resId = session.reservationId
        if (resId == null) {
            _uiState.update {
                it.copy(
                    paymentVerificationState = PaymentVerificationState.UNPAID_SIMULATED,
                    verifiedPaymentRecord = null
                )
            }
            recomputeFinancialEstimates()
            return
        }

        val historyResult = repository.getPaymentHistory()
        historyResult.fold(
            onSuccess = { payments ->
                val matching = payments.firstOrNull { payment ->
                    payment.reservationId == resId &&
                        payment.status.equals("SUCCESS", ignoreCase = true) &&
                        payment.paymentReference.isNotBlank()
                }

                if (matching != null) {
                    _uiState.update {
                        it.copy(
                            paymentVerificationState = PaymentVerificationState.VERIFIED_PAID,
                            verifiedPaymentRecord = matching
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            paymentVerificationState = PaymentVerificationState.UNPAID_SIMULATED,
                            verifiedPaymentRecord = null
                        )
                    }
                }
                recomputeFinancialEstimates()
            },
            onFailure = { err ->
                Log.w(tag, "Failed to fetch payment ledger: ${err.message}")
                _uiState.update {
                    it.copy(
                        paymentVerificationState = PaymentVerificationState.UNVERIFIED,
                        verifiedPaymentRecord = null
                    )
                }
                recomputeFinancialEstimates()
            }
        )
    }

    fun loadSessionHistory() {
        viewModelScope.launch {
            val result = repository.getSessionHistory()
            result.fold(
                onSuccess = { history ->
                    _uiState.update { it.copy(sessionHistory = history) }
                },
                onFailure = { err ->
                    Log.w(tag, "Failed to load session history: ${err.message}")
                }
            )
        }
    }

    fun checkIn(qrToken: String, gateId: String = "MAIN_GATE_01", onComplete: ((Boolean) -> Unit)? = null) {
        if (_uiState.value.isCheckingIn) return
        val cleanToken = qrToken.trim()
        if (cleanToken.isBlank() || cleanToken.startsWith("UNPAID_")) {
            _uiState.update {
                it.copy(errorMessage = "Entry denied: Authorized FastPass payment confirmation is required before check-in.")
            }
            onComplete?.invoke(false)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isCheckingIn = true, errorMessage = null) }
            val result = repository.checkIn(qrToken = cleanToken, gateId = gateId)
            result.fold(
                onSuccess = { res ->
                    _uiState.update {
                        it.copy(
                            isCheckingIn = false,
                            checkInResult = res,
                            showBarrierAnimation = true,
                            actionSuccessMessage = res.message
                        )
                    }
                    refreshActiveSessionInternal()
                    loadSessionHistory()
                    onComplete?.invoke(true)
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isCheckingIn = false,
                            errorMessage = err.message ?: "Gate check-in failed"
                        )
                    }
                    onComplete?.invoke(false)
                }
            )
        }
    }

    fun dismissBarrierAnimation() {
        _uiState.update { it.copy(showBarrierAnimation = false) }
    }

    fun requestCheckoutConfirmation() {
        val current = _uiState.value
        if (current.activeSession == null || current.isCheckingOut || current.isReconcilingCheckout) return
        _uiState.update {
            it.copy(
                showCheckoutConfirmDialog = true,
                errorMessage = null,
                checkoutReconciliationMessage = null
            )
        }
    }

    fun dismissCheckoutConfirmation() {
        if (_uiState.value.isCheckingOut || _uiState.value.isReconcilingCheckout) return
        _uiState.update { it.copy(showCheckoutConfirmDialog = false) }
    }

    fun checkOut(
        sessionId: Int? = null,
        onComplete: ((Boolean) -> Unit)? = null
    ) {
        val currentState = _uiState.value
        if (currentState.isCheckingOut || currentState.isReconcilingCheckout) return
        val targetSession = currentState.activeSession
        val targetSessionId = sessionId ?: targetSession?.id
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isCheckingOut = true,
                    showCheckoutConfirmDialog = false,
                    errorMessage = null,
                    checkoutReconciliationMessage = null
                )
            }
            val result = repository.checkOut(sessionId = targetSessionId)
            result.fold(
                onSuccess = { res ->
                    _uiState.update {
                        it.copy(
                            isCheckingOut = false,
                            checkOutResult = res,
                            showCheckoutCompletedModal = true,
                            actionSuccessMessage = res.message
                        )
                    }
                    refreshActiveSessionInternal()
                    loadSessionHistory()
                    onComplete?.invoke(true)
                },
                onFailure = { err ->
                    if (err is CheckoutTimeoutException) {
                        reconcileCheckoutTimeout(
                            targetSessionId = targetSessionId,
                            targetSessionCode = targetSession?.sessionCode,
                            onComplete = onComplete
                        )
                    } else {
                        _uiState.update {
                            it.copy(
                                isCheckingOut = false,
                                errorMessage = err.message ?: "Checkout failed"
                            )
                        }
                        onComplete?.invoke(false)
                    }
                }
            )
        }
    }

    /**
     * Reconciles an ambiguous checkout network timeout by querying authoritative server state
     * without re-submitting POST /api/parking/check-out blindly or finalizing locally.
     */
    private suspend fun reconcileCheckoutTimeout(
        targetSessionId: Int?,
        targetSessionCode: String?,
        onComplete: ((Boolean) -> Unit)?
    ) {
        _uiState.update {
            it.copy(
                isCheckingOut = false,
                isReconcilingCheckout = true,
                checkoutReconciliationMessage = "Checkout request timed out. Checking server for session outcome..."
            )
        }

        val activeRes = repository.getActiveSession()
        val historyRes = repository.getSessionHistory()
        val active = activeRes.getOrNull()
        val history = historyRes.getOrNull().orEmpty()

        val matchedCompleted = history.firstOrNull { hist ->
            hist.status.equals("COMPLETED", ignoreCase = true) &&
                ((targetSessionId != null && hist.id == targetSessionId) ||
                    (!targetSessionCode.isNullOrBlank() && hist.sessionCode.equals(targetSessionCode, ignoreCase = true)))
        }

        val stillActiveSameSession = active != null &&
            ((targetSessionId != null && active.id == targetSessionId) ||
                (!targetSessionCode.isNullOrBlank() && active.sessionCode.equals(targetSessionCode, ignoreCase = true)))

        when {
            !stillActiveSameSession && matchedCompleted != null -> {
                val reconciledResult = CheckOutResult(
                    success = true,
                    message = "Checkout confirmed by server after timeout.",
                    sessionId = matchedCompleted.id,
                    durationMinutes = matchedCompleted.totalDurationMinutes,
                    totalFee = matchedCompleted.totalFee,
                    paymentStatus = matchedCompleted.paymentStatus,
                    exitTime = matchedCompleted.exitTime ?: "",
                    isOverstay = matchedCompleted.isOverstay,
                    overstayPenaltyFee = matchedCompleted.overstayPenaltyFee,
                    sessionCode = matchedCompleted.sessionCode,
                    slotCode = matchedCompleted.slotCode
                )
                refreshActiveSessionInternal()
                _uiState.update {
                    it.copy(
                        isReconcilingCheckout = false,
                        checkOutResult = reconciledResult,
                        showCheckoutCompletedModal = true,
                        checkoutReconciliationMessage = null,
                        actionSuccessMessage = reconciledResult.message
                    )
                }
                onComplete?.invoke(true)
            }
            stillActiveSameSession -> {
                refreshActiveSessionInternal()
                _uiState.update {
                    it.copy(
                        isReconcilingCheckout = false,
                        checkoutReconciliationMessage = null,
                        errorMessage = "Checkout timed out. Server confirmed your session is still ACTIVE — you may safely retry Check Out."
                    )
                }
                onComplete?.invoke(false)
            }
            else -> {
                _uiState.update {
                    it.copy(
                        isReconcilingCheckout = false,
                        checkoutReconciliationMessage = null,
                        errorMessage = "Network timeout — could not verify checkout outcome with server. Tap Refresh before retrying."
                    )
                }
                onComplete?.invoke(false)
            }
        }
    }

    fun dismissCheckoutCompletedModal() {
        _uiState.update { it.copy(showCheckoutCompletedModal = false) }
    }

    fun clearMessages() {
        _uiState.update { it.copy(errorMessage = null, actionSuccessMessage = null) }
    }

    private fun synchronizeTimer(session: ActiveSessionDetail, parsedServerEpoch: Long?) {
        val serverTimeEpoch = parsedServerEpoch ?: clock.wallClockMillis()
        val entryTimeEpoch = parseIsoToEpochMillis(session.entryTimeIso) ?: serverTimeEpoch
        val schedStartEpoch = parseIsoToEpochMillis(session.scheduledStartTimeIso)
        val bookedEndTimeEpoch = parseIsoToEpochMillis(session.bookedEndTimeIso)

        val localElapsed = clock.elapsedRealtimeMillis()
        serverDeltaMillis = serverTimeEpoch - localElapsed
        entryEpochMillis = entryTimeEpoch
        scheduledStartEpochMillis = schedStartEpoch
        bookedEndEpochMillis = bookedEndTimeEpoch

        updateTimerTick()
        startTimer()
    }

    private fun startTimer() {
        timerJob?.cancel()
        timerJob = viewModelScope.launch {
            while (isActive) {
                if (!_uiState.value.isRebootDetectedOffline) {
                    updateTimerTick()
                }
                delay(1000L)
            }
        }
    }

    private fun stopTimer() {
        timerJob?.cancel()
        timerJob = null
        _uiState.update {
            it.copy(
                elapsedSeconds = 0L,
                bookedDurationSeconds = 0L,
                bookedDurationHours = 0.0,
                remainingSeconds = 0L,
                isLateDeparture = false,
                isWithinGrace = false,
                isOverstay = false,
                graceRemainingSeconds = 0L,
                liveOverstayRawMinutes = 0,
                liveGracePeriodAppliedMinutes = 0,
                liveChargeableOverstayMinutes = 0,
                overstayFeeEstimate = 0.0,
                baseFeeEstimate = null,
                totalEstimatedDue = 0.0
            )
        }
    }

    private fun updateTimerTick() {
        val session = _uiState.value.activeSession ?: return
        val currentLocalElapsed = clock.elapsedRealtimeMillis()
        val currentServerEpoch = currentLocalElapsed + serverDeltaMillis
        applyClockTick(currentServerEpoch, session)
    }

    private fun applyClockTick(currentServerEpoch: Long, session: ActiveSessionDetail) {
        val elapsedSec = max(0L, (currentServerEpoch - entryEpochMillis) / 1000L)

        val bookedEnd = bookedEndEpochMillis
        val anchorStart = scheduledStartEpochMillis ?: entryEpochMillis
        val bookedDurationSec = if (bookedEnd != null) max(0L, (bookedEnd - anchorStart) / 1000L) else 0L
        val bookedHoursBD = if (bookedDurationSec > 0L) {
            BigDecimal.valueOf(bookedDurationSec).divide(BigDecimal.valueOf(3600L), 2, RoundingMode.HALF_UP)
        } else {
            BigDecimal.ZERO
        }

        val graceMinutes = max(0, session.gracePeriodMinutes)
        val intervalMinutes = if (session.overstayIntervalMinutes > 0) session.overstayIntervalMinutes else 15
        val penaltyRate = max(0.0, session.overstayPenaltyRate)

        var remSec = 0L
        var isLate = false
        var isGrace = false
        var isOver = false
        var graceRemSec = 0L
        var rawOverMins = 0
        var graceAppliedMins = 0
        var chargeableMins = 0
        var overFeeBD = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)

        if (bookedEnd != null) {
            val deltaSeconds = (currentServerEpoch - bookedEnd) / 1000L
            if (deltaSeconds <= 0L) {
                remSec = max(0L, (bookedEnd - currentServerEpoch) / 1000L)
            } else {
                isLate = true
                val rawSec = deltaSeconds
                rawOverMins = ceil(rawSec.toDouble() / 60.0).toInt()
                val graceSec = graceMinutes * 60L
                if (rawSec <= graceSec) {
                    isGrace = true
                    graceRemSec = max(0L, graceSec - rawSec)
                    graceAppliedMins = rawOverMins
                } else {
                    isOver = true
                    val chargeableSec = rawSec - graceSec
                    chargeableMins = ceil(chargeableSec.toDouble() / 60.0).toInt()
                    val intervalSec = intervalMinutes * 60L
                    val intervals = ceil(chargeableSec.toDouble() / intervalSec.toDouble()).toLong()
                    val rateBD = BigDecimal.valueOf(penaltyRate).setScale(2, RoundingMode.HALF_UP)
                    overFeeBD = rateBD.multiply(BigDecimal.valueOf(intervals)).setScale(2, RoundingMode.HALF_UP)
                    graceAppliedMins = graceMinutes
                }
            }
        }

        val (baseFeeBD, totalEstimateBD) = computeFinancialEstimates(
            session = session,
            bookedHoursBD = bookedHoursBD,
            overstayFeeBD = overFeeBD,
            paymentState = _uiState.value.paymentVerificationState,
            verifiedRecord = _uiState.value.verifiedPaymentRecord
        )

        _uiState.update {
            it.copy(
                elapsedSeconds = elapsedSec,
                bookedDurationSeconds = bookedDurationSec,
                bookedDurationHours = bookedHoursBD.toDouble(),
                remainingSeconds = remSec,
                isLateDeparture = isLate,
                isWithinGrace = isGrace,
                isOverstay = isOver,
                graceRemainingSeconds = graceRemSec,
                liveOverstayRawMinutes = rawOverMins,
                liveGracePeriodAppliedMinutes = graceAppliedMins,
                liveChargeableOverstayMinutes = chargeableMins,
                overstayFeeEstimate = overFeeBD.toDouble(),
                baseFeeEstimate = baseFeeBD?.toDouble(),
                totalEstimatedDue = totalEstimateBD.toDouble()
            )
        }
    }

    private fun recomputeFinancialEstimates() {
        val state = _uiState.value
        val session = state.activeSession ?: return
        val bookedHoursBD = BigDecimal.valueOf(state.bookedDurationHours).setScale(2, RoundingMode.HALF_UP)
        val overFeeBD = BigDecimal.valueOf(state.overstayFeeEstimate).setScale(2, RoundingMode.HALF_UP)
        val (baseFeeBD, totalEstimateBD) = computeFinancialEstimates(
            session = session,
            bookedHoursBD = bookedHoursBD,
            overstayFeeBD = overFeeBD,
            paymentState = state.paymentVerificationState,
            verifiedRecord = state.verifiedPaymentRecord
        )
        _uiState.update {
            it.copy(
                baseFeeEstimate = baseFeeBD?.toDouble(),
                totalEstimatedDue = totalEstimateBD.toDouble()
            )
        }
    }

    private fun computeFinancialEstimates(
        session: ActiveSessionDetail,
        bookedHoursBD: BigDecimal,
        overstayFeeBD: BigDecimal,
        paymentState: PaymentVerificationState,
        verifiedRecord: PaymentRecord?
    ): Pair<BigDecimal?, BigDecimal> {
        val baseFeeBD: BigDecimal? = when {
            verifiedRecord != null && verifiedRecord.amount > 0.0 ->
                BigDecimal.valueOf(verifiedRecord.amount).setScale(2, RoundingMode.HALF_UP)
            bookedHoursBD > BigDecimal.ZERO && session.baseHourlyRate > 0.0 ->
                BigDecimal.valueOf(session.baseHourlyRate).multiply(bookedHoursBD).setScale(2, RoundingMode.HALF_UP)
            session.totalFee > 0.0 ->
                BigDecimal.valueOf(session.totalFee).setScale(2, RoundingMode.HALF_UP)
            else -> null
        }

        val totalEstimateBD = if (paymentState == PaymentVerificationState.VERIFIED_PAID) {
            overstayFeeBD
        } else {
            (baseFeeBD ?: BigDecimal.ZERO).add(overstayFeeBD).setScale(2, RoundingMode.HALF_UP)
        }

        return Pair(baseFeeBD, totalEstimateBD)
    }

    private fun startPeriodicResync() {
        resyncJob?.cancel()
        resyncJob = viewModelScope.launch {
            while (isActive) {
                delay(30000L)
                if (_uiState.value.activeSession != null || _uiState.value.isOffline) {
                    refreshActiveSessionInternal()
                }
            }
        }
    }

    private fun observeWebSocketEvents() {
        viewModelScope.launch {
            repository.webSocketEvents.collect { event ->
                if (!repository.isLoggedIn() || repository.currentUser.value?.id != boundUserId) {
                    return@collect
                }
                val typeUpper = (event.type ?: event.eventType ?: "").uppercase()
                if (typeUpper in listOf("CHECK_IN_SUCCESS", "CHECK_OUT_SUCCESS", "STATUS_UPDATE", "SESSION_UPDATED")) {
                    refreshActiveSessionInternal()
                    loadSessionHistory()
                }
            }
        }
    }

    private fun observeConnectionReconnect() {
        viewModelScope.launch {
            repository.connectionStatus.collect { status ->
                val wasDisconnected = lastObservedConnectionStatus != ConnectionStatus.CONNECTED
                lastObservedConnectionStatus = status
                if (wasDisconnected && status == ConnectionStatus.CONNECTED) {
                    refreshActiveSessionInternal()
                }
            }
        }
    }

    internal fun parseIsoToEpochMillis(iso: String?): Long? {
        if (iso.isNullOrBlank()) return null
        val trimmed = iso.trim()
        return runCatching { Instant.parse(trimmed).toEpochMilli() }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(trimmed).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching {
                val normalized = trimmed.replace(' ', 'T')
                LocalDateTime.parse(normalized, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                    .toInstant(ZoneOffset.UTC)
                    .toEpochMilli()
            }.getOrNull()
    }

    @androidx.annotation.VisibleForTesting
    internal fun stopTimersForTesting() {
        timerJob?.cancel()
        resyncJob?.cancel()
    }

    override fun onCleared() {
        super.onCleared()
        timerJob?.cancel()
        resyncJob?.cancel()
    }
}
