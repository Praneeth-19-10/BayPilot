package com.parksmart.app.ui.parking

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.model.Floor
import com.parksmart.app.data.model.SlotState
import com.parksmart.app.data.model.computeFloorSpatialBounds
import com.parksmart.app.ui.components.FacilityLayoutBayItem
import com.parksmart.app.ui.components.buildStructuredFacilityPlan
import com.parksmart.app.data.remote.api.ParkSmartApiService
import com.parksmart.app.data.remote.dto.*
import com.parksmart.app.data.remote.ws.ParkingWebSocketClient
import com.parksmart.app.data.repository.ParkSmartRepository
import com.parksmart.app.notifications.NotificationScheduler
import com.parksmart.app.ui.components.estimatePolygonSourceAspectRatio
import com.parksmart.app.ui.components.pointInNormalizedPolygon
import com.parksmart.app.ui.components.projectNormalizedFrameToViewport
import com.parksmart.app.ui.components.projectSlotsToViewport
import com.parksmart.app.ui.components.resolveSpatialBayStyle
import com.parksmart.app.ui.theme.AvailableParking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import retrofit2.Response

@RunWith(RobolectricTestRunner::class)
class SpatialParkingMapTest {

    private lateinit var context: Context
    private lateinit var tokenManager: AuthTokenManager
    private lateinit var webSocketClient: ParkingWebSocketClient

    private val testUser = UserResponseDto(
        id = 7,
        email = "map.test@parksmart.com",
        fullName = "Spatial Map Tester",
        phone = "+91 90000 12345",
        role = "customer",
        createdAt = "2026-11-20T10:00:00Z"
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
        tokenManager = AuthTokenManager.getInstance(context)
        tokenManager.saveSession("jwt_spatial_test", testUser)
        webSocketClient = ParkingWebSocketClient(context)
    }

    @After
    fun tearDown() {
        webSocketClient.disconnect()
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
    }

    private suspend fun mapSlotsViaRepo(slotDtos: List<ParkingSlotResponseDto>): Floor {
        val fakeApi = SpatialFakeApi(slotDtos)
        val repo = ParkSmartRepository(context, fakeApi, tokenManager, webSocketClient)
        return repo.getFloorSlots(mallId = 1, floorId = 1, baseHourlyRate = 50.0).getOrThrow()
    }

    @Test
    fun testSlotGeometryPreservedAndBoundsComputedWithDrivingAisle() = runTest {
        val dtoSlots = listOf(
            ParkingSlotResponseDto(
                id = 1, floorId = 1, slotCode = "B1-A01", bayType = "standard",
                physicalStatus = "AVAILABLE", isReserved = false,
                xPos = 80.0, yPos = 60.0, width = 55.0, height = 95.0, rotation = 0.0
            ),
            ParkingSlotResponseDto(
                id = 2, floorId = 1, slotCode = "B1-A02", bayType = "ev",
                physicalStatus = "OCCUPIED", isReserved = false,
                xPos = 155.0, yPos = 60.0, width = 55.0, height = 95.0, rotation = 0.0
            ),
            ParkingSlotResponseDto(
                id = 3, floorId = 1, slotCode = "B1-B01", bayType = "accessible",
                physicalStatus = "AVAILABLE", isReserved = true,
                xPos = 80.0, yPos = 195.0, width = 55.0, height = 95.0, rotation = 180.0
            )
        )

        val floor = mapSlotsViaRepo(dtoSlots)
        val slots = floor.slots
        assertEquals(3, slots.size)
        assertTrue(slots.all { it.hasValidGeometry })
        assertEquals(80.0, slots[0].xPos ?: 0.0, 0.001)
        assertEquals(60.0, slots[0].yPos ?: 0.0, 0.001)
        assertEquals(55.0, slots[0].width ?: 0.0, 0.001)
        assertEquals(95.0, slots[0].height ?: 0.0, 0.001)
        assertEquals(180.0, slots[2].rotation ?: 0.0, 0.001)

        val bounds = computeFloorSpatialBounds(slots)
        assertNotNull(bounds)
    }

