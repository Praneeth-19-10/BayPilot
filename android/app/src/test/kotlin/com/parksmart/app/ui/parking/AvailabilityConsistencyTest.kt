package com.parksmart.app.ui.parking

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.model.SlotState
import com.parksmart.app.data.remote.dto.FloorSlotsResponseDto
import com.parksmart.app.data.remote.dto.FloorSummaryDto
import com.parksmart.app.data.remote.dto.MallDetailResponseDto
import com.parksmart.app.data.remote.dto.MallResponseDto
import com.parksmart.app.data.remote.dto.ParkingSlotResponseDto
import com.parksmart.app.data.remote.dto.UserResponseDto
import com.parksmart.app.data.remote.dto.WebSocketEventDto
import com.parksmart.app.data.remote.ws.ConnectionStatus
import com.parksmart.app.data.remote.ws.ParkingWebSocketClient
import com.parksmart.app.data.repository.ParkSmartRepository
import com.parksmart.app.notifications.NotificationScheduler
import com.parksmart.app.ui.screens.resolveFloorMetrics
import com.parksmart.app.ui.viewmodel.HomeViewModel
import com.parksmart.app.ui.viewmodel.MallDetailViewModel
import com.parksmart.app.ui.viewmodel.ParkingLayoutViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import retrofit2.Response

