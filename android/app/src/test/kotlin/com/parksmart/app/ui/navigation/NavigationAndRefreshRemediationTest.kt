package com.parksmart.app.ui.navigation

import android.content.Context
import androidx.navigation3.runtime.NavKey
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.parksmart.app.ActiveSessionKey
import com.parksmart.app.AdminRestrictedKey
import com.parksmart.app.AuthKey
import com.parksmart.app.BookingsKey
import com.parksmart.app.HomeKey
import com.parksmart.app.MallDetailKey
import com.parksmart.app.NotificationsKey
import com.parksmart.app.ParkingLayoutKey
import com.parksmart.app.ProfileKey
import com.parksmart.app.applyAuthenticatedDestination
import com.parksmart.app.currentCustomerTab
import com.parksmart.app.enforceRoleBackStackGuard
import com.parksmart.app.navigateToCustomerTab
import com.parksmart.app.pushSingleTop
import com.parksmart.app.resolvePostAuthDestination
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.remote.dto.ActiveSessionDetailDto
import com.parksmart.app.data.remote.dto.CheckInRequestDto
import com.parksmart.app.data.remote.dto.CheckInResponseDto
import com.parksmart.app.data.remote.dto.CheckOutRequestDto
import com.parksmart.app.data.remote.dto.CheckOutResponseDto
import com.parksmart.app.data.remote.dto.GenericMessageResponseDto
import com.parksmart.app.data.remote.dto.MallResponseDto
import com.parksmart.app.data.remote.dto.NotificationDto
import com.parksmart.app.data.remote.dto.ReservationCreateRequest
import com.parksmart.app.data.remote.dto.ReservationResponseDto
import com.parksmart.app.data.remote.dto.UserResponseDto
import com.parksmart.app.data.remote.ws.ConnectionStatus
import com.parksmart.app.data.remote.ws.ParkingWebSocketClient
import com.parksmart.app.data.remote.ws.WebSocketTransport
import com.parksmart.app.data.repository.ParkSmartRepository
import com.parksmart.app.notifications.NotificationScheduler
import com.parksmart.app.ui.auth.FakeBaseApiService
import com.parksmart.app.ui.viewmodel.HomeViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import retrofit2.Response

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class NavigationAndRefreshRemediationTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var tokenManager: AuthTokenManager

    private val customerUser = UserResponseDto(
        id = 42,
        email = "driver@baypilot.io",
        fullName = "Aarav Driver",
        phone = "+91 9876543210",
        role = "customer",
        createdAt = "2026-01-01T00:00:00Z"
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        try {
            WorkManagerTestInitHelper.initializeTestWorkManager(context)
        } catch (_: IllegalStateException) {
            // WorkManager already initialized in Robolectric process
        }
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
        tokenManager = AuthTokenManager.getInstance(context)
        tokenManager.clearSession()
        tokenManager.saveSession("jwt-customer-42", customerUser)
        ShadowLooper.idleMainLooper()
    }

    @After
    fun tearDown() {
        ShadowLooper.idleMainLooper()
        tokenManager.clearSession()
        ShadowLooper.idleMainLooper()
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
        Dispatchers.resetMain()
    }

    // --- 1. Bottom-tab navigation backstack deduplication ---

    @Test
    fun bottomTabSwitchingNeverStacksDuplicateTabEntriesAndExitsCleanly() {
        val backStack = mutableListOf<NavKey>(HomeKey)

        // Repeated Home -> Bookings -> Profile -> Bookings -> Profile -> Home cycle
        navigateToCustomerTab(backStack, "bookings")
        assertEquals(listOf<NavKey>(HomeKey, BookingsKey), backStack)
        assertEquals("bookings", currentCustomerTab(backStack.lastOrNull()))

        // Re-selecting current tab is a no-op
        navigateToCustomerTab(backStack, "bookings")
        assertEquals(listOf<NavKey>(HomeKey, BookingsKey), backStack)

        navigateToCustomerTab(backStack, "profile")
        assertEquals(listOf<NavKey>(HomeKey, ProfileKey), backStack)
        assertEquals("profile", currentCustomerTab(backStack.lastOrNull()))

        navigateToCustomerTab(backStack, "bookings")
        assertEquals(listOf<NavKey>(HomeKey, BookingsKey), backStack)

        navigateToCustomerTab(backStack, "profile")
        assertEquals(listOf<NavKey>(HomeKey, ProfileKey), backStack)

        // Pressing Back from Profile returns cleanly to Home in 1 step
        if (backStack.size > 1) backStack.removeLastOrNull()
        assertEquals(listOf<NavKey>(HomeKey), backStack)
        assertEquals("home", currentCustomerTab(backStack.lastOrNull()))
        assertEquals(1, backStack.size)
    }

    @Test
    fun homeTabSelectionPreservesHomeRootAcrossNestedFlows() {
        val backStack = mutableListOf<NavKey>(HomeKey, MallDetailKey(1), ParkingLayoutKey(1, 1))

        // Confirming slot pops layout & mall detail and moves to single Bookings tab above HomeKey
        backStack.removeLastOrNull()
        backStack.removeLastOrNull()
        navigateToCustomerTab(backStack, "bookings")
        assertEquals(listOf<NavKey>(HomeKey, BookingsKey), backStack)

        // Switching to Home pops back to original HomeKey without duplicating it
        navigateToCustomerTab(backStack, "home")
        assertEquals(listOf<NavKey>(HomeKey), backStack)
    }

    @Test
    fun deepLinksAndSecondaryRoutesDoNotDuplicateTabEntries() {
        val backStack = mutableListOf<NavKey>(HomeKey, BookingsKey, NotificationsKey)

        // Notifications -> View Bookings pops Notifications and keeps existing single BookingsKey
        backStack.removeLastOrNull()
        navigateToCustomerTab(backStack, "bookings")
        assertEquals(listOf<NavKey>(HomeKey, BookingsKey), backStack)

        // Push single top avoids duplicating detail keys
        pushSingleTop(backStack, ActiveSessionKey)
        pushSingleTop(backStack, ActiveSessionKey)
        assertEquals(listOf<NavKey>(HomeKey, BookingsKey, ActiveSessionKey), backStack)
    }

    // --- 2. Home refresh-on-return, mutation invalidation & request coalescing ---

    @Test
    fun homeRefreshSkipsRedundantCallsWhenFreshAndRefreshesOnMutationOrStaleness() = runTest {
        var nowMs = 1_000_000L
        var availableSpots = 9
        var confirmedBookings = emptyList<ReservationResponseDto>()
        var unreadCount = 2

        val api = object : FakeBaseApiService() {
            var mallsCalls = 0
            var sessionCalls = 0
            var resCalls = 0
            var notifCalls = 0

            override suspend fun getAllMalls(): Response<List<MallResponseDto>> {
                mallsCalls++
                return Response.success(
                    listOf(
                        MallResponseDto(
                            id = 1,
                            name = "Phoenix Marketcity",
                            slug = "phoenix",
                            address = "Whitefield",
                            city = "Bangalore",
                            totalFloors = 2,
                            evChargingAvailable = true,
                            accessibleParkingAvailable = true,
                            baseHourlyRate = 40.0,
                            totalCapacity = 20,
                            availableCount = availableSpots,
                            isActive = true
                        )
                    )
                )
            }

            override suspend fun getActiveSession(): Response<ActiveSessionDetailDto?> {
                sessionCalls++
                return Response.success(null)
            }

            override suspend fun getMyReservations(): Response<List<ReservationResponseDto>> {
                resCalls++
                return Response.success(confirmedBookings)
            }

            override suspend fun getNotifications(): Response<List<NotificationDto>> {
                notifCalls++
                val items = (1..unreadCount).map { idx ->
                    NotificationDto(
                        id = idx,
                        userId = customerUser.id,
                        title = "Alert $idx",
                        message = "Message $idx",
                        notificationType = "INFO",
                        isRead = false,
                        createdAt = "2026-11-26T00:00:00Z"
                    )
                }
                return Response.success(items)
            }

            override suspend fun createReservation(request: ReservationCreateRequest): Response<ReservationResponseDto> {
                availableSpots = 8
                val dto = ReservationResponseDto(
                    id = 99,
                    reservationCode = "RES-NEW99",
                    userId = customerUser.id,
                    slotId = request.slotId,
                    slotCode = "F1-01",
                    floorCode = "F1",
                    mallName = "Phoenix Marketcity",
                    vehiclePlate = request.licensePlate ?: "KA01AB1234",
                    status = "CONFIRMED",
                    paymentStatus = "PAID",
                    qrToken = "QR-NEW99",
                    startTime = "2026-11-26T10:00:00Z",
                    endTime = "2026-11-26T12:00:00Z",
                    totalAmount = 80.0
                )
                confirmedBookings = listOf(dto)
                return Response.success(dto)
            }

            override suspend fun cancelReservation(reservationId: Int): Response<ReservationResponseDto> {
                availableSpots = 9
                confirmedBookings = emptyList()
                return Response.success(
                    ReservationResponseDto(
                        id = reservationId,
                        reservationCode = "RES-NEW99",
                        userId = customerUser.id,
                        slotId = 101,
                        status = "CANCELLED",
                        paymentStatus = "REFUNDED"
                    )
                )
            }

            override suspend fun markAllNotificationsRead(): Response<GenericMessageResponseDto> {
                unreadCount = 0
                return Response.success(GenericMessageResponseDto(success = true, updatedCount = 2))
            }
        }

        val repo = ParkSmartRepository(context, api = api, tokenManager = tokenManager)
        val homeVm = HomeViewModel(
            repository = repo,
            enablePolling = false,
            nowProvider = { nowMs },
            freshnessWindowMs = 10_000L
        )
        advanceUntilIdle()

        assertEquals(1, api.mallsCalls)
        assertEquals(9, homeVm.uiState.value.malls.first().availableSpots)

        // Preserves search & filter state while switching tabs quickly (< freshnessWindowMs)
        homeVm.onSearchQueryChanged("Phoenix")
        homeVm.onFilterSelected("EV Charging")
        nowMs += 2_000L
        homeVm.refreshIfStale()
        advanceUntilIdle()

        // No redundant backend fetches when data is fresh and unmutated
        assertEquals(1, api.mallsCalls)
        assertEquals(1, api.sessionCalls)
        assertEquals(1, api.resCalls)
        assertEquals(1, api.notifCalls)
        assertEquals("Phoenix", homeVm.uiState.value.searchQuery)
        assertEquals("EV Charging", homeVm.uiState.value.selectedFilter)

        // Mutating reservation within 1s marks Home dirty -> return refresh runs immediately
        nowMs += 500L
        val createResult = repo.createPendingReservation(slotId = 101, mallId = 1)
        assertTrue(createResult.isSuccess)
        homeVm.refreshIfStale()
        advanceUntilIdle()

        assertEquals(2, api.mallsCalls)
        assertEquals(8, homeVm.uiState.value.malls.first().availableSpots)
        assertEquals("RES-NEW99", homeVm.uiState.value.activeBooking?.reservationCode)

        // Cancellation within 500ms also immediately invalidates Home cards on return
        nowMs += 500L
        val cancelResult = repo.cancelReservation(99)
        assertTrue(cancelResult.isSuccess)
        homeVm.refreshIfStale()
        advanceUntilIdle()

        assertEquals(3, api.mallsCalls)
        assertEquals(9, homeVm.uiState.value.malls.first().availableSpots)
        assertNull(homeVm.uiState.value.activeBooking)

        // Marking notifications read within 500ms updates unread badge count on return
        nowMs += 500L
        assertTrue(repo.markAllNotificationsRead().isSuccess)
        homeVm.refreshIfStale()
        advanceUntilIdle()
        assertEquals(4, api.mallsCalls)
        assertEquals(0, homeVm.uiState.value.unreadNotificationCount)

        // Returning after > freshnessWindowMs (11s) triggers staleness refresh
        nowMs += 11_000L
        homeVm.refreshIfStale()
        advanceUntilIdle()
        assertEquals(5, api.mallsCalls)
    }

    @Test
    fun checkInAndCheckOutInvalidateHomeFreshnessAndCoalesceConcurrentRefreshes() = runTest {
        val nowMs = 5_000_000L
        val firstBatchGate = CompletableDeferred<Unit>()
        var checkInGate = false

        val api = object : FakeBaseApiService() {
            var mallsCalls = 0

            override suspend fun getAllMalls(): Response<List<MallResponseDto>> {
                mallsCalls++
                if (mallsCalls == 1) {
                    firstBatchGate.await()
                }
                return Response.success(
                    listOf(
                        MallResponseDto(
                            id = 1,
                            name = "Nexus",
                            slug = "nexus",
                            address = "BLR",
                            city = "Bangalore",
                            totalFloors = 1,
                            evChargingAvailable = false,
                            accessibleParkingAvailable = false,
                            baseHourlyRate = 40.0,
                            totalCapacity = 10,
                            availableCount = if (checkInGate) 4 else 5,
                            isActive = true
                        )
                    )
                )
            }

            override suspend fun getActiveSession(): Response<ActiveSessionDetailDto?> =
                Response.success(
                    if (checkInGate) {
                        ActiveSessionDetailDto(
                            id = 55,
                            sessionCode = "SES-55",
                            slotId = 102,
                            slotCode = "F1-02",
                            floorCode = "F1",
                            mallName = "Nexus",
                            userId = customerUser.id,
                            entryTime = "2026-11-26T10:00:00Z",
                            status = "ACTIVE",
                            vehiclePlate = "KA01XY9999",
                            baseHourlyRate = 40.0,
                            gracePeriodMinutes = 15,
                            overstayPenaltyRate = 20.0
                        )
                    } else {
                        null
                    }
                )

            override suspend fun getMyReservations(): Response<List<ReservationResponseDto>> =
                Response.success(emptyList())

            override suspend fun getNotifications(): Response<List<NotificationDto>> =
                Response.success(emptyList())

            override suspend fun checkIn(request: CheckInRequestDto): Response<CheckInResponseDto> {
                checkInGate = true
                return Response.success(
                    CheckInResponseDto(
                        success = true,
                        message = "Checked in",
                        sessionId = 55,
                        sessionCode = "SES-55",
                        slotCode = "F1-02",
                        floorCode = "F1",
                        mallName = "Nexus",
                        entryTime = "2026-11-26T10:00:00Z"
                    )
                )
            }

            override suspend fun checkOut(request: CheckOutRequestDto): Response<CheckOutResponseDto> {
                checkInGate = false
                return Response.success(
                    CheckOutResponseDto(
                        success = true,
                        message = "Checked out",
                        sessionId = 55,
                        durationMinutes = 30,
                        totalFee = 40.0,
                        paymentStatus = "PAID",
                        exitTime = "2026-11-26T10:30:00Z"
                    )
                )
            }
        }

        val repo = ParkSmartRepository(context, api = api, tokenManager = tokenManager)
        val homeVm = HomeViewModel(repo, enablePolling = false, nowProvider = { nowMs })
        runCurrent()

        // While initial load is suspended, multiple refreshIfStale calls coalesce into the in-flight job
        homeVm.refreshIfStale()
        homeVm.refreshIfStale()
        homeVm.refreshIfStale()
        firstBatchGate.complete(Unit)
        advanceUntilIdle()
        assertEquals("Concurrent unmutated refreshes must coalesce to 1 batch", 1, api.mallsCalls)

        // Check-in immediately invalidates Home
        assertTrue(repo.checkIn("QR-55").isSuccess)
        homeVm.refreshIfStale()
        advanceUntilIdle()
        assertEquals(2, api.mallsCalls)
        assertEquals("SES-55", homeVm.uiState.value.activeSession?.sessionCode)

        // Check-out immediately clears active session card on Home return
        assertTrue(repo.checkOut(sessionId = 55).isSuccess)
        homeVm.refreshIfStale()
        advanceUntilIdle()
        assertEquals(3, api.mallsCalls)
        assertNull(homeVm.uiState.value.activeSession)
    }

    @Test
    fun tabSwitchingDoesNotDisconnectAuthenticatedWebSocketSession() {
        val fakeSockets = mutableListOf<FakeSocketHandle>()
        val transport = object : WebSocketTransport {
            override fun open(request: Request, listener: WebSocketListener): WebSocket {
                val handle = FakeSocketHandle(request.url.toString(), listener)
                fakeSockets.add(handle)
                return handle
            }
        }
        val wsClient = ParkingWebSocketClient(context, transport, testDispatcher, enableHeartbeat = false)
        val repo = ParkSmartRepository(
            context = context,
            api = object : FakeBaseApiService() {},
            tokenManager = tokenManager,
            webSocketClient = wsClient
        )

        repo.activateWebSocketSession()
        assertEquals(1, fakeSockets.size)
        fakeSockets.first().open()
        assertEquals(ConnectionStatus.CONNECTED, wsClient.connectionStatus.value)

        val backStack = mutableListOf<NavKey>(HomeKey)
        navigateToCustomerTab(backStack, "bookings")
        navigateToCustomerTab(backStack, "profile")
        navigateToCustomerTab(backStack, "home")

        assertEquals(ConnectionStatus.CONNECTED, wsClient.connectionStatus.value)
        assertEquals(1, fakeSockets.size)

        // Sign out still cleanly terminates the authenticated WebSocket
        tokenManager.clearSession()
        assertEquals(ConnectionStatus.DISCONNECTED, wsClient.connectionStatus.value)
        repo.webSocketSessionManager.release()
    }

    @Test
    fun roleBasedRoutingSeparatesCustomerAdminAndUnknownRolesWithoutBackLeakage() {
        val adminUser = UserResponseDto(
            id = 1,
            email = "admin@parksmart.com",
            fullName = "Admin Operator",
            phone = null,
            role = "admin",
            createdAt = "2026-01-01T00:00:00Z"
        )
        val unknownUser = UserResponseDto(
            id = 99,
            email = "mystery@parksmart.com",
            fullName = "Unknown",
            phone = null,
            role = "guest_invalid",
            createdAt = null
        )

        // 1. Server-verified resolution
        assertEquals(HomeKey, resolvePostAuthDestination(customerUser))
        assertEquals(AdminRestrictedKey, resolvePostAuthDestination(adminUser))
        assertEquals(AuthKey, resolvePostAuthDestination(unknownUser))
        assertEquals(AuthKey, resolvePostAuthDestination(null))

        // 2. Switching from populated customer stack to admin clears every customer route
        val backStack = mutableListOf<NavKey>(HomeKey, MallDetailKey(1), ParkingLayoutKey(1, 1))
        applyAuthenticatedDestination(backStack, adminUser)
        assertEquals(listOf<NavKey>(AdminRestrictedKey), backStack)

        // 3. Attempting to push a customer route while signed in as admin is reverted by guard
        backStack.add(HomeKey)
        val enforcedAdmin = enforceRoleBackStackGuard(backStack, token = "jwt-admin-1", user = adminUser)
        assertTrue(enforcedAdmin)
        assertEquals(listOf<NavKey>(AdminRestrictedKey), backStack)

        // 4. Customer attempting to sit on AdminRestrictedKey is redirected back to HomeKey
        val strayAdminStack = mutableListOf<NavKey>(AdminRestrictedKey)
        val enforcedCustomer = enforceRoleBackStackGuard(strayAdminStack, token = "jwt-customer-42", user = customerUser)
        assertTrue(enforcedCustomer)
        assertEquals(listOf<NavKey>(HomeKey), strayAdminStack)

        // 5. Cleared token / unknown role fails closed to AuthKey
        val expiredStack = mutableListOf<NavKey>(HomeKey, BookingsKey)
        val enforcedLoggedOut = enforceRoleBackStackGuard(expiredStack, token = null, user = null)
        assertTrue(enforcedLoggedOut)
        assertEquals(listOf<NavKey>(AuthKey), expiredStack)
    }

    private class FakeSocketHandle(
        val url: String,
        private val listener: WebSocketListener
    ) : WebSocket {
        var closed = false

        fun open() {
            val response = okhttp3.Response.Builder()
                .request(Request.Builder().url(url).build())
                .protocol(okhttp3.Protocol.HTTP_1_1)
                .code(101)
                .message("Switching Protocols")
                .build()
            listener.onOpen(this, response)
        }

        override fun request(): Request = Request.Builder().url(url).build()
        override fun queueSize(): Long = 0L
        override fun send(text: String): Boolean = !closed
        override fun send(bytes: okio.ByteString): Boolean = !closed
        override fun close(code: Int, reason: String?): Boolean {
            closed = true
            listener.onClosed(this, code, reason ?: "")
            return true
        }
        override fun cancel() {
            closed = true
        }
    }
}
