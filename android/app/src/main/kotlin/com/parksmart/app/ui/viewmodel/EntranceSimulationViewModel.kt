package com.parksmart.app.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.parksmart.app.BuildConfig
import com.parksmart.app.data.model.CheckInResult
import com.parksmart.app.data.model.EntranceValidationResult
import com.parksmart.app.data.repository.ParkSmartRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class BarrierVisualState {
    CLOSED,
    VALIDATING,
    ACCESS_GRANTED,
    OPENING,
    OPEN,
    CLOSING,
    REJECTED
}

data class EntranceSimulationUiState(
    val qrTokenInput: String = "",
    val gateId: String = "MAIN_GATE_01",
    val barrierState: BarrierVisualState = BarrierVisualState.CLOSED,
    val isLoading: Boolean = false,
    val result: EntranceValidationResult? = null,
    val checkInResult: CheckInResult? = null,
    val errorMessage: String? = null,
    val recentScans: List<EntranceValidationResult> = emptyList()
)

class EntranceSimulationViewModel(
    private val repository: ParkSmartRepository,
    private val allowDebugPresets: Boolean = BuildConfig.DEBUG
) : ViewModel() {

    private val _uiState = MutableStateFlow(EntranceSimulationUiState())
    val uiState: StateFlow<EntranceSimulationUiState> = _uiState.asStateFlow()

    private var animationJob: Job? = null

    fun initializeToken(token: String?) {
        if (!token.isNullOrBlank() && _uiState.value.qrTokenInput.isBlank()) {
            _uiState.update { it.copy(qrTokenInput = token.trim()) }
        }
    }

    fun onTokenChange(newToken: String) {
        _uiState.update { it.copy(qrTokenInput = newToken, errorMessage = null) }
    }

    fun selectPreset(token: String) {
        if (!BuildConfig.DEBUG || !allowDebugPresets) return
        animationJob?.cancel()
        _uiState.update {
            it.copy(
                qrTokenInput = token,
                barrierState = BarrierVisualState.CLOSED,
                errorMessage = null
            )
        }
    }

    fun validateEntrance(tokenOverride: String? = null) {
        if (_uiState.value.isLoading) return
        val token = (tokenOverride ?: _uiState.value.qrTokenInput).trim()
        if (token.isBlank()) {
            _uiState.update {
                it.copy(
                    errorMessage = "Please enter or scan a FastPass QR token.",
                    barrierState = BarrierVisualState.REJECTED
                )
            }
            return
        }

        animationJob?.cancel()
        animationJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    barrierState = BarrierVisualState.VALIDATING,
                    errorMessage = null,
                    result = null
                )
            }

            // Brief validation scan pause for visual realism
            delay(500)

            val res = repository.validateEntranceQr(
                qrToken = token,
                gateId = _uiState.value.gateId
            )

            res.fold(
                onSuccess = { validationResult ->
                    _uiState.update { state ->
                        state.copy(
                            isLoading = false,
                            result = validationResult,
                            errorMessage = null,
                            recentScans = (listOf(validationResult) + state.recentScans).take(5)
                        )
                    }

                    if (validationResult.authorized && validationResult.barrierAction == "OPEN") {
                        // Authorized transition sequence
                        _uiState.update { it.copy(barrierState = BarrierVisualState.ACCESS_GRANTED) }
                        delay(600)
                        _uiState.update { it.copy(barrierState = BarrierVisualState.OPENING) }
                        delay(800)
                        _uiState.update { it.copy(barrierState = BarrierVisualState.OPEN) }

                        // Authoritative check-in completion: confirms entrance & creates active session
                        val checkInRes = repository.checkIn(qrToken = token, gateId = _uiState.value.gateId)
                        checkInRes.fold(
                            onSuccess = { ci ->
                                Log.i("EntranceSimulationVM", "Active session created: ${ci.sessionCode}")
                                _uiState.update { it.copy(checkInResult = ci) }
                            },
                            onFailure = { err ->
                                Log.w("EntranceSimulationVM", "Check-in notice: ${err.message}")
                                _uiState.update { it.copy(errorMessage = err.message ?: "Gate check-in could not be finalized.") }
                            }
                        )

                        delay(3500)
                        _uiState.update { it.copy(barrierState = BarrierVisualState.CLOSING) }
                        delay(800)
                        _uiState.update { it.copy(barrierState = BarrierVisualState.CLOSED) }
                    } else {
                        // Access denied transition
                        _uiState.update { it.copy(barrierState = BarrierVisualState.REJECTED) }
                    }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            barrierState = BarrierVisualState.REJECTED,
                            errorMessage = error.message ?: "Failed to validate FastPass QR"
                        )
                    }
                }
            )
        }
    }

    fun resetBarrier() {
        animationJob?.cancel()
        _uiState.update {
            it.copy(
                barrierState = BarrierVisualState.CLOSED,
                isLoading = false,
                errorMessage = null
            )
        }
    }
}
