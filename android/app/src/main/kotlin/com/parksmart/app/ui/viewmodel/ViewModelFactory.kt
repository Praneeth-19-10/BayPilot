package com.parksmart.app.ui.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.parksmart.app.data.repository.AdminRepository
import com.parksmart.app.data.repository.ParkSmartRepository

class ViewModelFactory(
    internal val repository: ParkSmartRepository
) : ViewModelProvider.Factory {

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return when {
            modelClass.isAssignableFrom(SplashViewModel::class.java) -> {
                SplashViewModel(repository) as T
            }
            modelClass.isAssignableFrom(AuthViewModel::class.java) -> {
                AuthViewModel(repository) as T
            }
            modelClass.isAssignableFrom(HomeViewModel::class.java) -> {
                HomeViewModel(repository) as T
            }
            modelClass.isAssignableFrom(MallDetailViewModel::class.java) -> {
                MallDetailViewModel(repository) as T
            }
            modelClass.isAssignableFrom(ParkingLayoutViewModel::class.java) -> {
                ParkingLayoutViewModel(repository) as T
            }
            modelClass.isAssignableFrom(BookingsViewModel::class.java) -> {
                BookingsViewModel(repository) as T
            }
            modelClass.isAssignableFrom(ProfileViewModel::class.java) -> {
                ProfileViewModel(repository) as T
            }
            modelClass.isAssignableFrom(ParkingSessionViewModel::class.java) -> {
                ParkingSessionViewModel(repository) as T
            }
            modelClass.isAssignableFrom(NotificationViewModel::class.java) -> {
                NotificationViewModel(repository) as T
            }
            modelClass.isAssignableFrom(VehicleViewModel::class.java) -> {
                VehicleViewModel(repository) as T
            }
            modelClass.isAssignableFrom(EntranceSimulationViewModel::class.java) -> {
                EntranceSimulationViewModel(repository) as T
            }
            modelClass.isAssignableFrom(PaymentHistoryViewModel::class.java) -> {
                PaymentHistoryViewModel(repository) as T
            }
            modelClass.isAssignableFrom(AdminViewModel::class.java) -> {
                AdminViewModel(AdminRepository.getInstance(repository.appContext)) as T
            }
            else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }

    companion object {
        @Volatile
        private var instance: ViewModelFactory? = null

        fun getInstance(context: Context): ViewModelFactory {
            return instance ?: synchronized(this) {
                val repo = ParkSmartRepository(context.applicationContext)
                instance ?: ViewModelFactory(repo).also { instance = it }
            }
        }
    }
}