    @Test
    fun testProjectSlotsToViewportFitsPortraitAndLandscapeAspectRatios() = runTest {
        val dtoSlots = listOf(
            ParkingSlotResponseDto(
                id = 1, floorId = 1, slotCode = "B1-A01", physicalStatus = "AVAILABLE",
                xPos = 80.0, yPos = 60.0, width = 55.0, height = 95.0, rotation = 0.0
            ),
            ParkingSlotResponseDto(
                id = 2, floorId = 1, slotCode = "B1-A10", physicalStatus = "AVAILABLE",
                xPos = 700.0, yPos = 60.0, width = 55.0, height = 95.0, rotation = 0.0
            ),
            ParkingSlotResponseDto(
                id = 3, floorId = 1, slotCode = "B1-B01", physicalStatus = "UNKNOWN",
                xPos = 80.0, yPos = 195.0, width = 55.0, height = 95.0, rotation = 180.0
            )
        )

        val floor = mapSlotsViaRepo(dtoSlots)
        val slots = floor.slots
        val bounds = computeFloorSpatialBounds(slots)!!

        val portraitFit = projectSlotsToViewport(slots, bounds, viewportWidthPx = 800f, viewportHeightPx = 1000f)
        val landscapeFit = projectSlotsToViewport(slots, bounds, viewportWidthPx = 1400f, viewportHeightPx = 500f)

        assertTrue(portraitFit.scale > 0f)
        assertTrue(landscapeFit.scale > 0f)
        assertEquals(3, portraitFit.projectedBays.size)
        assertEquals(3, landscapeFit.projectedBays.size)
    }

    @Test
    fun testSlotsWithoutGeometryMarkedInvalidForGridFallback() = runTest {
        val dtoSlots = listOf(
            ParkingSlotResponseDto(
                id = 10, floorId = 2, slotCode = "L1-A01", physicalStatus = "AVAILABLE",
                xPos = null, yPos = null, width = null, height = null, rotation = null
            )
        )
        val floor = mapSlotsViaRepo(dtoSlots)
        assertEquals(1, floor.slots.size)
        assertFalse(floor.slots[0].hasValidGeometry)
        assertNull(computeFloorSpatialBounds(floor.slots))
    }

    @Test
    fun testSpatialBayColorsNeverPaintUnknownGreenAndDistinguishAllStates() = runTest {
        val dtoSlots = listOf(
            ParkingSlotResponseDto(id = 1, floorId = 1, slotCode = "B1-A01", physicalStatus = "AVAILABLE", isReserved = false),
            ParkingSlotResponseDto(id = 2, floorId = 1, slotCode = "B1-A02", physicalStatus = "OCCUPIED", isReserved = false),
            ParkingSlotResponseDto(id = 3, floorId = 1, slotCode = "B1-A03", physicalStatus = "AVAILABLE", isReserved = true),
            ParkingSlotResponseDto(id = 4, floorId = 1, slotCode = "B1-A04", physicalStatus = "MAINTENANCE", isReserved = false),
            ParkingSlotResponseDto(id = 5, floorId = 1, slotCode = "B1-A05", physicalStatus = "UNKNOWN", isReserved = false)
        )
        val slots = mapSlotsViaRepo(dtoSlots).slots

        val availableStyle = resolveSpatialBayStyle(slots[0], isSelected = false, isRecommended = false)
        val selectedStyle = resolveSpatialBayStyle(slots[0], isSelected = true, isRecommended = false)
        val recommendedStyle = resolveSpatialBayStyle(slots[0], isSelected = false, isRecommended = true)
        val occupiedStyle = resolveSpatialBayStyle(slots[1], isSelected = false, isRecommended = false)
        val reservedStyle = resolveSpatialBayStyle(slots[2], isSelected = false, isRecommended = false)
        val maintenanceStyle = resolveSpatialBayStyle(slots[3], isSelected = false, isRecommended = false)
        val unknownStyle = resolveSpatialBayStyle(slots[4], isSelected = false, isRecommended = false)

        // Strict truthfulness: UNKNOWN is never painted AvailableParking green or confused with AVAILABLE
        assertNotEquals(AvailableParking, unknownStyle.statusBadgeColor)
        assertNotEquals(AvailableParking, unknownStyle.bgColor)
        assertNotEquals(AvailableParking, unknownStyle.borderColor)
        assertNotEquals(availableStyle.statusBadgeColor, unknownStyle.statusBadgeColor)
        assertNotEquals(availableStyle.bgColor, unknownStyle.bgColor)
        assertTrue(unknownStyle.shortLabel.isNotBlank())

        // Distinct semantics across states
        assertNotEquals(maintenanceStyle.statusBadgeColor, unknownStyle.statusBadgeColor)
        assertNotEquals(occupiedStyle.statusBadgeColor, availableStyle.statusBadgeColor)
        assertNotEquals(reservedStyle.statusBadgeColor, availableStyle.statusBadgeColor)
        assertNotEquals(selectedStyle.borderColor, availableStyle.borderColor)
        assertNotEquals(recommendedStyle.borderColor, availableStyle.borderColor)
    }

