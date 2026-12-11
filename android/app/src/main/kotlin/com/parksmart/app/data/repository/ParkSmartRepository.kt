package com.parksmart.app.data.repository

import android.content.Context
import android.util.Log
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.model.ActiveSessionDetail
import com.parksmart.app.data.model.Booking
import com.parksmart.app.data.model.BookingPolicy
import com.parksmart.app.data.model.CheckInResult
import com.parksmart.app.data.model.CheckOutResult
import com.parksmart.app.data.model.EntranceValidationResult
import com.parksmart.app.data.model.Floor
import com.parksmart.app.data.model.Mall
import com.parksmart.app.data.model.NotificationCategory
import com.parksmart.app.data.model.NotificationItem
import com.parksmart.app.data.model.ParkingRecommendations
import com.parksmart.app.data.model.ParkingSession
import com.parksmart.app.data.model.ParkingZone
import com.parksmart.app.data.model.PaymentRecord
import com.parksmart.app.data.model.RecommendedBay
import com.parksmart.app.data.model.ReservedWindow
import com.parksmart.app.data.model.Slot
import com.parksmart.app.data.model.SlotAvailability
import com.parksmart.app.data.model.SlotState
import com.parksmart.app.data.model.UserAccountRole
import com.parksmart.app.data.model.UserProfile
import com.parksmart.app.data.model.Vehicle
import com.parksmart.app.data.model.resolvedRole
import com.parksmart.app.data.remote.NetworkClient
import com.parksmart.app.data.remote.api.ParkSmartApiService
import com.parksmart.app.data.remote.dto.ActiveSessionDetailDto
import com.parksmart.app.data.remote.dto.CheckInRequestDto
import com.parksmart.app.data.remote.dto.CheckInResponseDto
import com.parksmart.app.data.remote.dto.CheckOutRequestDto
import com.parksmart.app.data.remote.dto.CheckOutResponseDto
import com.parksmart.app.data.remote.dto.EntranceValidationRequestDto
import com.parksmart.app.data.remote.dto.EntranceValidationResponseDto
import com.parksmart.app.data.remote.dto.FloorSummaryDto
import com.parksmart.app.data.remote.dto.MallResponseDto
import com.parksmart.app.data.remote.dto.NotificationDto
import com.parksmart.app.data.remote.dto.NotificationReadUpdateRequest
import com.parksmart.app.data.remote.dto.ParkingSessionDto
import com.parksmart.app.data.remote.dto.ParkingSlotResponseDto
import com.parksmart.app.data.remote.dto.PaymentHistoryItemDto
import com.parksmart.app.data.remote.dto.RecommendedSlotDto
import com.parksmart.app.data.remote.dto.ReservationCreateRequest
import com.parksmart.app.data.remote.dto.ReservationResponseDto
import com.parksmart.app.data.remote.dto.UserLoginRequest
import com.parksmart.app.data.remote.dto.UserRegisterRequest
import com.parksmart.app.data.remote.dto.UserResponseDto
import com.parksmart.app.data.remote.dto.UserUpdateRequest
import com.parksmart.app.data.remote.dto.VehicleCreateRequest
import com.parksmart.app.data.remote.dto.VehicleResponseDto
import com.parksmart.app.data.remote.dto.VehicleUpdateRequest
import com.parksmart.app.data.remote.dto.WebSocketEventDto
import com.parksmart.app.data.remote.ws.ConnectionStatus
import com.parksmart.app.data.remote.ws.ParkingWebSocketClient
import com.parksmart.app.data.remote.ws.WebSocketSessionManager
import com.parksmart.app.notifications.NotificationScheduler
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicLong

class ApiException(val code: Int, message: String) : Exception(message)

class ReservationTimeoutException(message: String, cause: Throwable? = null) : Exception(message, cause)

class CheckoutTimeoutException(message: String, cause: Throwable? = null) : Exception(message, cause)

sealed interface SessionRestoreResult {
    data class Success(val user: UserResponseDto) : SessionRestoreResult
    data object NoSession : SessionRestoreResult
    data class Expired(val message: String) : SessionRestoreResult
    data class NetworkError(val error: String, val cachedUser: UserResponseDto?) : SessionRestoreResult
}

/**
 * Authoritative Repository coordinating FastAPI backend networking,
 * JWT authentication storage, and real-time WebSocket telemetry.
 */
