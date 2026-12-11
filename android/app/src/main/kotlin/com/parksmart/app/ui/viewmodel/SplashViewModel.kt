package com.parksmart.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.parksmart.app.data.remote.dto.UserResponseDto
import com.parksmart.app.data.repository.ParkSmartRepository
import com.parksmart.app.data.repository.SessionRestoreResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface SplashUiState {
    data object Checking : SplashUiState
    data class ValidSession(val user: UserResponseDto) : SplashUiState
    data object NoSession : SplashUiState
    data class ExpiredSession(val message: String) : SplashUiState
    data class NetworkUnavailable(val message: String, val cachedUser: UserResponseDto?) : SplashUiState
}

class SplashViewModel(
    private val repository: ParkSmartRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow<SplashUiState>(SplashUiState.Checking)
    val uiState: StateFlow<SplashUiState> = _uiState.asStateFlow()

    init {
        checkSession()
    }

    fun checkSession() {
        viewModelScope.launch {
            _uiState.value = SplashUiState.Checking
            // Restrained 350ms delay for brand impression without artificial delay
            delay(350)
            when (val outcome = repository.validateAndRestoreSession()) {
                is SessionRestoreResult.Success -> {
                    _uiState.value = SplashUiState.ValidSession(outcome.user)
                }
                is SessionRestoreResult.NoSession -> {
                    _uiState.value = SplashUiState.NoSession
                }
                is SessionRestoreResult.Expired -> {
                    _uiState.value = SplashUiState.ExpiredSession(outcome.message)
                }
                is SessionRestoreResult.NetworkError -> {
                    _uiState.value = SplashUiState.NetworkUnavailable(outcome.error, outcome.cachedUser)
                }
            }
        }
    }

    fun continueOffline() {
        val current = _uiState.value
        if (current is SplashUiState.NetworkUnavailable && current.cachedUser != null) {
            repository.activateWebSocketSession()
            _uiState.value = SplashUiState.ValidSession(current.cachedUser)
        } else {
            _uiState.value = SplashUiState.NoSession
        }
    }
}
