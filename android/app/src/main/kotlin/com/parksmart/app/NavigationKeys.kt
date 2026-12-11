package com.parksmart.app

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable data object SplashKey : NavKey
@Serializable data object AuthKey : NavKey
@Serializable data object HomeKey : NavKey
@Serializable data object AdminRestrictedKey : NavKey
@Serializable data class MallDetailKey(val mallId: Int) : NavKey
@Serializable data class ParkingLayoutKey(val mallId: Int, val floorId: Int? = null) : NavKey
@Serializable data object BookingsKey : NavKey
@Serializable data object ActiveSessionKey : NavKey
@Serializable data object CheckoutSummaryKey : NavKey
@Serializable data object PaymentHistoryKey : NavKey
@Serializable data object ProfileKey : NavKey
@Serializable data object SettingsKey : NavKey
@Serializable data object NotificationsKey : NavKey
@Serializable data object VehicleManagementKey : NavKey
@Serializable data class EntranceSimulationKey(val qrToken: String? = null) : NavKey