class ParkSmartRepository(
    private val context: Context,
    private val api: ParkSmartApiService = NetworkClient.getApiService(context),
    private val tokenManager: AuthTokenManager = AuthTokenManager.getInstance(context),
    val webSocketClient: ParkingWebSocketClient = ParkingWebSocketClient(context)
) {

    private val tag = "ParkSmartRepo"
    val appContext: Context get() = context

    val webSocketSessionManager: WebSocketSessionManager = WebSocketSessionManager(
        tokenManager = tokenManager,
        webSocketClient = webSocketClient
    )

    private val _mutationVersion = AtomicLong(0L)
    val mutationVersion: Long get() = _mutationVersion.get()

    internal fun markDataMutated() {
        _mutationVersion.incrementAndGet()
    }

    val currentUser: StateFlow<UserResponseDto?> = tokenManager.currentUser
    val tokenState: StateFlow<String?> = tokenManager.tokenState
    val connectionStatus: StateFlow<ConnectionStatus> = webSocketClient.connectionStatus
    val webSocketEvents: SharedFlow<WebSocketEventDto> = webSocketClient.events

    fun isLoggedIn(): Boolean = tokenManager.hasValidSession()

    fun activateWebSocketSession() = webSocketSessionManager.onAuthenticatedSessionReady()

    fun ensureWebSocketConnected() = webSocketSessionManager.ensureConnected()

    fun onAppForeground() = webSocketSessionManager.onForeground()

    fun onAppBackground() = webSocketSessionManager.onBackground()

    // --- Authentication ---

    suspend fun login(email: String, password: String): Result<UserResponseDto> {
        return try {
            val response = api.login(UserLoginRequest(email.trim().lowercase(), password))
            if (response.isSuccessful && response.body() != null) {
                val tokenDto = response.body()!!
                if (tokenDto.user.resolvedRole() == UserAccountRole.UNKNOWN) {
                    tokenManager.clearSession()
                    return Result.failure(Exception("Unsupported account role '${tokenDto.user.role}'. Access denied."))
                }
                tokenManager.saveSession(tokenDto.accessToken, tokenDto.user)
                if (tokenDto.user.resolvedRole() == UserAccountRole.CUSTOMER) {
                    webSocketSessionManager.onAuthenticatedSessionReady()
                } else {
                    webSocketClient.disconnect()
                }
                Log.i(tag, "Authenticated user: ${tokenDto.user.email} (id=${tokenDto.user.id}, role=${tokenDto.user.role})")
                Result.success(tokenDto.user)
            } else {
                val errorMsg = parseErrorMessage(response.errorBody()?.string()) ?: "Invalid email or password"
                Result.failure(Exception(errorMsg))
            }
        } catch (e: Exception) {
            Log.e(tag, "Login network error: ${e.message}", e)
            Result.failure(Exception(formatNetworkException(e)))
        }
    }

    suspend fun register(
        email: String,
        password: String,
        fullName: String,
        phone: String? = null,
        licensePlate: String? = null
    ): Result<UserResponseDto> {
        return try {
            val response = api.register(
                UserRegisterRequest(
                    email = email.trim().lowercase(),
                    password = password,
                    fullName = fullName.trim(),
                    phone = phone?.trim()?.ifBlank { null },
                    role = "customer"
                )
            )
            if (response.isSuccessful && response.body() != null) {
                val tokenDto = response.body()!!
                if (tokenDto.user.resolvedRole() == UserAccountRole.UNKNOWN) {
                    tokenManager.clearSession()
                    return Result.failure(Exception("Unsupported account role '${tokenDto.user.role}'. Access denied."))
                }
                tokenManager.saveSession(tokenDto.accessToken, tokenDto.user)
                if (tokenDto.user.resolvedRole() == UserAccountRole.CUSTOMER) {
                    webSocketSessionManager.onAuthenticatedSessionReady()
                } else {
                    webSocketClient.disconnect()
                }

                // Optionally attach initial vehicle if provided
                if (!licensePlate.isNullOrBlank()) {
                    try {
                        api.addVehicle(
                            VehicleCreateRequest(
                                licensePlate = licensePlate.trim().uppercase(),
                                vehicleType = "car",
                                isDefault = true
                            )
                        )
                    } catch (ve: Exception) {
                        Log.w(tag, "Initial vehicle addition deferred: ${ve.message}")
                    }
                }

                Result.success(tokenDto.user)
            } else {
                val errorMsg = parseErrorMessage(response.errorBody()?.string()) ?: "Registration failed"
                Result.failure(Exception(errorMsg))
            }
        } catch (e: Exception) {
            Log.e(tag, "Registration error: ${e.message}", e)
            Result.failure(Exception(formatNetworkException(e)))
        }
    }

    suspend fun validateAndRestoreSession(): SessionRestoreResult {
        if (!tokenManager.hasValidSession()) {
            return SessionRestoreResult.NoSession
        }

        return try {
            val response = api.getMe()
            if (response.isSuccessful && response.body() != null) {
                val user = response.body()!!
                if (user.resolvedRole() == UserAccountRole.UNKNOWN) {
                    tokenManager.clearSession()
                    return SessionRestoreResult.Expired("Unsupported account role '${user.role}'. Please sign in with a valid account.")
                }
                tokenManager.updateCurrentUser(user)
                if (user.resolvedRole() == UserAccountRole.CUSTOMER) {
                    webSocketSessionManager.onAuthenticatedSessionReady()
                } else {
                    webSocketClient.disconnect()
                }
                SessionRestoreResult.Success(user)
            } else {
                val code = response.code()
                if (code == 401 || code == 403 || code == 404) {
                    tokenManager.clearSession()
                    SessionRestoreResult.Expired("Your session has expired. Please sign in again.")
                } else {
                    SessionRestoreResult.Expired("Authentication validation failed ($code)")
                }
            }
        } catch (e: Exception) {
            val cached = tokenManager.currentUser.value
            Log.w(tag, "Session restoration network check failed: ${e.message}")
            SessionRestoreResult.NetworkError(formatNetworkException(e), cached)
        }
    }

    suspend fun restoreSession(): Result<UserResponseDto> {
        return when (val res = validateAndRestoreSession()) {
            is SessionRestoreResult.Success -> Result.success(res.user)
            is SessionRestoreResult.NoSession -> Result.failure(Exception("No active session"))
            is SessionRestoreResult.Expired -> Result.failure(Exception(res.message))
            is SessionRestoreResult.NetworkError -> {
                if (res.cachedUser != null) Result.success(res.cachedUser)
                else Result.failure(Exception(res.error))
            }
        }
    }

    fun logout() {
        val outgoingUserId = tokenManager.currentUser.value?.id
        if (outgoingUserId != null) {
            NotificationScheduler.getInstance(appContext).onUserLogout(outgoingUserId)
        }
        tokenManager.clearSession()
        webSocketClient.disconnect()
        Log.i(tag, "User logged out; session cleared")
    }

    // --- Malls ---

    suspend fun getMalls(): Result<List<Mall>> {
        return try {
            val response = api.getAllMalls()
            if (response.isSuccessful && response.body() != null) {
                val dtoList = response.body()!!
                val malls = dtoList.map { dto -> mapMallDtoToDomain(dto) }
                Result.success(malls)
            } else {
                val err = parseErrorMessage(response.errorBody()?.string()) ?: "Failed to load malls (${response.code()})"
                Result.failure(Exception(err))
            }
        } catch (e: Exception) {
            Log.e(tag, "Error loading malls from backend: ${e.message}", e)
            Result.failure(Exception(formatNetworkException(e)))
        }
    }

    suspend fun getMallDetail(mallId: Int): Result<Mall> {
        return try {
            val response = api.getMallDetail(mallId)
            if (response.isSuccessful && response.body() != null) {
                val detailDto = response.body()!!
                val domainFloors = detailDto.floors.map { fDto -> mapFloorSummaryToDomain(fDto, mallId) }
                val mall = Mall(
                    id = detailDto.id,
                    name = detailDto.name,
                    tagline = detailDto.description?.take(80) ?: "Smart Mobility Facility",
                    address = if (detailDto.city.isNotBlank() && !detailDto.address.contains(detailDto.city)) "${detailDto.address}, ${detailDto.city}" else detailDto.address,
                    city = detailDto.city,
                    latitude = detailDto.latitude,
                    longitude = detailDto.longitude,
                    distanceKm = null, // Never invent GPS distance without location provider
                    baseHourlyRate = detailDto.baseHourlyRate,
                    totalSpots = detailDto.totalCapacity,
                    availableSpots = detailDto.availableCount,
                    rating = null, // Never invent rating without verified backend data
                    amenities = buildAmenitiesList(detailDto.evChargingAvailable, detailDto.accessibleParkingAvailable),
                    imageUrl = detailDto.imageUrl,
                    evChargingAvailable = detailDto.evChargingAvailable,
                    accessibleParkingAvailable = detailDto.accessibleParkingAvailable,
                    contactNumber = detailDto.contactNumber,
                    floors = domainFloors,
                    bookingPolicy = detailDto.bookingPolicy?.let { p ->
                        BookingPolicy(
                            mallId = p.mallId,
                            baseHourlyRate = p.baseHourlyRate,
                            currency = p.currency,
                            intervalMinutes = p.intervalMinutes,
                            minDurationMinutes = p.minDurationMinutes,
                            maxDurationMinutes = p.maxDurationMinutes,
                            durationStepMinutes = p.durationStepMinutes,
                            advanceBookingDays = p.advanceBookingDays,
                            is24Hours = p.is24Hours,
                            openingTime = p.openingTime,
                            closingTime = p.closingTime,
                            timezone = p.timezone
                        )
                    }
                )
                Result.success(mall)
            } else {
                val err = parseErrorMessage(response.errorBody()?.string()) ?: "Mall detail error (${response.code()})"
                Result.failure(Exception(err))
            }
        } catch (e: Exception) {
            Log.e(tag, "Error loading mall detail: ${e.message}", e)
            Result.failure(Exception(formatNetworkException(e)))
        }
    }

    suspend fun getMallBookingPolicy(mallId: Int): Result<BookingPolicy> {
        return try {
            val response = api.getMallBookingPolicy(mallId)
            if (response.isSuccessful && response.body() != null) {
                val p = response.body()!!
                Result.success(
                    BookingPolicy(
                        mallId = p.mallId,
                        baseHourlyRate = p.baseHourlyRate,
                        currency = p.currency,
                        intervalMinutes = p.intervalMinutes,
                        minDurationMinutes = p.minDurationMinutes,
                        maxDurationMinutes = p.maxDurationMinutes,
                        durationStepMinutes = p.durationStepMinutes,
                        advanceBookingDays = p.advanceBookingDays,
                        is24Hours = p.is24Hours,
                        openingTime = p.openingTime,
                        closingTime = p.closingTime,
                        timezone = p.timezone
                    )
                )
            } else {
                val err = parseErrorMessage(response.errorBody()?.string()) ?: "Booking policy error (${response.code()})"
                Result.failure(ApiException(response.code(), err))
            }
        } catch (e: Exception) {
            Result.failure(Exception(formatNetworkException(e)))
        }
    }

    // --- Floors & Slots ---

    suspend fun getFloorSlots(
        mallId: Int,
        floorId: Int,
        baseHourlyRate: Double = 40.0,
        startTimeIso: String? = null,
        endTimeIso: String? = null
    ): Result<Floor> {
        return try {
            val response = if (!startTimeIso.isNullOrBlank() && !endTimeIso.isNullOrBlank()) {
                api.getSlotsByFloorForInterval(floorId, startTimeIso, endTimeIso)
            } else {
                api.getSlotsByFloor(floorId)
            }
            if (response.isSuccessful && response.body() != null) {
                val body = response.body()!!
                val floorSummary = body.floor
                val slots = body.slots.map { sDto -> mapSlotDtoToDomain(sDto, baseHourlyRate) }
                val zones = body.zones.map { zDto ->
                    ParkingZone(
                        id = zDto.id,
                        floorId = zDto.floorId,
                        code = zDto.code,
                        name = zDto.name,
                        zoneType = zDto.zoneType
                    )
                }

                val domainFloor = Floor(
                    id = floorSummary.id,
                    mallId = mallId,
                    floorCode = floorSummary.floorCode,
                    floorName = floorSummary.name,
                    totalSlots = floorSummary.totalSlots,
                    availableSlots = floorSummary.availableSlots,
                    occupiedSlots = floorSummary.occupiedSlots,
                    reservedSlots = floorSummary.reservedSlots,
                    maintenanceSlots = floorSummary.maintenanceSlots,
                    evSlots = floorSummary.evSlots,
                    accessibleSlots = floorSummary.accessibleSlots,
                    slots = slots,
                    zones = zones
                )
                Result.success(domainFloor)
            } else {
                val err = parseErrorMessage(response.errorBody()?.string()) ?: "Floor slots error (${response.code()})"
                Result.failure(Exception(err))
            }
        } catch (e: Exception) {
            Log.e(tag, "Error loading floor slots: ${e.message}", e)
            Result.failure(Exception(formatNetworkException(e)))
        }
    }

    suspend fun getSlotAvailability(
        slotId: Int,
        startTimeIso: String,
        endTimeIso: String
    ): Result<SlotAvailability> {
        return try {
            val response = api.getSlotAvailability(slotId, startTimeIso, endTimeIso)
            if (response.isSuccessful && response.body() != null) {
                val dto = response.body()!!
                Result.success(
                    SlotAvailability(
                        slotId = dto.slotId,
                        slotCode = dto.slotCode,
                        isAvailableForInterval = dto.isAvailableForInterval,
                        reason = dto.reason,
                        startTimeIso = dto.startTime,
                        endTimeIso = dto.endTime,
                        durationMinutes = dto.durationMinutes,
                        hourlyRate = dto.hourlyRate,
                        estimatedAmount = dto.estimatedAmount,
                        currency = dto.currency,
                        conflictingIntervalsCount = dto.conflictingIntervalsCount,
                        reservedWindows = dto.reservedWindows.map { w ->
                            ReservedWindow(
                                startTimeIso = w.startTime,
                                endTimeIso = w.endTime,
                                isOwnBooking = w.isOwnBooking,
                                reservationCode = w.reservationCode
                            )
                        }
                    )
                )
            } else {
                val err = parseErrorMessage(response.errorBody()?.string()) ?: "Availability check error (${response.code()})"
                Result.failure(ApiException(response.code(), err))
            }
        } catch (e: Exception) {
            Result.failure(Exception(formatNetworkException(e)))
        }
    }

    suspend fun getParkingRecommendations(
        floorId: Int,
        vehicleType: String = "car",
        needEv: Boolean = false,
        needAccessible: Boolean = false,
        baseHourlyRate: Double = 40.0
    ): Result<ParkingRecommendations> {
        return try {
            val response = api.getParkingRecommendations(
                floorId = floorId,
                vehicleType = vehicleType.trim().lowercase().ifBlank { "car" },
                needEv = needEv,
                needAccessible = needAccessible
            )
            if (response.isSuccessful && response.body() != null) {
                val dto = response.body()!!
                fun mapEligible(rec: RecommendedSlotDto?): RecommendedBay? {
                    val slot = rec?.slot?.let { mapSlotDtoToDomain(it, baseHourlyRate) } ?: return null
                    if (slot.state != SlotState.AVAILABLE) return null
                    return RecommendedBay(
                        slot = slot,
                        score = rec.score,
                        distanceMeters = rec.distance,
                        reasons = rec.reasons
                    )
                }

                val mappedTop = mapEligible(dto.recommendedSlot)
                val mappedAlts = dto.alternativeSlots.mapNotNull(::mapEligible)
                val finalTop = mappedTop ?: mappedAlts.firstOrNull()
                val finalAlts = if (mappedTop != null) mappedAlts else mappedAlts.drop(1)

                Result.success(
                    ParkingRecommendations(
                        topRecommendation = finalTop,
                        alternatives = finalAlts,
                        totalAvailableEvaluated = dto.totalAvailableEvaluated
                    )
                )
            } else {
                val err = parseErrorMessage(response.errorBody()?.string())
                    ?: "Recommendations unavailable (${response.code()})"
                Result.failure(ApiException(response.code(), err))
            }
        } catch (e: Exception) {
            Log.w(tag, "Error loading recommendations: ${e.message}")
            Result.failure(Exception(formatNetworkException(e)))
        }
    }

    // --- Reservations & Sessions ---

    suspend fun getMyReservations(): Result<List<Booking>> {
        return try {
            val response = api.getMyReservations()
            if (response.isSuccessful && response.body() != null) {
                val list = response.body()!!
                val bookings = list.map { rDto -> mapReservationDtoToDomain(rDto) }
                Result.success(bookings)
            } else {
                Result.failure(Exception("Failed to fetch reservations (${response.code()})"))
            }
        } catch (e: Exception) {
            Log.e(tag, "Error fetching reservations: ${e.message}", e)
            Result.failure(Exception(formatNetworkException(e)))
        }
    }

    suspend fun getReservationDetail(reservationId: Int): Result<Booking> {
        return try {
            val response = api.getReservationDetail(reservationId)
            if (response.isSuccessful && response.body() != null) {
                val booking = mapReservationDtoToDomain(response.body()!!)
                Result.success(booking)
            } else {
                val errorMsg = parseErrorMessage(response.errorBody()?.string())
                    ?: "Failed to fetch reservation detail (${response.code()})"
                Result.failure(ApiException(response.code(), errorMsg))
            }
        } catch (e: Exception) {
            Log.e(tag, "Error fetching reservation detail: ${e.message}", e)
            Result.failure(e)
        }
    }

    suspend fun createPendingReservation(
        slotId: Int,
        floorId: Int? = null,
        mallId: Int? = null,
        durationHours: Int = 2,
        vehicleId: Int? = null,
        licensePlate: String? = null,
        startTimeIso: String? = null,
        endTimeIso: String? = null
    ): Result<Booking> {
        return try {
            val response = api.createReservation(
                ReservationCreateRequest(
                    slotId = slotId,
                    floorId = floorId,
                    mallId = mallId,
                    startTime = startTimeIso,
                    endTime = endTimeIso,
                    durationHours = durationHours,
                    vehicleId = vehicleId,
                    licensePlate = licensePlate,
                    status = "PENDING_PAYMENT"
                )
            )
            if (response.isSuccessful && response.body() != null) {
                val booking = mapReservationDtoToDomain(response.body()!!)
                markDataMutated()
                Log.i(tag, "Pending reservation created: ${booking.reservationCode} for slot $slotId")
                Result.success(booking)
            } else {
                val parsed = parseErrorMessage(response.errorBody()?.string())
                val errorMsg = if (response.code() == 409) {
                    parsed ?: "This parking bay was just taken. Please select another bay."
                } else {
                    parsed ?: "Failed to create hold (${response.code()})"
                }
                Result.failure(ApiException(response.code(), errorMsg))
            }
        } catch (e: java.net.SocketTimeoutException) {
            Log.e(tag, "Timeout creating pending hold: ${e.message}", e)
            Result.failure(ReservationTimeoutException(formatNetworkException(e), e))
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            Log.e(tag, "Coroutine timeout creating pending hold: ${e.message}", e)
            Result.failure(ReservationTimeoutException("Network request timed out while creating hold.", e))
        } catch (e: Exception) {
            Log.e(tag, "Error creating pending hold: ${e.message}", e)
            Result.failure(Exception(formatNetworkException(e)))
        }
    }

    suspend fun cancelReservation(reservationId: Int): Result<Booking> {
        return try {
            val response = api.cancelReservation(reservationId)
            if (response.isSuccessful && response.body() != null) {
                val booking = mapReservationDtoToDomain(response.body()!!)
                markDataMutated()
                Log.i(tag, "Reservation cancelled: ${booking.reservationCode}")
                Result.success(booking)
            } else {
                val parsed = parseErrorMessage(response.errorBody()?.string())
                val errorMsg = when (response.code()) {
                    409 -> parsed ?: "This reservation cannot be cancelled right now due to an active payment or conflicting state."
                    403 -> parsed ?: "You are not authorized to cancel this reservation."
                    else -> parsed ?: "Failed to cancel reservation (${response.code()})"
                }
                Result.failure(ApiException(response.code(), errorMsg))
            }
        } catch (e: java.net.SocketTimeoutException) {
            Log.e(tag, "Timeout cancelling reservation: ${e.message}", e)
            Result.failure(ReservationTimeoutException("Network request timed out while cancelling hold.", e))
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            Log.e(tag, "Coroutine timeout cancelling reservation: ${e.message}", e)
            Result.failure(ReservationTimeoutException("Network request timed out while cancelling hold.", e))
        } catch (e: Exception) {
            Log.e(tag, "Error cancelling reservation: ${e.message}", e)
            Result.failure(Exception(formatNetworkException(e)))
        }
    }

    private fun mapVehicleDtoToDomain(vDto: VehicleResponseDto): Vehicle {
        val cleanMake = vDto.make?.trim()?.takeIf { it.isNotBlank() }
        val cleanModel = vDto.model?.trim()?.takeIf { it.isNotBlank() }
        val display = listOfNotNull(cleanMake, cleanModel).joinToString(" ")
        return Vehicle(
            id = vDto.id,
            licensePlate = vDto.licensePlate,
            model = display,
            type = vDto.vehicleType.uppercase(),
            make = cleanMake,
            color = vDto.color?.trim()?.takeIf { it.isNotBlank() },
            isDefault = vDto.isDefault,
            modelName = cleanModel
        )
    }

    suspend fun getMyVehicles(): Result<List<Vehicle>> {
        return try {
            val vehiclesRes = api.getMyVehicles()
            if (vehiclesRes.isSuccessful && vehiclesRes.body() != null) {
                Result.success(vehiclesRes.body()!!.map { mapVehicleDtoToDomain(it) })
            } else {
                val err = parseErrorMessage(vehiclesRes.errorBody()?.string())
                    ?: "Failed to fetch vehicles (${vehiclesRes.code()})"
                Result.failure(ApiException(vehiclesRes.code(), err))
            }
        } catch (e: Exception) {
            Result.failure(Exception(formatNetworkException(e)))
        }
    }

    suspend fun addVehicle(
        licensePlate: String,
        vehicleType: String = "car",
        make: String? = null,
        model: String? = null,
        color: String? = null,
        isDefault: Boolean = false
    ): Result<Vehicle> {
        return try {
            val res = api.addVehicle(
                VehicleCreateRequest(
                    licensePlate = licensePlate.trim().uppercase(),
                    vehicleType = vehicleType.lowercase(),
                    make = make?.trim()?.ifBlank { null },
                    model = model?.trim()?.ifBlank { null },
                    color = color?.trim()?.ifBlank { null },
                    isDefault = isDefault
                )
            )
            if (res.isSuccessful && res.body() != null) {
                Result.success(mapVehicleDtoToDomain(res.body()!!))
            } else {
                val err = parseErrorMessage(res.errorBody()?.string()) ?: "Failed to add vehicle"
                Result.failure(ApiException(res.code(), err))
            }
        } catch (e: Exception) {
            Result.failure(Exception(formatNetworkException(e)))
        }
    }

    suspend fun updateVehicle(
        vehicleId: Int,
        vehicleType: String? = null,
        make: String? = null,
        model: String? = null,
        color: String? = null,
        isDefault: Boolean? = null
    ): Result<Vehicle> {
        return try {
            val res = api.updateVehicle(
                vehicleId = vehicleId,
                request = VehicleUpdateRequest(
                    vehicleType = vehicleType?.lowercase(),
                    make = make?.trim(),
                    model = model?.trim(),
                    color = color?.trim(),
                    isDefault = isDefault
                )
            )
            if (res.isSuccessful && res.body() != null) {
                Result.success(mapVehicleDtoToDomain(res.body()!!))
            } else {
                val err = parseErrorMessage(res.errorBody()?.string()) ?: "Failed to update vehicle"
                Result.failure(ApiException(res.code(), err))
            }
        } catch (e: Exception) {
            Result.failure(Exception(formatNetworkException(e)))
        }
    }

    suspend fun deleteVehicle(vehicleId: Int): Result<Unit> {
        return try {
            val res = api.deleteVehicle(vehicleId)
            if (res.isSuccessful) {
                Result.success(Unit)
            } else {
                val err = parseErrorMessage(res.errorBody()?.string())
                    ?: if (res.code() == 409) "Cannot delete vehicle linked to an active booking or parking session."
                    else "Failed to delete vehicle (${res.code()})"
                Result.failure(ApiException(res.code(), err))
            }
        } catch (e: Exception) {
            Result.failure(Exception(formatNetworkException(e)))
        }
    }

    // --- Vehicles & Driver Profile ---

    suspend fun getUserProfile(): Result<UserProfile> {
        val cachedUser = tokenManager.currentUser.value
        return try {
            val meRes = api.getMe()
            if (!meRes.isSuccessful) {
                if (meRes.code() == 401 || meRes.code() == 403) {
                    val err = parseErrorMessage(meRes.errorBody()?.string()) ?: "Session expired. Please sign in again."
                    return Result.failure(ApiException(meRes.code(), err))
                }
                if (cachedUser == null) {
                    val err = parseErrorMessage(meRes.errorBody()?.string()) ?: "Failed to load profile (${meRes.code()})"
                    return Result.failure(ApiException(meRes.code(), err))
                }
            }
            val freshUser = if (meRes.isSuccessful && meRes.body() != null) {
                tokenManager.updateCurrentUser(meRes.body()!!)
                meRes.body()!!
            } else {
                cachedUser ?: return Result.failure(Exception("No authenticated user session"))
            }

            val vehiclesRes = api.getMyVehicles()
            val vehiclesList = if (vehiclesRes.isSuccessful && vehiclesRes.body() != null) {
                vehiclesRes.body()!!.map { mapVehicleDtoToDomain(it) }
            } else {
                emptyList()
            }

            val defaultPlate = vehiclesList.firstOrNull { it.isDefault }?.licensePlate
                ?: vehiclesList.firstOrNull()?.licensePlate
                ?: ""

            Result.success(
                UserProfile(
                    id = freshUser.id,
                    name = freshUser.fullName,
                    email = freshUser.email,
                    phone = freshUser.phone,
                    createdAt = freshUser.createdAt,
                    role = freshUser.role,
                    defaultVehiclePlate = defaultPlate,
                    vehicles = vehiclesList
                )
            )
        } catch (e: Exception) {
            if (cachedUser == null) {
                return Result.failure(Exception(formatNetworkException(e)))
            }
            Log.w(tag, "Failed to sync live profile; returning cached user profile", e)
            Result.success(
                UserProfile(
                    id = cachedUser.id,
                    name = cachedUser.fullName,
                    email = cachedUser.email,
                    phone = cachedUser.phone,
                    createdAt = cachedUser.createdAt,
                    role = cachedUser.role,
                    defaultVehiclePlate = "",
                    vehicles = emptyList()
                )
            )
        }
    }

    suspend fun updateProfile(fullName: String, phone: String?): Result<UserProfile> {
        return try {
            val res = api.updateProfile(
                UserUpdateRequest(
                    fullName = fullName.trim(),
                    phone = phone?.trim()
                )
            )
            if (res.isSuccessful && res.body() != null) {
                val updatedDto = res.body()!!
                tokenManager.updateCurrentUser(updatedDto)
                getUserProfile()
            } else {
                val err = parseErrorMessage(res.errorBody()?.string()) ?: "Failed to update profile"
                Result.failure(ApiException(res.code(), err))
            }
        } catch (e: Exception) {
            Result.failure(Exception(formatNetworkException(e)))
        }
    }

    // --- Notifications ---

    suspend fun getNotifications(): Result<List<NotificationItem>> {
        val currentUserId = tokenManager.currentUser.value?.id
        if (!tokenManager.hasValidSession() || currentUserId == null || currentUserId <= 0) {
            return Result.failure(ApiException(401, "Authentication required to load notifications."))
        }
        return try {
            val res = api.getNotifications()
            if (res.isSuccessful && res.body() != null) {
                val activeUserAfterFetch = tokenManager.currentUser.value?.id
                if (!tokenManager.hasValidSession() || activeUserAfterFetch == null || activeUserAfterFetch != currentUserId) {
                    return Result.failure(ApiException(401, "Account session changed while loading notifications."))
                }
                val items = res.body()!!
                    .filter { dto -> dto.userId == currentUserId }
                    .map { dto ->
                        NotificationItem(
                            id = dto.id,
                            userId = dto.userId,
                            title = dto.title,
                            message = dto.message,
                            type = NotificationCategory.fromString(dto.notificationType),
                            isRead = dto.isRead,
                            createdAt = dto.createdAt
                        )
                    }
                Result.success(items)
            } else {
                val err = parseErrorMessage(res.errorBody()?.string()) ?: "Failed to load notifications"
                Result.failure(ApiException(res.code(), err))
            }
        } catch (e: Exception) {
            Result.failure(Exception(formatNetworkException(e)))
        }
    }

    suspend fun markNotificationRead(notificationId: Int): Result<Unit> {
        return try {
            val res = api.markNotificationRead(notificationId, NotificationReadUpdateRequest(isRead = true))
            if (res.isSuccessful) {
                markDataMutated()
                Result.success(Unit)
            } else {
                val err = parseErrorMessage(res.errorBody()?.string()) ?: "Failed to update notification"
                Result.failure(ApiException(res.code(), err))
            }
        } catch (e: Exception) {
            Result.failure(Exception(formatNetworkException(e)))
        }
    }

    suspend fun markAllNotificationsRead(): Result<Unit> {
        return try {
            val res = api.markAllNotificationsRead()
            if (res.isSuccessful) {
                markDataMutated()
                Result.success(Unit)
            } else {
                val err = parseErrorMessage(res.errorBody()?.string()) ?: "Failed to mark all as read"
                Result.failure(ApiException(res.code(), err))
            }
        } catch (e: Exception) {
            Result.failure(Exception(formatNetworkException(e)))
        }
    }

    // --- Parking Operations (Check-In & Sessions) ---

    /**
     * Phase 2D: Validate FastPass QR token at smart entrance gate and simulate barrier operation.
     * Note: Strictly validates entry authorization without mutating database session state (Phase 2E boundary).
     */
    suspend fun validateEntranceQr(
        qrToken: String,
        gateId: String = "MAIN_GATE_01",
        mallId: Int? = null
    ): Result<EntranceValidationResult> {
        return try {
            val response = api.validateEntranceQr(
                EntranceValidationRequestDto(
                    qrToken = qrToken.trim(),
                    gateId = gateId,
                    mallId = mallId
                )
            )
            if (response.isSuccessful && response.body() != null) {
                val dto = response.body()!!
                val result = EntranceValidationResult(
                    decision = dto.decision,
                    authorized = dto.authorized,
                    barrierAction = dto.barrierAction,
                    reason = dto.reason,
                    reservationCode = dto.reservationCode,
                    slotCode = dto.slotCode,
                    floorCode = dto.floorCode,
                    mallName = dto.mallName,
                    vehiclePlate = dto.vehiclePlate,
                    customerName = dto.customerName,
                    validFrom = dto.validFrom,
                    validUntil = dto.validUntil,
                    serverTimestamp = dto.serverTimestamp,
                    disclaimer = dto.disclaimer
                )
                Log.i(tag, "Entrance QR validated: decision=${result.decision}, authorized=${result.authorized}, reason=${result.reason}")
                Result.success(result)
            } else {
                val errorMsg = parseErrorMessage(response.errorBody()?.string()) ?: "Gate entrance validation failed"
                Result.failure(Exception(errorMsg))
            }
        } catch (e: Exception) {
            Log.e(tag, "Entrance validation network error: ${e.message}", e)
            Result.failure(Exception(formatNetworkException(e)))
        }
    }

    suspend fun checkIn(qrToken: String, gateId: String = "MAIN_GATE_01"): Result<CheckInResult> {
        return try {
            val response = api.checkIn(CheckInRequestDto(qrToken = qrToken.trim(), gateId = gateId))
            if (response.isSuccessful && response.body() != null) {
                val result = mapCheckInResponseDtoToDomain(response.body()!!)
                markDataMutated()
                Log.i(tag, "Gate check-in succeeded: session=${result.sessionCode}, bay=${result.slotCode}")
                Result.success(result)
            } else {
                val errorMsg = parseErrorMessage(response.errorBody()?.string()) ?: "Gate check-in failed"
                Result.failure(ApiException(response.code(), errorMsg))
            }
        } catch (e: Exception) {
            Log.e(tag, "Check-in error: ${e.message}", e)
            Result.failure(Exception(formatNetworkException(e)))
        }
    }

    suspend fun checkOut(
        sessionId: Int? = null,
        sessionCode: String? = null,
        slotCode: String? = null
    ): Result<CheckOutResult> {
        return try {
            val response = api.checkOut(CheckOutRequestDto(sessionId = sessionId, sessionCode = sessionCode, slotCode = slotCode))
            if (response.isSuccessful && response.body() != null) {
                val dto = response.body()!!
                val result = CheckOutResult(
                    success = dto.success,
                    message = dto.message,
                    sessionId = dto.sessionId,
                    durationMinutes = dto.durationMinutes,
                    totalFee = dto.totalFee,
                    paymentStatus = dto.paymentStatus,
                    exitTime = dto.exitTime,
                    isLateDeparture = dto.isLateDeparture,
                    isWithinGrace = dto.isWithinGrace,
                    isOverstay = dto.isOverstay,
                    overstayPenaltyFee = dto.overstayPenaltyFee,
                    sessionCode = dto.sessionCode,
                    slotCode = dto.slotCode,
                    baseFee = dto.baseFee,
                    checkoutPaymentStatus = dto.checkoutPaymentStatus,
                    exitBarrierStatus = dto.exitBarrierStatus,
                    disclaimer = dto.disclaimer
                )
                markDataMutated()
                Log.i(tag, "Checkout succeeded: session=${dto.sessionId}, total=₹${dto.totalFee}")
                Result.success(result)
            } else {
                val errorMsg = parseErrorMessage(response.errorBody()?.string()) ?: "Checkout failed (${response.code()})"
                Result.failure(ApiException(response.code(), errorMsg))
            }
        } catch (e: java.net.SocketTimeoutException) {
            Log.e(tag, "Timeout during checkout: ${e.message}", e)
            Result.failure(CheckoutTimeoutException(formatNetworkException(e), e))
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            Log.e(tag, "Coroutine timeout during checkout: ${e.message}", e)
            Result.failure(CheckoutTimeoutException("Network request timed out during checkout.", e))
        } catch (e: Exception) {
            Log.e(tag, "Checkout error: ${e.message}", e)
            Result.failure(Exception(formatNetworkException(e)))
        }
    }

    suspend fun getActiveSession(): Result<ActiveSessionDetail?> {
        return try {
            val response = api.getActiveSession()
            if (response.isSuccessful) {
                val dto = response.body()
                val domain = if (dto != null) mapActiveSessionDtoToDomain(dto) else null
                Result.success(domain)
            } else {
                val errorMsg = parseErrorMessage(response.errorBody()?.string()) ?: "Failed to fetch active parking session"
                Result.failure(ApiException(response.code(), errorMsg))
            }
        } catch (e: Exception) {
            Log.e(tag, "Get active session error: ${e.message}", e)
            if (e.message?.contains("JSON input: null") == true || e.message?.contains("start of the object") == true) {
                return Result.success(null)
            }
            Result.failure(Exception(formatNetworkException(e)))
        }
    }

    suspend fun getSessionHistory(): Result<List<ParkingSession>> {
        return try {
            val response = api.getMySessions()
            if (response.isSuccessful && response.body() != null) {
                val list = response.body()!!.map { mapParkingSessionDtoToDomain(it) }
                Result.success(list)
            } else {
                val errorMsg = parseErrorMessage(response.errorBody()?.string()) ?: "Failed to fetch parking history"
                Result.failure(Exception(errorMsg))
            }
        } catch (e: Exception) {
            Log.e(tag, "Get session history error: ${e.message}", e)
            Result.failure(Exception(formatNetworkException(e)))
        }
    }

    suspend fun getPaymentHistory(): Result<List<PaymentRecord>> {
        return try {
            val response = api.getPaymentHistory()
            if (response.isSuccessful && response.body() != null) {
                val list = response.body()!!.items.map { mapPaymentHistoryDtoToDomain(it) }
                Result.success(list)
            } else {
                val errorMsg = parseErrorMessage(response.errorBody()?.string()) ?: "Failed to fetch payment ledger"
                Result.failure(Exception(errorMsg))
            }
        } catch (e: Exception) {
            Log.e(tag, "Get payment history error: ${e.message}", e)
            Result.failure(Exception(formatNetworkException(e)))
        }
    }

    // --- Domain Mappers ---

    private fun mapMallDtoToDomain(dto: MallResponseDto): Mall {
        return Mall(
            id = dto.id,
            name = dto.name,
            tagline = dto.description?.take(80) ?: "Smart Mobility Facility",
            address = if (dto.city.isNotBlank() && !dto.address.contains(dto.city)) "${dto.address}, ${dto.city}" else dto.address,
            city = dto.city,
            latitude = dto.latitude,
            longitude = dto.longitude,
            distanceKm = null, // No fabricated distance
            baseHourlyRate = dto.baseHourlyRate,
            totalSpots = dto.totalCapacity,
            availableSpots = dto.availableCount,
            rating = null, // No fabricated rating
            amenities = buildAmenitiesList(dto.evChargingAvailable, dto.accessibleParkingAvailable),
            imageUrl = dto.imageUrl,
            evChargingAvailable = dto.evChargingAvailable,
            accessibleParkingAvailable = dto.accessibleParkingAvailable,
            contactNumber = dto.contactNumber,
            floors = emptyList()
        )
    }

    private fun mapFloorSummaryToDomain(dto: FloorSummaryDto, mallId: Int): Floor {
        return Floor(
            id = dto.id,
            mallId = mallId,
            floorCode = dto.floorCode,
            floorName = dto.name,
            totalSlots = dto.totalSlots,
            availableSlots = dto.availableSlots,
            occupiedSlots = dto.occupiedSlots,
            reservedSlots = dto.reservedSlots,
            maintenanceSlots = dto.maintenanceSlots,
            evSlots = dto.evSlots,
            accessibleSlots = dto.accessibleSlots,
            slots = emptyList()
        )
    }

    private fun mapSlotDtoToDomain(dto: ParkingSlotResponseDto, hourlyRate: Double = 40.0): Slot {
        return Slot(
            id = dto.id,
            floorId = dto.floorId,
            slotCode = dto.slotCode,
            bayType = dto.bayType.uppercase(),
            physicalStatus = dto.physicalStatus.uppercase(),
            isReserved = dto.isReserved,
            hourlyRate = hourlyRate,
            xPos = dto.xPos,
            yPos = dto.yPos,
            width = dto.width,
            height = dto.height,
            rotation = dto.rotation,
            zoneId = dto.zoneId,
            reservedWindows = dto.reservedWindows.map { w ->
                ReservedWindow(
                    startTimeIso = w.startTime,
                    endTimeIso = w.endTime,
                    isOwnBooking = w.isOwnBooking,
                    reservationCode = w.reservationCode
                )
            },
            polygonCoordinates = dto.polygonCoordinates
        )
    }

    private fun mapReservationDtoToDomain(dto: ReservationResponseDto): Booking {
        val startFormatted = formatIsoDate(dto.startTime)
            ?: dto.startTime?.takeIf { it.isNotBlank() }
            ?: "Schedule unavailable"
        val endFormatted = formatIsoDate(dto.endTime)
            ?: dto.endTime?.takeIf { it.isNotBlank() }
            ?: "—"

        // Authoritative security rule: Never expose or invent a valid entrance FastPass token for unconfirmed/unpaid holds
        val isConfirmedPaid = dto.status.equals("CONFIRMED", ignoreCase = true) &&
                (dto.paymentStatus?.equals("PAID", ignoreCase = true) == true)
        val rawToken = dto.qrToken?.trim().orEmpty()
        val safeQrToken = if (isConfirmedPaid && rawToken.isNotBlank() && !rawToken.startsWith("UNPAID_")) rawToken else ""

        val computedDurationHours = computeDurationHours(dto.startTime, dto.endTime)
        val normalizedStatus = dto.status.uppercase()
        val honestPaymentStatus = dto.paymentStatus?.takeIf { it.isNotBlank() }
            ?: if (normalizedStatus in listOf("PENDING_PAYMENT", "PENDING")) "PENDING" else "UNKNOWN"

        return Booking(
            id = dto.id,
            reservationCode = dto.reservationCode,
            mallName = dto.mallName,
            floorCode = dto.floorCode,
            slotCode = dto.slotCode,
            startTime = startFormatted,
            endTime = endFormatted,
            durationHours = computedDurationHours,
            totalAmount = dto.totalAmount,
            status = dto.status,
            qrToken = safeQrToken,
            vehiclePlate = dto.vehiclePlate?.takeIf { it.isNotBlank() } ?: "Not assigned",
            paymentStatus = honestPaymentStatus,
            expiresAt = dto.expiresAt,
            holdDurationMinutes = dto.holdDurationMinutes,
            slotId = dto.slotId,
            vehicleId = dto.vehicleId,
            userId = dto.userId,
            startTimeIso = dto.startTime,
            endTimeIso = dto.endTime
        )
    }

    private fun computeDurationHours(startIso: String?, endIso: String?): Double {
        if (startIso.isNullOrBlank() || endIso.isNullOrBlank()) return 2.0
        return try {
            val s = parseIsoToInstant(startIso)
            val e = parseIsoToInstant(endIso)
            if (s != null && e != null) {
                val minutes = java.time.Duration.between(s, e).toMinutes()
                if (minutes > 0) (minutes / 60.0) else 2.0
            } else {
                2.0
            }
        } catch (_: Exception) {
            2.0
        }
    }

    private fun parseIsoToInstant(iso: String): java.time.Instant? {
        return try {
            val cleanIso = iso.replace("Z", "+00:00")
            val parsedIso = if (cleanIso.contains("+") || cleanIso.endsWith("Z")) cleanIso else "${cleanIso}Z"
            java.time.Instant.parse(parsedIso)
        } catch (_: Exception) {
            try {
                val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                parser.parse(iso.substringBefore(".").substringBefore("+"))?.toInstant()
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun mapCheckInResponseDtoToDomain(dto: CheckInResponseDto): CheckInResult {
        return CheckInResult(
            success = dto.success,
            message = dto.message,
            barrierOpen = dto.barrierOpen,
            sessionId = dto.sessionId,
            sessionCode = dto.sessionCode,
            slotCode = dto.slotCode,
            floorCode = dto.floorCode,
            mallName = dto.mallName,
            entryTime = formatIsoDate(dto.entryTime) ?: dto.entryTime
        )
    }

    private fun mapActiveSessionDtoToDomain(dto: ActiveSessionDetailDto): ActiveSessionDetail {
        return ActiveSessionDetail(
            id = dto.id,
            sessionCode = dto.sessionCode,
            reservationId = dto.reservationId,
            slotId = dto.slotId,
            slotCode = dto.slotCode,
            floorCode = dto.floorCode,
            mallName = dto.mallName,
            userId = dto.userId,
            entryTimeIso = dto.entryTime,
            entryTimeFormatted = formatIsoDate(dto.entryTime) ?: dto.entryTime,
            exitTimeIso = dto.exitTime,
            status = dto.status,
            totalDurationMinutes = dto.totalDurationMinutes,
            totalFee = dto.totalFee,
            paymentStatus = dto.paymentStatus,
            vehiclePlate = dto.vehiclePlate?.takeIf { it.isNotBlank() } ?: "Not assigned",
            bookedEndTimeIso = dto.bookedEndTime,
            bookedEndTimeFormatted = formatIsoDate(dto.bookedEndTime),
            scheduledStartTimeIso = dto.scheduledStartTime,
            serverCurrentTimeIso = dto.serverCurrentTime,
            gracePeriodMinutes = dto.gracePeriodMinutes,
            overstayPenaltyRate = dto.overstayPenaltyRate,
            overstayIntervalMinutes = dto.overstayIntervalMinutes,
            baseHourlyRate = dto.baseHourlyRate,
            isLateDeparture = dto.isLateDeparture,
            isWithinGrace = dto.isWithinGrace,
            isOverstay = dto.isOverstay,
            overstayRawMinutes = dto.overstayRawMinutes,
            gracePeriodAppliedMinutes = dto.gracePeriodAppliedMinutes,
            chargeableOverstayMinutes = dto.chargeableOverstayMinutes,
            overstayPenaltyFee = dto.overstayPenaltyFee,
            checkoutPaymentStatus = dto.checkoutPaymentStatus,
            exitBarrierStatus = dto.exitBarrierStatus,
            actualExitTimeIso = dto.actualExitTime
        )
    }

    private fun mapParkingSessionDtoToDomain(dto: ParkingSessionDto): ParkingSession {
        return ParkingSession(
            id = dto.id,
            sessionCode = dto.sessionCode,
            reservationId = dto.reservationId,
            slotId = dto.slotId,
            slotCode = dto.slotCode,
            floorCode = dto.floorCode,
            mallName = dto.mallName,
            userId = dto.userId,
            entryTime = formatIsoDate(dto.entryTime) ?: dto.entryTime,
            exitTime = formatIsoDate(dto.exitTime),
            status = dto.status,
            totalDurationMinutes = dto.totalDurationMinutes,
            totalFee = dto.totalFee,
            paymentStatus = dto.paymentStatus,
            vehiclePlate = dto.vehiclePlate?.takeIf { it.isNotBlank() } ?: "Not assigned",
            overstayPenaltyFee = dto.overstayPenaltyFee,
            isOverstay = dto.isOverstay
        )
    }

    private fun buildAmenitiesList(ev: Boolean, accessible: Boolean): List<String> {
        val list = mutableListOf<String>()
        if (ev) list.add("EV Charging")
        if (accessible) list.add("Accessible Parking")
        return list
    }

    private fun mapPaymentHistoryDtoToDomain(dto: PaymentHistoryItemDto): PaymentRecord {
        return PaymentRecord(
            id = dto.id,
            paymentReference = dto.paymentReference,
            paymentPurpose = dto.paymentPurpose,
            amount = dto.amount,
            currency = dto.currency,
            gateway = dto.gateway,
            status = dto.status,
            paymentTime = dto.paymentTime,
            reservationId = dto.reservationId,
            reservationCode = dto.reservationCode,
            gatewayOrderId = dto.gatewayOrderId,
            gatewayPaymentId = dto.gatewayPaymentId,
            createdAt = dto.createdAt
        )
    }

    private fun formatIsoDate(iso: String?): String? {
        if (iso.isNullOrBlank()) return null
        val instant = parseIsoToInstant(iso)
        if (instant != null) {
            return try {
                val formatter = java.time.format.DateTimeFormatter
                    .ofPattern("dd MMM, hh:mm a", Locale.ENGLISH)
                    .withZone(java.time.ZoneId.of("Asia/Kolkata"))
                formatter.format(instant)
            } catch (_: Exception) {
                iso
            }
        }
        return try {
            val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val date = parser.parse(iso.substringBefore("."))
            val formatter = SimpleDateFormat("dd MMM, hh:mm a", Locale.ENGLISH).apply {
                timeZone = TimeZone.getTimeZone("Asia/Kolkata")
            }
            date?.let { formatter.format(it) }
        } catch (e: Exception) {
            iso
        }
    }

    private fun parseErrorMessage(errorBody: String?): String? {
        if (errorBody.isNullOrBlank()) return null
        return try {
            val json = JSONObject(errorBody)
            when {
                json.has("detail") -> {
                    val detail = json.get("detail")
                    if (detail is String) detail else detail.toString()
                }
                json.has("message") -> json.getString("message")
                else -> errorBody
            }
        } catch (e: Exception) {
            errorBody
        }
    }

    private fun formatNetworkException(e: Exception): String {
        val targetEndpoint = try {
            NetworkClient.getEffectiveEndpointDisplay(appContext)
        } catch (_: Exception) {
            "configured server"
        }
        return when {
            e is java.net.ConnectException ->
                "Cannot connect to BayPilot server ($targetEndpoint). Ensure the backend service is active and reachable."
            e is java.net.SocketTimeoutException ->
                "Connection to BayPilot server ($targetEndpoint) timed out. Please check your connectivity."
            e is java.net.UnknownHostException ->
                "BayPilot server ($targetEndpoint) is unreachable. Check your network configuration."
            else -> e.message ?: "An unexpected network error occurred."
        }
    }

    companion object {
        @Volatile
        private var instance: ParkSmartRepository? = null

        fun getInstance(context: Context): ParkSmartRepository {
            return instance ?: synchronized(this) {
                instance ?: ParkSmartRepository(context.applicationContext).also { instance = it }
            }
        }
    }
}
