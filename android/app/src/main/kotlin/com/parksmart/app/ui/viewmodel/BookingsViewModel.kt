package com.parksmart.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.parksmart.app.data.model.Booking
import com.parksmart.app.data.model.PaymentRecord
import com.parksmart.app.data.repository.ApiException
import com.parksmart.app.data.repository.ParkSmartRepository
import com.parksmart.app.data.repository.ReservationTimeoutException
import com.parksmart.app.notifications.NotificationScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class BookingsUiState(
    val isLoading: Boolean = false,
    val cancellingReservationId: Int? = null,
    val activeBookings: List<Booking> = emptyList(),
    val pendingHolds: List<Booking> = emptyList(),
    val pastBookings: List<Booking> = emptyList(),
    val verifiedPaymentsByReservationId: Map<Int, PaymentRecord> = emptyMap(),
    val selectedTab: String = "active", // "active", "holds", "history"
    val errorMessage: String? = null,
    val actionSuccessMessage: String? = null,
    val isLiveBackendData: Boolean = false
)

class BookingsViewModel(
    private val repository: ParkSmartRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(BookingsUiState())
    val uiState: StateFlow<BookingsUiState> = _uiState.asStateFlow()

    init {
        loadBookings()
    }

    fun loadBookings(preserveMessages: Boolean = false) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    errorMessage = if (preserveMessages) it.errorMessage else null
                )
            }
            val result = repository.getMyReservations()
            result.fold(
                onSuccess = { allBookings ->
                    val paymentMap = fetchVerifiedPaymentMap()
                    applyBookingsPartition(allBookings, paymentMap, preserveError = preserveMessages)
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = error.message,
                            isLiveBackendData = false
                        )
                    }
                }
            )
        }
    }

    fun cancelHold(reservationId: Int, onComplete: ((Boolean) -> Unit)? = null) {
        if (_uiState.value.cancellingReservationId != null) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    cancellingReservationId = reservationId,
                    errorMessage = null,
                    actionSuccessMessage = null
                )
            }
            val result = repository.cancelReservation(reservationId)
            result.fold(
                onSuccess = { cancelled ->
                    NotificationScheduler.getInstance(repository.appContext).cancelBookingReminders(reservationId)
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            cancellingReservationId = null,
                            actionSuccessMessage = "Hold cancelled (${cancelled.reservationCode}). Bay ${cancelled.slotCode} has been released."
                        )
                    }
                    loadBookings(preserveMessages = true)
                    onComplete?.invoke(true)
                },
                onFailure = { err ->
                    when (err) {
                        is ReservationTimeoutException -> {
                            reconcileAfterCancellationTimeout(reservationId, onComplete)
                        }
                        is ApiException -> {
                            _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    cancellingReservationId = null,
                                    errorMessage = err.message ?: "Cancellation declined (${err.code})"
                                )
                            }
                            // Reconcile list so stale holds or conflicting status refresh cleanly
                            loadBookings(preserveMessages = true)
                            onComplete?.invoke(false)
                        }
                        else -> {
                            _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    cancellingReservationId = null,
                                    errorMessage = err.message ?: "Failed to cancel hold"
                                )
                            }
                            onComplete?.invoke(false)
                        }
                    }
                }
            )
        }
    }

    private suspend fun reconcileAfterCancellationTimeout(
        reservationId: Int,
        onComplete: ((Boolean) -> Unit)?
    ) {
        val syncResult = repository.getMyReservations()
        syncResult.fold(
            onSuccess = { allBookings ->
                val paymentMap = fetchVerifiedPaymentMap()
                val cancelledTarget = allBookings.find { it.id == reservationId && it.effectiveStatus == "CANCELLED" }
                val cancelledOnServer = cancelledTarget != null
                if (cancelledOnServer) {
                    NotificationScheduler.getInstance(repository.appContext).cancelBookingReminders(reservationId)
                }
                applyBookingsPartition(allBookings, paymentMap)
                _uiState.update {
                    it.copy(
                        cancellingReservationId = null,
                        actionSuccessMessage = if (cancelledTarget != null) {
                            "Hold cancellation confirmed on reconnect (${cancelledTarget.reservationCode}). Bay ${cancelledTarget.slotCode} is released."
                        } else null,
                        errorMessage = if (!cancelledOnServer) {
                            "Cancellation timed out. Refreshed your reservations from server without sending a duplicate cancel request."
                        } else null
                    )
                }
                onComplete?.invoke(cancelledOnServer)
            },
            onFailure = {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        cancellingReservationId = null,
                        errorMessage = "Cancellation timed out and status could not be confirmed yet. Tap Refresh to verify."
                    )
                }
                onComplete?.invoke(false)
            }
        )
    }

    private suspend fun fetchVerifiedPaymentMap(): Map<Int, PaymentRecord> {
        val ledgerResult = repository.getPaymentHistory()
        val records = ledgerResult.getOrNull() ?: return _uiState.value.verifiedPaymentsByReservationId
        return records
            .filter {
                it.reservationId != null &&
                    it.status.equals("SUCCESS", ignoreCase = true) &&
                    it.paymentReference.isNotBlank()
            }
            .associateBy { it.reservationId!! }
    }

    private fun applyBookingsPartition(
        allBookings: List<Booking>,
        verifiedPayments: Map<Int, PaymentRecord>,
        preserveError: Boolean = false
    ) {
        val active = allBookings.filter { it.effectiveStatus in listOf("CONFIRMED", "CHECKED_IN") }
        val holds = allBookings.filter { it.effectiveStatus in listOf("PENDING_PAYMENT", "PENDING") }
        val past = allBookings.filter {
            it.effectiveStatus !in listOf("CONFIRMED", "CHECKED_IN", "PENDING_PAYMENT", "PENDING")
        }

        // Reconcile reminders for all reservations: cancels stale/expired/completed, schedules active holds
        val currentUserId = repository.currentUser.value?.id
        if (currentUserId != null) {
            val scheduler = NotificationScheduler.getInstance(repository.appContext)
            scheduler.reconcileReservations(allBookings, currentUserId)
        }

        _uiState.update {
            it.copy(
                isLoading = false,
                activeBookings = active,
                pendingHolds = holds,
                pastBookings = past,
                verifiedPaymentsByReservationId = verifiedPayments,
                isLiveBackendData = true,
                errorMessage = if (preserveError) it.errorMessage else null
            )
        }
    }

    fun clearMessages() {
        _uiState.update { it.copy(errorMessage = null, actionSuccessMessage = null) }
    }

    fun selectTab(tab: String) {
        _uiState.update { it.copy(selectedTab = tab) }
    }
}
