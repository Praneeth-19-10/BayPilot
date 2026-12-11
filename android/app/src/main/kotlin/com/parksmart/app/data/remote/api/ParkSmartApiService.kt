package com.parksmart.app.data.remote.api

import com.parksmart.app.data.remote.dto.ActiveSessionDetailDto
import com.parksmart.app.data.remote.dto.BookingPolicyResponseDto
import com.parksmart.app.data.remote.dto.CheckInRequestDto
import com.parksmart.app.data.remote.dto.CheckInResponseDto
import com.parksmart.app.data.remote.dto.CheckOutRequestDto
import com.parksmart.app.data.remote.dto.CheckOutResponseDto
import com.parksmart.app.data.remote.dto.EntranceValidationRequestDto
import com.parksmart.app.data.remote.dto.EntranceValidationResponseDto
import com.parksmart.app.data.remote.dto.FloorSlotsResponseDto
import com.parksmart.app.data.remote.dto.FloorSummaryDto
import com.parksmart.app.data.remote.dto.GenericMessageResponseDto
import com.parksmart.app.data.remote.dto.MallDetailResponseDto
import com.parksmart.app.data.remote.dto.MallResponseDto
import com.parksmart.app.data.remote.dto.NotificationDto
import com.parksmart.app.data.remote.dto.NotificationReadUpdateRequest
import com.parksmart.app.data.remote.dto.ParkingSessionDto
import com.parksmart.app.data.remote.dto.ParkingSlotResponseDto
import com.parksmart.app.data.remote.dto.PaymentHistoryResponseDto
import com.parksmart.app.data.remote.dto.RecommendationResponseDto
import com.parksmart.app.data.remote.dto.ReservationCreateRequest
import com.parksmart.app.data.remote.dto.ReservationResponseDto
import com.parksmart.app.data.remote.dto.SlotAvailabilityResponseDto
import com.parksmart.app.data.remote.dto.TokenDto
import com.parksmart.app.data.remote.dto.UserLoginRequest
import com.parksmart.app.data.remote.dto.UserRegisterRequest
import com.parksmart.app.data.remote.dto.UserResponseDto
import com.parksmart.app.data.remote.dto.UserUpdateRequest
import com.parksmart.app.data.remote.dto.VehicleCreateRequest
import com.parksmart.app.data.remote.dto.VehicleResponseDto
import com.parksmart.app.data.remote.dto.VehicleUpdateRequest
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * Authoritative Retrofit API Service for the ParkSmart FastAPI backend.
 * Endpoints strictly match the verified backend route contracts.
 */
interface ParkSmartApiService {

    // --- Authentication ---

    @POST("api/auth/login")
    suspend fun login(
        @Body request: UserLoginRequest
    ): Response<TokenDto>

    @POST("api/auth/register")
    suspend fun register(
        @Body request: UserRegisterRequest
    ): Response<TokenDto>

    @GET("api/auth/me")
    suspend fun getMe(): Response<UserResponseDto>

    @PUT("api/auth/me")
    suspend fun updateProfile(
        @Body request: UserUpdateRequest
    ): Response<UserResponseDto>

    @GET("api/auth/vehicles")
    suspend fun getMyVehicles(): Response<List<VehicleResponseDto>>

    @POST("api/auth/vehicles")
    suspend fun addVehicle(
        @Body request: VehicleCreateRequest
    ): Response<VehicleResponseDto>

    @PUT("api/auth/vehicles/{id}")
    suspend fun updateVehicle(
        @Path("id") vehicleId: Int,
        @Body request: VehicleUpdateRequest
    ): Response<VehicleResponseDto>

    @DELETE("api/auth/vehicles/{id}")
    suspend fun deleteVehicle(
        @Path("id") vehicleId: Int
    ): Response<GenericMessageResponseDto>

    // --- Malls ---

    @GET("api/malls")
    suspend fun getAllMalls(): Response<List<MallResponseDto>>

    @GET("api/malls/{mall_id}")
    suspend fun getMallDetail(
        @Path("mall_id") mallId: Int
    ): Response<MallDetailResponseDto>

