package com.parksmart.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.parksmart.app.data.model.PaymentRecord
import com.parksmart.app.data.repository.ParkSmartRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class PaymentLedgerFilter(val label: String) {
    ALL("All"),
    PAID("Paid"),
    PENDING("Pending"),
    FAILED("Failed")
}

data class PaymentHistoryUiState(
    val isLoading: Boolean = false,
    val records: List<PaymentRecord> = emptyList(),
    val selectedFilter: PaymentLedgerFilter = PaymentLedgerFilter.ALL,
    val errorMessage: String? = null,
    val isLiveBackendData: Boolean = false,
    val ownerUserId: Int? = null
) {
    val filteredRecords: List<PaymentRecord>
        get() = when (selectedFilter) {
            PaymentLedgerFilter.ALL -> records
            PaymentLedgerFilter.PAID -> records.filter { it.isSettledPaid }
            PaymentLedgerFilter.PENDING -> records.filter { it.isPendingSettlement }
            PaymentLedgerFilter.FAILED -> records.filter { it.isFailedSettlement }
        }
}

val PaymentRecord.normalizedLedgerStatus: String
    get() = status.trim().uppercase()

val PaymentRecord.isSettledPaid: Boolean
    get() = normalizedLedgerStatus in setOf("SUCCESS", "PAID") && paymentReference.isNotBlank()

val PaymentRecord.isPendingSettlement: Boolean
    get() = normalizedLedgerStatus in setOf("PENDING", "INITIATING", "CREATED", "UNRESOLVED_TIMEOUT")

val PaymentRecord.isFailedSettlement: Boolean
    get() = !isSettledPaid && !isPendingSettlement

class PaymentHistoryViewModel(
    private val repository: ParkSmartRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        PaymentHistoryUiState(ownerUserId = repository.currentUser.value?.id)
    )
    val uiState: StateFlow<PaymentHistoryUiState> = _uiState.asStateFlow()

    init {
        loadPaymentHistory()
        observeAccountSwitch()
    }

    private fun observeAccountSwitch() {
        viewModelScope.launch {
            repository.currentUser.collect { user ->
                val incomingId = user?.id
                if (incomingId != _uiState.value.ownerUserId) {
                    _uiState.update {
                        PaymentHistoryUiState(ownerUserId = incomingId)
                    }
                    if (incomingId != null) {
                        loadPaymentHistory()
                    }
                }
            }
        }
    }

    fun selectFilter(filter: PaymentLedgerFilter) {
        _uiState.update { it.copy(selectedFilter = filter) }
    }

    fun loadPaymentHistory() {
        if (!repository.isLoggedIn()) {
            _uiState.update {
                it.copy(
                    isLoading = false,
                    records = emptyList(),
                    isLiveBackendData = false,
                    errorMessage = "Please sign in to view your payment ledger."
                )
            }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            val result = repository.getPaymentHistory()
            result.fold(
                onSuccess = { items ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            records = items,
                            errorMessage = null,
                            isLiveBackendData = true,
                            ownerUserId = repository.currentUser.value?.id
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = err.message ?: "Unable to fetch payment history.",
                            isLiveBackendData = false
                        )
                    }
                }
            )
        }
    }
}
