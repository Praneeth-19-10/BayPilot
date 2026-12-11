package com.parksmart.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.parksmart.app.data.model.Floor
import com.parksmart.app.data.model.Mall
import com.parksmart.app.data.model.Vehicle
import com.parksmart.app.data.repository.ParkSmartRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MallDetailUiState(
    val isLoading: Boolean = false,
    val mall: Mall? = null,
    val selectedFloorId: Int? = null,
    val vehicles: List<Vehicle> = emptyList(),
    val selectedVehicleId: Int? = null,
    val isFavorite: Boolean = false,
    val errorMessage: String? = null,
    val isLiveBackendData: Boolean = false
) {
    val selectedVehicle: Vehicle?
        get() = vehicles.firstOrNull { it.id == selectedVehicleId }
            ?: vehicles.firstOrNull { it.isDefault }
            ?: vehicles.firstOrNull()
}

class MallDetailViewModel(
    private val repository: ParkSmartRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(MallDetailUiState())
    val uiState: StateFlow<MallDetailUiState> = _uiState.asStateFlow()

    fun loadMall(mallId: Int) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            val mallDeferred = async { repository.getMallDetail(mallId) }
            val vehiclesDeferred = async { repository.getMyVehicles() }
            val result = mallDeferred.await()
            val loadedVehicles = vehiclesDeferred.await().getOrElse { emptyList() }
            result.fold(
                onSuccess = { mall ->
                    _uiState.update { current ->
                        val defaultFloorId = current.selectedFloorId?.takeIf { id -> mall.floors.any { it.id == id } }
                            ?: mall.floors.firstOrNull { it.availableSlots > 0 }?.id
                            ?: mall.floors.firstOrNull()?.id
                        val preferredVehId = current.selectedVehicleId?.takeIf { vid ->
                            loadedVehicles.any { it.id == vid }
                        } ?: loadedVehicles.firstOrNull { it.isDefault }?.id
                            ?: loadedVehicles.firstOrNull()?.id
                        current.copy(
                            isLoading = false,
                            mall = mall,
                            selectedFloorId = defaultFloorId,
                            vehicles = loadedVehicles,
                            selectedVehicleId = preferredVehId,
                            isLiveBackendData = true,
                            errorMessage = null
                        )
                    }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            vehicles = loadedVehicles,
                            errorMessage = error.message,
                            isLiveBackendData = false
                        )
                    }
                }
            )
        }
    }

    fun selectFloor(floor: Floor) {
        _uiState.update { it.copy(selectedFloorId = floor.id) }
    }

    fun selectFloor(floorId: Int) {
        _uiState.update { it.copy(selectedFloorId = floorId) }
    }

    fun selectVehicle(vehicleId: Int) {
        _uiState.update { it.copy(selectedVehicleId = vehicleId) }
    }

    fun toggleFavorite() {
        _uiState.update { it.copy(isFavorite = !it.isFavorite) }
    }
}