    @GET("api/malls/{mall_id}/floors")
    suspend fun getMallFloors(
        @Path("mall_id") mallId: Int
    ): Response<List<FloorSummaryDto>>

    @GET("api/malls/{mall_id}/booking-policy")
    suspend fun getMallBookingPolicy(
        @Path("mall_id") mallId: Int
    ): Response<BookingPolicyResponseDto>

    // --- Floors & Slots ---

    @GET("api/floors/{floor_id}")
    suspend fun getFloorSummary(
        @Path("floor_id") floorId: Int
    ): Response<FloorSummaryDto>

    @GET("api/floors/{floor_id}/slots")
    suspend fun getSlotsByFloor(
        @Path("floor_id") floorId: Int
    ): Response<FloorSlotsResponseDto>

    @GET("api/floors/{floor_id}/slots")
    suspend fun getSlotsByFloorForInterval(
        @Path("floor_id") floorId: Int,
        @Query("start_time") startTime: String? = null,
        @Query("end_time") endTime: String? = null
    ): Response<FloorSlotsResponseDto>

    @GET("api/slots/{slot_id}/availability")
    suspend fun getSlotAvailability(
        @Path("slot_id") slotId: Int,
        @Query("start_time") startTime: String,
        @Query("end_time") endTime: String
    ): Response<SlotAvailabilityResponseDto>

    @GET("api/slots/{slot_id}")
    suspend fun getSlotById(
        @Path("slot_id") slotId: Int
    ): Response<ParkingSlotResponseDto>

    @GET("api/parking/recommendations")
    suspend fun getParkingRecommendations(
        @Query("floor_id") floorId: Int,
        @Query("vehicle_type") vehicleType: String = "car",
        @Query("need_ev") needEv: Boolean = false,
        @Query("need_accessible") needAccessible: Boolean = false
    ): Response<RecommendationResponseDto>

    // --- Reservations ---

    @GET("api/reservations")
    suspend fun getMyReservations(): Response<List<ReservationResponseDto>>

    @GET("api/reservations/{reservation_id}")
    suspend fun getReservationDetail(
        @Path("reservation_id") reservationId: Int
    ): Response<ReservationResponseDto>

    @POST("api/reservations")
    suspend fun createReservation(
        @Body request: ReservationCreateRequest
    ): Response<ReservationResponseDto>

    @POST("api/reservations/{reservation_id}/cancel")
    suspend fun cancelReservation(
        @Path("reservation_id") reservationId: Int
    ): Response<ReservationResponseDto>

    // --- Parking Operations (Check-In & Sessions) ---

    @POST("api/parking/validate-entrance-qr")
    suspend fun validateEntranceQr(
        @Body request: EntranceValidationRequestDto
    ): Response<EntranceValidationResponseDto>

    @POST("api/parking/check-in")
    suspend fun checkIn(
        @Body request: CheckInRequestDto
    ): Response<CheckInResponseDto>

    @POST("api/parking/check-out")
    suspend fun checkOut(
        @Body request: CheckOutRequestDto
    ): Response<CheckOutResponseDto>

    @GET("api/parking/sessions/active")
    suspend fun getActiveSession(): Response<ActiveSessionDetailDto?>

    @GET("api/parking/sessions")
    suspend fun getMySessions(): Response<List<ParkingSessionDto>>

    // --- Payments Ledger (Authoritative Read-Only Evidence) ---

    @GET("api/payments/history")
    suspend fun getPaymentHistory(): Response<PaymentHistoryResponseDto>

    // --- Notifications ---

    @GET("api/notifications")
    suspend fun getNotifications(): Response<List<NotificationDto>>

    @PATCH("api/notifications/{id}/read")
    suspend fun markNotificationRead(
        @Path("id") notificationId: Int,
        @Body request: NotificationReadUpdateRequest = NotificationReadUpdateRequest()
    ): Response<NotificationDto>

    @PATCH("api/notifications/read-all")
    suspend fun markAllNotificationsRead(): Response<GenericMessageResponseDto>
}
