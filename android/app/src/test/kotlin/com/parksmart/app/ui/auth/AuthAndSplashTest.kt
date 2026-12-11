package com.parksmart.app.ui.auth

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.model.UserAccountRole
import com.parksmart.app.data.model.resolvedRole
import com.parksmart.app.data.remote.DebugEndpointProfile
import com.parksmart.app.data.remote.NetworkClient
import com.parksmart.app.notifications.NotificationScheduler
import com.parksmart.app.data.remote.api.ParkSmartApiService
import com.parksmart.app.data.remote.dto.TokenDto
import com.parksmart.app.data.remote.dto.UserLoginRequest
import com.parksmart.app.data.remote.dto.UserRegisterRequest
import com.parksmart.app.data.remote.dto.UserResponseDto
import com.parksmart.app.data.repository.ParkSmartRepository
import com.parksmart.app.data.repository.SessionRestoreResult
import com.parksmart.app.ui.viewmodel.AuthUiState
import com.parksmart.app.ui.viewmodel.AuthViewModel
import com.parksmart.app.ui.viewmodel.SplashUiState
import com.parksmart.app.ui.viewmodel.SplashViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import retrofit2.Response
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AuthAndSplashTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var tokenManager: AuthTokenManager

    private val sampleUser = UserResponseDto(
        id = 101,
        email = "driver@mobility.io",
        fullName = "Aarav Mehta",
        phone = "+91 98765 12345",
        role = "customer",
        createdAt = "2026-11-16T12:00:00Z"
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
        tokenManager = AuthTokenManager.getInstance(context)
        tokenManager.clearSession()
        ShadowLooper.idleMainLooper()
    }

    @After
    fun tearDown() {
        ShadowLooper.idleMainLooper()
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
        Dispatchers.resetMain()
    }

    // --- Splash Navigation & Session Restoration Tests ---

    @Test
    fun testSplashNavigationWithValidSession() = runTest {
        tokenManager.saveSession("test_jwt_token", sampleUser)

        val fakeApi = object : FakeBaseApiService() {
            override suspend fun getMe(): Response<UserResponseDto> {
                return Response.success(sampleUser)
            }
        }
        val repo = ParkSmartRepository(context, api = fakeApi, tokenManager = tokenManager)
        val splashVm = SplashViewModel(repo)

        advanceUntilIdle()

        val state = splashVm.uiState.value
        assertTrue("Expected ValidSession state", state is SplashUiState.ValidSession)
        assertEquals(sampleUser.id, (state as SplashUiState.ValidSession).user.id)
    }

    @Test
    fun testSplashNavigationWithoutSession() = runTest {
        tokenManager.clearSession()

        val fakeApi = object : FakeBaseApiService() {}
        val repo = ParkSmartRepository(context, api = fakeApi, tokenManager = tokenManager)
        val splashVm = SplashViewModel(repo)

        advanceUntilIdle()

        val state = splashVm.uiState.value
        assertTrue("Expected NoSession state", state is SplashUiState.NoSession)
    }

    @Test
    fun testSplashExpiredSessionClearsCredentials() = runTest {
        tokenManager.saveSession("expired_token", sampleUser)
        assertTrue("Session should be initially valid in local prefs", tokenManager.hasValidSession())

        val fakeApi = object : FakeBaseApiService() {
            override suspend fun getMe(): Response<UserResponseDto> {
                val errorBody = "{\"detail\":\"Token expired\"}".toResponseBody("application/json".toMediaTypeOrNull())
                return Response.error(401, errorBody)
            }
        }
        val repo = ParkSmartRepository(context, api = fakeApi, tokenManager = tokenManager)
        val splashVm = SplashViewModel(repo)

        advanceUntilIdle()

        val state = splashVm.uiState.value
        assertTrue("Expected ExpiredSession state", state is SplashUiState.ExpiredSession)
        assertFalse("Expired session must clear token from storage", tokenManager.hasValidSession())
        assertNull("Cached user should be null after expiration", tokenManager.currentUser.value)
    }

    @Test
    fun testSplashNetworkUnavailablePreservesStoredSession() = runTest {
        tokenManager.saveSession("valid_offline_token", sampleUser)

        val fakeApi = object : FakeBaseApiService() {
            override suspend fun getMe(): Response<UserResponseDto> {
                throw IOException("Connection timed out")
            }
        }
        val repo = ParkSmartRepository(context, api = fakeApi, tokenManager = tokenManager)
        val splashVm = SplashViewModel(repo)

        advanceUntilIdle()

        val state = splashVm.uiState.value
        assertTrue("Expected NetworkUnavailable state", state is SplashUiState.NetworkUnavailable)
        assertTrue("Network error must NOT clear valid stored token", tokenManager.hasValidSession())
        assertEquals(sampleUser.id, (state as SplashUiState.NetworkUnavailable).cachedUser?.id)

        // Test continue offline fallback
        splashVm.continueOffline()
        val afterOffline = splashVm.uiState.value
        assertTrue("continueOffline should resolve to ValidSession with cached profile",
            afterOffline is SplashUiState.ValidSession)
    }

    // --- Authentication Form Validation Tests ---

    @Test
    fun testLoginValidationEmptyAndMalformedEmail() = runTest {
        val repo = ParkSmartRepository(context, tokenManager = tokenManager)
        val authVm = AuthViewModel(repo)

        // Empty email
        authVm.onEmailChanged("")
        authVm.onPasswordChanged("password123")
        assertFalse(authVm.validateInputs())
        assertEquals("Email address is required", authVm.uiState.value.emailError)

        // Malformed email
        authVm.onEmailChanged("not-an-email")
        assertFalse(authVm.validateInputs())
        assertEquals("Please enter a valid email address", authVm.uiState.value.emailError)

        // Valid email
        authVm.onEmailChanged("valid@mobility.io")
        assertTrue(authVm.validateInputs())
        assertNull(authVm.uiState.value.emailError)
    }

    @Test
    fun testLoginValidationPasswordRequirements() = runTest {
        val repo = ParkSmartRepository(context, tokenManager = tokenManager)
        val authVm = AuthViewModel(repo)

        authVm.onEmailChanged("driver@mobility.io")

        // Empty password
        authVm.onPasswordChanged("")
        assertFalse(authVm.validateInputs())
        assertEquals("Password is required", authVm.uiState.value.passwordError)

        // Short password (< 6 chars)
        authVm.onPasswordChanged("12345")
        assertFalse(authVm.validateInputs())
        assertEquals("Password must be at least 6 characters", authVm.uiState.value.passwordError)

        // Valid password
        authVm.onPasswordChanged("secret123")
        assertTrue(authVm.validateInputs())
        assertNull(authVm.uiState.value.passwordError)
    }

    @Test
    fun testRegistrationValidationRules() = runTest {
        val repo = ParkSmartRepository(context, tokenManager = tokenManager)
        val authVm = AuthViewModel(repo)

        authVm.toggleAuthMode()
        assertTrue(authVm.uiState.value.isRegisterMode)

        authVm.onEmailChanged("newdriver@mobility.io")
        authVm.onPasswordChanged("securePassword123")
        authVm.onConfirmPasswordChanged("mismatchedPassword")
        authVm.onFullNameChanged("A") // Too short

        assertFalse(authVm.validateInputs())
        assertEquals("Full name must be at least 2 characters", authVm.uiState.value.fullNameError)
        assertEquals("Passwords do not match", authVm.uiState.value.confirmPasswordError)

        // Fix name and confirm password
        authVm.onFullNameChanged("Aarav Mehta")
        authVm.onConfirmPasswordChanged("securePassword123")
        authVm.onPhoneChanged("123") // Invalid phone length
        assertFalse(authVm.validateInputs())
        assertEquals("Phone number must contain at least 10 digits", authVm.uiState.value.phoneError)

        // Fix phone number
        authVm.onPhoneChanged("+91 98765 43210")
        assertTrue(authVm.validateInputs())
        assertNull(authVm.uiState.value.fullNameError)
        assertNull(authVm.uiState.value.confirmPasswordError)
        assertNull(authVm.uiState.value.phoneError)
    }

    @Test
    fun testPasswordVisibilityToggles() {
        val repo = ParkSmartRepository(context, tokenManager = tokenManager)
        val authVm = AuthViewModel(repo)

        assertFalse(authVm.uiState.value.isPasswordVisible)
        authVm.togglePasswordVisibility()
        assertTrue(authVm.uiState.value.isPasswordVisible)
        authVm.togglePasswordVisibility()
        assertFalse(authVm.uiState.value.isPasswordVisible)

        assertFalse(authVm.uiState.value.isConfirmPasswordVisible)
        authVm.toggleConfirmPasswordVisibility()
        assertTrue(authVm.uiState.value.isConfirmPasswordVisible)
    }

    @Test
    fun testLoginSuccess() = runTest {
        val fakeApi = object : FakeBaseApiService() {
            override suspend fun login(request: UserLoginRequest): Response<TokenDto> {
                return Response.success(
                    TokenDto(
                        accessToken = "verified_login_token",
                        tokenType = "bearer",
                        user = sampleUser
                    )
                )
            }
        }
        val repo = ParkSmartRepository(context, api = fakeApi, tokenManager = tokenManager)
        val authVm = AuthViewModel(repo)

        authVm.onEmailChanged("driver@mobility.io")
        authVm.onPasswordChanged("password123")
        authVm.submit()

        advanceUntilIdle()

        assertTrue("User must be marked authenticated", authVm.uiState.value.isAuthenticated)
        assertFalse("Loading must be false after completion", authVm.uiState.value.isLoading)
        assertEquals("verified_login_token", tokenManager.getAccessToken())
        assertEquals(sampleUser.id, tokenManager.currentUser.value?.id)
    }

    @Test
    fun testLoginIncorrectCredentials() = runTest {
        val fakeApi = object : FakeBaseApiService() {
            override suspend fun login(request: UserLoginRequest): Response<TokenDto> {
                val err = "{\"detail\":\"Incorrect email or password\"}".toResponseBody("application/json".toMediaTypeOrNull())
                return Response.error(401, err)
            }
        }
        val repo = ParkSmartRepository(context, api = fakeApi, tokenManager = tokenManager)
        val authVm = AuthViewModel(repo)

        authVm.onEmailChanged("driver@mobility.io")
        authVm.onPasswordChanged("wrongpassword")
        authVm.submit()

        advanceUntilIdle()

        assertFalse(authVm.uiState.value.isAuthenticated)
        assertEquals("Incorrect email or password. Please verify your credentials.",
            authVm.uiState.value.generalErrorMessage)
    }

    @Test
    fun testDuplicateSubmissionPrevention() = runTest {
        var callCount = 0
        val fakeApi = object : FakeBaseApiService() {
            override suspend fun login(request: UserLoginRequest): Response<TokenDto> {
                callCount++
                return Response.success(
                    TokenDto(accessToken = "token", tokenType = "bearer", user = sampleUser)
                )
            }
        }
        val repo = ParkSmartRepository(context, api = fakeApi, tokenManager = tokenManager)
        val authVm = AuthViewModel(repo)

        authVm.onEmailChanged("driver@mobility.io")
        authVm.onPasswordChanged("password123")

        authVm.submit()
        // Immediate second submit while coroutine is in flight
        authVm.submit()

        advanceUntilIdle()

        assertEquals("API login should only be called once due to duplicate guard", 1, callCount)
    }

    @Test
    fun testLogoutFollowedByLogin() = runTest {
        val fakeApi = object : FakeBaseApiService() {
            override suspend fun login(request: UserLoginRequest): Response<TokenDto> {
                return Response.success(
                    TokenDto(accessToken = "new_token", tokenType = "bearer", user = sampleUser)
                )
            }
        }
        val repo = ParkSmartRepository(context, api = fakeApi, tokenManager = tokenManager)

        // 1. Initial Login
        tokenManager.saveSession("initial_token", sampleUser)
        assertTrue(repo.isLoggedIn())

        // 2. Logout
        repo.logout()
        assertFalse(repo.isLoggedIn())
        assertNull(tokenManager.getAccessToken())
        assertNull(tokenManager.currentUser.value)

        // 3. Subsequent Login
        val res = repo.login("driver@mobility.io", "password123")
        assertTrue(res.isSuccess)
        assertEquals("new_token", tokenManager.getAccessToken())
        assertEquals(sampleUser.id, tokenManager.currentUser.value?.id)
    }

    @Test
    fun testSessionPersistenceAcrossInstances() {
        ShadowLooper.idleMainLooper()
        tokenManager.saveSession("persisted_token", sampleUser)
        ShadowLooper.idleMainLooper()

        // Recreate token manager to simulate app restart
        val newManagerInstance = AuthTokenManager(context)
        assertTrue(newManagerInstance.hasValidSession())
        assertEquals("persisted_token", newManagerInstance.getAccessToken())
        assertEquals(sampleUser.id, newManagerInstance.currentUser.value?.id)
        assertEquals(sampleUser.email, newManagerInstance.currentUser.value?.email)
    }

    @Test
    fun testAdminLoginAndSessionRestoreResolveAdminRoleWhileUnknownRoleFailsClosed() = runTest {
        val adminUser = UserResponseDto(
            id = 1,
            email = "admin@parksmart.com",
            fullName = "Facility Admin",
            phone = null,
            role = "admin",
            createdAt = "2026-11-12T00:00:00Z"
        )
        val unknownRoleUser = UserResponseDto(
            id = 999,
            email = "rogue@parksmart.com",
            fullName = "Unknown Role",
            phone = null,
            role = "superuser_invalid",
            createdAt = null
        )

        var meResponse: UserResponseDto = adminUser
        val fakeApi = object : FakeBaseApiService() {
            override suspend fun login(request: UserLoginRequest): Response<TokenDto> {
                val u = if (request.email.contains("unknown")) unknownRoleUser else adminUser
                return Response.success(TokenDto(accessToken = "jwt_role_${u.id}", tokenType = "bearer", user = u))
            }

            override suspend fun getMe(): Response<UserResponseDto> {
                return Response.success(meResponse)
            }
        }
        val repo = ParkSmartRepository(context, api = fakeApi, tokenManager = tokenManager)
        val authVm = AuthViewModel(repo)

        // 1. Admin login preserves server role
        authVm.onEmailChanged("admin@parksmart.com")
        authVm.onPasswordChanged("password123")
        authVm.submit()
        advanceUntilIdle()
        assertTrue(authVm.uiState.value.isAuthenticated)
        assertEquals(UserAccountRole.ADMIN, authVm.uiState.value.authenticatedUser.resolvedRole())

        // 2. Splash revalidates role from server getMe()
        val splashVm = SplashViewModel(repo)
        advanceUntilIdle()
        assertTrue(splashVm.uiState.value is SplashUiState.ValidSession)
        assertEquals(UserAccountRole.ADMIN, (splashVm.uiState.value as SplashUiState.ValidSession).user.resolvedRole())

        // 3. Account switch from admin -> customer updates role and resets prior admin role
        tokenManager.saveSession("jwt_customer_2", sampleUser)
        advanceUntilIdle()
        assertEquals(UserAccountRole.CUSTOMER, authVm.uiState.value.authenticatedUser.resolvedRole())

        // 4. Logout clears role and authenticated state
        repo.logout()
        advanceUntilIdle()
        assertFalse(authVm.uiState.value.isAuthenticated)
        assertNull(authVm.uiState.value.authenticatedUser)

        // 5. Unknown/unrecognized server role fails closed on login and restore
        val badLogin = repo.login("unknown@parksmart.com", "password123")
        assertTrue(badLogin.isFailure)
        assertFalse(repo.isLoggedIn())

        tokenManager.saveSession("stale_unknown_jwt", unknownRoleUser)
        meResponse = unknownRoleUser
        val restoreOutcome = repo.validateAndRestoreSession()
        assertTrue(restoreOutcome is SessionRestoreResult.Expired)
        assertFalse(repo.isLoggedIn())
    }

    @Test
    fun testConnectExceptionReportsActualConfiguredEndpointInsteadOfHardcodedEmulatorHost() = runTest {
        NetworkClient.setDebugEndpointProfile(context, DebugEndpointProfile.USB_REVERSE)
        try {
            val fakeApi = object : FakeBaseApiService() {
                override suspend fun login(request: UserLoginRequest): Response<TokenDto> {
                    throw java.net.ConnectException("Failed to connect to /127.0.0.1:8000")
                }
            }
            val repo = ParkSmartRepository(context, api = fakeApi, tokenManager = tokenManager)
            val res = repo.login("driver@mobility.io", "password123")
            assertTrue(res.isFailure)
            val errMsg = res.exceptionOrNull()?.message.orEmpty()
            assertTrue("Expected error message to cite 127.0.0.1:8000, got: $errMsg", errMsg.contains("127.0.0.1:8000"))
            assertFalse("Must never hardcode emulator host 10.0.2.2 when USB endpoint configured", errMsg.contains("10.0.2.2"))
        } finally {
            NetworkClient.resetForTesting(context)
        }
    }
}