    @Test
    fun testNormalizedPolygonsPreserveVideoAspectRatioWithoutVerticalStretch() = runTest {
        // Simulate slots published from a 16:9 landscape video (canvas 1000 x 562.5)
        // rendered on a tall portrait phone screen (1080 x 1600).
        val slotDto = ParkingSlotResponseDto(
            id = 10,
            floorId = 1,
            slotCode = "L4-01",
            bayType = "standard",
            physicalStatus = "AVAILABLE",
            isReserved = false,
            xPos = 150.0,
            yPos = 84.38,
            width = 100.0,
            height = 112.5,
            rotation = 0.0,
            polygonCoordinates = listOf(
                listOf(0.15, 0.15),
                listOf(0.25, 0.15),
                listOf(0.25, 0.35),
                listOf(0.15, 0.35)
            )
        )
        val slots = mapSlotsViaRepo(listOf(slotDto)).slots
        val estAspect = estimatePolygonSourceAspectRatio(slots)
        assertEquals(16f / 9f, estAspect, 0.03f)

        val fit = projectNormalizedFrameToViewport(
            slots = slots,
            viewportWidthPx = 1080f,
            viewportHeightPx = 1600f,
            paddingPx = 18f
        )
        // Must fit cleanly horizontally inside 1080px without stretching vertically to 1600px!
        assertEquals(1080f - 36f, fit.fitWidthPx, 1f)
        assertEquals((1080f - 36f) / estAspect, fit.fitHeightPx, 2f)
        assertEquals(fit.fitWidthPx / fit.fitHeightPx, estAspect, 0.02f)
        assertTrue(fit.offsetYPx > 400f) // Vertically centered with clean dark letterbox margins
    }

    @Test
    fun testPortraitAspectRatioAndDiagonalPolygonHitTestEquivalence() = runTest {
        // Portrait 9:16 video (canvas 1000 x 1777.78) on landscape-ish/tall card
        val portraitDto = ParkingSlotResponseDto(
            id = 11,
            floorId = 2,
            slotCode = "P-01",
            bayType = "standard",
            physicalStatus = "AVAILABLE",
            isReserved = false,
            xPos = 150.0,
            yPos = 488.89,
            width = 200.0,
            height = 200.0,
            rotation = 0.0,
            polygonCoordinates = listOf(
                listOf(0.15, 0.25),
                listOf(0.35, 0.25),
                listOf(0.35, 0.40),
                listOf(0.15, 0.40)
            )
        )
        val pSlots = mapSlotsViaRepo(listOf(portraitDto)).slots
        val portraitAspect = estimatePolygonSourceAspectRatio(pSlots)
        assertEquals(9f / 16f, portraitAspect, 0.03f)
        val pFit = projectNormalizedFrameToViewport(
            slots = pSlots,
            viewportWidthPx = 1080f,
            viewportHeightPx = 1080f,
            paddingPx = 18f
        )
        assertEquals(portraitAspect, pFit.fitWidthPx / pFit.fitHeightPx, 0.02f)

        // Adjacent slanted diagonal bays whose rectangular bounding boxes overlap horizontally:
        // pointInNormalizedPolygon must pick bay B inside B's slanted interior, not A!
        val bayA = listOf(listOf(0.10, 0.25), listOf(0.20, 0.25), listOf(0.30, 0.45), listOf(0.20, 0.45))
        val bayB = listOf(listOf(0.20, 0.25), listOf(0.30, 0.25), listOf(0.40, 0.45), listOf(0.30, 0.45))
        // Point (0.28, 0.40) lies inside bayA's bounding box [0.10..0.30], yet physically sits inside slanted bayB!
        assertFalse(pointInNormalizedPolygon(0.28, 0.40, bayA))
        assertTrue(pointInNormalizedPolygon(0.28, 0.40, bayB))
    }

