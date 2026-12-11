package com.parksmart.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.parksmart.app.data.model.UserProfile
import com.parksmart.app.data.repository.ParkSmartRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ProfileUiState(
    val isLoading: Boolean = false,
    val isUpdating: Boolean = false,
    val profile: UserProfile? = null,
    val errorMessage: String? = null,
    val updateSuccessMessage: String? = null,
    val isLiveBackendData: Boolean = false,
    val ownerUserId: Int? = null
)

class ProfileViewModel(
    private val repository: ParkSmartRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        ProfileUiState(ownerUserId = repository.currentUser.value?.id)
    )
    val uiState: StateFlow<ProfileUiState> = _uiState.asStateFlow()

    init {
        loadProfile()
        observeAccountSwitch()
    }

    private fun observeAccountSwitch() {
        viewModelScope.launch {
            repository.currentUser.collect { user ->
                val newId = user?.id
                if (newId != _uiState.value.ownerUserId) {
                    _uiState.update {
                        ProfileUiState(ownerUserId = newId)
                    }
                    if (newId != null) {
                        loadProfile()
                    }
                }
            }
        }
    }

    fun loadProfile() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            val result = repository.getUserProfile()
            result.fold(
                onSuccess = { profile ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            profile = profile,
                            isLiveBackendData = true,
                            errorMessage = null,
                            ownerUserId = profile.id
                        )
                    }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = error.message ?: "Failed to load profile",
                            isLiveBackendData = false
                        )
                    }
                }
            )
        }
    }

    fun updateProfile(
        fullName: String,
        phone: String?,
        onComplete: ((Boolean) -> Unit)? = null
    ) {
        if (_uiState.value.isUpdating) return
        val trimmedName = fullName.trim()
        val trimmedPhone = phone?.trim()?.takeIf { it.isNotBlank() }

        val (nameErr, phoneErr) = validateProfileInput(trimmedName, trimmedPhone)
        val firstErr = nameErr ?: phoneErr
        if (firstErr != null) {
            _uiState.update { it.copy(errorMessage = firstErr) }
            onComplete?.invoke(false)
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isUpdating = true, errorMessage = null, updateSuccessMessage = null) }
            val result = repository.updateProfile(trimmedName, trimmedPhone ?: "")
            result.fold(
                onSuccess = { updatedProfile ->
                    _uiState.update {
                        it.copy(
                            isUpdating = false,
                            profile = updatedProfile,
                            updateSuccessMessage = "Profile updated successfully",
                            errorMessage = null,
                            ownerUserId = updatedProfile.id
                        )
                    }
                    onComplete?.invoke(true)
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isUpdating = false,
                            errorMessage = err.message ?: "Failed to update profile"
                        )
                    }
                    onComplete?.invoke(false)
                }
            )
        }
    }

    fun clearMessages() {
        _uiState.update { it.copy(errorMessage = null, updateSuccessMessage = null) }
    }

    fun logout() {
        repository.logout()
    }

    companion object {
        private val PHONE_PATTERN = Regex("^\\+?[0-9\\s\\-()]{7,20}$")

        fun validateProfileInput(fullName: String, phone: String?): Pair<String?, String?> {
            val trimmed = fullName.trim()
            val nameErr = when {
                trimmed.length < 2 -> "Full name must be at least 2 characters"
                trimmed.length > 100 -> "Full name cannot exceed 100 characters"
                else -> null
            }

            val cleanPhone = phone?.trim().orEmpty()
            val phoneErr = if (cleanPhone.isNotEmpty()) {
                val digitsCount = cleanPhone.count { it.isDigit() }
                if (cleanPhone.length > 20 || digitsCount < 7 || !PHONE_PATTERN.matches(cleanPhone)) {
                    "Enter a valid phone number (7–15 digits)"
                } else null
            } else null

            return Pair(nameErr, phoneErr)
        }
    }
}