/**
 * Base fake implementing ParkSmartApiService for test overrides.
 */
open class FakeBaseApiService : ParkSmartApiService {
    override suspend fun login(request: UserLoginRequest): Response<TokenDto> =
        throw UnsupportedOperationException()
    override suspend fun register(request: UserRegisterRequest): Response<TokenDto> =
        throw UnsupportedOperationException()
    override suspend fun getMe(): Response<UserResponseDto> =
        throw UnsupportedOperationException()
    override suspend fun updateProfile(request: com.parksmart.app.data.remote.dto.UserUpdateRequest): Response<UserResponseDto> =
        throw UnsupportedOperationException()
    override suspend fun getMyVehicles(): Response<List<com.parksmart.app.data.remote.dto.VehicleResponseDto>> =
        throw UnsupportedOperationException()
    override suspend fun addVehicle(request: com.parksmart.app.data.remote.dto.VehicleCreateRequest): Response<com.parksmart.app.data.remote.dto.VehicleResponseDto> =
        throw UnsupportedOperationException()
    override suspend fun updateVehicle(vehicleId: Int, request: com.parksmart.app.data.remote.dto.VehicleUpdateRequest): Response<com.parksmart.app.data.remote.dto.VehicleResponseDto> =
        throw UnsupportedOperationException()
    override suspend fun deleteVehicle(vehicleId: Int): Response<com.parksmart.app.data.remote.dto.GenericMessageResponseDto> =
        throw UnsupportedOperationException()
    override suspend fun getAllMalls(): Response<List<com.parksmart.app.data.remote.dto.MallResponseDto>> =
        throw UnsupportedOperationException()
    override suspend fun getMallDetail(mallId: Int): Response<com.parksmart.app.data.remote.dto.MallDetailResponseDto> =
        throw UnsupportedOperationException()
    override suspend fun getMallFloors(mallId: Int): Response<List<com.parksmart.app.data.remote.dto.FloorSummaryDto>> =
        throw UnsupportedOperationException()
    override suspend fun getMallBookingPolicy(mallId: Int): Response<com.parksmart.app.data.remote.dto.BookingPolicyResponseDto> =
        throw UnsupportedOperationException()
    override suspend fun getFloorSummary(floorId: Int): Response<com.parksmart.app.data.remote.dto.FloorSummaryDto> =
        throw UnsupportedOperationException()
    override suspend fun getSlotsByFloor(floorId: Int): Response<com.parksmart.app.data.remote.dto.FloorSlotsResponseDto> =
        throw UnsupportedOperationException()
    override suspend fun getSlotsByFloorForInterval(floorId: Int, startTime: String?, endTime: String?): Response<com.parksmart.app.data.remote.dto.FloorSlotsResponseDto> =
        throw UnsupportedOperationException()
    override suspend fun getSlotAvailability(slotId: Int, startTime: String, endTime: String): Response<com.parksmart.app.data.remote.dto.SlotAvailabilityResponseDto> =
        throw UnsupportedOperationException()
    override suspend fun getSlotById(slotId: Int): Response<com.parksmart.app.data.remote.dto.ParkingSlotResponseDto> =
        throw UnsupportedOperationException()
    override suspend fun getParkingRecommendations(
        floorId: Int,
        vehicleType: String,
        needEv: Boolean,
        needAccessible: Boolean
    ): Response<com.parksmart.app.data.remote.dto.RecommendationResponseDto> =
        throw UnsupportedOperationException()
    override suspend fun getMyReservations(): Response<List<com.parksmart.app.data.remote.dto.ReservationResponseDto>> =
        throw UnsupportedOperationException()
    override suspend fun getReservationDetail(reservationId: Int): Response<com.parksmart.app.data.remote.dto.ReservationResponseDto> =
        throw UnsupportedOperationException()
    override suspend fun createReservation(request: com.parksmart.app.data.remote.dto.ReservationCreateRequest): Response<com.parksmart.app.data.remote.dto.ReservationResponseDto> =
        throw UnsupportedOperationException()
    override suspend fun cancelReservation(reservationId: Int): Response<com.parksmart.app.data.remote.dto.ReservationResponseDto> =
        throw UnsupportedOperationException()
    override suspend fun checkIn(request: com.parksmart.app.data.remote.dto.CheckInRequestDto): Response<com.parksmart.app.data.remote.dto.CheckInResponseDto> =
        throw UnsupportedOperationException()
    override suspend fun checkOut(request: com.parksmart.app.data.remote.dto.CheckOutRequestDto): Response<com.parksmart.app.data.remote.dto.CheckOutResponseDto> =
        throw UnsupportedOperationException()
    override suspend fun validateEntranceQr(request: com.parksmart.app.data.remote.dto.EntranceValidationRequestDto): Response<com.parksmart.app.data.remote.dto.EntranceValidationResponseDto> =
        throw UnsupportedOperationException()
    override suspend fun getActiveSession(): Response<com.parksmart.app.data.remote.dto.ActiveSessionDetailDto?> =
        throw UnsupportedOperationException()
    override suspend fun getMySessions(): Response<List<com.parksmart.app.data.remote.dto.ParkingSessionDto>> =
        throw UnsupportedOperationException()
    override suspend fun getPaymentHistory(): Response<com.parksmart.app.data.remote.dto.PaymentHistoryResponseDto> =
        throw UnsupportedOperationException()
    override suspend fun getNotifications(): Response<List<com.parksmart.app.data.remote.dto.NotificationDto>> =
        throw UnsupportedOperationException()
    override suspend fun markNotificationRead(notificationId: Int, request: com.parksmart.app.data.remote.dto.NotificationReadUpdateRequest): Response<com.parksmart.app.data.remote.dto.NotificationDto> =
        throw UnsupportedOperationException()
    override suspend fun markAllNotificationsRead(): Response<com.parksmart.app.data.remote.dto.GenericMessageResponseDto> =
        throw UnsupportedOperationException()
}