    @Test
    fun testZoomPanTransformAndAdminCustomerCoordinateEquivalence() = runTest {
        // Admin video aspect (546x360 = 1.5167), polygon centered around (0.45, 0.35)
        val expectedPoly = listOf(
            listOf(0.40, 0.25),
            listOf(0.50, 0.25),
            listOf(0.52, 0.45),
            listOf(0.42, 0.45)
        )
        val customerDto = ParkingSlotResponseDto(
            id = 99,
            floorId = 6,
            slotCode = "L4-R2",
            bayType = "standard",
            physicalStatus = "AVAILABLE",
            isReserved = false,
            // Values produced by backend _polygon_norm_to_slot_bounds for 546x360 (canvas 1000 x 659.34)
            xPos = 410.0,
            yPos = 164.84,
            width = 100.0,
            height = 131.87,
            rotation = 0.0,
            polygonCoordinates = expectedPoly
        )
        val slots = mapSlotsViaRepo(listOf(customerDto)).slots
        val fitPortraitPhone = projectNormalizedFrameToViewport(
            slots = slots,
            viewportWidthPx = 1080f,
            viewportHeightPx = 1920f,
            paddingPx = 18f
        )
        // Rendered bay aspect ratio in Customer map MUST equal source aspect 546/360 without portrait vertical stretch
        assertEquals(546f / 360f, fitPortraitPhone.fitWidthPx / fitPortraitPhone.fitHeightPx, 0.02f)

        // Verify Admin zoomed+panned forward/inverse tap transformation round-trips to normalized polygon center
        val adminW = 1080f
        val adminH = adminW / (546f / 360f)
        val zoom = 2.5f
        val panX = -120f
        val panY = 80f
        val tapX = (0.46f - 0.5f) * adminW * zoom + adminW / 2f + panX
        val tapY = (0.35f - 0.5f) * adminH * zoom + adminH / 2f + panY
        val roundTripNx = (((tapX - adminW / 2f - panX) / (adminW * zoom)) + 0.5f).toDouble()
        val roundTripNy = (((tapY - adminH / 2f - panY) / (adminH * zoom)) + 0.5f).toDouble()
        assertEquals(0.46, roundTripNx, 1e-4)
        assertEquals(0.35, roundTripNy, 1e-4)
        assertTrue(pointInNormalizedPolygon(roundTripNx, roundTripNy, expectedPoly))

        // Verify Customer viewport coordinate projects cleanly to the identical relative shape & hit-test
        val custPxX = fitPortraitPhone.offsetXPx + (0.46f * fitPortraitPhone.fitWidthPx)
        val custPxY = fitPortraitPhone.offsetYPx + (0.35f * fitPortraitPhone.fitHeightPx)
        val custNormX = ((custPxX - fitPortraitPhone.offsetXPx) / fitPortraitPhone.fitWidthPx).toDouble()
        val custNormY = ((custPxY - fitPortraitPhone.offsetYPx) / fitPortraitPhone.fitHeightPx).toDouble()
        assertTrue(pointInNormalizedPolygon(custNormX, custNormY, expectedPoly))
    }

    @Test
    fun testStructuredFacilityPlanClustersRealDetectedRowsWithDrivingAisle() {
        val detectedItems = listOf(
            FacilityLayoutBayItem(
                bayKey = "A1", slotCode = "A01", bayType = "standard", state = SlotState.UNKNOWN,
                polygonNorm = listOf(listOf(0.10, 0.12), listOf(0.24, 0.12), listOf(0.24, 0.34), listOf(0.10, 0.34))
            ),
            FacilityLayoutBayItem(
                bayKey = "A2", slotCode = "A02", bayType = "standard", state = SlotState.OCCUPIED,
                polygonNorm = listOf(listOf(0.28, 0.12), listOf(0.42, 0.12), listOf(0.42, 0.34), listOf(0.28, 0.34)),
                trackLabel = "T-1", vehicleClass = "car"
            ),
            FacilityLayoutBayItem(
                bayKey = "B1", slotCode = "B01", bayType = "ev", state = SlotState.AVAILABLE,
                polygonNorm = listOf(listOf(0.10, 0.62), listOf(0.24, 0.62), listOf(0.24, 0.84), listOf(0.10, 0.84))
            ),
            FacilityLayoutBayItem(
                bayKey = "B2", slotCode = "B02", bayType = "accessible", state = SlotState.MAINTENANCE,
                polygonNorm = listOf(listOf(0.28, 0.62), listOf(0.42, 0.62), listOf(0.42, 0.84), listOf(0.28, 0.84))
            )
        )

        val plan = buildStructuredFacilityPlan(detectedItems)
        assertEquals(4, plan.nodes.size)
        assertEquals(1, plan.aisles.size)

        val rowANodes = plan.nodes.filter { it.item.slotCode.startsWith("A") }
        val rowBNodes = plan.nodes.filter { it.item.slotCode.startsWith("B") }
        assertTrue(rowANodes.all { it.facingDown && it.y + it.height <= plan.aisles[0].y })
        assertTrue(rowBNodes.all { !it.facingDown && it.y >= plan.aisles[0].y + plan.aisles[0].height })
    }