/**
 * Workstream A — Android availability count consistency tests.
 * Verifies Home, MallDetail, DeckSelectorRow (floor.availableSlots), and AvailabilityMetricsRow
 * (resolveFloorMetrics) report the exact same bookable bay count across mixed states,
 * zero availability, offline/stale transitions, and live WebSocket updates.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AvailabilityConsistencyTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var tokenManager: AuthTokenManager
    private lateinit var wsClient: ParkingWebSocketClient

    private val testUser = UserResponseDto(
        id = 2,
        email = "demo@parksmart.com",
        fullName = "Driver QA",
        phone = "+91 98765 00000",
        role = "customer",
        createdAt = "2026-11-20T00:00:00Z"
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
        tokenManager = AuthTokenManager.getInstance(context)
        tokenManager.saveSession("jwt_avail", testUser)
        wsClient = ParkingWebSocketClient(context)
        ShadowLooper.idleMainLooper()
    }

    @After
    fun tearDown() {
        wsClient.disconnect()
        Dispatchers.resetMain()
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
        ShadowLooper.idleMainLooper()
    }

    @Test
    fun homeMallDeckSelectorAndAvailabilityMetricsAgreeAcrossMixedBayStatesAndWsUpdates() =
        runTest(testDispatcher) {
            // Reproduces 9-vs-6 scenario: 6 AVAILABLE, 2 OCCUPIED, 1 RESERVED, 2 UNKNOWN, 1 MAINTENANCE
            // Floor 2 has 0 free bays (zero-availability preserved)
            val floor1Summary = FloorSummaryDto(
                id = 1,
                floorCode = "B1",
                name = "Basement 1",
                floorLevel = 1,
                totalSlots = 12,
                availableSlots = 6,
                occupiedSlots = 2,
                reservedSlots = 1,
                maintenanceSlots = 1
            )
            val floor2Summary = FloorSummaryDto(
                id = 2,
                floorCode = "B2",
                name = "Basement 2",
                floorLevel = 2,
                totalSlots = 4,
                availableSlots = 0,
                occupiedSlots = 4,
                reservedSlots = 0,
                maintenanceSlots = 0
            )
            val floor1Slots = listOf(
                ParkingSlotResponseDto(id = 1, floorId = 1, slotCode = "B1-A01", bayType = "standard", physicalStatus = "UNKNOWN"),
                ParkingSlotResponseDto(id = 2, floorId = 1, slotCode = "B1-A02", bayType = "standard", physicalStatus = "UNKNOWN"),
                ParkingSlotResponseDto(id = 3, floorId = 1, slotCode = "B1-A03", bayType = "standard", physicalStatus = "OCCUPIED"),
                ParkingSlotResponseDto(id = 4, floorId = 1, slotCode = "B1-A04", bayType = "standard", physicalStatus = "OCCUPIED"),
                ParkingSlotResponseDto(id = 5, floorId = 1, slotCode = "B1-A05", bayType = "standard", physicalStatus = "AVAILABLE", isReserved = true),
                ParkingSlotResponseDto(id = 6, floorId = 1, slotCode = "B1-A06", bayType = "standard", physicalStatus = "MAINTENANCE"),
                ParkingSlotResponseDto(id = 7, floorId = 1, slotCode = "B1-B01", bayType = "ev", physicalStatus = "AVAILABLE"),
                ParkingSlotResponseDto(id = 8, floorId = 1, slotCode = "B1-B02", bayType = "standard", physicalStatus = "AVAILABLE"),
                ParkingSlotResponseDto(id = 9, floorId = 1, slotCode = "B1-B03", bayType = "standard", physicalStatus = "AVAILABLE"),
                ParkingSlotResponseDto(id = 10, floorId = 1, slotCode = "B1-B04", bayType = "standard", physicalStatus = "AVAILABLE"),
                ParkingSlotResponseDto(id = 11, floorId = 1, slotCode = "B1-B05", bayType = "standard", physicalStatus = "AVAILABLE"),
                ParkingSlotResponseDto(id = 12, floorId = 1, slotCode = "B1-B06", bayType = "standard", physicalStatus = "AVAILABLE")
            )

            val fakeApi = object : FakeParkingApiService() {
                override suspend fun getAllMalls(): Response<List<MallResponseDto>> {
                    return Response.success(
                        listOf(
                            MallResponseDto(
                                id = 1,
                                name = "Nexus Grand Mall",
                                slug = "nexus-grand",
                                address = "Koramangala",
                                city = "Bangalore",
                                baseHourlyRate = 40.0,
                                totalCapacity = 16,
                                availableCount = 6,
                                isActive = true
                            )
                        )
                    )
                }

                override suspend fun getActiveSession(): Response<com.parksmart.app.data.remote.dto.ActiveSessionDetailDto?> =
                    Response.success(null)

                override suspend fun getMyReservations(): Response<List<com.parksmart.app.data.remote.dto.ReservationResponseDto>> =
                    Response.success(emptyList())

                override suspend fun getNotifications(): Response<List<com.parksmart.app.data.remote.dto.NotificationDto>> =
                    Response.success(emptyList())
            }.apply {
                mallDetailResponse = MallDetailResponseDto(
                    id = 1,
                    name = "Nexus Grand Mall",
                    slug = "nexus-grand",
                    address = "Koramangala",
                    city = "Bangalore",
                    baseHourlyRate = 40.0,
                    totalCapacity = 16,
                    availableCount = 6,
                    floors = listOf(floor1Summary, floor2Summary)
                )
                floorSlotsResponse = FloorSlotsResponseDto(floor = floor1Summary, slots = floor1Slots)
            }

            val repo = ParkSmartRepository(context, fakeApi, tokenManager, wsClient)

            val homeVm = HomeViewModel(repo, enablePolling = false)
            val mallDetailVm = MallDetailViewModel(repo).apply { loadMall(1) }
            val layoutVm = ParkingLayoutViewModel(repo, enablePolling = false)
            layoutVm.initialize(mallId = 1, initialFloorId = 1)
            advanceUntilIdle()

            // Home summary, Mall detail summary, DeckSelector (floor.availableSlots), and AvailabilityMetricsRow all agree on 6
            assertEquals(6, homeVm.uiState.value.malls.first().availableSpots)
            assertEquals(6, mallDetailVm.uiState.value.mall?.availableSpots)
            assertEquals(6, mallDetailVm.uiState.value.mall?.floors?.first { it.id == 1 }?.availableSlots)

            val layoutFloor = layoutVm.uiState.value.activeFloor!!
            val deckSelectorFree = layoutVm.uiState.value.floors.first { it.id == 1 }.availableSlots
            val metrics = resolveFloorMetrics(layoutFloor, layoutFloor.slots)

            assertEquals(6, deckSelectorFree)
            assertEquals(6, metrics.freeCount)
            assertEquals(2, metrics.occupiedCount)
            assertEquals(1, metrics.reservedCount)
            assertEquals(3, metrics.unavailableCount) // 2 UNKNOWN + 1 MAINTENANCE
            assertEquals(1, metrics.evFreeCount)
            assertEquals(0, layoutVm.uiState.value.floors.first { it.id == 2 }.availableSlots)

            // Even if summary momentarily had stale 9 while slots list has 6 bookable, applyFreshFloorSnapshot reconciles to 6
            val staleFloor1 = floor1Summary.copy(availableSlots = 9)
            fakeApi.mallDetailResponse = fakeApi.mallDetailResponse?.copy(floors = listOf(staleFloor1, floor2Summary))
            fakeApi.floorSlotsResponse = FloorSlotsResponseDto(floor = staleFloor1, slots = floor1Slots)
            layoutVm.refreshFloor()
            advanceUntilIdle()
            assertEquals(6, layoutVm.uiState.value.floors.first { it.id == 1 }.availableSlots)

            // Live WebSocket event occupies B1-B01 -> DeckSelectorRow & AvailabilityMetricsRow both drop to 5
            wsClient.setConnectionStatusForTesting(ConnectionStatus.CONNECTED)
            advanceUntilIdle()
            wsClient.emitEventForTesting(
                WebSocketEventDto(
                    slotId = 7,
                    slotCode = "B1-B01",
                    mallId = 1,
                    floorId = 1,
                    physicalStatus = "OCCUPIED",
                    isReserved = false
                )
            )
            advanceUntilIdle()

            val postWsFloor = layoutVm.uiState.value.activeFloor!!
            val postWsMetrics = resolveFloorMetrics(postWsFloor, postWsFloor.slots)
            assertEquals(5, layoutVm.uiState.value.floors.first { it.id == 1 }.availableSlots)
            assertEquals(5, postWsMetrics.freeCount)
            assertFalse(layoutVm.uiState.value.isStaleData)

            // Offline / disconnect marks cached telemetry stale without fabricating counts
            wsClient.setConnectionStatusForTesting(ConnectionStatus.DISCONNECTED)
            advanceUntilIdle()
            assertTrue(layoutVm.uiState.value.isStaleData)
            assertEquals(5, resolveFloorMetrics(layoutVm.uiState.value.activeFloor!!, layoutVm.uiState.value.activeFloor!!.slots).freeCount)
        }
}
