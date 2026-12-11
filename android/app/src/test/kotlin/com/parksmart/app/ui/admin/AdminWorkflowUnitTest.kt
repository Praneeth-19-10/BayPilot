package com.parksmart.app.ui.admin

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.parksmart.app.data.remote.api.AdminApiService
import com.parksmart.app.data.remote.dto.AdminAuditLogDto
import com.parksmart.app.data.remote.dto.AdminCameraDto
import com.parksmart.app.data.remote.dto.AdminFloorDto
import com.parksmart.app.data.remote.dto.AdminMallDto
import com.parksmart.app.data.remote.dto.AdminSlotDto
import com.parksmart.app.data.remote.dto.AdminSlotStatusUpdateResponseDto
import com.parksmart.app.data.remote.dto.ManualVehicleTrackDeleteResponseDto
import com.parksmart.app.data.remote.dto.ManualVehicleTrackDto
import com.parksmart.app.data.remote.dto.ManualVehicleTrackUpsertResponseDto
import com.parksmart.app.data.remote.dto.ManualVehicleTracksResponseDto
import com.parksmart.app.data.remote.dto.ManualVehicleTracksSaveRequestDto
import com.parksmart.app.data.remote.dto.OccupancyReplayJobDto
import com.parksmart.app.data.remote.dto.OccupancyReplaySnapshotDto
import com.parksmart.app.data.remote.dto.OccupancyReplaySpaceStateDto
import com.parksmart.app.data.remote.dto.OccupancyReplayStartRequestDto
import com.parksmart.app.data.remote.dto.OccupancyReplayTimelineDto
import com.parksmart.app.data.remote.dto.ReplayTrackedVehicleDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryAnalyzeRequestDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryApproveRequestDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryApprovedBayDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryCandidateDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryDecisionRecordDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryDraftResponseDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryDraftSaveRequestDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryDraftSummaryDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryForkManualMapRequestDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryJobDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryPublishRequestDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryPublishResponseDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryPublishedSlotDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryUploadChunkResponseDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryUploadCompleteRequestDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryUploadInitRequestDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryUploadInitResponseDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryValidatePolygonRequestDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryValidatePolygonResponseDto
import com.parksmart.app.data.model.SlotState
import com.parksmart.app.data.remote.dto.OccupancyReplayApprovedSpaceDto
import com.parksmart.app.data.remote.dto.OccupancyReplaySpaceMetaDto
import com.parksmart.app.data.repository.AdminRepository
import com.parksmart.app.ui.viewmodel.AdminPortalUiState
import com.parksmart.app.ui.viewmodel.AdminViewModel
import com.parksmart.app.ui.viewmodel.AdminWorkspaceTab
import com.parksmart.app.ui.viewmodel.extractReplayTransitions
import com.parksmart.app.ui.viewmodel.findNearestReplaySnapshot
import com.parksmart.app.ui.viewmodel.reconstructMonitorBayItems
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.MultipartBody
import okhttp3.RequestBody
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
import retrofit2.Response

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AdminWorkflowUnitTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun adminWorkflow_loadJob_correctCorner_saveDraft_approve_publish_verifyStatus() = runTest(testDispatcher) {
        val fakeApi = FakeAdminApiService()
        val repo = AdminRepository(context, api = fakeApi)
        val vm = AdminViewModel(repo)

        vm.initialize()
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.malls.size)
        assertEquals(1, vm.uiState.value.floors.size)
        assertEquals(1, vm.uiState.value.discoveryJobs.size)

        // Open existing discovery job and inspect candidates
        vm.openExistingJob(vm.uiState.value.discoveryJobs.first())
        advanceUntilIdle()
        assertEquals(AdminWorkspaceTab.REVIEW_PUBLISH, vm.uiState.value.activeTab)
        assertEquals(2, vm.uiState.value.editableBays.size)

        // Correct first bay polygon + rename code
        val firstCid = vm.uiState.value.editableBays.first().candidateId
        vm.selectCandidate(firstCid)
        vm.updateCandidateCorner(firstCid, 0, 0.12, 0.22)
        vm.updateCandidateMetadata(firstCid, "L4-01", "ev")
        assertTrue(vm.uiState.value.editableBays.first().isDirtyGeometry)
        assertEquals("CORRECTED_AND_ACCEPTED", vm.uiState.value.editableBays.first().decision)

        // Save Draft -> Approve -> Publish
        vm.saveDraftLayout()
        advanceUntilIdle()
        assertEquals("REVIEWED", vm.uiState.value.publicationStatus)
        assertFalse(vm.uiState.value.savedDraft!!.isProductionMapping)

        vm.approveDraftLayout()
        advanceUntilIdle()
        assertEquals("APPROVED", vm.uiState.value.publicationStatus)

        vm.publishApprovedLayout()
        advanceUntilIdle()
        val pub = vm.uiState.value.publishResult
        assertNotNull(pub)
        assertEquals("PUBLISHED", pub?.publicationStatus)
        assertEquals("UNKNOWN", pub?.slots?.first()?.physicalStatus)

        // Verify bay status override updates status to AVAILABLE
        vm.verifySlotStatus(55, "AVAILABLE")
        advanceUntilIdle()
        assertEquals("AVAILABLE", fakeApi.lastUpdatedSlotStatus)
    }

    @Test
    fun replayTimeline_nearestSnapshotSelectionTracksVideoTimestamp() {
        val timeline = OccupancyReplayTimelineDto(
            replayId = "rep-1",
            jobId = "disc-1",
            durationSeconds = 10.0,
            samples = listOf(
                OccupancyReplaySnapshotDto(
                    timestampSeconds = 1.0,
                    spaces = listOf(OccupancyReplaySpaceStateDto("DRAFT-A01", state = "AVAILABLE"))
                ),
                OccupancyReplaySnapshotDto(
                    timestampSeconds = 5.0,
                    spaces = listOf(OccupancyReplaySpaceStateDto("DRAFT-A01", state = "OCCUPIED"))
                )
            )
        )
        assertEquals("AVAILABLE", findNearestReplaySnapshot(timeline, 1.8)?.spaces?.first()?.state)
        assertEquals("OCCUPIED", findNearestReplaySnapshot(timeline, 4.2)?.spaces?.first()?.state)
    }

    @Test
    fun adminWorkflow_manualBay_undoRedo_delete_and_retry() = runTest(testDispatcher) {
        val fakeApi = FakeAdminApiService()
        val repo = AdminRepository(context, api = fakeApi)
        val vm = AdminViewModel(repo)

        vm.initialize()
        advanceUntilIdle()
        vm.openExistingJob(vm.uiState.value.discoveryJobs.first())
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.editableBays.size)

        vm.addManualBay()
        assertEquals(3, vm.uiState.value.editableBays.size)
        assertTrue(vm.uiState.value.canUndo)
        val manId = vm.uiState.value.editableBays.last().candidateId
        assertEquals("MANUAL_ADDED", vm.uiState.value.editableBays.last().aiStatus)

        vm.undoBayEdit()
        assertEquals(2, vm.uiState.value.editableBays.size)
        assertTrue(vm.uiState.value.canRedo)

        vm.redoBayEdit()
        assertEquals(3, vm.uiState.value.editableBays.size)

        vm.saveDraftLayout()
        advanceUntilIdle()
        assertEquals(1, fakeApi.lastSavedDraftRequest?.manualBays?.size)

        vm.deleteBay(manId)
        assertEquals(2, vm.uiState.value.editableBays.size)

        vm.retryCurrentDiscoveryJob()
        advanceUntilIdle()
        assertEquals("REVIEW_REQUIRED", vm.uiState.value.currentJob?.status)
    }

    @Test
    fun adminWorkflow_reopenSavedDraftPreservesRejectedAndUniqueManualCodes() = runTest(testDispatcher) {
        val fakeApi = FakeAdminApiService()
        val repo = AdminRepository(context, api = fakeApi)
        val vm = AdminViewModel(repo)

        vm.initialize()
        advanceUntilIdle()
        vm.openExistingJob(vm.uiState.value.discoveryJobs.first())
        advanceUntilIdle()

        // Delete/reject first proposed bay (C01 -> REJECTED), adjust corner on C02, add manual bay
        vm.deleteBay("C01")
        vm.updateCandidateCorner("C02", 0, 0.42, 0.22)
        vm.addManualBay()
        val codes = vm.uiState.value.editableBays.map { it.slotCode.uppercase() }
        // Manual bay code must NOT collide with remaining C02 slot code even after C01 deletion
        assertEquals(codes.size, codes.toSet().size)

        vm.saveDraftLayout()
        advanceUntilIdle()

        // Reopen the same job on a fresh ViewModel (simulates closing and reopening screen)
        val vmReopened = AdminViewModel(AdminRepository(context, api = fakeApi))
        vmReopened.initialize()
        advanceUntilIdle()
        vmReopened.openExistingJob(fakeApi.sampleJobWithDraft)
        advanceUntilIdle()

        val c01 = vmReopened.uiState.value.editableBays.first { it.candidateId == "C01" }
        val c02 = vmReopened.uiState.value.editableBays.first { it.candidateId == "C02" }
        val manual = vmReopened.uiState.value.editableBays.firstOrNull { it.aiStatus == "MANUAL_ADDED" }
        assertEquals("REJECTED", c01.decision)
        assertEquals("CORRECTED_AND_ACCEPTED", c02.decision)
        assertEquals(0.42, c02.editedPolygonNorm[0][0], 0.0001)
        assertNotNull(manual)
    }

    @Test
    fun adminWorkflow_blankFrameZeroAiBays_supportsFullManualMappingFromScratch() = runTest(testDispatcher) {
        val fakeApi = FakeAdminApiService(emptyCandidates = true)
        val repo = AdminRepository(context, api = fakeApi)
        val vm = AdminViewModel(repo)

        vm.initialize()
        advanceUntilIdle()
        vm.openExistingJob(vm.uiState.value.discoveryJobs.first())
        advanceUntilIdle()
        assertEquals(0, vm.uiState.value.editableBays.size)

        vm.addManualBay()
        vm.addManualBay()
        assertEquals(2, vm.uiState.value.editableBays.size)
        vm.updateCandidateMetadata(vm.uiState.value.editableBays[0].candidateId, "L4-M01", "ev")
        vm.saveDraftLayout()
        advanceUntilIdle()
        vm.approveDraftLayout()
        advanceUntilIdle()
        vm.publishApprovedLayout()
        advanceUntilIdle()

        assertEquals("PUBLISHED", vm.uiState.value.publishResult?.publicationStatus)
        assertEquals(2, fakeApi.lastSavedDraftRequest?.manualBays?.size)
    }

    @Test
    fun adminWorkflow_reopenedJobTargetsJobFloorEvenWhenDropdownDefaultsToB1() = runTest(testDispatcher) {
        val fakeApi = FakeAdminApiService(includeTwoFloors = true)
        val repo = AdminRepository(context, api = fakeApi)
        val vm = AdminViewModel(repo)

        vm.initialize()
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.selectedFloorId)

        // Open existing L4 (floorId=6) job while B1 (floorId=1) was selected in dropdown
        vm.openExistingJob(vm.uiState.value.discoveryJobs.first())
        advanceUntilIdle()

        assertEquals(6, vm.uiState.value.selectedFloorId)
        vm.saveDraftLayout()
        advanceUntilIdle()
        assertEquals(6, fakeApi.lastSavedDraftRequest?.floorId)

        vm.approveDraftLayout()
        advanceUntilIdle()
        assertEquals(6, fakeApi.lastApprovedFloorId)

        vm.publishApprovedLayout()
        advanceUntilIdle()
        assertEquals(6, fakeApi.lastPublishedFloorId)
    }

    @Test
    fun adminWorkflow_replayOverlaysTogglesAndTrackedTransitionExtraction() = runTest(testDispatcher) {
        val fakeApi = FakeAdminApiService()
        val repo = AdminRepository(context, api = fakeApi)
        val vm = AdminViewModel(repo)

        assertTrue(vm.uiState.value.showReplayVehiclesOverlay)
        assertTrue(vm.uiState.value.showReplayPolygonsOverlay)
        assertTrue(vm.uiState.value.showReplayOccupancyOverlay)

        vm.toggleReplayVehiclesOverlay()
        vm.toggleReplayPolygonsOverlay()
        vm.toggleReplayOccupancyOverlay()

        assertFalse(vm.uiState.value.showReplayVehiclesOverlay)
        assertFalse(vm.uiState.value.showReplayPolygonsOverlay)
        assertFalse(vm.uiState.value.showReplayOccupancyOverlay)

        val tl = OccupancyReplayTimelineDto(
            replayId = "repl-1",
            jobId = "disc-1",
            durationSeconds = 10.0,
            snapshots = listOf(
                OccupancyReplaySnapshotDto(
                    timestampSeconds = 9.0,
                    trackedVehicles = listOf(
                        ReplayTrackedVehicleDto(
                            trackId = 1,
                            trackLabel = "T-1",
                            vehicleClass = "car",
                            confidence = 0.94,
                            normBox = listOf(0.37, 0.31, 0.67, 0.59),
                            groundContactNorm = listOf(0.52, 0.54),
                            motionState = "STATIONARY",
                            associatedSlotId = "DRAFT-F12",
                            associationScore = 4.1
                        )
                    )
                )
            ),
            transitions = listOf(
                buildJsonObject {
                    put("timestamp_seconds", JsonPrimitive(9.0))
                    put("draft_space_id", JsonPrimitive("DRAFT-F12"))
                    put("previous_state", JsonPrimitive("AVAILABLE"))
                    put("new_state", JsonPrimitive("OCCUPIED"))
                    put("track_label", JsonPrimitive("T-1"))
                    put("vehicle_class", JsonPrimitive("car"))
                }
            )
        )

        val items = extractReplayTransitions(tl)
        assertEquals(1, items.size)
        assertEquals("DRAFT-F12", items[0].spaceId)
        assertEquals("AVAILABLE", items[0].fromState)
        assertEquals("OCCUPIED", items[0].toState)
        assertEquals("T-1", items[0].trackLabel)
        assertEquals("car", items[0].vehicleClass)
    }

    @Test
    fun adminWorkflow_visualParkingLayoutActions_rotateOverrideAndEditCorners() = runTest(testDispatcher) {
        val fakeApi = FakeAdminApiService()
        val repo = AdminRepository(context, api = fakeApi)
        val vm = AdminViewModel(repo)

        vm.initialize()
        advanceUntilIdle()
        vm.openExistingJob(vm.uiState.value.discoveryJobs.first())
        advanceUntilIdle()

        vm.openReviewParkingLayout()
        assertEquals(AdminWorkspaceTab.PARKING_LAYOUT, vm.uiState.value.activeTab)

        val cid = vm.uiState.value.editableBays.first().candidateId
        val beforePoly = vm.uiState.value.editableBays.first().editedPolygonNorm
        vm.rotateSelectedBay(cid, 15.0)
        val afterPoly = vm.uiState.value.editableBays.first().editedPolygonNorm
        assertFalse(beforePoly == afterPoly)
        assertEquals("CORRECTED_AND_ACCEPTED", vm.uiState.value.editableBays.first().decision)

        vm.setCandidateStatusOverride(cid, "OCCUPIED")
        assertEquals("OCCUPIED", vm.uiState.value.editableBays.first().statusOverride)

        vm.editBayCornersOnFrame(cid)
        assertEquals(AdminWorkspaceTab.REVIEW_PUBLISH, vm.uiState.value.activeTab)
        assertEquals(cid, vm.uiState.value.selectedCandidateId)
    }

    @Test
    fun adminWorkflow_drawFourCornerBay_detectsOverlaps_andSubmitsToCombinedMonitor() = runTest(testDispatcher) {
        val fakeApi = FakeAdminApiService(emptyCandidates = true)
        val repo = AdminRepository(context, api = fakeApi)
        val vm = AdminViewModel(repo)

        vm.initialize()
        advanceUntilIdle()
        vm.openExistingJob(vm.uiState.value.discoveryJobs.first())
        advanceUntilIdle()

        // Enable 4-corner drawing and draw Bay 1 directly over video frame
        vm.toggleDrawBayMode()
        assertTrue(vm.uiState.value.isDrawBayMode)
        vm.addDrawBayCorner(0.10, 0.20)
        vm.addDrawBayCorner(0.30, 0.20)
        vm.addDrawBayCorner(0.30, 0.50)
        vm.addDrawBayCorner(0.10, 0.50)
        assertEquals(1, vm.uiState.value.editableBays.size)
        assertEquals(0, vm.uiState.value.drawCornersInProgress.size)

        // Draw overlapping Bay 2 -> triggers overlap warning and blocks monitor submission
        vm.addDrawBayCorner(0.12, 0.22)
        vm.addDrawBayCorner(0.28, 0.22)
        vm.addDrawBayCorner(0.28, 0.48)
        vm.addDrawBayCorner(0.12, 0.48)
        assertEquals(2, vm.uiState.value.editableBays.size)
        assertTrue(vm.uiState.value.overlappingBayPairLabels.isNotEmpty())

        vm.submitMappingAndOpenMonitor()
        advanceUntilIdle()
        assertEquals(AdminWorkspaceTab.REVIEW_PUBLISH, vm.uiState.value.activeTab)
        assertNotNull(vm.uiState.value.errorMessage)

        // Undo overlapping bay, draw non-overlapping Bay 2, and submit -> auto-opens Monitor
        vm.undoBayEdit()
        assertEquals(1, vm.uiState.value.editableBays.size)
        assertTrue(vm.uiState.value.overlappingBayPairLabels.isEmpty())

        vm.addDrawBayCorner(0.45, 0.20)
        vm.addDrawBayCorner(0.65, 0.20)
        vm.addDrawBayCorner(0.65, 0.50)
        vm.addDrawBayCorner(0.45, 0.50)
        val secondBay = vm.uiState.value.editableBays.last()
        vm.updateCandidateMetadata(secondBay.candidateId, "EV-02", "ev", angleDeg = 15.0, initialStatus = "AVAILABLE")

        vm.submitMappingAndOpenMonitor()
        advanceUntilIdle()
        assertEquals(AdminWorkspaceTab.REPLAY, vm.uiState.value.activeTab)
        assertNotNull(vm.uiState.value.savedDraft)
        assertNotNull(vm.uiState.value.replayTimeline)
        assertEquals(0.0, vm.uiState.value.replayPositionSeconds, 0.01)
    }

    @Test
    fun monitorBayItems_reconstructsForwardBackwardSeekAndPendingConfirmation() {
        val timeline = OccupancyReplayTimelineDto(
            replayId = "rep-sync",
            jobId = "disc-1",
            durationSeconds = 6.0,
            approvedSpaces = listOf(
                OccupancyReplayApprovedSpaceDto(
                    draftSpaceId = "DRAFT-L401",
                    slotCode = "L4-01",
                    displaySlotCode = "L4-01",
                    bayType = "ev",
                    polygonNorm = listOf(listOf(0.1, 0.2), listOf(0.3, 0.2), listOf(0.3, 0.5), listOf(0.1, 0.5))
                )
            ),
            snapshots = listOf(
                OccupancyReplaySnapshotDto(
                    timestampSeconds = 1.0,
                    frameIndex = 6,
                    states = mapOf(
                        "DRAFT-L401" to OccupancyReplaySpaceMetaDto(
                            draftSpaceId = "DRAFT-L401",
                            slotCode = "L4-01",
                            bayType = "ev",
                            occupancyState = "AVAILABLE",
                            pendingConfirmation = false
                        )
                    )
                ),
                OccupancyReplaySnapshotDto(
                    timestampSeconds = 2.0,
                    frameIndex = 12,
                    states = mapOf(
                        "DRAFT-L401" to OccupancyReplaySpaceMetaDto(
                            draftSpaceId = "DRAFT-L401",
                            slotCode = "L4-01",
                            bayType = "ev",
                            occupancyState = "AVAILABLE",
                            pendingConfirmation = true,
                            pendingTrackLabel = "T-1"
                        )
                    )
                ),
                OccupancyReplaySnapshotDto(
                    timestampSeconds = 4.0,
                    frameIndex = 24,
                    states = mapOf(
                        "DRAFT-L401" to OccupancyReplaySpaceMetaDto(
                            draftSpaceId = "DRAFT-L401",
                            slotCode = "L4-01",
                            bayType = "ev",
                            occupancyState = "OCCUPIED",
                            pendingConfirmation = false,
                            associatedTrackId = 1,
                            associatedTrackLabel = "T-1"
                        )
                    )
                )
            )
        )
        val baseState = AdminPortalUiState(replayTimeline = timeline)

        val pendingItems = reconstructMonitorBayItems(baseState, 2.0)
        assertEquals(1, pendingItems.size)
        assertEquals("L4-01", pendingItems[0].slotCode)
        assertEquals("ev", pendingItems[0].bayType)
        assertEquals(SlotState.AVAILABLE, pendingItems[0].state)
        assertTrue(pendingItems[0].pendingConfirmation)
        assertEquals("T-1", pendingItems[0].pendingTrackLabel)

        val occupiedItems = reconstructMonitorBayItems(baseState, 4.0)
        assertEquals(SlotState.OCCUPIED, occupiedItems[0].state)
        assertEquals("T-1", occupiedItems[0].trackLabel)

        // Backward seek reconstructs cleanly to earlier empty AVAILABLE state
        val backItems = reconstructMonitorBayItems(baseState, 1.0)
        assertEquals(SlotState.AVAILABLE, backItems[0].state)
        assertFalse(backItems[0].pendingConfirmation)
        assertNull(backItems[0].trackLabel)
    }

    @Test
    fun newMapWorkflow_createUnlimitedBays_undoRedo_clear_submit_reopen() = runTest(testDispatcher) {
        val fakeApi = FakeAdminApiService(emptyCandidates = true)
        val repo = AdminRepository(context, api = fakeApi)
        val vm = AdminViewModel(repo)

        vm.initialize()
        advanceUntilIdle()

        // Start New Map from existing uploaded video
        vm.updateNewMapName("Annex Top Floor")
        vm.selectExistingVideoForNewMap(vm.uiState.value.discoveryJobs.first())
        advanceUntilIdle()

        assertEquals(AdminWorkspaceTab.NEW_MAP, vm.uiState.value.activeTab)
        assertEquals("NEW_MAP", vm.uiState.value.currentJob?.workflowType)
        assertEquals(0, vm.uiState.value.editableBays.size)

        // Create 11 sequential bays ("Bay 01" .. "Bay 11") with 4 corners each (no upper limit)
        for (i in 0 until 11) {
            val row = i / 6
            val col = i % 6
            val x1 = 0.05 + col * 0.15
            val x2 = x1 + 0.11
            val y1 = if (row == 0) 0.12 else 0.58
            val y2 = if (row == 0) 0.36 else 0.82

            vm.startNewMapBayDrawing()
            val pending = vm.uiState.value.pendingNewBay
            assertNotNull(pending)
            assertEquals("Bay ${String.format(java.util.Locale.US, "%02d", i + 1)}", pending!!.slotCode)
            vm.addNewMapCorner(x1, y1)
            vm.addNewMapCorner(x2, y1)
            vm.addNewMapCorner(x2, y2)
            vm.addNewMapCorner(x1, y2)
            assertTrue(vm.uiState.value.pendingNewBay!!.isCompleteQuad)
            if (i == 2) vm.updatePendingNewBayMetadata(pending.slotCode, "ev")
            if (i == 10) vm.updatePendingNewBayMetadata(pending.slotCode, "accessible")
            assertTrue(vm.confirmAndSavePendingBay())
        }
        assertEquals(11, vm.uiState.value.editableBays.size)
        assertEquals("Bay 01", vm.uiState.value.editableBays[0].slotCode)
        assertEquals("Bay 11", vm.uiState.value.editableBays[10].slotCode)
        assertEquals("ev", vm.uiState.value.editableBays[2].bayType)
        assertEquals("accessible", vm.uiState.value.editableBays[10].bayType)

        // Delete a bay, Undo, Redo, Undo back to 11 bays
        val bay10Cid = vm.uiState.value.editableBays[9].candidateId
        vm.deleteBay(bay10Cid)
        assertEquals(10, vm.uiState.value.editableBays.size)
        vm.undoBayEdit()
        assertEquals(11, vm.uiState.value.editableBays.size)
        vm.redoBayEdit()
        assertEquals(10, vm.uiState.value.editableBays.size)
        vm.undoBayEdit()
        assertEquals(11, vm.uiState.value.editableBays.size)

        // Clear Map + Undo restore
        vm.clearNewMap()
        assertEquals(0, vm.uiState.value.editableBays.size)
        vm.undoBayEdit()
        assertEquals(11, vm.uiState.value.editableBays.size)

        // Submit Map
        vm.submitNewMap()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.newMapSubmittedSuccess)
        assertEquals(11, vm.uiState.value.savedDraft?.approvedBays?.size)
        assertEquals("NEW_MAP", fakeApi.lastSavedDraftRequest?.workflowType)
        assertEquals("Annex Top Floor", fakeApi.lastSavedDraftRequest?.mapName)

        // Post-submit Open BayMap + Start Monitoring actions
        vm.openNewMapBayMap()
        assertEquals(AdminWorkspaceTab.PARKING_LAYOUT, vm.uiState.value.activeTab)
        assertTrue(vm.uiState.value.isManualGeometryLayout)

        vm.startNewMapMonitoring()
        advanceUntilIdle()
        assertEquals(AdminWorkspaceTab.REPLAY, vm.uiState.value.activeTab)
    }

    @Test
    fun testManualAndHybridTrackingModesKeyframeCreationAndSlotAudit() = runTest(testDispatcher) {
        val fakeApi = FakeAdminApiService()
        val vm = AdminViewModel(AdminRepository(context, api = fakeApi))
        vm.initialize()
        advanceUntilIdle()
        vm.openExistingJob(vm.uiState.value.discoveryJobs.first())
        advanceUntilIdle()

        vm.selectTrackingMode("MANUAL")
        assertEquals("MANUAL", vm.uiState.value.trackingMode)

        // Draw M-1 car bounding box inside C01 at t=2.0s and save keyframe
        vm.updateReplayPosition(2.0)
        vm.startAddVehicleManually()
        assertTrue(vm.uiState.value.isDrawingManualVehicle)
        vm.updatePendingManualBoxNorm(listOf(0.12, 0.22, 0.28, 0.48))
        vm.updatePendingManualVehicleClass("car")
        vm.savePendingManualKeyframe()
        advanceUntilIdle()

        assertEquals(1, vm.uiState.value.manualTracks.size)
        val t1 = vm.uiState.value.manualTracks.first()
        assertEquals("M-1", t1.manualTrackId)
        assertEquals(1, t1.keyframes.size)

        // Add second keyframe at t=5.0s for M-1
        vm.updateReplayPosition(5.0)
        vm.startAddKeyframeForManualTrack("M-1")
        vm.updatePendingManualBoxNorm(listOf(0.42, 0.22, 0.58, 0.48))
        vm.savePendingManualKeyframe()
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.manualTracks.first().keyframes.size)

        // Switch to HYBRID and trigger replay -> request uses HYBRID trackingMode
        vm.selectTrackingMode("HYBRID")
        vm.startOccupancyReplay()
        advanceUntilIdle()
        assertEquals("HYBRID", fakeApi.lastReplayTrackingMode)

        // Verify slot status override passes explicit reason & loads audit log history
        vm.verifySlotStatus(55, "MAINTENANCE", "Paint repair")
        advanceUntilIdle()
        assertEquals("MAINTENANCE", fakeApi.lastUpdatedSlotStatus)
        assertEquals("Paint repair", fakeApi.lastOverrideReason)
        assertTrue(vm.uiState.value.slotAuditLogs.any { it.details?.contains("Paint repair") == true })
    }

    private class FakeAdminApiService(
        emptyCandidates: Boolean = false,
        private val includeTwoFloors: Boolean = false
    ) : AdminApiService {
        var lastUpdatedSlotStatus: String? = null
        var lastOverrideReason: String? = null
        var lastReplayTrackingMode: String? = null
        var lastSavedDraftRequest: SpaceDiscoveryDraftSaveRequestDto? = null
        var lastApprovedFloorId: Int? = null
        var lastPublishedFloorId: Int? = null
        var storedDraft: SpaceDiscoveryDraftResponseDto? = null
        val storedManualTracks = mutableListOf<ManualVehicleTrackDto>()
        val auditLogs = mutableListOf<AdminAuditLogDto>()
        private val sampleJob = SpaceDiscoveryJobDto(
            jobId = "disc-test1234",
            status = "REVIEW_REQUIRED",
            mallId = 1,
            mallName = "Nexus Grand Mall",
            floorId = 6,
            floorCode = "L4",
            floorName = "Level 4",
            candidates = if (emptyCandidates) emptyList() else listOf(
                SpaceDiscoveryCandidateDto(
                    candidateId = "C01",
                    status = "PROPOSED",
                    proposalScore = 0.88,
                    polygonNorm = listOf(listOf(0.1, 0.2), listOf(0.3, 0.2), listOf(0.3, 0.5), listOf(0.1, 0.5))
                ),
                SpaceDiscoveryCandidateDto(
                    candidateId = "C02",
                    status = "PROPOSED",
                    proposalScore = 0.84,
                    polygonNorm = listOf(listOf(0.4, 0.2), listOf(0.6, 0.2), listOf(0.6, 0.5), listOf(0.4, 0.5))
                )
            )
        )
        val sampleJobWithDraft: SpaceDiscoveryJobDto
            get() = sampleJob.copy(
                draftSummary = SpaceDiscoveryDraftSummaryDto(
                    draftId = "draft-${sampleJob.jobId}",
                    publicationStatus = "REVIEWED",
                    approvedCount = storedDraft?.approvedBays?.size ?: 0,
                    rejectedCount = storedDraft?.rejectedEntries?.size ?: 0
                )
            )

        override suspend fun getAdminMalls() = Response.success(
            listOf(AdminMallDto(id = 1, name = "Nexus Grand Mall"))
        )

        override suspend fun getAdminFloors(mallId: Int?) = Response.success(
            if (includeTwoFloors) {
                listOf(
                    AdminFloorDto(id = 1, mallId = 1, floorCode = "B1", name = "Basement 1", totalSlots = 20),
                    AdminFloorDto(id = 6, mallId = 1, floorCode = "L4", name = "Level 4", totalSlots = 0)
                )
            } else {
                listOf(AdminFloorDto(id = 6, mallId = 1, floorCode = "L4", name = "Level 4", totalSlots = 0))
            }
        )

        override suspend fun getAdminSlots(floorId: Int?, mallId: Int?) = Response.success(
            listOf(AdminSlotDto(id = 55, floorId = 6, slotCode = "L4-01", physicalStatus = lastUpdatedSlotStatus ?: "UNKNOWN"))
        )

        override suspend fun updateSlotStatus(slotId: Int, statusIn: String, reason: String?): Response<AdminSlotStatusUpdateResponseDto> {
            val prev = lastUpdatedSlotStatus ?: "UNKNOWN"
            lastUpdatedSlotStatus = statusIn
            lastOverrideReason = reason
            auditLogs.add(
                0,
                AdminAuditLogDto(
                    id = auditLogs.size + 1,
                    actor = "Facility Admin",
                    action = "SLOT_STATUS_OVERRIDE",
                    entityId = "L4-01",
                    details = "Changed L4-01 from $prev to $statusIn | Reason: ${reason ?: ""}",
                    timestamp = "2026-12-08T15:00:00Z"
                )
            )
            return Response.success(
                AdminSlotStatusUpdateResponseDto(slotId = slotId, slotCode = "L4-01", previousStatus = prev, newStatus = statusIn)
            )
        }

        override suspend fun getCameras() = Response.success(
            listOf(AdminCameraDto(id = 1, mallId = 1, floorId = 6, cameraCode = "CAM-L4", name = "L4 Discovery", status = "OFFLINE"))
        )

        override suspend fun uploadDiscoveryVideo(file: MultipartBody.Part, mallId: RequestBody?, floorId: RequestBody?) =
            Response.success(sampleJob.copy(status = "UPLOADED"))

        override suspend fun initChunkedUpload(body: SpaceDiscoveryUploadInitRequestDto) =
            Response.success(
                SpaceDiscoveryUploadInitResponseDto(
                    uploadSessionId = "upl-1234567890abcdef",
                    duplicateReused = false,
                    totalBytes = body.totalBytes
                )
            )

        override suspend fun uploadChunk(uploadSessionId: String, chunkOffset: Long, chunk: RequestBody) =
            Response.success(SpaceDiscoveryUploadChunkResponseDto(uploadSessionId = uploadSessionId))

        override suspend fun completeChunkedUpload(uploadSessionId: String, body: SpaceDiscoveryUploadCompleteRequestDto) =
            Response.success(sampleJob.copy(status = "UPLOADED"))

        override suspend fun forkManualMapFromJob(jobId: String, body: SpaceDiscoveryForkManualMapRequestDto) =
            Response.success(
                sampleJob.copy(
                    jobId = "disc-newmap999",
                    mapId = "map-disc-newmap999",
                    mapName = body.mapName,
                    workflowType = "NEW_MAP",
                    mappingMode = "MANUAL",
                    status = "UPLOADED",
                    candidates = emptyList()
                )
            )

        override suspend fun cancelChunkedUpload(uploadSessionId: String) =
            Response.success(SpaceDiscoveryUploadChunkResponseDto(uploadSessionId = uploadSessionId, cancelled = true))

        override suspend fun listDiscoveryJobs() = Response.success(listOf(if (storedDraft != null) sampleJobWithDraft else sampleJob))
        override suspend fun getDiscoveryJob(jobId: String) = Response.success(if (storedDraft != null) sampleJobWithDraft else sampleJob)
        override suspend fun startDiscoveryAnalysis(jobId: String, body: SpaceDiscoveryAnalyzeRequestDto) = Response.success(sampleJob)
        override suspend fun retryDiscoveryAnalysis(jobId: String, body: SpaceDiscoveryAnalyzeRequestDto) = Response.success(sampleJob)
        override suspend fun cancelDiscoveryJob(jobId: String) = Response.success(sampleJob.copy(status = "CANCELLED"))
        override suspend fun validateDiscoveryPolygon(jobId: String, body: SpaceDiscoveryValidatePolygonRequestDto) =
            Response.success(SpaceDiscoveryValidatePolygonResponseDto(valid = true, polygonNorm = body.polygonNorm))

        override suspend fun saveDiscoveryDraft(jobId: String, body: SpaceDiscoveryDraftSaveRequestDto): Response<SpaceDiscoveryDraftResponseDto> {
            lastSavedDraftRequest = body
            val approved = body.decisions.filter { it.decision != "REJECTED" }.map {
                SpaceDiscoveryApprovedBayDto(
                    candidateId = it.candidateId,
                    draftSlotId = "DRAFT-${it.candidateId}",
                    slotCode = it.slotCode ?: "L4-01",
                    bayType = it.bayType ?: "standard",
                    decision = it.decision,
                    activePolygonNorm = it.correctedPolygonNorm
                        ?: sampleJob.candidates.firstOrNull { c -> c.candidateId == it.candidateId }?.polygonNorm
                        ?: emptyList()
                )
            } + body.manualBays.mapIndexed { idx, mb ->
                SpaceDiscoveryApprovedBayDto(
                    candidateId = mb.candidateId ?: "MAN-${idx + 1}",
                    draftSlotId = "DRAFT-M0${idx + 1}",
                    slotCode = mb.slotCode ?: "M-0${idx + 1}",
                    bayType = mb.bayType,
                    decision = "MANUAL_ADDED",
                    activePolygonNorm = mb.polygonNorm
                )
            }
            val decisionRecords = body.decisions.map {
                SpaceDiscoveryDecisionRecordDto(candidateId = it.candidateId, decision = it.decision)
            }
            val rejected = decisionRecords.filter { it.decision == "REJECTED" }
            val resp = SpaceDiscoveryDraftResponseDto(
                draftId = "draft-$jobId",
                jobId = jobId,
                publicationStatus = "REVIEWED",
                isProductionMapping = false,
                approvedBays = approved,
                rejectedEntries = rejected,
                decisions = decisionRecords
            )
            storedDraft = resp
            return Response.success(resp)
        }

        override suspend fun getDiscoveryDraft(jobId: String) = Response.success(
            storedDraft ?: SpaceDiscoveryDraftResponseDto(draftId = "draft-$jobId", jobId = jobId, publicationStatus = "REVIEWED")
        )

        override suspend fun approveDiscoveryLayout(jobId: String, body: SpaceDiscoveryApproveRequestDto): Response<SpaceDiscoveryDraftResponseDto> {
            lastApprovedFloorId = body.floorId
            return Response.success(
                SpaceDiscoveryDraftResponseDto(draftId = "draft-$jobId", jobId = jobId, publicationStatus = "APPROVED")
            )
        }

        override suspend fun publishDiscoveryLayout(jobId: String, body: SpaceDiscoveryPublishRequestDto): Response<SpaceDiscoveryPublishResponseDto> {
            lastPublishedFloorId = body.floorId
            return Response.success(
                SpaceDiscoveryPublishResponseDto(
                    jobId = jobId,
                    draftId = "draft-$jobId",
                    publicationStatus = "PUBLISHED",
                    mallId = 1,
                    mallName = "Nexus Grand Mall",
                    floorId = 6,
                    floorCode = "L4",
                    cameraId = 1,
                    cameraCode = "CAM-L4",
                    createdCount = 2,
                    totalPublished = 2,
                    slots = listOf(SpaceDiscoveryPublishedSlotDto(id = 55, slotCode = "L4-01", physicalStatus = "UNKNOWN"))
                )
            )
        }

        override suspend fun getAdminAuditLogs(limit: Int, action: String?, entityId: String?) =
            Response.success(auditLogs.take(limit))

        override suspend fun getManualTracks(jobId: String) =
            Response.success(ManualVehicleTracksResponseDto(jobId = jobId, manualTracks = storedManualTracks.toList(), count = storedManualTracks.size))

        override suspend fun saveManualTracks(jobId: String, body: ManualVehicleTracksSaveRequestDto): Response<ManualVehicleTracksResponseDto> {
            storedManualTracks.clear()
            storedManualTracks.addAll(body.manualTracks)
            return Response.success(ManualVehicleTracksResponseDto(jobId = jobId, manualTracks = storedManualTracks.toList(), count = storedManualTracks.size))
        }

        override suspend fun upsertManualTrack(jobId: String, body: ManualVehicleTrackDto): Response<ManualVehicleTrackUpsertResponseDto> {
            val idx = storedManualTracks.indexOfFirst { it.manualTrackId == body.manualTrackId }
            if (idx >= 0) storedManualTracks[idx] = body else storedManualTracks.add(body)
            return Response.success(ManualVehicleTrackUpsertResponseDto(jobId = jobId, track = body, manualTracks = storedManualTracks.toList(), count = storedManualTracks.size))
        }

        override suspend fun deleteManualTrack(jobId: String, manualTrackId: String): Response<ManualVehicleTrackDeleteResponseDto> {
            storedManualTracks.removeAll { it.manualTrackId == manualTrackId }
            return Response.success(ManualVehicleTrackDeleteResponseDto(jobId = jobId, deletedManualTrackId = manualTrackId, manualTracks = storedManualTracks.toList(), count = storedManualTracks.size))
        }

        override suspend fun startOccupancyReplay(jobId: String, body: OccupancyReplayStartRequestDto): Response<OccupancyReplayJobDto> {
            lastReplayTrackingMode = body.trackingMode
            return Response.success(OccupancyReplayJobDto(replayId = "rep-1", jobId = jobId, trackingMode = body.trackingMode, status = "READY"))
        }

        override suspend fun listOccupancyReplays(jobId: String) =
            Response.success(listOf(OccupancyReplayJobDto(replayId = "rep-1", jobId = jobId, status = "READY")))

        override suspend fun getOccupancyReplayStatus(jobId: String, replayId: String) =
            Response.success(OccupancyReplayJobDto(replayId = replayId, jobId = jobId, status = "READY"))

        override suspend fun getOccupancyReplayTimeline(jobId: String, replayId: String) =
            Response.success(OccupancyReplayTimelineDto(replayId = replayId, jobId = jobId, durationSeconds = 10.0))

        override suspend fun getOccupancyReplaySnapshot(jobId: String, replayId: String, timestampSeconds: Double?) =
            Response.success(OccupancyReplaySnapshotDto(timestampSeconds = timestampSeconds ?: 0.0))

        override suspend fun cancelOccupancyReplay(jobId: String, replayId: String) =
            Response.success(OccupancyReplayJobDto(replayId = replayId, jobId = jobId, status = "CANCELLED"))
    }
}
