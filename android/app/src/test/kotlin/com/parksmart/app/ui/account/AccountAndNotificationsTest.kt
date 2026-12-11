package com.parksmart.app.ui.account

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.model.NotificationCategory
import com.parksmart.app.data.model.NotificationItem
import com.parksmart.app.data.model.Vehicle
import com.parksmart.app.data.remote.api.ParkSmartApiService
import com.parksmart.app.data.remote.dto.*
import com.parksmart.app.data.remote.ws.ParkingWebSocketClient
import com.parksmart.app.data.repository.ParkSmartRepository
import com.parksmart.app.notifications.NotificationPreferences
import com.parksmart.app.notifications.NotificationScheduler
import com.parksmart.app.ui.viewmodel.NotificationFilter
import com.parksmart.app.ui.viewmodel.NotificationNavigationTarget
import com.parksmart.app.ui.viewmodel.NotificationViewModel
import com.parksmart.app.ui.viewmodel.ProfileViewModel
import com.parksmart.app.ui.viewmodel.VehicleViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import retrofit2.Response
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AccountAndNotificationsTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var tokenManager: AuthTokenManager
    private lateinit var webSocketClient: ParkingWebSocketClient
    private lateinit var prefs: NotificationPreferences

    private val userA = UserResponseDto(
        id = 1101,
        email = "user.a@parksmart.com",
        fullName = "Aarav Sharma",
        phone = "+91 98100 11111",
        role = "customer",
        createdAt = "2026-11-10T09:00:00Z"
    )

    private val userB = UserResponseDto(
        id = 1202,
        email = "user.b@parksmart.com",
        fullName = "Meera Nair",
        phone = "+91 98200 22222",
        role = "customer",
        createdAt = "2026-11-12T14:30:00Z"
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        context.getSharedPreferences("parksmart_notification_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("parksmart_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
        tokenManager = AuthTokenManager.getInstance(context)
        prefs = NotificationPreferences.getInstance(context)
        tokenManager.saveSession("jwt_user_a", userA)
        webSocketClient = ParkingWebSocketClient(context)
        ShadowLooper.idleMainLooper()
    }

    @After
    fun tearDown() {
        webSocketClient.disconnect()
        context.getSharedPreferences("parksmart_notification_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("parksmart_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        Dispatchers.resetMain()
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
        ShadowLooper.idleMainLooper()
    }

    // -------------------------------------------------------------------------
    // 1. Vehicle Management Tests
    // -------------------------------------------------------------------------

    @Test
    fun vehiclePlateNormalizationAndValidationRejectsInvalidInput() = runTest(testDispatcher) {
        assertEquals("KA-01-AB-1234", VehicleViewModel.normalizeRegistrationPlate(" ka-01 ab 1234 "))
        assertEquals("Registration plate is required", VehicleViewModel.validateRegistrationPlate(""))
        assertEquals(
            "Plate must contain 4–15 characters",
            VehicleViewModel.validateRegistrationPlate("AB1")
        )
        assertNull(VehicleViewModel.validateRegistrationPlate("KA-01-AB-1234"))

        var addCalls = 0
        val api = LocalAccountFakeApi().apply {
            onAddVehicle = {
                addCalls++
                Response.error(400, "{}".toResponseBody("application/json".toMediaTypeOrNull()))
            }
        }
        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = VehicleViewModel(repo)
        advanceUntilIdle()

        var callbackResult: Boolean? = null
        vm.addVehicle("ab", "car", "Tata", "Nexon", "Blue", false) { callbackResult = it }
        assertEquals(false, callbackResult)
        assertEquals(0, addCalls)
        assertTrue(vm.uiState.value.errorMessage?.contains("4–15 characters") == true)
    }

    @Test
    fun vehicleCrudDefaultExclusivityAndModelNamePreservation() = runTest(testDispatcher) {
        val vehicles = mutableListOf(
            VehicleResponseDto(
                id = 1,
                userId = userA.id,
                licensePlate = "KA01AA1111",
                vehicleType = "ev",
                make = "Tata",
                model = "Nexon EV",
                color = "Blue",
                isDefault = true
            ),
            VehicleResponseDto(
                id = 2,
                userId = userA.id,
                licensePlate = "KA02BB2222",
                vehicleType = "suv",
                make = "Hyundai",
                model = "Creta",
                color = "White",
                isDefault = false
            )
        )
        var lastUpdateReq: VehicleUpdateRequest? = null

        val api = LocalAccountFakeApi().apply {
            onGetVehicles = { Response.success(vehicles.toList()) }
            onAddVehicle = { req ->
                val created = VehicleResponseDto(
                    id = 3,
                    userId = userA.id,
                    licensePlate = req.licensePlate,
                    vehicleType = req.vehicleType,
                    make = req.make,
                    model = req.model,
                    color = req.color,
                    isDefault = req.isDefault
                )
                if (req.isDefault) {
                    vehicles.replaceAll { it.copy(isDefault = false) }
                }
                vehicles.add(created)
                Response.success(created)
            }
            onUpdateVehicle = { id, req ->
                lastUpdateReq = req
                if (req.isDefault == true) {
                    vehicles.replaceAll { it.copy(isDefault = false) }
                }
                val idx = vehicles.indexOfFirst { it.id == id }
                val updated = vehicles[idx].copy(
                    make = req.make ?: vehicles[idx].make,
                    model = req.model ?: vehicles[idx].model,
                    color = req.color ?: vehicles[idx].color,
                    vehicleType = req.vehicleType ?: vehicles[idx].vehicleType,
                    isDefault = req.isDefault ?: vehicles[idx].isDefault
                )
                vehicles[idx] = updated
                Response.success(updated)
            }
        }

        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = VehicleViewModel(repo)
        advanceUntilIdle()

        assertEquals(2, vm.uiState.value.vehicles.size)
        // Ensures "Tata Nexon EV" does NOT duplicate as "Tata Tata Nexon EV"
        assertEquals("Tata Nexon EV", vm.uiState.value.vehicles[0].displayMakeModel)
        assertEquals("Nexon EV", vm.uiState.value.vehicles[0].modelName)

        // Add normalized vehicle
        var addedOk = false
        vm.addVehicle(" mh-12 cd 9999 ", "CAR", "Honda", "City", "Silver", false) { addedOk = it }
        advanceUntilIdle()
        assertTrue(addedOk)
        assertEquals(3, vm.uiState.value.vehicles.size)
        assertEquals("MH-12-CD-9999", vm.uiState.value.vehicles.last().licensePlate)

        // Set Hyundai Creta as default; verifies exact modelName is preserved (no "Hyundai Creta" in model field)
        val creta = vm.uiState.value.vehicles.first { it.id == 2 }
        vm.setDefault(creta)
        advanceUntilIdle()
        assertEquals("Creta", lastUpdateReq?.model)
        assertEquals(true, lastUpdateReq?.isDefault)
        assertEquals(2, vm.uiState.value.vehicles.first { it.isDefault }.id)
    }

    @Test
    fun vehicleDeleteConflictPreservesRecordAndSurfaces409Error() = runTest(testDispatcher) {
        val v = VehicleResponseDto(
            id = 11,
            userId = userA.id,
            licensePlate = "KA05XY4090",
            vehicleType = "car",
            make = "Maruti",
            model = "Swift",
            isDefault = true
        )
        val api = LocalAccountFakeApi().apply {
            onGetVehicles = { Response.success(listOf(v)) }
            onDeleteVehicle = {
                Response.error(
                    409,
                    """{"detail":"Cannot delete vehicle linked to an active reservation or parking session."}"""
                        .toResponseBody("application/json".toMediaTypeOrNull())
                )
            }
        }
        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = VehicleViewModel(repo)
        advanceUntilIdle()

        var deleted: Boolean? = null
        vm.deleteVehicle(11) { deleted = it }
        advanceUntilIdle()

        assertEquals(false, deleted)
        assertEquals(1, vm.uiState.value.vehicles.size)
        assertTrue(vm.uiState.value.errorMessage?.contains("active reservation") == true)
    }

    @Test
    fun vehicleSubmissionGuardPreventsDuplicateAddsWhileInFlight() = runTest(testDispatcher) {
        val gate = CompletableDeferred<Unit>()
        var addCalls = 0
        val api = LocalAccountFakeApi().apply {
            onAddVehicle = { req ->
                addCalls++
                gate.await()
                Response.success(
                    VehicleResponseDto(
                        id = 50,
                        userId = userA.id,
                        licensePlate = req.licensePlate,
                        vehicleType = req.vehicleType,
                        make = req.make,
                        model = req.model,
                        isDefault = req.isDefault
                    )
                )
            }
        }
        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = VehicleViewModel(repo)
        advanceUntilIdle()

        vm.addVehicle("KA09ZZ1234", "car", "Kia", "Seltos", "Black", false)
        runCurrent()
        assertTrue(vm.uiState.value.isSubmitting)

        // Second submission while in flight must be dropped cleanly
        vm.addVehicle("KA09ZZ1234", "car", "Kia", "Seltos", "Black", false)
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, addCalls)
        assertFalse(vm.uiState.value.isSubmitting)
    }

    // -------------------------------------------------------------------------
    // 2. Profile Tests
    // -------------------------------------------------------------------------

    @Test
    fun profileLoadsGenuineFieldsAndValidatesAndSavesEdits() = runTest(testDispatcher) {
        var currentUserDto = userA
        var updateCalls = 0

        val api = LocalAccountFakeApi().apply {
            onGetMe = { Response.success(currentUserDto) }
            onGetVehicles = {
                Response.success(
                    listOf(
                        VehicleResponseDto(
                            id = 7,
                            userId = userA.id,
                            licensePlate = "KA01EA0007",
                            vehicleType = "ev",
                            make = "MG",
                            model = "ZS EV",
                            isDefault = true
                        )
                    )
                )
            }
            onUpdateProfile = { req ->
                updateCalls++
                currentUserDto = currentUserDto.copy(
                    fullName = req.fullName ?: currentUserDto.fullName,
                    phone = req.phone
                )
                Response.success(currentUserDto)
            }
        }
        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = ProfileViewModel(repo)
        advanceUntilIdle()

        val loaded = vm.uiState.value.profile!!
        assertEquals("Aarav Sharma", loaded.name)
        assertEquals("user.a@parksmart.com", loaded.email)
        assertEquals("customer", loaded.role)
        assertEquals("", loaded.membershipTier)
        assertEquals(0, loaded.totalTrips)
        assertEquals(0, loaded.rewardPoints)
        assertEquals("KA01EA0007", loaded.defaultVehiclePlate)

        // Inline validation fails locally without hitting network
        var invalidOk: Boolean? = null
        vm.updateProfile("A", "12") { invalidOk = it }
        assertEquals(false, invalidOk)
        assertEquals(0, updateCalls)
        assertTrue(vm.uiState.value.errorMessage?.contains("2 characters") == true)

        // Valid update saves & preserves role
        var saveOk: Boolean? = null
        vm.updateProfile("Aarav K Sharma", "+91 98100 99999") { saveOk = it }
        advanceUntilIdle()
        assertEquals(true, saveOk)
        assertEquals(1, updateCalls)
        assertEquals("Aarav K Sharma", vm.uiState.value.profile?.name)
        assertEquals("customer", vm.uiState.value.profile?.role)
        assertEquals("Aarav K Sharma", tokenManager.currentUser.value?.fullName)
    }

    // -------------------------------------------------------------------------
    // 3. Settings & Shared-Device Account Isolation Tests
    // -------------------------------------------------------------------------

    @Test
    fun accountSwitchIsolatesPreferencesViewModelsAndWorkManager() = runTest(testDispatcher) {
        // User A disables overstay & grace alerts, keeps device reducedMotion = true
        prefs.setOverstayWarningsEnabled(userA.id, false)
        prefs.setGracePeriodAlertsEnabled(userA.id, false)
        prefs.reducedMotion = true
        prefs.markNotificationSent(userA.id, "res_901_exp")

        val api = LocalAccountFakeApi().apply {
            onGetMe = {
                val active = tokenManager.currentUser.value ?: userA
                Response.success(active)
            }
            onGetVehicles = {
                val activeId = tokenManager.currentUser.value?.id ?: userA.id
                Response.success(
                    listOf(
                        VehicleResponseDto(
                            id = activeId,
                            userId = activeId,
                            licensePlate = "U${activeId}PLATE",
                            vehicleType = "car",
                            make = "Make$activeId",
                            model = "Model$activeId",
                            isDefault = true
                        )
                    )
                )
            }
            onGetNotifications = {
                val activeId = tokenManager.currentUser.value?.id ?: userA.id
                Response.success(
                    listOf(
                        NotificationDto(
                            id = activeId,
                            userId = activeId,
                            title = "Notice $activeId",
                            message = "Only for user $activeId",
                            notificationType = "info",
                            isRead = false,
                            createdAt = Instant.now().toString()
                        )
                    )
                )
            }
        }

        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val profileVm = ProfileViewModel(repo)
        val vehicleVm = VehicleViewModel(repo)
        val notifVm = NotificationViewModel(repo)
        advanceUntilIdle()

        assertEquals(userA.id, profileVm.uiState.value.profile?.id)
        assertEquals("U1101PLATE", vehicleVm.uiState.value.vehicles.single().licensePlate)
        assertEquals(1101, notifVm.uiState.value.notifications.single().userId)

        // Logout User A -> Login User B
        tokenManager.clearSession()
        advanceUntilIdle()
        // Dedup history & User A prefs survive logout cleanly
        assertTrue(prefs.isNotificationSent(userA.id, "res_901_exp"))
        assertFalse(prefs.isOverstayWarningsEnabled(userA.id))

        tokenManager.saveSession("jwt_user_b", userB)
        advanceUntilIdle()

        // User B keeps default notification prefs (true) & global reducedMotion (true)
        assertTrue(prefs.isOverstayWarningsEnabled(userB.id))
        assertTrue(prefs.isGracePeriodAlertsEnabled(userB.id))
        assertTrue(prefs.reducedMotion)

        // User B ViewModels strictly isolated
        assertEquals(userB.id, profileVm.uiState.value.profile?.id)
        assertEquals("Meera Nair", profileVm.uiState.value.profile?.name)
        assertEquals("U1202PLATE", vehicleVm.uiState.value.vehicles.single().licensePlate)
        assertEquals(1202, notifVm.uiState.value.notifications.single().userId)

        // Switch back to User A -> User A's disabled preferences remain intact
        tokenManager.saveSession("jwt_user_a_2", userA)
        advanceUntilIdle()
        assertFalse(prefs.isOverstayWarningsEnabled(userA.id))
        assertFalse(prefs.isGracePeriodAlertsEnabled(userA.id))
        assertEquals("Aarav Sharma", profileVm.uiState.value.profile?.name)
    }

    // -------------------------------------------------------------------------
    // 4. Notification Centre, Mark-Read Integrity & Deep-Link Tests
    // -------------------------------------------------------------------------

    @Test
    fun notificationsFilterFailurePreservationAndVerifiedNavigation() = runTest(testDispatcher) {
        val nowIso = Instant.now().toString()
        val backendNotifs = listOf(
            NotificationDto(
                id = 1,
                userId = userA.id,
                title = "Booking Confirmed",
                message = "Reservation RES-1001 confirmed at Nexus Mall.",
                notificationType = "reservation",
                isRead = false,
                createdAt = nowIso
            ),
            NotificationDto(
                id = 2,
                userId = userA.id,
                title = "Overstay Penalty Notice",
                message = "Session SES-ACTIVE1 entered overstay window.",
                notificationType = "penalty",
                isRead = false,
                createdAt = nowIso
            ),
            NotificationDto(
                id = 3,
                userId = userA.id,
                title = "Stale Session Alert",
                message = "Session SES-GONE999 has ended.",
                notificationType = "session",
                isRead = true,
                createdAt = "2026-11-20T10:00:00+00:00"
            ),
            NotificationDto(
                id = 4,
                userId = userB.id,
                title = "Other User Private Alert",
                message = "Must never appear for User A",
                notificationType = "reservation",
                isRead = false,
                createdAt = nowIso
            )
        )

        var failMarkRead = true
        val api = LocalAccountFakeApi().apply {
            onGetNotifications = { Response.success(backendNotifs) }
            onMarkRead = { id, _ ->
                if (failMarkRead) {
                    Response.error(500, """{"detail":"Database unavailable"}""".toResponseBody("application/json".toMediaTypeOrNull()))
                } else {
                    val found = backendNotifs.first { it.id == id }
                    Response.success(found.copy(isRead = true))
                }
            }
            onMarkAllRead = {
                if (failMarkRead) {
                    Response.error(503, """{"detail":"Service unavailable"}""".toResponseBody("application/json".toMediaTypeOrNull()))
                } else {
                    Response.success(GenericMessageResponseDto(success = true, updatedCount = 2))
                }
            }
            onGetReservations = {
                Response.success(
                    listOf(
                        ReservationResponseDto(
                            id = 77,
                            reservationCode = "RES-1001",
                            userId = userA.id,
                            slotId = 10,
                            slotCode = "B1-A01",
                            floorCode = "B1",
                            mallName = "Nexus Mall",
                            status = "CONFIRMED",
                            paymentStatus = "PAID",
                            qrToken = "FASTPASS_QR_77"
                        )
                    )
                )
            }
            onGetActiveSession = {
                Response.success(
                    ActiveSessionDetailDto(
                        id = 88,
                        sessionCode = "SES-ACTIVE1",
                        slotId = 10,
                        slotCode = "B1-A01",
                        floorCode = "B1",
                        mallName = "Nexus Mall",
                        userId = userA.id,
                        entryTime = nowIso,
                        status = "ACTIVE",
                        serverCurrentTime = nowIso
                    )
                )
            }
        }

        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = NotificationViewModel(repo)
        advanceUntilIdle()

        // Cross-user notification #4 filtered out; penalty mapped to ALERT
        assertEquals(3, vm.uiState.value.notifications.size)
        assertEquals(2, vm.uiState.value.unreadCount)
        assertEquals(NotificationCategory.ALERT, vm.uiState.value.notifications[1].type)
        assertEquals("RES-1001", vm.uiState.value.notifications[0].referenceCode)

        // Category filters
        vm.selectFilter(NotificationFilter.ALERTS)
        assertEquals(1, vm.uiState.value.groupedNotifications.values.flatten().size)
        vm.selectFilter(NotificationFilter.ALL)

        // Backend mark-read failure does NOT locally mark read
        var markOk: Boolean? = null
        vm.markAsRead(1) { markOk = it }
        advanceUntilIdle()
        assertEquals(false, markOk)
        assertFalse(vm.uiState.value.notifications.first { it.id == 1 }.isRead)
        assertEquals(2, vm.uiState.value.unreadCount)

        // Backend mark-all failure preserves unread state cleanly
        var markAllOk: Boolean? = null
        vm.markAllAsRead { markAllOk = it }
        advanceUntilIdle()
        assertEquals(false, markAllOk)
        assertEquals(2, vm.uiState.value.unreadCount)

        // Now allow backend success -> click navigation verifies ownership + destination
        failMarkRead = false

        var bookingTarget: NotificationNavigationTarget? = null
        vm.onNotificationClicked(vm.uiState.value.notifications[0]) { bookingTarget = it }
        advanceUntilIdle()
        assertEquals(NotificationNavigationTarget.Bookings, bookingTarget)
        assertTrue(vm.uiState.value.notifications.first { it.id == 1 }.isRead)

        var sessionTarget: NotificationNavigationTarget? = null
        vm.onNotificationClicked(vm.uiState.value.notifications[1]) { sessionTarget = it }
        advanceUntilIdle()
        assertEquals(NotificationNavigationTarget.ActiveSession, sessionTarget)

        // Unknown/ended session falls back safely to DetailOnly rather than misleading navigation
        var staleTarget: NotificationNavigationTarget? = null
        vm.onNotificationClicked(vm.uiState.value.notifications[2]) { staleTarget = it }
        advanceUntilIdle()
        assertTrue(staleTarget is NotificationNavigationTarget.DetailOnly)

        // Cross-user notification rejected cleanly
        val foreignItem = NotificationItem(
            id = 999,
            userId = userB.id,
            title = "Foreign",
            message = "RES-999",
            type = NotificationCategory.RESERVATION
        )
        var foreignTarget: NotificationNavigationTarget? = null
        vm.onNotificationClicked(foreignItem) { foreignTarget = it }
        assertTrue(foreignTarget is NotificationNavigationTarget.DetailOnly)
    }

    private class LocalAccountFakeApi : ParkSmartApiService {
        var onGetMe: suspend () -> Response<UserResponseDto> = {
            Response.error(500, "{}".toResponseBody("application/json".toMediaTypeOrNull()))
        }
        var onUpdateProfile: suspend (UserUpdateRequest) -> Response<UserResponseDto> = {
            Response.error(500, "{}".toResponseBody("application/json".toMediaTypeOrNull()))
        }
        var onGetVehicles: suspend () -> Response<List<VehicleResponseDto>> = { Response.success(emptyList()) }
        var onAddVehicle: suspend (VehicleCreateRequest) -> Response<VehicleResponseDto> = {
            Response.error(500, "{}".toResponseBody("application/json".toMediaTypeOrNull()))
        }
        var onUpdateVehicle: suspend (Int, VehicleUpdateRequest) -> Response<VehicleResponseDto> = { _, _ ->
            Response.error(500, "{}".toResponseBody("application/json".toMediaTypeOrNull()))
        }
        var onDeleteVehicle: suspend (Int) -> Response<GenericMessageResponseDto> = {
            Response.success(GenericMessageResponseDto(success = true, message = "Deleted"))
        }
        var onGetNotifications: suspend () -> Response<List<NotificationDto>> = { Response.success(emptyList()) }
        var onMarkRead: suspend (Int, NotificationReadUpdateRequest) -> Response<NotificationDto> = { id, req ->
            Response.success(NotificationDto(id = id, userId = 101, title = "t", message = "m", isRead = req.isRead))
        }
        var onMarkAllRead: suspend () -> Response<GenericMessageResponseDto> = {
            Response.success(GenericMessageResponseDto(success = true, updatedCount = 0))
        }
        var onGetReservations: suspend () -> Response<List<ReservationResponseDto>> = { Response.success(emptyList()) }
        var onGetActiveSession: suspend () -> Response<ActiveSessionDetailDto?> = { Response.success(null) }
        var onGetSessions: suspend () -> Response<List<ParkingSessionDto>> = { Response.success(emptyList()) }

        override suspend fun getMe() = onGetMe()
        override suspend fun updateProfile(request: UserUpdateRequest) = onUpdateProfile(request)
        override suspend fun getMyVehicles() = onGetVehicles()
        override suspend fun addVehicle(request: VehicleCreateRequest) = onAddVehicle(request)
        override suspend fun updateVehicle(vehicleId: Int, request: VehicleUpdateRequest) = onUpdateVehicle(vehicleId, request)
        override suspend fun deleteVehicle(vehicleId: Int) = onDeleteVehicle(vehicleId)
        override suspend fun getNotifications() = onGetNotifications()
        override suspend fun markNotificationRead(notificationId: Int, request: NotificationReadUpdateRequest) = onMarkRead(notificationId, request)
        override suspend fun markAllNotificationsRead() = onMarkAllRead()
        override suspend fun getMyReservations() = onGetReservations()
        override suspend fun getActiveSession() = onGetActiveSession()
        override suspend fun getMySessions() = onGetSessions()

        // Unused stubs
        override suspend fun login(request: UserLoginRequest) = throw UnsupportedOperationException()
        override suspend fun register(request: UserRegisterRequest) = throw UnsupportedOperationException()
        override suspend fun getAllMalls() = throw UnsupportedOperationException()
        override suspend fun getMallDetail(mallId: Int) = throw UnsupportedOperationException()
        override suspend fun getMallFloors(mallId: Int) = throw UnsupportedOperationException()
        override suspend fun getMallBookingPolicy(mallId: Int) = throw UnsupportedOperationException()
        override suspend fun getFloorSummary(floorId: Int) = throw UnsupportedOperationException()
        override suspend fun getSlotsByFloor(floorId: Int) = throw UnsupportedOperationException()
        override suspend fun getSlotsByFloorForInterval(floorId: Int, startTime: String?, endTime: String?) = throw UnsupportedOperationException()
        override suspend fun getSlotAvailability(slotId: Int, startTime: String, endTime: String) = throw UnsupportedOperationException()
        override suspend fun getSlotById(slotId: Int) = throw UnsupportedOperationException()
        override suspend fun getParkingRecommendations(floorId: Int, vehicleType: String, needEv: Boolean, needAccessible: Boolean) = throw UnsupportedOperationException()
        override suspend fun getReservationDetail(reservationId: Int) = throw UnsupportedOperationException()
        override suspend fun createReservation(request: ReservationCreateRequest) = throw UnsupportedOperationException()
        override suspend fun cancelReservation(reservationId: Int) = throw UnsupportedOperationException()
        override suspend fun validateEntranceQr(request: EntranceValidationRequestDto) = throw UnsupportedOperationException()
        override suspend fun checkIn(request: CheckInRequestDto) = throw UnsupportedOperationException()
        override suspend fun checkOut(request: CheckOutRequestDto) = throw UnsupportedOperationException()
        override suspend fun getPaymentHistory() = throw UnsupportedOperationException()
    }
}