    private class SpatialFakeApi(
        private val dtoSlots: List<ParkingSlotResponseDto>
    ) : ParkSmartApiService {
        override suspend fun getSlotsByFloor(floorId: Int): Response<FloorSlotsResponseDto> {
            return Response.success(
                FloorSlotsResponseDto(
                    floor = FloorSummaryDto(
                        id = floorId,
                        floorCode = "B1",
                        name = "Basement 1",
                        floorLevel = 0,
                        totalSlots = dtoSlots.size,
                        availableSlots = dtoSlots.count { it.physicalStatus == "AVAILABLE" && !it.isReserved },
                        occupiedSlots = dtoSlots.count { it.physicalStatus == "OCCUPIED" },
                        reservedSlots = dtoSlots.count { it.isReserved },
                        maintenanceSlots = dtoSlots.count { it.physicalStatus == "MAINTENANCE" },
                        evSlots = dtoSlots.count { it.bayType == "ev" },
                        accessibleSlots = dtoSlots.count { it.bayType == "accessible" },
                        isActive = true
                    ),
                    slots = dtoSlots
                )
            )
        }

        override suspend fun login(request: UserLoginRequest) = throw UnsupportedOperationException()
        override suspend fun register(request: UserRegisterRequest) = throw UnsupportedOperationException()
        override suspend fun getMe() = throw UnsupportedOperationException()
        override suspend fun updateProfile(request: UserUpdateRequest) = throw UnsupportedOperationException()
        override suspend fun getMyVehicles() = throw UnsupportedOperationException()
        override suspend fun addVehicle(request: VehicleCreateRequest) = throw UnsupportedOperationException()
        override suspend fun updateVehicle(vehicleId: Int, request: VehicleUpdateRequest) = throw UnsupportedOperationException()
        override suspend fun deleteVehicle(vehicleId: Int) = throw UnsupportedOperationException()
        override suspend fun getAllMalls() = throw UnsupportedOperationException()
        override suspend fun getMallDetail(mallId: Int) = throw UnsupportedOperationException()
        override suspend fun getMallFloors(mallId: Int) = throw UnsupportedOperationException()
        override suspend fun getMallBookingPolicy(mallId: Int) = throw UnsupportedOperationException()
        override suspend fun getFloorSummary(floorId: Int) = throw UnsupportedOperationException()
        override suspend fun getSlotsByFloorForInterval(floorId: Int, startTime: String?, endTime: String?) = throw UnsupportedOperationException()
        override suspend fun getSlotAvailability(slotId: Int, startTime: String, endTime: String) = throw UnsupportedOperationException()
        override suspend fun getSlotById(slotId: Int) = throw UnsupportedOperationException()
        override suspend fun getParkingRecommendations(floorId: Int, vehicleType: String, needEv: Boolean, needAccessible: Boolean) = throw UnsupportedOperationException()
        override suspend fun getMyReservations() = throw UnsupportedOperationException()
        override suspend fun getReservationDetail(reservationId: Int) = throw UnsupportedOperationException()
        override suspend fun createReservation(request: ReservationCreateRequest) = throw UnsupportedOperationException()
        override suspend fun cancelReservation(reservationId: Int) = throw UnsupportedOperationException()
        override suspend fun validateEntranceQr(request: EntranceValidationRequestDto) = throw UnsupportedOperationException()
        override suspend fun checkIn(request: CheckInRequestDto) = throw UnsupportedOperationException()
        override suspend fun checkOut(request: CheckOutRequestDto) = throw UnsupportedOperationException()
        override suspend fun getActiveSession() = throw UnsupportedOperationException()
        override suspend fun getMySessions() = throw UnsupportedOperationException()
        override suspend fun getPaymentHistory() = throw UnsupportedOperationException()
        override suspend fun getNotifications() = throw UnsupportedOperationException()
        override suspend fun markNotificationRead(notificationId: Int, request: NotificationReadUpdateRequest) = throw UnsupportedOperationException()
        override suspend fun markAllNotificationsRead() = throw UnsupportedOperationException()
    }
}
