package com.parksmart.app.ui.home

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.model.Floor
import com.parksmart.app.data.model.Mall
import com.parksmart.app.data.remote.dto.ActiveSessionDetailDto
import com.parksmart.app.data.remote.dto.FloorSummaryDto
import com.parksmart.app.data.remote.dto.MallDetailResponseDto
import com.parksmart.app.data.remote.dto.MallResponseDto
import com.parksmart.app.data.remote.dto.NotificationDto
import com.parksmart.app.data.remote.dto.ReservationResponseDto
import com.parksmart.app.data.remote.dto.UserResponseDto
import com.parksmart.app.data.repository.ParkSmartRepository
import com.parksmart.app.notifications.NotificationScheduler
import com.parksmart.app.ui.auth.FakeBaseApiService
import com.parksmart.app.ui.viewmodel.HomeViewModel
import com.parksmart.app.ui.viewmodel.MallDetailViewModel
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class HomeAndDiscoveryTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var tokenManager: AuthTokenManager

    private val sampleMall1 = MallResponseDto(
        id = 1,
        name = "Nexus Grand Mall & Commercial Towers",
        slug = "nexus-grand-mall",
        address = "Koramangala 7th Block, 80 Feet Road",
        city = "Bangalore",
        latitude = 12.9352,
        longitude = 77.6245,
        imageUrl = "https://images.unsplash.com/photo-1519567241046",
        description = "Premium shopping destination with EV fast charging",
        totalFloors = 3,
        evChargingAvailable = true,
        accessibleParkingAvailable = true,
        baseHourlyRate = 40.0,
        contactNumber = "+91 80 4920 1000",
        totalCapacity = 54,
        availableCount = 39,
        isActive = true
    )

    private val sampleMall2 = MallResponseDto(
        id = 2,
        name = "Orion Smart Commercial Plaza",
        slug = "orion-smart-plaza",
        address = "Dr. Rajkumar Road, Rajajinagar",
        city = "Bangalore",
        latitude = 13.0112,
        longitude = 77.5550,
        imageUrl = null,
        description = "Modern retail center",
        totalFloors = 2,
        evChargingAvailable = false,
        accessibleParkingAvailable = true,
        baseHourlyRate = 50.0,
        contactNumber = "+91 80 2234 5678",
        totalCapacity = 40,
        availableCount = 0, // Full
        isActive = true
    )

    private val sampleFloor1 = FloorSummaryDto(
        id = 1,
        floorCode = "B1",
        name = "Basement 1 (EV Hub)",
        floorLevel = 1,
        totalSlots = 20,
        availableSlots = 10,
        occupiedSlots = 9,
        reservedSlots = 1,
        maintenanceSlots = 0,
        evSlots = 4,
        accessibleSlots = 2,
        isActive = true
    )

    private val sampleFloor2 = FloorSummaryDto(
        id = 2,
        floorCode = "B2",
        name = "Basement 2 (General)",
        floorLevel = 2,
        totalSlots = 18,
        availableSlots = 15,
        occupiedSlots = 3,
        reservedSlots = 0,
        maintenanceSlots = 0,
        evSlots = 0,
        accessibleSlots = 1,
        isActive = true
    )

    private val sampleUser = UserResponseDto(
        id = 2,
        email = "demo@parksmart.com",
        fullName = "Rahul S. Sharma",
        phone = "+91 98765 43210",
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
        tokenManager.saveSession("test_token", sampleUser)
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

    // --- Search & Filtering Tests ---

    @Test
    fun testMallFilteringBySearchQueryCaseInsensitive() = runTest {
        val fakeApi = object : FakeBaseApiService() {
            override suspend fun getAllMalls(): Response<List<MallResponseDto>> =
                Response.success(listOf(sampleMall1, sampleMall2))
            override suspend fun getActiveSession(): Response<ActiveSessionDetailDto?> =
                Response.success(null)
            override suspend fun getMyReservations(): Response<List<ReservationResponseDto>> =
                Response.success(emptyList())
            override suspend fun getNotifications(): Response<List<NotificationDto>> =
                Response.success(emptyList())
        }
        val repo = ParkSmartRepository(context, api = fakeApi, tokenManager = tokenManager)
        val homeVm = HomeViewModel(repo, enablePolling = false)

        advanceUntilIdle()

        // 1. All malls initially
        assertEquals(2, homeVm.uiState.value.filteredMalls.size)

        // 2. Search by partial name lowercase
        homeVm.onSearchQueryChanged("nexus")
        assertEquals(1, homeVm.uiState.value.filteredMalls.size)
        assertEquals("Nexus Grand Mall & Commercial Towers", homeVm.uiState.value.filteredMalls[0].name)

        // 3. Search by partial address uppercase
        homeVm.onSearchQueryChanged("RAJAJINAGAR")
        assertEquals(1, homeVm.uiState.value.filteredMalls.size)
        assertEquals("Orion Smart Commercial Plaza", homeVm.uiState.value.filteredMalls[0].name)

        // 4. Search by city
        homeVm.onSearchQueryChanged("bangalore")
        assertEquals(2, homeVm.uiState.value.filteredMalls.size)

        // 5. Search non-matching query
        homeVm.onSearchQueryChanged("NonExistentFacility123")
        assertEquals(0, homeVm.uiState.value.filteredMalls.size)
    }

    @Test
    fun testMallCategoryFilters() = runTest {
        val fakeApi = object : FakeBaseApiService() {
            override suspend fun getAllMalls(): Response<List<MallResponseDto>> =
                Response.success(listOf(sampleMall1, sampleMall2))
            override suspend fun getActiveSession(): Response<ActiveSessionDetailDto?> =
                Response.success(null)
            override suspend fun getMyReservations(): Response<List<ReservationResponseDto>> =
                Response.success(emptyList())
            override suspend fun getNotifications(): Response<List<NotificationDto>> =
                Response.success(emptyList())
        }
        val repo = ParkSmartRepository(context, api = fakeApi, tokenManager = tokenManager)
        val homeVm = HomeViewModel(repo, enablePolling = false)

        advanceUntilIdle()

        // 1. "Available Spots" filter - Mall 1 has 39 free, Mall 2 has 0
        homeVm.onFilterSelected("Available Spots")
        assertEquals(1, homeVm.uiState.value.filteredMalls.size)
        assertEquals(1, homeVm.uiState.value.filteredMalls[0].id)

        // 2. "EV Charging" filter - Mall 1 has EV, Mall 2 has no EV
        homeVm.onFilterSelected("EV Charging")
        assertEquals(1, homeVm.uiState.value.filteredMalls.size)
        assertEquals("Nexus Grand Mall & Commercial Towers", homeVm.uiState.value.filteredMalls[0].name)

        // 3. "Accessible Parking" filter - Both malls support accessible parking
        homeVm.onFilterSelected("Accessible Parking")
        assertEquals(2, homeVm.uiState.value.filteredMalls.size)

        // 4. Reset to "All Facilities"
        homeVm.onFilterSelected("All Facilities")
        assertEquals(2, homeVm.uiState.value.filteredMalls.size)
    }

    @Test
    fun testClearSearchAndClearAllFilters() = runTest {
        val fakeApi = object : FakeBaseApiService() {
            override suspend fun getAllMalls(): Response<List<MallResponseDto>> =
                Response.success(listOf(sampleMall1, sampleMall2))
            override suspend fun getActiveSession(): Response<ActiveSessionDetailDto?> =
                Response.success(null)
            override suspend fun getMyReservations(): Response<List<ReservationResponseDto>> =
                Response.success(emptyList())
            override suspend fun getNotifications(): Response<List<NotificationDto>> =
                Response.success(emptyList())
        }
        val repo = ParkSmartRepository(context, api = fakeApi, tokenManager = tokenManager)
        val homeVm = HomeViewModel(repo, enablePolling = false)

        advanceUntilIdle()

        homeVm.onSearchQueryChanged("nexus")
        assertEquals("nexus", homeVm.uiState.value.searchQuery)
        assertEquals(1, homeVm.uiState.value.filteredMalls.size)

        homeVm.clearSearch()
        assertEquals("", homeVm.uiState.value.searchQuery)
        assertEquals(2, homeVm.uiState.value.filteredMalls.size)

        homeVm.onSearchQueryChanged("orion")
        homeVm.onFilterSelected("Available Spots")
        homeVm.clearAllFilters()
        assertEquals("", homeVm.uiState.value.searchQuery)
        assertEquals("All Facilities", homeVm.uiState.value.selectedFilter)
        assertEquals(2, homeVm.uiState.value.filteredMalls.size)
    }

    // --- Removal of Invented Data & Truthful Repository Mapping ---

    @Test
    fun testInventedDataRemovalInRepositoryMapping() = runTest {
        val fakeApi = object : FakeBaseApiService() {
            override suspend fun getAllMalls(): Response<List<MallResponseDto>> =
                Response.success(listOf(sampleMall1))
        }
        val repo = ParkSmartRepository(context, api = fakeApi, tokenManager = tokenManager)
        val result = repo.getMalls()

        assertTrue(result.isSuccess)
        val mall = result.getOrNull()!!.first()

        // 1. Rating must be null (never invent 4.8 stars)
        assertNull("Rating must not be fabricated when backend has no rating column", mall.rating)

        // 2. Distance must be null (never invent 1.2 km without GPS calculation)
        assertNull("Distance must not be fabricated without location provider", mall.distanceKm)

        // 3. Amenities must only contain verified backend capabilities
        assertTrue("EV Charging must be present when evChargingAvailable is true", mall.amenities.contains("EV Charging"))
        assertTrue("Accessible Parking must be present when accessibleParkingAvailable is true", mall.amenities.contains("Accessible Parking"))
        assertFalse("Must not invent Automated ANPR Gates", mall.amenities.contains("Automated ANPR Gates"))
        assertFalse("Must not invent Covered Bays", mall.amenities.contains("Covered Bays"))
        assertFalse("Must not invent 24/7 Security", mall.amenities.contains("24/7 Security"))
    }

    @Test
    fun testFloorSummaryCapacityAndStatusMapping() = runTest {
        val detailDto = MallDetailResponseDto(
            id = 1,
            name = "Nexus Grand Mall & Commercial Towers",
            slug = "nexus-grand-mall",
            address = "Koramangala 7th Block",
            city = "Bangalore",
            totalFloors = 2,
            evChargingAvailable = true,
            accessibleParkingAvailable = true,
            baseHourlyRate = 40.0,
            totalCapacity = 38,
            availableCount = 25,
            isActive = true,
            floors = listOf(sampleFloor1, sampleFloor2)
        )

        val fakeApi = object : FakeBaseApiService() {
            override suspend fun getMallDetail(mallId: Int): Response<MallDetailResponseDto> =
                Response.success(detailDto)
        }
        val repo = ParkSmartRepository(context, api = fakeApi, tokenManager = tokenManager)
        val result = repo.getMallDetail(1)

        assertTrue(result.isSuccess)
        val mall = result.getOrNull()!!
        assertEquals(2, mall.floors.size)

        val f1 = mall.floors[0]
        assertEquals("B1", f1.floorCode)
        assertEquals(20, f1.totalSlots)
        assertEquals(10, f1.availableSlots)
        assertEquals(9, f1.occupiedSlots)
        assertEquals(1, f1.reservedSlots)
        assertEquals(4, f1.evSlots)
        assertEquals(2, f1.accessibleSlots)

        val f2 = mall.floors[1]
        assertEquals("B2", f2.floorCode)
        assertEquals(18, f2.totalSlots)
        assertEquals(15, f2.availableSlots)
        assertEquals(0, f2.evSlots)
    }

    // --- Active Session & Upcoming Reservation Display ---

    @Test
    fun testActiveSessionExposedWhenPresent() = runTest {
        val activeSessionDto = ActiveSessionDetailDto(
            id = 20,
            sessionCode = "SES-4B030C08",
            reservationId = 27,
            slotId = 12,
            slotCode = "B1-B02",
            floorCode = "B1",
            mallName = "Nexus Grand Mall & Commercial Towers",
            userId = 2,
            entryTime = "2026-11-12T08:13:53Z",
            status = "ACTIVE",
            vehiclePlate = "KA 03 MH 4921",
            isOverstay = false,
            serverCurrentTime = "2026-11-12T09:00:00Z"
        )

        val fakeApi = object : FakeBaseApiService() {
            override suspend fun getAllMalls(): Response<List<MallResponseDto>> =
                Response.success(listOf(sampleMall1))
            override suspend fun getActiveSession(): Response<ActiveSessionDetailDto?> =
                Response.success(activeSessionDto)
            override suspend fun getMyReservations(): Response<List<ReservationResponseDto>> =
                Response.success(emptyList())
            override suspend fun getNotifications(): Response<List<NotificationDto>> =
                Response.success(emptyList())
        }
        val repo = ParkSmartRepository(context, api = fakeApi, tokenManager = tokenManager)
        val homeVm = HomeViewModel(repo, enablePolling = false)

        advanceUntilIdle()

        assertNotNull("Active session must be present", homeVm.uiState.value.activeSession)
        assertEquals(20, homeVm.uiState.value.activeSession?.id)
        assertEquals("B1-B02", homeVm.uiState.value.activeSession?.slotCode)
        assertEquals("KA 03 MH 4921", homeVm.uiState.value.activeSession?.vehiclePlate)
    }

    @Test
    fun testUpcomingHoldExposedWhenNoActiveSession() = runTest {
        val upcomingReservation = ReservationResponseDto(
            id = 35,
            reservationCode = "RES-998877",
            userId = 2,
            slotId = 15,
            slotCode = "B1-A05",
            floorCode = "B1",
            mallName = "Nexus Grand Mall & Commercial Towers",
            startTime = "2026-11-16T14:00:00Z",
            endTime = "2026-11-16T16:00:00Z",
            status = "CONFIRMED",
            paymentStatus = "PAID",
            qrToken = "valid_token",
            createdAt = "2026-11-16T13:00:00Z"
        )

        val fakeApi = object : FakeBaseApiService() {
            override suspend fun getAllMalls(): Response<List<MallResponseDto>> =
                Response.success(listOf(sampleMall1))
            override suspend fun getActiveSession(): Response<ActiveSessionDetailDto?> =
                Response.success(null)
            override suspend fun getMyReservations(): Response<List<ReservationResponseDto>> =
                Response.success(listOf(upcomingReservation))
            override suspend fun getNotifications(): Response<List<NotificationDto>> =
                Response.success(emptyList())
        }
        val repo = ParkSmartRepository(context, api = fakeApi, tokenManager = tokenManager)
        val homeVm = HomeViewModel(repo, enablePolling = false)

        advanceUntilIdle()

        assertNull("Active session should be null", homeVm.uiState.value.activeSession)
        assertNotNull("Upcoming booking must be exposed", homeVm.uiState.value.activeBooking)
        assertEquals("RES-998877", homeVm.uiState.value.activeBooking?.reservationCode)
        assertEquals("B1-A05", homeVm.uiState.value.activeBooking?.slotCode)
    }

    // --- Unread Notifications Count ---

    @Test
    fun testUnreadNotificationsCalculation() = runTest {
        val notifs = listOf(
            NotificationDto(id = 1, userId = 2, title = "A", message = "M1", notificationType = "hold", isRead = false, createdAt = "2026-11-16T10:00:00Z"),
            NotificationDto(id = 2, userId = 2, title = "B", message = "M2", notificationType = "hold", isRead = true, createdAt = "2026-11-16T09:00:00Z"),
            NotificationDto(id = 3, userId = 2, title = "C", message = "M3", notificationType = "hold", isRead = false, createdAt = "2026-11-16T08:00:00Z")
        )

        val fakeApi = object : FakeBaseApiService() {
            override suspend fun getAllMalls(): Response<List<MallResponseDto>> =
                Response.success(listOf(sampleMall1))
            override suspend fun getActiveSession(): Response<ActiveSessionDetailDto?> =
                Response.success(null)
            override suspend fun getMyReservations(): Response<List<ReservationResponseDto>> =
                Response.success(emptyList())
            override suspend fun getNotifications(): Response<List<NotificationDto>> =
                Response.success(notifs)
        }
        val repo = ParkSmartRepository(context, api = fakeApi, tokenManager = tokenManager)
        val homeVm = HomeViewModel(repo, enablePolling = false)

        advanceUntilIdle()

        assertEquals("Unread notifications should be exactly 2", 2, homeVm.uiState.value.unreadNotificationCount)
    }

    // --- MallDetailViewModel Tests ---

    @Test
    fun testMallDetailViewModelLoadsAndSelectsAvailableFloor() = runTest {
        val detailDto = MallDetailResponseDto(
            id = 1,
            name = "Nexus Grand Mall & Commercial Towers",
            slug = "nexus-grand-mall",
            address = "Koramangala 7th Block",
            city = "Bangalore",
            totalFloors = 2,
            evChargingAvailable = true,
            accessibleParkingAvailable = true,
            baseHourlyRate = 40.0,
            totalCapacity = 38,
            availableCount = 25,
            isActive = true,
            floors = listOf(sampleFloor1, sampleFloor2)
        )

        val fakeApi = object : FakeBaseApiService() {
            override suspend fun getMallDetail(mallId: Int): Response<MallDetailResponseDto> =
                Response.success(detailDto)
        }
        val repo = ParkSmartRepository(context, api = fakeApi, tokenManager = tokenManager)
        val detailVm = MallDetailViewModel(repo)

        detailVm.loadMall(1)
        advanceUntilIdle()

        val state = detailVm.uiState.value
        assertNotNull(state.mall)
        assertEquals("Nexus Grand Mall & Commercial Towers", state.mall?.name)
        assertEquals(1, state.selectedFloorId) // Floor 1 is first with available slots

        // Select Floor 2
        detailVm.selectFloor(2)
        assertEquals(2, detailVm.uiState.value.selectedFloorId)
    }

    @Test
    fun testOfflineErrorStateHandling() = runTest {
        val fakeApi = object : FakeBaseApiService() {
            override suspend fun getAllMalls(): Response<List<MallResponseDto>> =
                Response.error(503, "Service Unavailable".toResponseBody("text/plain".toMediaTypeOrNull()))
            override suspend fun getActiveSession(): Response<ActiveSessionDetailDto?> =
                Response.error(503, "Service Unavailable".toResponseBody("text/plain".toMediaTypeOrNull()))
            override suspend fun getMyReservations(): Response<List<ReservationResponseDto>> =
                Response.error(503, "Service Unavailable".toResponseBody("text/plain".toMediaTypeOrNull()))
            override suspend fun getNotifications(): Response<List<NotificationDto>> =
                Response.error(503, "Service Unavailable".toResponseBody("text/plain".toMediaTypeOrNull()))
        }
        val repo = ParkSmartRepository(context, api = fakeApi, tokenManager = tokenManager)
        val homeVm = HomeViewModel(repo, enablePolling = false)

        advanceUntilIdle()

        assertFalse(homeVm.uiState.value.isLiveBackendData)
        assertNotNull(homeVm.uiState.value.errorMessage)
        assertTrue(homeVm.uiState.value.malls.isEmpty())
    }
}
