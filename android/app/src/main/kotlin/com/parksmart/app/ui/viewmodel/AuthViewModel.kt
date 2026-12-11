package com.parksmart.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.parksmart.app.BuildConfig
import com.parksmart.app.data.remote.dto.UserResponseDto
import com.parksmart.app.data.repository.ParkSmartRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AuthUiState(
    val emailInput: String = "",
    val passwordInput: String = "",
    val fullNameInput: String = "",
    val phoneInput: String = "",
    val confirmPasswordInput: String = "",
    val licensePlateInput: String = "",
    val isPasswordVisible: Boolean = false,
    val isConfirmPasswordVisible: Boolean = false,
    val emailError: String? = null,
    val passwordError: String? = null,
    val fullNameError: String? = null,
    val confirmPasswordError: String? = null,
    val phoneError: String? = null,
    val generalErrorMessage: String? = null,
    val sessionExpiredNotice: String? = null,
    val isRegisterMode: Boolean = false,
    val isLoading: Boolean = false,
    val isAuthenticated: Boolean = false,
    val authenticatedUser: UserResponseDto? = null
)

class AuthViewModel(
    private val repository: ParkSmartRepository,
    private val allowDemoAutofill: Boolean = BuildConfig.DEBUG
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        AuthUiState(
            isAuthenticated = repository.isLoggedIn(),
            authenticatedUser = if (repository.isLoggedIn()) repository.currentUser.value else null
        )
    )
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    private val emailRegex = Regex("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")

    init {
        viewModelScope.launch {
            repository.tokenState.collect { token ->
                val loggedIn = !token.isNullOrBlank()
                val user = if (loggedIn) repository.currentUser.value else null
                _uiState.update { it.copy(isAuthenticated = loggedIn, authenticatedUser = user) }
            }
        }
        viewModelScope.launch {
            repository.currentUser.collect { user ->
                val loggedIn = repository.isLoggedIn() && user != null
                _uiState.update { it.copy(authenticatedUser = if (loggedIn) user else null) }
            }
        }
    }

    fun resetAuth() {
        _uiState.update {
            it.copy(
                isAuthenticated = false,
                authenticatedUser = null,
                isLoading = false,
                generalErrorMessage = null,
                sessionExpiredNotice = null
            )
        }
    }

    fun setSessionExpiredNotice(message: String?) {
        if (!message.isNullOrBlank()) {
            _uiState.update { it.copy(sessionExpiredNotice = message) }
        }
    }

    fun onEmailChanged(email: String) {
        _uiState.update {
            it.copy(
                emailInput = email,
                emailError = null,
                generalErrorMessage = null
            )
        }
    }

    fun onPasswordChanged(password: String) {
        _uiState.update {
            it.copy(
                passwordInput = password,
                passwordError = null,
                generalErrorMessage = null
            )
        }
    }

    fun onFullNameChanged(name: String) {
        _uiState.update {
            it.copy(
                fullNameInput = name,
                fullNameError = null,
                generalErrorMessage = null
            )
        }
    }

    fun onPhoneChanged(phone: String) {
        _uiState.update {
            it.copy(
                phoneInput = phone,
                phoneError = null,
                generalErrorMessage = null
            )
        }
    }

    fun onConfirmPasswordChanged(confirm: String) {
        _uiState.update {
            it.copy(
                confirmPasswordInput = confirm,
                confirmPasswordError = null,
                generalErrorMessage = null
            )
        }
    }

    fun onLicensePlateChanged(plate: String) {
        _uiState.update {
            it.copy(
                licensePlateInput = plate,
                generalErrorMessage = null
            )
        }
    }

    fun togglePasswordVisibility() {
        _uiState.update { it.copy(isPasswordVisible = !it.isPasswordVisible) }
    }

    fun toggleConfirmPasswordVisibility() {
        _uiState.update { it.copy(isConfirmPasswordVisible = !it.isConfirmPasswordVisible) }
    }

    fun toggleAuthMode() {
        _uiState.update {
            it.copy(
                isRegisterMode = !it.isRegisterMode,
                emailError = null,
                passwordError = null,
                fullNameError = null,
                confirmPasswordError = null,
                phoneError = null,
                generalErrorMessage = null
            )
        }
    }

    fun setQuickFillDemoCredentials() {
        if (!BuildConfig.DEBUG || !allowDemoAutofill) return
        _uiState.update {
            it.copy(
                emailInput = "demo@parksmart.com",
                passwordInput = "password123",
                fullNameInput = "Rahul Sharma",
                phoneInput = "+91 98765 43210",
                confirmPasswordInput = "password123",
                licensePlateInput = "KA-03-MH-4921",
                emailError = null,
                passwordError = null,
                fullNameError = null,
                confirmPasswordError = null,
                phoneError = null,
                generalErrorMessage = null
            )
        }
    }

    fun setQuickFillCustomer2Credentials() {
        if (!BuildConfig.DEBUG || !allowDemoAutofill) return
        _uiState.update {
            it.copy(
                emailInput = "customer2@parksmart.com",
                passwordInput = "password123",
                fullNameInput = "Priya Nair",
                phoneInput = "+91 99887 76655",
                confirmPasswordInput = "password123",
                licensePlateInput = "KA-05-MN-9999",
                emailError = null,
                passwordError = null,
                fullNameError = null,
                confirmPasswordError = null,
                phoneError = null,
                generalErrorMessage = null
            )
        }
    }

    fun setQuickFillAdminCredentials() {
        if (!BuildConfig.DEBUG || !allowDemoAutofill) return
        _uiState.update {
            it.copy(
                isRegisterMode = false,
                emailInput = "admin@parksmart.com",
                passwordInput = "admin123",
                emailError = null,
                passwordError = null,
                generalErrorMessage = null
            )
        }
    }

    fun validateInputs(): Boolean {
        val current = _uiState.value
        var isValid = true

        val emailTrimmed = current.emailInput.trim()
        val emailErr = when {
            emailTrimmed.isBlank() -> {
                isValid = false
                "Email address is required"
            }
            !emailRegex.matches(emailTrimmed) -> {
                isValid = false
                "Please enter a valid email address"
            }
            else -> null
        }

        val passErr = when {
            current.passwordInput.isBlank() -> {
                isValid = false
                "Password is required"
            }
            current.passwordInput.length < 6 -> {
                isValid = false
                "Password must be at least 6 characters"
            }
            else -> null
        }

        var nameErr: String? = null
        var confirmErr: String? = null
        var phoneErr: String? = null

        if (current.isRegisterMode) {
            if (current.fullNameInput.trim().length < 2) {
                isValid = false
                nameErr = "Full name must be at least 2 characters"
            }

            if (current.confirmPasswordInput != current.passwordInput) {
                isValid = false
                confirmErr = "Passwords do not match"
            }

            val phoneTrimmed = current.phoneInput.trim()
            if (phoneTrimmed.isNotBlank()) {
                val digitsOnly = phoneTrimmed.filter { it.isDigit() }
                if (digitsOnly.length < 10) {
                    isValid = false
                    phoneErr = "Phone number must contain at least 10 digits"
                }
            }
        }

        _uiState.update {
            it.copy(
                emailError = emailErr,
                passwordError = passErr,
                fullNameError = nameErr,
                confirmPasswordError = confirmErr,
                phoneError = phoneErr
            )
        }

        return isValid
    }

    fun submit() {
        // Prevent duplicate concurrent submission
        if (_uiState.value.isLoading) return

        // Validate client-side before dispatching network request
        if (!validateInputs()) return

        _uiState.update {
            it.copy(
                isLoading = true,
                generalErrorMessage = null,
                sessionExpiredNotice = null
            )
        }

        viewModelScope.launch {
            val currentState = _uiState.value
            if (currentState.isRegisterMode) {
                val res = repository.register(
                    email = currentState.emailInput.trim(),
                    password = currentState.passwordInput,
                    fullName = currentState.fullNameInput.trim(),
                    phone = currentState.phoneInput.trim().ifBlank { null },
                    licensePlate = currentState.licensePlateInput.trim().ifBlank { null }
                )
                res.fold(
                    onSuccess = { user ->
                        _uiState.update { it.copy(isLoading = false, isAuthenticated = true, authenticatedUser = user) }
                    },
                    onFailure = { error ->
                        val msg = formatAuthError(error.message)
                        _uiState.update { it.copy(isLoading = false, generalErrorMessage = msg) }
                    }
                )
            } else {
                val res = repository.login(
                    email = currentState.emailInput.trim(),
                    password = currentState.passwordInput
                )
                res.fold(
                    onSuccess = { user ->
                        _uiState.update { it.copy(isLoading = false, isAuthenticated = true, authenticatedUser = user) }
                    },
                    onFailure = { error ->
                        val msg = formatAuthError(error.message)
                        _uiState.update { it.copy(isLoading = false, generalErrorMessage = msg) }
                    }
                )
            }
        }
    }

    private fun formatAuthError(rawMsg: String?): String {
        if (rawMsg.isNullOrBlank()) return "Authentication failed. Please try again."
        return when {
            rawMsg.contains("401", ignoreCase = true) || rawMsg.contains("Incorrect email or password", ignoreCase = true) ->
                "Incorrect email or password. Please verify your credentials."
            rawMsg.contains("409", ignoreCase = true) || rawMsg.contains("already exists", ignoreCase = true) ->
                "An account with this email address already exists. Please sign in."
            rawMsg.contains("Failed to connect", ignoreCase = true) || rawMsg.contains("timeout", ignoreCase = true) || rawMsg.contains("Network", ignoreCase = true) ->
                "Unable to connect to mobility server. Please verify your network connection."
            else -> rawMsg
        }
    }
}
