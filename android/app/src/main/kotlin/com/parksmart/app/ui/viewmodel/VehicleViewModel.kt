package com.parksmart.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.parksmart.app.data.model.Vehicle
import com.parksmart.app.data.repository.ParkSmartRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class VehicleUiState(
    val isLoading: Boolean = false,
    val isSubmitting: Boolean = false,
    val vehicles: List<Vehicle> = emptyList(),
    val errorMessage: String? = null,
    val successMessage: String? = null,
    val ownerUserId: Int? = null
)

class VehicleViewModel(
    private val repository: ParkSmartRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        VehicleUiState(ownerUserId = repository.currentUser.value?.id)
    )
    val uiState: StateFlow<VehicleUiState> = _uiState.asStateFlow()

    init {
        loadVehicles()
        observeAccountSwitch()
    }

    private fun observeAccountSwitch() {
        viewModelScope.launch {
            repository.currentUser.collect { user ->
                val newId = user?.id
                if (newId != _uiState.value.ownerUserId) {
                    _uiState.update {
                        VehicleUiState(ownerUserId = newId)
                    }
                    if (newId != null) {
                        loadVehicles()
                    }
                }
            }
        }
    }

    fun loadVehicles() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            val result = repository.getMyVehicles()
            result.fold(
                onSuccess = { list ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            vehicles = list,
                            errorMessage = null,
                            ownerUserId = repository.currentUser.value?.id
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = err.message ?: "Failed to load vehicles"
                        )
                    }
                }
            )
        }
    }

    fun addVehicle(
        licensePlate: String,
        vehicleType: String,
        make: String?,
        model: String?,
        color: String?,
        isDefault: Boolean,
        onComplete: ((Boolean) -> Unit)? = null
    ) {
        if (_uiState.value.isSubmitting) return
        val normalizedPlate = normalizeRegistrationPlate(licensePlate)
        val validationError = validateRegistrationPlate(normalizedPlate)
        if (validationError != null) {
            _uiState.update { it.copy(errorMessage = validationError) }
            onComplete?.invoke(false)
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isSubmitting = true, errorMessage = null, successMessage = null) }
            val result = repository.addVehicle(
                licensePlate = normalizedPlate,
                vehicleType = vehicleType.trim().lowercase(),
                make = make?.trim()?.ifBlank { null },
                model = model?.trim()?.ifBlank { null },
                color = color?.trim()?.ifBlank { null },
                isDefault = isDefault
            )
            result.fold(
                onSuccess = { newVeh ->
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            successMessage = "Vehicle ${newVeh.licensePlate} registered"
                        )
                    }
                    loadVehicles()
                    onComplete?.invoke(true)
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            errorMessage = err.message ?: "Failed to add vehicle"
                        )
                    }
                    onComplete?.invoke(false)
                }
            )
        }
    }

    fun updateVehicle(
        vehicleId: Int,
        vehicleType: String?,
        make: String?,
        model: String?,
        color: String?,
        isDefault: Boolean?,
        onComplete: ((Boolean) -> Unit)? = null
    ) {
        if (_uiState.value.isSubmitting) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSubmitting = true, errorMessage = null, successMessage = null) }
            val result = repository.updateVehicle(
                vehicleId = vehicleId,
                vehicleType = vehicleType?.trim()?.lowercase(),
                make = make?.trim(),
                model = model?.trim(),
                color = color?.trim(),
                isDefault = isDefault
            )
            result.fold(
                onSuccess = { updated ->
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            successMessage = if (isDefault == true) {
                                "${updated.licensePlate} set as default vehicle"
                            } else {
                                "Vehicle ${updated.licensePlate} updated"
                            }
                        )
                    }
                    loadVehicles()
                    onComplete?.invoke(true)
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            errorMessage = err.message ?: "Failed to update vehicle"
                        )
                    }
                    onComplete?.invoke(false)
                }
            )
        }
    }

    fun deleteVehicle(vehicleId: Int, onComplete: ((Boolean) -> Unit)? = null) {
        if (_uiState.value.isSubmitting) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSubmitting = true, errorMessage = null, successMessage = null) }
            val result = repository.deleteVehicle(vehicleId)
            result.fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            successMessage = "Vehicle removed from your fleet"
                        )
                    }
                    loadVehicles()
                    onComplete?.invoke(true)
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            errorMessage = err.message ?: "Failed to delete vehicle"
                        )
                    }
                    onComplete?.invoke(false)
                }
            )
        }
    }

    fun setDefault(vehicle: Vehicle) {
        updateVehicle(
            vehicleId = vehicle.id,
            vehicleType = vehicle.type,
            make = vehicle.make,
            model = vehicle.modelName ?: "",
            color = vehicle.color,
            isDefault = true
        )
    }

    fun clearMessages() {
        _uiState.update { it.copy(errorMessage = null, successMessage = null) }
    }

    companion object {
        private val ALLOWED_CHARS = Regex("[^A-Z0-9-]")
        private val MULTI_DASH = Regex("-{2,}")

        fun normalizeRegistrationPlate(raw: String): String {
            return raw.trim()
                .uppercase()
                .replace(' ', '-')
                .replace('_', '-')
                .replace(ALLOWED_CHARS, "")
                .replace(MULTI_DASH, "-")
                .trim('-')
        }

        fun validateRegistrationPlate(normalizedPlate: String): String? {
            if (normalizedPlate.isBlank()) {
                return "Registration plate is required"
            }
            val alnum = normalizedPlate.filter { it.isLetterOrDigit() }
            if (alnum.length < 4 || normalizedPlate.length > 15) {
                return "Plate must contain 4–15 characters"
            }
            if (!alnum.any { it.isLetter() } || !alnum.any { it.isDigit() }) {
                return "Plate must include both letters and numbers (e.g. KA-01-MJ-5020)"
            }
            return null
        }
    }
}
