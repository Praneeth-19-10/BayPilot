package com.parksmart.app.ui.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.parksmart.app.data.remote.dto.AdminAuditLogDto
import com.parksmart.app.data.remote.dto.AdminCameraDto
import com.parksmart.app.data.remote.dto.AdminFloorDto
import com.parksmart.app.data.remote.dto.AdminMallDto
import com.parksmart.app.data.remote.dto.AdminSlotDto
import com.parksmart.app.data.remote.dto.ManualVehicleKeyframeDto
import com.parksmart.app.data.remote.dto.ManualVehicleTrackDto
import com.parksmart.app.data.remote.dto.OccupancyReplayJobDto
import com.parksmart.app.data.remote.dto.OccupancyReplaySnapshotDto
import com.parksmart.app.data.remote.dto.OccupancyReplayStartRequestDto
import com.parksmart.app.data.remote.dto.OccupancyReplayTimelineDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryDecisionInputDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryDraftResponseDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryDraftSaveRequestDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryJobDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryManualBayInputDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryPublishRequestDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryPublishResponseDto
import com.parksmart.app.data.model.SlotState
import com.parksmart.app.data.repository.AdminRepository
import com.parksmart.app.data.repository.LocalVideoSelection
import com.parksmart.app.ui.components.FacilityLayoutBayItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

enum class AdminWorkspaceTab(val label: String) {
    AI_SETUP("Dashboard"),
    NEW_MAP("New Map"),
    REVIEW_PUBLISH("Map Bays"),
    PARKING_LAYOUT("BayMap"),
    REPLAY("Monitor"),
    INVENTORY("Floor & Cams")
}

data class PendingNewBayDraft(
    val candidateId: String,
    val slotCode: String,
    val bayType: String = "standard",
    val cornersNorm: List<List<Double>> = emptyList(),
    val isCompleteQuad: Boolean = false
)

data class EditableCandidateBay(
    val candidateId: String,
    val aiStatus: String,
    val proposalScore: Double,
    val originalPolygonNorm: List<List<Double>>,
    val editedPolygonNorm: List<List<Double>>,
    val decision: String, // ACCEPTED, CORRECTED_AND_ACCEPTED, NEEDS_REVIEW, REJECTED, MANUAL_ADDED
    val slotCode: String,
    val bayType: String = "standard",
    val angleDeg: Double = 0.0,
    val initialStatus: String = "UNKNOWN",
    val isDirtyGeometry: Boolean = false,
    val aiOccupancyState: String = "UNKNOWN",
    val statusOverride: String? = null,
    val detectedVehicleClass: String? = null,
    val detectedVehicleConfidence: Double? = null
)

data class AdminPortalUiState(
    val activeTab: AdminWorkspaceTab = AdminWorkspaceTab.AI_SETUP,
    val isLoadingInitial: Boolean = false,
    val malls: List<AdminMallDto> = emptyList(),
    val floors: List<AdminFloorDto> = emptyList(),
    val cameras: List<AdminCameraDto> = emptyList(),
    val selectedMallId: Int? = null,
    val selectedFloorId: Int? = null,
    val floorSlots: List<AdminSlotDto> = emptyList(),
    val isUpdatingSlotId: Int? = null,
    val discoveryJobs: List<SpaceDiscoveryJobDto> = emptyList(),
    val localVideo: LocalVideoSelection? = null,
    val isUploading: Boolean = false,
    val uploadProgress: Float = 0f,
    val isPollingJob: Boolean = false,
    val currentJob: SpaceDiscoveryJobDto? = null,
    val representativeBitmap: Bitmap? = null,
    val representativeTimestampSec: Double = 0.0,
    val isLoadingFrame: Boolean = false,
    val overlayBitmap: Bitmap? = null,
    val editableBays: List<EditableCandidateBay> = emptyList(),
    val selectedCandidateId: String? = null,
    val isDrawBayMode: Boolean = false,
    val drawCornersInProgress: List<List<Double>> = emptyList(),
    val pendingNewBay: PendingNewBayDraft? = null,
    val pendingNewBayWarning: String? = null,
    val newMapName: String = "",
    val isNewMapVideoPlaying: Boolean = false,
    val newMapVideoPositionSec: Double = 0.0,
    val newMapSubmittedSuccess: Boolean = false,
    val overlappingBayPairLabels: List<String> = emptyList(),
    val localPolygonWarning: String? = null,
    val monitorSplitFraction: Float = 0.46f,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val isPreviewLayoutMode: Boolean = false,
    val draftNotes: String = "",
    val savedDraft: SpaceDiscoveryDraftResponseDto? = null,
    val publishResult: SpaceDiscoveryPublishResponseDto? = null,
    val isSubmittingWorkflow: Boolean = false,
    val currentReplayJob: OccupancyReplayJobDto? = null,
    val isPollingReplay: Boolean = false,
    val replayTimeline: OccupancyReplayTimelineDto? = null,
    val replayVideoUri: Uri? = null,
    val replayVideoHeaders: Map<String, String> = emptyMap(),
    val useReplayFrameFallback: Boolean = false,
    val replayFallbackBitmap: Bitmap? = null,
    val selectedReplaySpaceId: String? = null,
    val replayPositionSeconds: Double = 0.0,
    val replayPlaybackSpeed: Float = 1.0f,
    val isReplayPlaying: Boolean = false,
    val showReplayVehiclesOverlay: Boolean = true,
    val showReplayPolygonsOverlay: Boolean = true,
    val showReplayOccupancyOverlay: Boolean = true,
    val trackingMode: String = "AUTOMATIC",
    val manualTracks: List<ManualVehicleTrackDto> = emptyList(),
    val isDrawingManualVehicle: Boolean = false,
    val pendingManualBoxNorm: List<Double>? = null,
    val pendingManualTrackId: String = "M-1",
    val pendingManualVehicleClass: String = "car",
    val pendingManualSpaceId: String? = null,
    val selectedManualTrackId: String? = null,
    val isSavingManualTracks: Boolean = false,
    val slotAuditLogs: List<AdminAuditLogDto> = emptyList(),
    val statusBannerMessage: String? = null,
    val errorMessage: String? = null
) {
    val selectedFloor: AdminFloorDto?
        get() = floors.firstOrNull { it.id == selectedFloorId } ?: floors.firstOrNull { it.mallId == selectedMallId }

    val selectedCandidate: EditableCandidateBay?
        get() = editableBays.firstOrNull { it.candidateId == selectedCandidateId } ?: editableBays.firstOrNull()

    val publicationStatus: String
        get() = savedDraft?.publicationStatus
            ?: currentJob?.publicationStatus
            ?: "DRAFT"

    val isManualGeometryLayout: Boolean
        get() = currentJob?.workflowType.equals("NEW_MAP", ignoreCase = true) ||
            currentJob?.mappingMode.equals("MANUAL", ignoreCase = true) ||
            (editableBays.isNotEmpty() && editableBays.all { it.aiStatus == "MANUAL_ADDED" })
}

data class ReplayTransitionItem(
    val timestampSeconds: Double,
    val spaceId: String,
    val fromState: String,
    val toState: String,
    val trackLabel: String? = null,
    val vehicleClass: String? = null,
    val transitionReason: String? = null
)

class AdminViewModel(
    private val repository: AdminRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(AdminPortalUiState())
    val uiState: StateFlow<AdminPortalUiState> = _uiState.asStateFlow()

    private var uploadTaskJob: Job? = null
    private var jobPollJob: Job? = null
    private var replayPollJob: Job? = null
    private var replayFallbackLoopJob: Job? = null
    private val undoStack = ArrayDeque<List<EditableCandidateBay>>()
    private val redoStack = ArrayDeque<List<EditableCandidateBay>>()

    private fun pushUndoSnapshot(snapshot: List<EditableCandidateBay> = _uiState.value.editableBays) {
        undoStack.addLast(snapshot)
        while (undoStack.size > 30) undoStack.removeFirst()
        redoStack.clear()
        _uiState.update { it.copy(canUndo = undoStack.isNotEmpty(), canRedo = false) }
    }

    fun initialize() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingInitial = true, errorMessage = null) }
            val malls = repository.getAdminMalls().getOrElse { emptyList() }
            val defaultMallId = _uiState.value.selectedMallId?.takeIf { id -> malls.any { it.id == id } }
                ?: malls.firstOrNull()?.id
            val floors = repository.getAdminFloors(defaultMallId).getOrElse { emptyList() }
            val defaultFloorId = _uiState.value.selectedFloorId?.takeIf { id -> floors.any { it.id == id } }
                ?: floors.firstOrNull()?.id
            val slots = if (defaultFloorId != null) {
                repository.getAdminSlots(floorId = defaultFloorId).getOrElse { emptyList() }
            } else {
                emptyList()
            }
            val cameras = repository.getCameras().getOrElse { emptyList() }
            val jobs = repository.listDiscoveryJobs().getOrElse { emptyList() }
            val auditLogs = repository.getAdminAuditLogs(limit = 30, action = "SLOT_STATUS_OVERRIDE").getOrElse { emptyList() }

            _uiState.update {
                it.copy(
                    isLoadingInitial = false,
                    malls = malls,
                    floors = floors,
                    selectedMallId = defaultMallId,
                    selectedFloorId = defaultFloorId,
                    floorSlots = slots,
                    cameras = cameras,
                    discoveryJobs = jobs,
                    slotAuditLogs = auditLogs
                )
            }
            val persistedJid = repository.getPersistedActiveJobId()
            if (_uiState.value.currentJob == null && !persistedJid.isNullOrBlank()) {
                val match = jobs.firstOrNull { it.jobId == persistedJid }
                if (match != null && match.status in listOf("UPLOADED", "QUEUED", "ANALYZING", "REVIEW_REQUIRED")) {
                    repository.getDiscoveryJob(match.jobId).onSuccess { fullJob ->
                        handleJobSnapshot(fullJob, switchToReviewIfReady = false)
                        if (fullJob.status in listOf("QUEUED", "ANALYZING")) {
                            _uiState.update { it.copy(isPollingJob = true) }
                            startPollingJob(fullJob.jobId)
                        }
                    }
                }
            }
        }
    }

    fun selectTab(tab: AdminWorkspaceTab) {
        _uiState.update { it.copy(activeTab = tab, errorMessage = null) }
    }

    fun selectMall(mallId: Int) {
        viewModelScope.launch {
            val floors = repository.getAdminFloors(mallId).getOrElse { emptyList() }
            val nextFloorId = floors.firstOrNull()?.id
            val slots = if (nextFloorId != null) {
                repository.getAdminSlots(floorId = nextFloorId).getOrElse { emptyList() }
            } else {
                emptyList()
            }
            _uiState.update {
                it.copy(
                    selectedMallId = mallId,
                    floors = floors,
                    selectedFloorId = nextFloorId,
                    floorSlots = slots
                )
            }
        }
    }

    fun selectFloor(floorId: Int) {
        viewModelScope.launch {
            val slots = repository.getAdminSlots(floorId = floorId).getOrElse { emptyList() }
            _uiState.update { it.copy(selectedFloorId = floorId, floorSlots = slots) }
        }
    }

    fun refreshInventory() {
        viewModelScope.launch {
            val floorId = _uiState.value.selectedFloorId
            val mallId = _uiState.value.selectedMallId
            val floors = repository.getAdminFloors(mallId).getOrElse { _uiState.value.floors }
            val slots = if (floorId != null) {
                repository.getAdminSlots(floorId = floorId).getOrElse { _uiState.value.floorSlots }
            } else {
                emptyList()
            }
            val cameras = repository.getCameras().getOrElse { _uiState.value.cameras }
            val auditLogs = repository.getAdminAuditLogs(limit = 30, action = "SLOT_STATUS_OVERRIDE").getOrElse { _uiState.value.slotAuditLogs }
            _uiState.update { it.copy(floors = floors, floorSlots = slots, cameras = cameras, slotAuditLogs = auditLogs) }
        }
    }

    fun onVideoPicked(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(errorMessage = null, statusBannerMessage = null) }
            repository.inspectSelectedVideo(uri).fold(
                onSuccess = { meta ->
                    _uiState.update { it.copy(localVideo = meta, errorMessage = null) }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(errorMessage = err.message ?: "Unable to read video") }
                }
            )
        }
    }

    fun uploadVideoForManualMapping() {
        val local = _uiState.value.localVideo ?: run {
            _uiState.update { it.copy(errorMessage = "Select a parking video first.") }
            return
        }
        val mallId = _uiState.value.selectedMallId
        val floorId = _uiState.value.selectedFloorId
        uploadTaskJob?.cancel()
        uploadTaskJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isUploading = true,
                    uploadProgress = 0.02f,
                    errorMessage = null,
                    statusBannerMessage = "Uploading ${local.displayName} for manual bay mapping..."
                )
            }
            try {
                repository.uploadDiscoveryVideo(
                    uri = local.uri,
                    displayName = local.displayName,
                    mallId = mallId,
                    floorId = floorId,
                    onProgress = { p -> _uiState.update { it.copy(uploadProgress = p) } }
                ).fold(
                    onSuccess = { uploadedJob ->
                        undoStack.clear()
                        redoStack.clear()
                        val frameBmp = repository.fetchJobFrameBitmap(uploadedJob.jobId, 0.0).getOrNull()
                        val playback = if (!uploadedJob.videoUrl.isNullOrBlank()) {
                            repository.resolveAuthenticatedVideoPlayback(uploadedJob.videoUrl)
                        } else {
                            null to emptyMap()
                        }
                        _uiState.update {
                            it.copy(
                                isUploading = false,
                                uploadProgress = 1f,
                                currentJob = uploadedJob,
                                editableBays = emptyList(),
                                selectedCandidateId = null,
                                representativeBitmap = frameBmp,
                                representativeTimestampSec = 0.0,
                                isDrawBayMode = true,
                                drawCornersInProgress = emptyList(),
                                overlappingBayPairLabels = emptyList(),
                                localPolygonWarning = null,
                                canUndo = false,
                                canRedo = false,
                                savedDraft = null,
                                publishResult = null,
                                currentReplayJob = null,
                                replayTimeline = null,
                                replayFallbackBitmap = null,
                                replayVideoUri = playback.first,
                                replayVideoHeaders = playback.second,
                                activeTab = AdminWorkspaceTab.REVIEW_PUBLISH,
                                statusBannerMessage = "Video ready. Tap 4 corners on the frame to map each parking bay."
                            )
                        }
                        if (uploadedJob.status in listOf("REVIEW_REQUIRED", "COMPLETED") || uploadedJob.draftSummary != null) {
                            handleJobSnapshot(uploadedJob, switchToReviewIfReady = true)
                        }
                        refreshDiscoveryJobsList()
                    },
                    onFailure = { err ->
                        _uiState.update {
                            it.copy(
                                isUploading = false,
                                errorMessage = err.message ?: "Video upload failed"
                            )
                        }
                    }
                )
            } catch (_: CancellationException) {
                _uiState.update {
                    it.copy(
                        isUploading = false,
                        uploadProgress = 0f,
                        statusBannerMessage = "Video upload cancelled cleanly."
                    )
                }
            }
        }
    }

    fun uploadAndAnalyzeVideo() {
        val local = _uiState.value.localVideo ?: run {
            _uiState.update { it.copy(errorMessage = "Select a parking video first.") }
            return
        }
        val mallId = _uiState.value.selectedMallId
        val floorId = _uiState.value.selectedFloorId
        uploadTaskJob?.cancel()
        uploadTaskJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isUploading = true,
                    uploadProgress = 0.02f,
                    errorMessage = null,
                    statusBannerMessage = "Chunk-uploading ${local.displayName}..."
                )
            }
            try {
                repository.uploadDiscoveryVideo(
                    uri = local.uri,
                    displayName = local.displayName,
                    mallId = mallId,
                    floorId = floorId,
                    onProgress = { p -> _uiState.update { it.copy(uploadProgress = p) } }
                ).fold(
                    onSuccess = { uploadedJob ->
                        undoStack.clear()
                        redoStack.clear()
                        _uiState.update {
                            it.copy(
                                isUploading = false,
                                uploadProgress = 1f,
                                currentJob = uploadedJob,
                                editableBays = emptyList(),
                                selectedCandidateId = null,
                                representativeBitmap = null,
                                canUndo = false,
                                canRedo = false,
                                savedDraft = null,
                                publishResult = null,
                                currentReplayJob = null,
                                replayTimeline = null,
                                replayFallbackBitmap = null,
                                statusBannerMessage = "Upload complete (${uploadedJob.jobId}). Starting AI space discovery..."
                            )
                        }
                        startAnalysisAndPoll(uploadedJob.jobId)
                    },
                    onFailure = { err ->
                        _uiState.update {
                            it.copy(
                                isUploading = false,
                                errorMessage = err.message ?: "Video upload failed"
                            )
                        }
                    }
                )
            } catch (_: CancellationException) {
                _uiState.update {
                    it.copy(
                        isUploading = false,
                        uploadProgress = 0f,
                        statusBannerMessage = "Video upload cancelled cleanly."
                    )
                }
            }
        }
    }

    fun cancelActiveUpload() {
        uploadTaskJob?.cancel()
        uploadTaskJob = null
    }

    fun openExistingJob(jobSummary: SpaceDiscoveryJobDto) {
        undoStack.clear()
        redoStack.clear()
        repository.persistActiveJobId(jobSummary.jobId)
        val switchingJob = _uiState.value.currentJob?.jobId != jobSummary.jobId
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isPollingJob = true,
                    errorMessage = null,
                    canUndo = false,
                    canRedo = false,
                    editableBays = if (switchingJob) emptyList() else it.editableBays,
                    selectedCandidateId = if (switchingJob) null else it.selectedCandidateId,
                    savedDraft = if (switchingJob) null else it.savedDraft,
                    publishResult = if (switchingJob) null else it.publishResult,
                    representativeBitmap = if (switchingJob) null else it.representativeBitmap
                )
            }
            repository.getDiscoveryJob(jobSummary.jobId).fold(
                onSuccess = { fullJob ->
                    handleJobSnapshot(fullJob, switchToReviewIfReady = true)
                    if (fullJob.status in listOf("QUEUED", "ANALYZING")) {
                        startPollingJob(fullJob.jobId)
                    } else {
                        _uiState.update { it.copy(isPollingJob = false) }
                    }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isPollingJob = false, errorMessage = err.message) }
                }
            )
        }
    }

    fun retryCurrentDiscoveryJob() {
        val jid = _uiState.value.currentJob?.jobId ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isPollingJob = true, errorMessage = null, statusBannerMessage = "Retrying AI video analysis...") }
            repository.retryAnalysis(jid).fold(
                onSuccess = { queued ->
                    _uiState.update { it.copy(currentJob = queued, isPollingJob = true) }
                    startPollingJob(jid)
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isPollingJob = false, errorMessage = err.message) }
                }
            )
        }
    }

    fun startAnalysisAndPoll(jobId: String) {
        viewModelScope.launch {
            repository.startAnalysis(jobId).fold(
                onSuccess = { queued ->
                    _uiState.update { it.copy(currentJob = queued, isPollingJob = true) }
                    startPollingJob(jobId)
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isPollingJob = false, errorMessage = err.message) }
                }
            )
        }
    }

    fun cancelCurrentDiscoveryJob() {
        val jid = _uiState.value.currentJob?.jobId ?: return
        viewModelScope.launch {
            repository.cancelJob(jid).fold(
                onSuccess = { updated ->
                    jobPollJob?.cancel()
                    _uiState.update {
                        it.copy(
                            isPollingJob = false,
                            currentJob = updated,
                            statusBannerMessage = "Discovery job cancelled."
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(errorMessage = err.message) }
                }
            )
        }
    }

    private fun startPollingJob(jobId: String) {
        jobPollJob?.cancel()
        jobPollJob = viewModelScope.launch {
            while (isActive) {
                delay(700L)
                val res = repository.getDiscoveryJob(jobId)
                res.onSuccess { job ->
                    val terminal = job.status in listOf("REVIEW_REQUIRED", "COMPLETED", "FAILED", "CANCELLED")
                    handleJobSnapshot(job, switchToReviewIfReady = (job.status == "REVIEW_REQUIRED"))
                    if (terminal) {
                        _uiState.update { it.copy(isPollingJob = false) }
                        refreshDiscoveryJobsList()
                        return@launch
                    }
                }.onFailure { err ->
                    _uiState.update { it.copy(isPollingJob = false, errorMessage = err.message) }
                    return@launch
                }
            }
        }
    }

    private suspend fun refreshDiscoveryJobsList() {
        val jobs = repository.listDiscoveryJobs().getOrElse { _uiState.value.discoveryJobs }
        _uiState.update { it.copy(discoveryJobs = jobs) }
    }

    private suspend fun handleJobSnapshot(job: SpaceDiscoveryJobDto, switchToReviewIfReady: Boolean) {
        val floorCode = job.floorCode ?: _uiState.value.selectedFloor?.floorCode ?: "B1"
        val existingEditable = _uiState.value.editableBays
        val mappedBays = if (existingEditable.isNotEmpty() && _uiState.value.currentJob?.jobId == job.jobId) {
            existingEditable
        } else {
            job.candidates.mapIndexed { idx, c ->
                val defaultDecision = when (c.status.uppercase()) {
                    "PROPOSED" -> "ACCEPTED"
                    "REJECTED" -> "REJECTED"
                    else -> "NEEDS_REVIEW"
                }
                EditableCandidateBay(
                    candidateId = c.candidateId,
                    aiStatus = c.status,
                    proposalScore = c.proposalScore,
                    originalPolygonNorm = c.polygonNorm,
                    editedPolygonNorm = c.polygonNorm,
                    decision = defaultDecision,
                    slotCode = "$floorCode-${String.format(java.util.Locale.US, "%02d", idx + 1)}",
                    bayType = "standard",
                    aiOccupancyState = c.aiOccupancyState ?: "UNKNOWN",
                    detectedVehicleClass = c.detectedVehicleClass,
                    detectedVehicleConfidence = c.detectedVehicleConfidence
                )
            }
        }

        val draft = if (job.draftSummary != null || job.publicationStatus in listOf("REVIEWED", "APPROVED", "PUBLISHED")) {
            repository.getDraft(job.jobId).getOrNull()
        } else null
        val repUrl = job.artifactUrls["representative_frame"]
        val repBmp = when {
            !repUrl.isNullOrBlank() -> repository.fetchArtifactBitmap(repUrl).getOrNull()
            !job.videoUrl.isNullOrBlank() -> repository.fetchJobFrameBitmap(
                job.jobId,
                draft?.referenceTimestampSeconds ?: job.suitability?.bestFrameTimestampSeconds ?: 0.0
            ).getOrNull()
            else -> null
        }
        val (videoUri, videoHeaders) = if (!job.videoUrl.isNullOrBlank()) {
            repository.resolveAuthenticatedVideoPlayback(job.videoUrl)
        } else {
            null to emptyMap()
        }

        val finalBays = if (draft != null && (draft.approvedBays.isNotEmpty() || draft.decisions.isNotEmpty() || draft.rejectedEntries.isNotEmpty())) {
            val draftByCid = draft.approvedBays.associateBy { it.candidateId }
            val decisionByCid = draft.decisions.associate { it.candidateId to it.decision }
            val rejectedIds = draft.rejectedEntries.map { it.candidateId }.toSet()
            val updatedAi = mappedBays.map { bay ->
                val d = draftByCid[bay.candidateId]
                if (d != null) {
                    bay.copy(
                        decision = d.decision,
                        slotCode = d.slotCode ?: d.draftSlotId,
                        bayType = d.bayType,
                        angleDeg = d.angleDeg,
                        initialStatus = d.initialStatus,
                        editedPolygonNorm = if (d.activePolygonNorm.size >= 3) d.activePolygonNorm else bay.editedPolygonNorm
                    )
                } else {
                    val savedDec = decisionByCid[bay.candidateId]
                    when {
                        savedDec != null -> bay.copy(decision = savedDec)
                        bay.candidateId in rejectedIds -> bay.copy(decision = "REJECTED")
                        else -> bay
                    }
                }
            }
            val aiIds = updatedAi.map { it.candidateId }.toSet()
            val manualRestored = draft.approvedBays
                .filter { it.candidateId !in aiIds && it.activePolygonNorm.size >= 3 }
                .map { d ->
                    EditableCandidateBay(
                        candidateId = d.candidateId,
                        aiStatus = "MANUAL_ADDED",
                        proposalScore = 1.0,
                        originalPolygonNorm = d.activePolygonNorm,
                        editedPolygonNorm = d.activePolygonNorm,
                        decision = "MANUAL_ADDED",
                        slotCode = d.slotCode ?: d.draftSlotId,
                        bayType = d.bayType,
                        angleDeg = d.angleDeg,
                        initialStatus = d.initialStatus,
                        isDirtyGeometry = true
                    )
                }
            updatedAi + manualRestored
        } else {
            mappedBays
        }

        val (overlaps, warnMsg) = evaluateLocalMappingWarnings(finalBays)
        val bestFrameSec = draft?.referenceTimestampSeconds ?: job.suitability?.bestFrameTimestampSeconds ?: 0.0
        val isNewMapJob = job.workflowType.equals("NEW_MAP", ignoreCase = true) ||
            draft?.workflowType.equals("NEW_MAP", ignoreCase = true)
        val loadedManualTracks = repository.getManualTracks(job.jobId).getOrNull()?.manualTracks ?: emptyList()
        _uiState.update {
            it.copy(
                selectedMallId = job.mallId ?: it.selectedMallId,
                selectedFloorId = job.floorId ?: it.selectedFloorId,
                currentJob = job,
                editableBays = finalBays,
                selectedCandidateId = it.selectedCandidateId ?: finalBays.firstOrNull()?.candidateId,
                representativeBitmap = repBmp ?: it.representativeBitmap,
                representativeTimestampSec = if (repBmp != null) bestFrameSec else it.representativeTimestampSec,
                overlappingBayPairLabels = overlaps,
                localPolygonWarning = warnMsg,
                isDrawBayMode = !isNewMapJob && finalBays.isEmpty() && job.status == "UPLOADED",
                drawCornersInProgress = emptyList(),
                pendingNewBay = null,
                pendingNewBayWarning = null,
                newMapName = draft?.mapName ?: job.mapName ?: it.newMapName,
                newMapVideoPositionSec = bestFrameSec,
                newMapSubmittedSuccess = isNewMapJob && draft != null,
                savedDraft = draft ?: it.savedDraft,
                replayVideoUri = videoUri ?: it.replayVideoUri,
                replayVideoHeaders = videoHeaders,
                useReplayFrameFallback = false,
                replayFallbackBitmap = null,
                manualTracks = loadedManualTracks,
                isDrawingManualVehicle = false,
                pendingManualBoxNorm = null,
                selectedManualTrackId = null,
                activeTab = when {
                    switchToReviewIfReady && isNewMapJob -> AdminWorkspaceTab.NEW_MAP
                    switchToReviewIfReady && job.status in listOf("REVIEW_REQUIRED", "UPLOADED", "COMPLETED") -> AdminWorkspaceTab.REVIEW_PUBLISH
                    else -> it.activeTab
                },
                statusBannerMessage = when {
                    isNewMapJob && draft != null ->
                        "Reopened map '${draft.mapName ?: job.mapName ?: draft.mapId ?: job.jobId}' (${finalBays.size} bays)."
                    isNewMapJob ->
                        "Video ready for New Map. Pause/pick a frame and tap '+ Create New Bay'."
                    job.status == "REVIEW_REQUIRED" && (job.candidates.isEmpty() || job.requiresAdminAssistedMapping) ->
                        "Admin-assisted review ready (${job.candidates.size} AI candidates). Add or adjust bays manually."
                    job.status == "REVIEW_REQUIRED" ->
                        "Discovered ${job.candidates.size} candidate bays. Review, correct corners, and save draft."
                    job.status == "FAILED" -> null
                    else -> job.stageLabel
                },
                errorMessage = if (job.status == "FAILED") (job.errorMessage ?: "Analysis failed") else it.errorMessage
            )
        }
    }

    fun openReviewParkingLayout() {
        _uiState.update { it.copy(activeTab = AdminWorkspaceTab.PARKING_LAYOUT) }
    }

    fun editBayCornersOnFrame(candidateId: String) {
        _uiState.update {
            it.copy(
                selectedCandidateId = candidateId,
                activeTab = AdminWorkspaceTab.REVIEW_PUBLISH
            )
        }
    }

    fun rotateSelectedBay(candidateId: String, deltaDegrees: Double) {
        val state = _uiState.value
        val bay = state.editableBays.firstOrNull { it.candidateId == candidateId } ?: return
        if (bay.editedPolygonNorm.size < 3) return
        pushUndoSnapshot(state.editableBays)
        val cx = bay.editedPolygonNorm.sumOf { it[0] } / bay.editedPolygonNorm.size
        val cy = bay.editedPolygonNorm.sumOf { it[1] } / bay.editedPolygonNorm.size
        val rad = Math.toRadians(deltaDegrees)
        val cosA = cos(rad)
        val sinA = sin(rad)
        val rotated = bay.editedPolygonNorm.map { pt ->
            val dx = pt[0] - cx
            val dy = pt[1] - cy
            val nx = (cx + dx * cosA - dy * sinA).coerceIn(0.01, 0.99)
            val ny = (cy + dx * sinA + dy * cosA).coerceIn(0.01, 0.99)
            listOf(nx, ny)
        }
        _uiState.update { cur ->
            cur.copy(
                editableBays = cur.editableBays.map { b ->
                    if (b.candidateId != candidateId) b
                    else b.copy(
                        editedPolygonNorm = rotated,
                        angleDeg = (((b.angleDeg + deltaDegrees) % 360.0) + 360.0) % 360.0,
                        isDirtyGeometry = true,
                        decision = if (b.aiStatus == "MANUAL_ADDED") "MANUAL_ADDED" else "CORRECTED_AND_ACCEPTED"
                    )
                },
                statusBannerMessage = "Rotated ${bay.slotCode} orientation by ${deltaDegrees.toInt()}°."
            )
        }
    }

    fun setCandidateStatusOverride(candidateId: String, newStatus: String) {
        val bay = _uiState.value.editableBays.firstOrNull { it.candidateId == candidateId } ?: return
        val normalized = newStatus.uppercase()
        _uiState.update { state ->
            state.copy(
                editableBays = state.editableBays.map { b ->
                    if (b.candidateId != candidateId) b else b.copy(statusOverride = normalized)
                },
                statusBannerMessage = "Bay ${bay.slotCode} status set to $normalized."
            )
        }
        // If this bay is already published on the selected floor, synchronize live DB status when authorized
        val publishedSlot = _uiState.value.floorSlots.firstOrNull {
            it.slotCode.equals(bay.slotCode, ignoreCase = true)
        }
        if (publishedSlot != null) {
            verifySlotStatus(publishedSlot.id, normalized)
        }
    }

    fun selectCandidate(candidateId: String) {
        _uiState.update { it.copy(selectedCandidateId = candidateId) }
    }

    fun beginCornerEdit() {
        pushUndoSnapshot()
    }

    fun toggleDrawBayMode() {
        _uiState.update {
            val next = !it.isDrawBayMode
            it.copy(
                isDrawBayMode = next,
                drawCornersInProgress = emptyList(),
                isPreviewLayoutMode = if (next) false else it.isPreviewLayoutMode,
                statusBannerMessage = if (next) "Draw Bay active: tap 4 corners directly over a bay on the video frame." else null
            )
        }
    }

    fun clearDrawCorners() {
        _uiState.update { it.copy(drawCornersInProgress = emptyList()) }
    }

    fun addDrawBayCorner(normX: Double, normY: Double) {
        val clamped = listOf(normX.coerceIn(0.01, 0.99), normY.coerceIn(0.01, 0.99))
        val cur = _uiState.value
        val nextPts = cur.drawCornersInProgress + listOf(clamped)
        if (nextPts.size < 4) {
            _uiState.update {
                it.copy(
                    drawCornersInProgress = nextPts,
                    statusBannerMessage = "Corner ${nextPts.size}/4 placed. Tap ${4 - nextPts.size} more corner(s)."
                )
            }
            return
        }
        // 4 corners placed -> order clockwise around centroid to ensure non-crossed quad, then save manual bay
        val cx = nextPts.sumOf { it[0] } / 4.0
        val cy = nextPts.sumOf { it[1] } / 4.0
        val ordered = nextPts.sortedBy { kotlin.math.atan2(it[1] - cy, it[0] - cx) }
        pushUndoSnapshot(cur.editableBays)
        val floorCode = cur.currentJob?.floorCode ?: cur.selectedFloor?.floorCode ?: "B1"
        val usedCodes = cur.editableBays.map { it.slotCode.trim().uppercase() }.toSet()
        var nextNum = 1
        var slotCode: String
        do {
            slotCode = "$floorCode-${String.format(Locale.US, "%02d", nextNum)}"
            nextNum += 1
        } while (slotCode.uppercase() in usedCodes)
        val cid = "MAN-${String.format(Locale.US, "%03d", nextNum - 1)}-${(System.currentTimeMillis() % 1000)}"
        val newBay = EditableCandidateBay(
            candidateId = cid,
            aiStatus = "MANUAL_ADDED",
            proposalScore = 1.0,
            originalPolygonNorm = ordered,
            editedPolygonNorm = ordered,
            decision = "MANUAL_ADDED",
            slotCode = slotCode,
            bayType = "standard",
            angleDeg = 0.0,
            initialStatus = "UNKNOWN",
            isDirtyGeometry = true
        )
        val updatedList = cur.editableBays + newBay
        val (overlaps, warnMsg) = evaluateLocalMappingWarnings(updatedList)
        _uiState.update {
            it.copy(
                editableBays = updatedList,
                selectedCandidateId = cid,
                drawCornersInProgress = emptyList(),
                overlappingBayPairLabels = overlaps,
                localPolygonWarning = warnMsg,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                statusBannerMessage = "Mapped bay $slotCode. Tap 4 corners for next bay or adjust selected."
            )
        }
    }

    fun undoBayEdit() {
        val prev = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(_uiState.value.editableBays)
        val (overlaps, warnMsg) = evaluateLocalMappingWarnings(prev)
        _uiState.update {
            it.copy(
                editableBays = prev,
                selectedCandidateId = prev.firstOrNull { b -> b.candidateId == it.selectedCandidateId }?.candidateId
                    ?: prev.firstOrNull()?.candidateId,
                overlappingBayPairLabels = overlaps,
                localPolygonWarning = warnMsg,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
    }

    fun redoBayEdit() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(_uiState.value.editableBays)
        val (overlaps, warnMsg) = evaluateLocalMappingWarnings(next)
        _uiState.update {
            it.copy(
                editableBays = next,
                selectedCandidateId = next.firstOrNull { b -> b.candidateId == it.selectedCandidateId }?.candidateId
                    ?: next.firstOrNull()?.candidateId,
                overlappingBayPairLabels = overlaps,
                localPolygonWarning = warnMsg,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
    }

    fun addManualBay() {
        val state = _uiState.value
        val floorCode = state.currentJob?.floorCode ?: state.selectedFloor?.floorCode ?: "B1"
        pushUndoSnapshot(state.editableBays)
        val usedCodes = state.editableBays.map { it.slotCode.trim().uppercase() }.toSet()
        var nextNum = 1
        var slotCode: String
        do {
            slotCode = "$floorCode-${String.format(Locale.US, "%02d", nextNum)}"
            nextNum += 1
        } while (slotCode.uppercase() in usedCodes)
        val cid = "MAN-${String.format(Locale.US, "%03d", nextNum - 1)}-${(System.currentTimeMillis() % 1000)}"
        val offset = ((nextNum - 2) % 4) * 0.11
        val cx = (0.28 + offset).coerceIn(0.15, 0.80)
        val cy = 0.48
        val poly = listOf(
            listOf(cx - 0.06, cy - 0.10),
            listOf(cx + 0.06, cy - 0.10),
            listOf(cx + 0.06, cy + 0.10),
            listOf(cx - 0.06, cy + 0.10)
        )
        val newBay = EditableCandidateBay(
            candidateId = cid,
            aiStatus = "MANUAL_ADDED",
            proposalScore = 1.0,
            originalPolygonNorm = poly,
            editedPolygonNorm = poly,
            decision = "MANUAL_ADDED",
            slotCode = slotCode,
            bayType = "standard",
            isDirtyGeometry = true
        )
        val updatedList = state.editableBays + newBay
        val (overlaps, warnMsg) = evaluateLocalMappingWarnings(updatedList)
        _uiState.update {
            it.copy(
                editableBays = updatedList,
                selectedCandidateId = cid,
                overlappingBayPairLabels = overlaps,
                localPolygonWarning = warnMsg,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                statusBannerMessage = "Added manual bay $slotCode. Drag yellow corners to fit."
            )
        }
    }

    fun deleteBay(candidateId: String) {
        val state = _uiState.value
        val target = state.editableBays.firstOrNull { it.candidateId == candidateId } ?: return
        pushUndoSnapshot(state.editableBays)
        val updated = if (target.aiStatus == "MANUAL_ADDED") {
            state.editableBays.filterNot { it.candidateId == candidateId }
        } else {
            state.editableBays.map { if (it.candidateId == candidateId) it.copy(decision = "REJECTED") else it }
        }
        val (overlaps, warnMsg) = evaluateLocalMappingWarnings(updated)
        _uiState.update {
            it.copy(
                editableBays = updated,
                selectedCandidateId = if (it.selectedCandidateId == candidateId) updated.firstOrNull()?.candidateId else it.selectedCandidateId,
                overlappingBayPairLabels = overlaps,
                localPolygonWarning = warnMsg,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                statusBannerMessage = "Removed ${target.slotCode} from approved layout."
            )
        }
    }

    fun togglePreviewLayoutMode() {
        _uiState.update { it.copy(isPreviewLayoutMode = !it.isPreviewLayoutMode) }
    }

    fun selectRepresentativeFrameTimestamp(timestampSec: Double) {
        val job = _uiState.value.currentJob ?: return
        val clamped = timestampSec.coerceIn(0.0, (job.video?.durationSeconds ?: 0.0).coerceAtLeast(0.0))
        _uiState.update { it.copy(representativeTimestampSec = clamped, isLoadingFrame = true) }
        viewModelScope.launch {
            repository.fetchJobFrameBitmap(job.jobId, clamped).fold(
                onSuccess = { bmp ->
                    _uiState.update { it.copy(representativeBitmap = bmp, isLoadingFrame = false, errorMessage = null) }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isLoadingFrame = false, errorMessage = err.message) }
                }
            )
        }
    }

    fun updateCandidateCorner(candidateId: String, cornerIndex: Int, normX: Double, normY: Double) {
        val clampedX = normX.coerceIn(0.01, 0.99)
        val clampedY = normY.coerceIn(0.01, 0.99)
        _uiState.update { state ->
            val nextList = state.editableBays.map { bay ->
                if (bay.candidateId != candidateId || cornerIndex !in bay.editedPolygonNorm.indices) bay
                else {
                    val updatedPoly = bay.editedPolygonNorm.toMutableList()
                    updatedPoly[cornerIndex] = listOf(clampedX, clampedY)
                    bay.copy(
                        editedPolygonNorm = updatedPoly,
                        isDirtyGeometry = true,
                        decision = if (bay.aiStatus == "MANUAL_ADDED") "MANUAL_ADDED" else "CORRECTED_AND_ACCEPTED"
                    )
                }
            }
            val (overlaps, warnMsg) = evaluateLocalMappingWarnings(nextList)
            state.copy(
                editableBays = nextList,
                overlappingBayPairLabels = overlaps,
                localPolygonWarning = warnMsg
            )
        }
    }

    fun updateCandidateDecision(candidateId: String, decision: String) {
        pushUndoSnapshot()
        _uiState.update { state ->
            val nextList = state.editableBays.map { bay ->
                if (bay.candidateId != candidateId) bay
                else bay.copy(decision = decision)
            }
            val (overlaps, warnMsg) = evaluateLocalMappingWarnings(nextList)
            state.copy(
                editableBays = nextList,
                overlappingBayPairLabels = overlaps,
                localPolygonWarning = warnMsg
            )
        }
    }

    fun updateCandidateMetadata(
        candidateId: String,
        slotCode: String,
        bayType: String,
        angleDeg: Double? = null,
        initialStatus: String? = null
    ) {
        _uiState.update { state ->
            val nextList = state.editableBays.map { bay ->
                if (bay.candidateId != candidateId) bay
                else bay.copy(
                    slotCode = slotCode.take(24),
                    bayType = bayType,
                    angleDeg = angleDeg ?: bay.angleDeg,
                    initialStatus = initialStatus?.uppercase() ?: bay.initialStatus
                )
            }
            val (overlaps, warnMsg) = evaluateLocalMappingWarnings(nextList)
            state.copy(
                editableBays = nextList,
                overlappingBayPairLabels = overlaps,
                localPolygonWarning = warnMsg
            )
        }
    }

    fun acceptAllProposedBays() {
        pushUndoSnapshot()
        _uiState.update { state ->
            state.copy(
                editableBays = state.editableBays.map { bay ->
                    when {
                        bay.decision == "REJECTED" -> bay
                        bay.aiStatus == "MANUAL_ADDED" -> bay
                        else -> bay.copy(
                            decision = if (bay.isDirtyGeometry) "CORRECTED_AND_ACCEPTED" else "ACCEPTED"
                        )
                    }
                },
                statusBannerMessage = "Accepted all eligible candidate bays for draft review."
            )
        }
    }

    fun validateSelectedPolygon() {
        val job = _uiState.value.currentJob ?: return
        val selected = _uiState.value.selectedCandidate ?: return
        val otherPolys = _uiState.value.editableBays
            .filter { it.candidateId != selected.candidateId && it.decision != "REJECTED" && it.editedPolygonNorm.size >= 3 }
            .map { it.editedPolygonNorm }
        viewModelScope.launch {
            repository.validatePolygon(job.jobId, selected.editedPolygonNorm, otherPolys).fold(
                onSuccess = { res ->
                    _uiState.update {
                        if (res.valid) {
                            it.copy(statusBannerMessage = "Bay ${selected.slotCode} polygon valid.", errorMessage = null)
                        } else {
                            it.copy(errorMessage = "Invalid polygon on ${selected.slotCode}: ${res.reason}")
                        }
                    }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(errorMessage = err.message) }
                }
            )
        }
    }

    fun saveDraftLayout() {
        saveOrSubmitMapping(openMonitorOnSuccess = false)
    }

    fun submitMappingAndOpenMonitor() {
        saveOrSubmitMapping(openMonitorOnSuccess = true)
    }

    // --- Separate "New Map" Manual Multi-Bay Workflow Actions ---

    fun openNewMapWorkspace(startFresh: Boolean = false) {
        if (startFresh) {
            undoStack.clear()
            redoStack.clear()
            _uiState.update {
                it.copy(
                    activeTab = AdminWorkspaceTab.NEW_MAP,
                    currentJob = null,
                    editableBays = emptyList(),
                    selectedCandidateId = null,
                    representativeBitmap = null,
                    representativeTimestampSec = 0.0,
                    isDrawBayMode = false,
                    drawCornersInProgress = emptyList(),
                    pendingNewBay = null,
                    pendingNewBayWarning = null,
                    newMapName = "",
                    isNewMapVideoPlaying = false,
                    newMapVideoPositionSec = 0.0,
                    newMapSubmittedSuccess = false,
                    overlappingBayPairLabels = emptyList(),
                    localPolygonWarning = null,
                    canUndo = false,
                    canRedo = false,
                    isPreviewLayoutMode = false,
                    savedDraft = null,
                    publishResult = null,
                    currentReplayJob = null,
                    replayTimeline = null,
                    errorMessage = null,
                    statusBannerMessage = "Upload a video or select an existing uploaded video to start mapping bays."
                )
            }
        } else {
            _uiState.update { it.copy(activeTab = AdminWorkspaceTab.NEW_MAP, errorMessage = null) }
        }
    }

    fun updateNewMapName(name: String) {
        _uiState.update { it.copy(newMapName = name.take(120)) }
    }

    fun updateNewMapVideoPosition(seconds: Double) {
        _uiState.update { it.copy(newMapVideoPositionSec = seconds.coerceAtLeast(0.0)) }
    }

    fun setNewMapVideoPlaying(playing: Boolean) {
        _uiState.update { it.copy(isNewMapVideoPlaying = playing) }
    }

    fun captureNewMapVideoFrame(timestampSec: Double) {
        val job = _uiState.value.currentJob ?: return
        val clamped = timestampSec.coerceIn(0.0, (job.video?.durationSeconds ?: 0.0).coerceAtLeast(0.0))
        _uiState.update {
            it.copy(
                newMapVideoPositionSec = clamped,
                representativeTimestampSec = clamped,
                isNewMapVideoPlaying = false,
                isLoadingFrame = true,
                errorMessage = null
            )
        }
        viewModelScope.launch {
            repository.fetchJobFrameBitmap(job.jobId, clamped).fold(
                onSuccess = { bmp ->
                    _uiState.update {
                        it.copy(
                            representativeBitmap = bmp,
                            isLoadingFrame = false,
                            statusBannerMessage = String.format(
                                Locale.US,
                                "Selected %.1fs frame as map background. Tap '+ Create New Bay' to map bays.",
                                clamped
                            )
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isLoadingFrame = false, errorMessage = err.message) }
                }
            )
        }
    }

    fun uploadVideoForNewMap() {
        val local = _uiState.value.localVideo ?: run {
            _uiState.update { it.copy(errorMessage = "Select a parking video from device first.") }
            return
        }
        val mallId = _uiState.value.selectedMallId
        val floorId = _uiState.value.selectedFloorId
        val chosenName = _uiState.value.newMapName.trim().ifBlank { null }
        uploadTaskJob?.cancel()
        uploadTaskJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isUploading = true,
                    uploadProgress = 0.02f,
                    errorMessage = null,
                    statusBannerMessage = "Uploading ${local.displayName} for New Map..."
                )
            }
            try {
                repository.uploadDiscoveryVideo(
                    uri = local.uri,
                    displayName = local.displayName,
                    mallId = mallId,
                    floorId = floorId,
                    allowDuplicate = true,
                    workflowType = "NEW_MAP",
                    mapName = chosenName,
                    onProgress = { p -> _uiState.update { it.copy(uploadProgress = p) } }
                ).fold(
                    onSuccess = { uploadedJob ->
                        initializeCleanNewMapSession(uploadedJob)
                    },
                    onFailure = { err ->
                        _uiState.update { it.copy(isUploading = false, errorMessage = err.message ?: "Video upload failed") }
                    }
                )
            } catch (_: CancellationException) {
                _uiState.update { it.copy(isUploading = false, uploadProgress = 0f, statusBannerMessage = "Upload cancelled.") }
            }
        }
    }

    fun selectExistingVideoForNewMap(sourceJob: SpaceDiscoveryJobDto) {
        val state = _uiState.value
        val chosenName = state.newMapName.trim().ifBlank { null }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isPollingJob = true,
                    errorMessage = null,
                    statusBannerMessage = "Preparing '${sourceJob.video?.originalFilename ?: sourceJob.jobId}' for New Map..."
                )
            }
            repository.forkManualMapFromJob(
                sourceJobId = sourceJob.jobId,
                mallId = state.selectedMallId ?: sourceJob.mallId,
                floorId = state.selectedFloorId ?: sourceJob.floorId,
                mapName = chosenName
            ).fold(
                onSuccess = { newJob ->
                    initializeCleanNewMapSession(newJob)
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isPollingJob = false, errorMessage = err.message) }
                }
            )
        }
    }

    private suspend fun initializeCleanNewMapSession(job: SpaceDiscoveryJobDto) {
        undoStack.clear()
        redoStack.clear()
        repository.persistActiveJobId(job.jobId)
        val playback = if (!job.videoUrl.isNullOrBlank()) {
            repository.resolveAuthenticatedVideoPlayback(job.videoUrl)
        } else {
            null to emptyMap()
        }
        _uiState.update {
            it.copy(
                isUploading = false,
                isPollingJob = false,
                isLoadingFrame = true,
                uploadProgress = 1f,
                currentJob = job,
                editableBays = emptyList(),
                selectedCandidateId = null,
                representativeBitmap = null,
                representativeTimestampSec = 0.0,
                newMapVideoPositionSec = 0.0,
                isNewMapVideoPlaying = false,
                isDrawBayMode = false,
                drawCornersInProgress = emptyList(),
                pendingNewBay = null,
                pendingNewBayWarning = null,
                newMapName = job.mapName ?: it.newMapName,
                newMapSubmittedSuccess = false,
                overlappingBayPairLabels = emptyList(),
                localPolygonWarning = null,
                canUndo = false,
                canRedo = false,
                isPreviewLayoutMode = false,
                savedDraft = null,
                publishResult = null,
                currentReplayJob = null,
                replayTimeline = null,
                replayFallbackBitmap = null,
                replayVideoUri = playback.first,
                replayVideoHeaders = playback.second,
                activeTab = AdminWorkspaceTab.NEW_MAP,
                statusBannerMessage = "Video loaded. Pause/select a frame and tap '+ Create New Bay'."
            )
        }
        viewModelScope.launch {
            val frameBmp = repository.fetchJobFrameBitmap(job.jobId, 0.0).getOrNull()
            _uiState.update { cur ->
                if (cur.currentJob?.jobId == job.jobId) {
                    cur.copy(representativeBitmap = frameBmp ?: cur.representativeBitmap, isLoadingFrame = false)
                } else {
                    cur.copy(isLoadingFrame = false)
                }
            }
        }
        refreshDiscoveryJobsList()
    }

    private fun nextSequentialNewBayId(existing: List<EditableCandidateBay>): String {
        val used = existing.filter { it.decision != "REJECTED" }.map { it.slotCode.trim().uppercase() }.toSet()
        var num = 1
        while (true) {
            val candidate = "Bay ${String.format(Locale.US, "%02d", num)}"
            if (candidate.uppercase() !in used) return candidate
            num++
        }
    }

    fun startNewMapBayDrawing() {
        val state = _uiState.value
        if (state.currentJob == null) {
            _uiState.update { it.copy(errorMessage = "Select or upload a parking video first.") }
            return
        }
        val nextId = nextSequentialNewBayId(state.editableBays)
        val nextIndex = state.editableBays.size + 1
        val cid = "MAN-${String.format(Locale.US, "%03d", nextIndex)}-${(System.currentTimeMillis() % 10000)}"
        _uiState.update {
            it.copy(
                isDrawBayMode = true,
                isPreviewLayoutMode = false,
                newMapSubmittedSuccess = false,
                pendingNewBay = PendingNewBayDraft(
                    candidateId = cid,
                    slotCode = nextId,
                    bayType = "standard",
                    cornersNorm = emptyList(),
                    isCompleteQuad = false
                ),
                pendingNewBayWarning = null,
                errorMessage = null,
                statusBannerMessage = "Drawing $nextId: Tap corner 1 of 4 directly on the selected frame."
            )
        }
    }

    fun addNewMapCorner(normX: Double, normY: Double) {
        val state = _uiState.value
        val pending = state.pendingNewBay ?: return
        if (pending.cornersNorm.size >= 4) return
        val pt = listOf(normX.coerceIn(0.01, 0.99), normY.coerceIn(0.01, 0.99))
        val updatedCorners = pending.cornersNorm + listOf(pt)
        val complete = updatedCorners.size == 4
        val warn = if (complete) evaluatePendingQuadWarning(updatedCorners, pending.slotCode, state.editableBays) else null
        _uiState.update {
            it.copy(
                pendingNewBay = pending.copy(cornersNorm = updatedCorners, isCompleteQuad = complete),
                pendingNewBayWarning = warn,
                statusBannerMessage = if (complete) {
                    "4 corners connected for ${pending.slotCode}. Review or adjust corners, then tap 'Confirm & Save Bay'."
                } else {
                    "Corner ${updatedCorners.size}/4 placed for ${pending.slotCode}. Tap corner ${updatedCorners.size + 1}."
                }
            )
        }
    }

    fun updatePendingNewBayCorner(cornerIndex: Int, normX: Double, normY: Double) {
        val state = _uiState.value
        val pending = state.pendingNewBay ?: return
        if (cornerIndex !in pending.cornersNorm.indices) return
        val updated = pending.cornersNorm.toMutableList()
        updated[cornerIndex] = listOf(normX.coerceIn(0.01, 0.99), normY.coerceIn(0.01, 0.99))
        val complete = updated.size == 4
        val warn = if (complete) evaluatePendingQuadWarning(updated, pending.slotCode, state.editableBays) else null
        _uiState.update {
            it.copy(
                pendingNewBay = pending.copy(cornersNorm = updated, isCompleteQuad = complete),
                pendingNewBayWarning = warn
            )
        }
    }

    fun undoPendingNewBayCorner() {
        val state = _uiState.value
        val pending = state.pendingNewBay ?: return
        if (pending.cornersNorm.isEmpty()) {
            discardPendingNewBay()
            return
        }
        val trimmed = pending.cornersNorm.dropLast(1)
        _uiState.update {
            it.copy(
                pendingNewBay = pending.copy(cornersNorm = trimmed, isCompleteQuad = false),
                pendingNewBayWarning = null,
                statusBannerMessage = "Removed last corner (${trimmed.size}/4 placed)."
            )
        }
    }

    fun discardPendingNewBay() {
        _uiState.update {
            it.copy(
                isDrawBayMode = false,
                pendingNewBay = null,
                pendingNewBayWarning = null,
                statusBannerMessage = "Cancelled new bay drawing."
            )
        }
    }

    fun updatePendingNewBayMetadata(slotCode: String, bayType: String) {
        val state = _uiState.value
        val pending = state.pendingNewBay ?: return
        val cleanCode = slotCode.take(24)
        val warn = if (pending.isCompleteQuad) evaluatePendingQuadWarning(pending.cornersNorm, cleanCode, state.editableBays) else null
        _uiState.update {
            it.copy(
                pendingNewBay = pending.copy(slotCode = cleanCode, bayType = bayType),
                pendingNewBayWarning = warn
            )
        }
    }

    private fun evaluatePendingQuadWarning(
        corners: List<List<Double>>,
        slotCode: String,
        existing: List<EditableCandidateBay>
    ): String? {
        if (corners.size != 4) return null
        val cleanCode = slotCode.trim().uppercase()
        if (cleanCode.isBlank()) return "Enter a valid Bay ID before saving."
        val duplicate = existing.any { it.decision != "REJECTED" && it.slotCode.trim().uppercase() == cleanCode }
        if (duplicate) return "Bay ID '$cleanCode' already exists in this map."
        if (polygonSignedAreaNorm(corners) < 0.0005) return "Bay polygon area is too small or degenerate."
        if (isPolygonSelfIntersectingNorm(corners)) return "Corner lines cross — drag corners into perimeter order (1→2→3→4)."
        val active = existing.filter { it.decision != "REJECTED" && it.editedPolygonNorm.size >= 3 }
        for (other in active) {
            val iou = estimatePolygonIouNorm(corners, other.editedPolygonNorm)
            if (iou >= 0.25) {
                return "Overlaps ${other.slotCode} (${(iou * 100).toInt()}%) — adjust corners before saving."
            }
        }
        return null
    }

    fun confirmAndSavePendingBay(): Boolean {
        val state = _uiState.value
        val pending = state.pendingNewBay ?: return false
        if (pending.cornersNorm.size != 4) {
            _uiState.update { it.copy(errorMessage = "Tap all 4 corner points before saving ${pending.slotCode}.") }
            return false
        }
        val cleanCode = pending.slotCode.trim()
        val blockingErr = when {
            cleanCode.isBlank() -> "Enter a valid Bay ID before saving."
            state.editableBays.any { it.decision != "REJECTED" && it.slotCode.trim().uppercase() == cleanCode.uppercase() } ->
                "Duplicate Bay ID '$cleanCode'. Rename before saving."
            polygonSignedAreaNorm(pending.cornersNorm) < 0.0005 ->
                "Bay polygon area is too small. Widen corners."
            isPolygonSelfIntersectingNorm(pending.cornersNorm) ->
                "Polygon edges cross each other. Drag corners into clockwise/counter-clockwise order."
            else -> {
                val active = state.editableBays.filter { it.decision != "REJECTED" && it.editedPolygonNorm.size >= 3 }
                val severe = active.firstOrNull { estimatePolygonIouNorm(pending.cornersNorm, it.editedPolygonNorm) >= 0.60 }
                if (severe != null) "Severe overlap with ${severe.slotCode}. Adjust corners before saving." else null
            }
        }
        if (blockingErr != null) {
            _uiState.update { it.copy(errorMessage = blockingErr, pendingNewBayWarning = blockingErr) }
            return false
        }

        pushUndoSnapshot(state.editableBays)
        val newBay = EditableCandidateBay(
            candidateId = pending.candidateId,
            aiStatus = "MANUAL_ADDED",
            proposalScore = 1.0,
            originalPolygonNorm = pending.cornersNorm,
            editedPolygonNorm = pending.cornersNorm,
            decision = "MANUAL_ADDED",
            slotCode = cleanCode,
            bayType = pending.bayType,
            angleDeg = 0.0,
            initialStatus = "UNKNOWN",
            isDirtyGeometry = true
        )
        val updatedList = state.editableBays + newBay
        val (overlaps, warnMsg) = evaluateLocalMappingWarnings(updatedList)
        _uiState.update {
            it.copy(
                editableBays = updatedList,
                selectedCandidateId = newBay.candidateId,
                isDrawBayMode = false,
                pendingNewBay = null,
                pendingNewBayWarning = null,
                newMapSubmittedSuccess = false,
                overlappingBayPairLabels = overlaps,
                localPolygonWarning = warnMsg,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                errorMessage = null,
                statusBannerMessage = "Saved ${newBay.slotCode} (${updatedList.size} bays mapped). Tap '+ Create New Bay' for the next bay."
            )
        }
        return true
    }

    fun clearNewMap() {
        val state = _uiState.value
        if (state.editableBays.isEmpty() && state.pendingNewBay == null) return
        if (state.editableBays.isNotEmpty()) {
            pushUndoSnapshot(state.editableBays)
        }
        _uiState.update {
            it.copy(
                editableBays = emptyList(),
                selectedCandidateId = null,
                isDrawBayMode = false,
                drawCornersInProgress = emptyList(),
                pendingNewBay = null,
                pendingNewBayWarning = null,
                newMapSubmittedSuccess = false,
                overlappingBayPairLabels = emptyList(),
                localPolygonWarning = null,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                statusBannerMessage = "Map cleared. Use Undo to restore bays or tap '+ Create New Bay'."
            )
        }
    }

    fun saveNewMapDraft() {
        saveOrSubmitMapping(openMonitorOnSuccess = false, isNewMapWorkflow = true, isNewMapSubmit = false)
    }

    fun submitNewMap() {
        saveOrSubmitMapping(openMonitorOnSuccess = false, isNewMapWorkflow = true, isNewMapSubmit = true)
    }

    fun openNewMapBayMap() {
        _uiState.update { it.copy(activeTab = AdminWorkspaceTab.PARKING_LAYOUT, isPreviewLayoutMode = false) }
    }

    fun startNewMapMonitoring() {
        _uiState.update {
            it.copy(
                activeTab = AdminWorkspaceTab.REPLAY,
                replayTimeline = null,
                currentReplayJob = null,
                replayPositionSeconds = 0.0,
                isReplayPlaying = false
            )
        }
        startOccupancyReplay()
    }

    private fun saveOrSubmitMapping(
        openMonitorOnSuccess: Boolean,
        isNewMapWorkflow: Boolean = false,
        isNewMapSubmit: Boolean = false
    ) {
        val job = _uiState.value.currentJob ?: return
        val state = _uiState.value
        val activeBays = state.editableBays.filter { it.decision != "REJECTED" }
        val strictValidation = openMonitorOnSuccess || isNewMapSubmit
        if (strictValidation && activeBays.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Map at least one parking bay before submitting.") }
            return
        }
        val (overlaps, warnMsg) = evaluateLocalMappingWarnings(state.editableBays)
        if (strictValidation && warnMsg != null) {
            _uiState.update {
                it.copy(
                    overlappingBayPairLabels = overlaps,
                    localPolygonWarning = warnMsg,
                    errorMessage = warnMsg
                )
            }
            return
        }

        val preserveMixedCase = isNewMapWorkflow || job.workflowType.equals("NEW_MAP", true)
        val aiBays = state.editableBays.filter { it.aiStatus != "MANUAL_ADDED" }
        val manualBays = state.editableBays.filter { it.aiStatus == "MANUAL_ADDED" }.map { bay ->
            SpaceDiscoveryManualBayInputDto(
                candidateId = bay.candidateId,
                polygonNorm = bay.editedPolygonNorm,
                slotCode = bay.slotCode.trim().let { sc -> if (preserveMixedCase) sc else sc.uppercase() }.ifBlank { null },
                bayType = bay.bayType,
                angleDeg = bay.angleDeg,
                initialStatus = bay.initialStatus
            )
        }
        val decisions = aiBays.map { bay ->
            val dec = if (bay.isDirtyGeometry && bay.decision == "ACCEPTED") "CORRECTED_AND_ACCEPTED" else bay.decision
            SpaceDiscoveryDecisionInputDto(
                candidateId = bay.candidateId,
                decision = dec,
                correctedPolygonNorm = if (dec == "CORRECTED_AND_ACCEPTED") bay.editedPolygonNorm else null,
                slotCode = bay.slotCode.trim().uppercase().ifBlank { null },
                bayType = bay.bayType,
                angleDeg = bay.angleDeg,
                initialStatus = bay.initialStatus
            )
        }
        val effWorkflow = if (isNewMapWorkflow || job.workflowType.equals("NEW_MAP", true)) "NEW_MAP" else null
        val effMapName = state.newMapName.trim().ifBlank { job.mapName }
        viewModelScope.launch {
            _uiState.update { it.copy(isSubmittingWorkflow = true, errorMessage = null) }
            repository.saveDraft(
                job.jobId,
                SpaceDiscoveryDraftSaveRequestDto(
                    mallId = job.mallId ?: state.selectedMallId,
                    floorId = job.floorId ?: state.selectedFloorId,
                    referenceTimestampSeconds = state.representativeTimestampSec,
                    rejectOverlaps = strictValidation,
                    decisions = decisions,
                    manualBays = manualBays,
                    notes = state.draftNotes.ifBlank { null },
                    mapName = effMapName,
                    workflowType = effWorkflow
                )
            ).fold(
                onSuccess = { draft ->
                    if (openMonitorOnSuccess) {
                        _uiState.update {
                            it.copy(
                                isSubmittingWorkflow = false,
                                savedDraft = draft,
                                isDrawBayMode = false,
                                drawCornersInProgress = emptyList(),
                                replayTimeline = null,
                                currentReplayJob = null,
                                replayPositionSeconds = 0.0,
                                isReplayPlaying = false,
                                activeTab = AdminWorkspaceTab.REPLAY,
                                statusBannerMessage = "Mapping v${draft.mappingVersion} submitted (${draft.approvedBays.size} bays). Running YOLO + ByteTrack..."
                            )
                        }
                        startOccupancyReplay()
                    } else if (isNewMapWorkflow) {
                        _uiState.update {
                            it.copy(
                                isSubmittingWorkflow = false,
                                savedDraft = draft,
                                isDrawBayMode = false,
                                pendingNewBay = null,
                                pendingNewBayWarning = null,
                                newMapSubmittedSuccess = isNewMapSubmit,
                                statusBannerMessage = if (isNewMapSubmit) {
                                    "Map '${draft.mapName ?: draft.mapId ?: draft.draftId}' v${draft.mappingVersion} submitted (${draft.approvedBays.size} bays). Choose Open BayMap or Start Monitoring."
                                } else {
                                    "Draft v${draft.mappingVersion} saved (${draft.approvedBays.size} bays)."
                                }
                            )
                        }
                        refreshDiscoveryJobsList()
                    } else {
                        _uiState.update {
                            it.copy(
                                isSubmittingWorkflow = false,
                                savedDraft = draft,
                                statusBannerMessage = "Draft v${draft.mappingVersion} saved (${draft.approvedBays.size} bays reviewed). Ready for Admin Approval or Monitoring."
                            )
                        }
                        refreshDiscoveryJobsList()
                    }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isSubmittingWorkflow = false, errorMessage = err.message) }
                }
            )
        }
    }

    fun approveDraftLayout() {
        val job = _uiState.value.currentJob ?: return
        val state = _uiState.value
        viewModelScope.launch {
            _uiState.update { it.copy(isSubmittingWorkflow = true, errorMessage = null) }
            repository.approveLayout(
                job.jobId,
                job.mallId ?: state.selectedMallId,
                job.floorId ?: state.selectedFloorId
            ).fold(
                onSuccess = { approved ->
                    _uiState.update {
                        it.copy(
                            isSubmittingWorkflow = false,
                            savedDraft = approved,
                            statusBannerMessage = "Layout APPROVED (${approved.approvedBays.size} bays). Ready to Publish to customer map."
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isSubmittingWorkflow = false, errorMessage = err.message) }
                }
            )
        }
    }

    fun publishApprovedLayout() {
        val job = _uiState.value.currentJob ?: return
        val state = _uiState.value
        viewModelScope.launch {
            _uiState.update { it.copy(isSubmittingWorkflow = true, errorMessage = null) }
            repository.publishLayout(
                job.jobId,
                SpaceDiscoveryPublishRequestDto(
                    mallId = job.mallId ?: state.selectedMallId,
                    floorId = job.floorId ?: state.selectedFloorId
                )
            ).fold(
                onSuccess = { pub ->
                    _uiState.update {
                        it.copy(
                            isSubmittingWorkflow = false,
                            publishResult = pub,
                            statusBannerMessage = "Published ${pub.totalPublished} bays to ${pub.floorCode} (default UNKNOWN until verified)."
                        )
                    }
                    refreshInventory()
                    refreshDiscoveryJobsList()
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isSubmittingWorkflow = false, errorMessage = err.message) }
                }
            )
        }
    }

    fun selectTrackingMode(mode: String) {
        val norm = mode.uppercase().let {
            if (it in setOf("AUTOMATIC", "MANUAL", "HYBRID")) it else "AUTOMATIC"
        }
        _uiState.update {
            it.copy(
                trackingMode = norm,
                isDrawingManualVehicle = if (norm == "AUTOMATIC") false else it.isDrawingManualVehicle,
                errorMessage = null
            )
        }
    }

    private fun nextAvailableManualTrackId(existing: List<ManualVehicleTrackDto>): String {
        val used = existing.map { it.manualTrackId.uppercase() }.toSet()
        var idx = 1
        while ("M-$idx" in used) idx++
        return "M-$idx"
    }

    fun startAddVehicleManually() {
        val st = _uiState.value
        val nextId = nextAvailableManualTrackId(st.manualTracks)
        _uiState.update {
            it.copy(
                isReplayPlaying = false,
                trackingMode = if (it.trackingMode == "AUTOMATIC") "HYBRID" else it.trackingMode,
                isDrawingManualVehicle = true,
                selectedManualTrackId = null,
                pendingManualTrackId = nextId,
                pendingManualVehicleClass = "car",
                pendingManualSpaceId = null,
                pendingManualBoxNorm = null,
                errorMessage = null
            )
        }
    }

    fun startAddKeyframeForManualTrack(manualTrackId: String) {
        val st = _uiState.value
        val existing = st.manualTracks.firstOrNull { it.manualTrackId == manualTrackId } ?: return
        _uiState.update {
            it.copy(
                isReplayPlaying = false,
                trackingMode = if (it.trackingMode == "AUTOMATIC") "HYBRID" else it.trackingMode,
                isDrawingManualVehicle = true,
                selectedManualTrackId = existing.manualTrackId,
                pendingManualTrackId = existing.manualTrackId,
                pendingManualVehicleClass = existing.vehicleClass,
                pendingManualSpaceId = existing.associatedSpaceId,
                pendingManualBoxNorm = null,
                errorMessage = null
            )
        }
    }

    fun cancelManualVehicleDrawing() {
        _uiState.update {
            it.copy(
                isDrawingManualVehicle = false,
                pendingManualBoxNorm = null,
                selectedManualTrackId = null
            )
        }
    }

    fun updatePendingManualBoxNorm(boxNorm: List<Double>) {
        if (boxNorm.size != 4) return
        val gx = (boxNorm[0] + boxNorm[2]) * 0.5
        val gy = boxNorm[1] + (boxNorm[3] - boxNorm[1]) * 0.80
        val st = _uiState.value
        val autoBay = st.pendingManualSpaceId ?: st.editableBays
            .filter { it.decision != "REJECTED" && it.editedPolygonNorm.size >= 3 }
            .firstOrNull { bay -> normPointInPoly(gx, gy, bay.editedPolygonNorm) }
            ?.let { bay ->
                st.savedDraft?.approvedBays?.firstOrNull { it.candidateId == bay.candidateId }?.draftSlotId
                    ?: bay.slotCode
            }
        _uiState.update {
            it.copy(
                pendingManualBoxNorm = boxNorm,
                pendingManualSpaceId = autoBay
            )
        }
    }

    fun updatePendingManualTrackId(id: String) {
        _uiState.update { it.copy(pendingManualTrackId = id) }
    }

    fun updatePendingManualVehicleClass(vehicleClass: String) {
        _uiState.update { it.copy(pendingManualVehicleClass = vehicleClass.lowercase()) }
    }

    fun updatePendingManualSpaceId(spaceId: String?) {
        _uiState.update { it.copy(pendingManualSpaceId = spaceId?.takeIf { s -> s.isNotBlank() }) }
    }

    fun savePendingManualKeyframe() {
        val st = _uiState.value
        val job = st.currentJob ?: return
        val box = st.pendingManualBoxNorm
        if (box == null || box.size != 4) {
            _uiState.update { it.copy(errorMessage = "Draw a bounding box on the paused video frame first.") }
            return
        }
        val cleanId = st.pendingManualTrackId.trim().replace(" ", "_")
        if (cleanId.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Enter a unique manual tracking ID (e.g. M-1).") }
            return
        }
        val editingExisting = st.selectedManualTrackId
        if (editingExisting == null && st.manualTracks.any { it.manualTrackId.equals(cleanId, ignoreCase = true) }) {
            _uiState.update { it.copy(errorMessage = "Manual track ID '$cleanId' already exists. Choose a unique ID.") }
            return
        }
        val existingTrack = st.manualTracks.firstOrNull {
            it.manualTrackId.equals(editingExisting ?: cleanId, ignoreCase = true)
        }
        val ts = (Math.round(st.replayPositionSeconds * 100.0) / 100.0).coerceAtLeast(0.0)
        val newKf = ManualVehicleKeyframeDto(
            timestampSeconds = ts,
            normBox = box,
            associatedSpaceId = st.pendingManualSpaceId
        )
        val mergedKfs = ((existingTrack?.keyframes ?: emptyList())
            .filterNot { kotlin.math.abs(it.timestampSeconds - ts) <= 0.05 } + newKf)
            .sortedBy { it.timestampSeconds }

        val updatedTrack = ManualVehicleTrackDto(
            manualTrackId = cleanId,
            trackLabel = cleanId,
            vehicleClass = st.pendingManualVehicleClass,
            associatedSpaceId = st.pendingManualSpaceId,
            replacesTrackId = existingTrack?.replacesTrackId,
            exitTimestampSeconds = existingTrack?.exitTimestampSeconds,
            keyframes = mergedKfs
        )

        viewModelScope.launch {
            _uiState.update { it.copy(isSavingManualTracks = true, errorMessage = null) }
            repository.upsertManualTrack(job.jobId, updatedTrack).fold(
                onSuccess = { resp ->
                    _uiState.update {
                        it.copy(
                            isSavingManualTracks = false,
                            manualTracks = resp.manualTracks,
                            isDrawingManualVehicle = false,
                            pendingManualBoxNorm = null,
                            selectedManualTrackId = null,
                            statusBannerMessage = "Saved ${updatedTrack.manualTrackId} (${updatedTrack.vehicleClass}, ${mergedKfs.size} keyframe(s) @ ${String.format(Locale.US, "%.1fs", ts)}). Run tracking to apply."
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isSavingManualTracks = false, errorMessage = err.message) }
                }
            )
        }
    }

    fun reassignManualTrack(manualTrackId: String, vehicleClass: String, spaceId: String?) {
        val st = _uiState.value
        val job = st.currentJob ?: return
        val existing = st.manualTracks.firstOrNull { it.manualTrackId == manualTrackId } ?: return
        val cleanBay = spaceId?.takeIf { it.isNotBlank() }
        val updated = existing.copy(
            vehicleClass = vehicleClass.lowercase(),
            associatedSpaceId = cleanBay,
            keyframes = existing.keyframes.mapIndexed { idx, kf ->
                if (idx == existing.keyframes.lastIndex) kf.copy(associatedSpaceId = cleanBay) else kf
            }
        )
        viewModelScope.launch {
            _uiState.update { it.copy(isSavingManualTracks = true, errorMessage = null) }
            repository.upsertManualTrack(job.jobId, updated).fold(
                onSuccess = { resp ->
                    _uiState.update {
                        it.copy(
                            isSavingManualTracks = false,
                            manualTracks = resp.manualTracks,
                            statusBannerMessage = "Updated ${updated.manualTrackId} (${updated.vehicleClass})."
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isSavingManualTracks = false, errorMessage = err.message) }
                }
            )
        }
    }

    fun markManualTrackExitHere(manualTrackId: String) {
        val st = _uiState.value
        val job = st.currentJob ?: return
        val existing = st.manualTracks.firstOrNull { it.manualTrackId == manualTrackId } ?: return
        val ts = (Math.round(st.replayPositionSeconds * 100.0) / 100.0).coerceAtLeast(
            existing.keyframes.firstOrNull()?.timestampSeconds ?: 0.0
        )
        val updated = existing.copy(exitTimestampSeconds = ts)
        viewModelScope.launch {
            _uiState.update { it.copy(isSavingManualTracks = true, errorMessage = null) }
            repository.upsertManualTrack(job.jobId, updated).fold(
                onSuccess = { resp ->
                    _uiState.update {
                        it.copy(
                            isSavingManualTracks = false,
                            manualTracks = resp.manualTracks,
                            statusBannerMessage = "${updated.manualTrackId} marked exited at ${String.format(Locale.US, "%.1fs", ts)}."
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isSavingManualTracks = false, errorMessage = err.message) }
                }
            )
        }
    }

    fun deleteManualTrack(manualTrackId: String) {
        val job = _uiState.value.currentJob ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isSavingManualTracks = true, errorMessage = null) }
            repository.deleteManualTrack(job.jobId, manualTrackId).fold(
                onSuccess = { resp ->
                    _uiState.update {
                        it.copy(
                            isSavingManualTracks = false,
                            manualTracks = resp.manualTracks,
                            statusBannerMessage = "Deleted manual track $manualTrackId."
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isSavingManualTracks = false, errorMessage = err.message) }
                }
            )
        }
    }

    fun startOccupancyReplay() {
        val job = _uiState.value.currentJob ?: return
        val mode = _uiState.value.trackingMode
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isPollingReplay = true,
                    isDrawingManualVehicle = false,
                    errorMessage = null,
                    statusBannerMessage = "Starting ${mode.lowercase().replaceFirstChar { c -> c.uppercase() }} tracking analysis..."
                )
            }
            repository.startOccupancyReplay(
                job.jobId,
                OccupancyReplayStartRequestDto(trackingMode = mode)
            ).fold(
                onSuccess = { rjob ->
                    _uiState.update { it.copy(currentReplayJob = rjob) }
                    if (rjob.status == "READY") {
                        loadReplayTimeline(job.jobId, rjob.replayId)
                    } else {
                        pollReplayStatus(job.jobId, rjob.replayId)
                    }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isPollingReplay = false, errorMessage = err.message) }
                }
            )
        }
    }

    private fun pollReplayStatus(jobId: String, replayId: String) {
        replayPollJob?.cancel()
        replayPollJob = viewModelScope.launch {
            while (isActive) {
                delay(700L)
                repository.getOccupancyReplayStatus(jobId, replayId).onSuccess { rjob ->
                    _uiState.update { it.copy(currentReplayJob = rjob) }
                    when (rjob.status) {
                        "READY" -> {
                            loadReplayTimeline(jobId, replayId)
                            return@launch
                        }
                        "FAILED", "CANCELLED" -> {
                            _uiState.update {
                                it.copy(
                                    isPollingReplay = false,
                                    errorMessage = rjob.errorMessage ?: "Replay ${rjob.status.lowercase()}"
                                )
                            }
                            return@launch
                        }
                    }
                }.onFailure { err ->
                    _uiState.update { it.copy(isPollingReplay = false, errorMessage = err.message) }
                    return@launch
                }
            }
        }
    }

    private suspend fun loadReplayTimeline(jobId: String, replayId: String) {
        repository.getOccupancyReplayTimeline(jobId, replayId).fold(
            onSuccess = { timeline ->
                val job = _uiState.value.currentJob
                val vidUrl = job?.videoUrl
                val playback = if (!vidUrl.isNullOrBlank()) {
                    repository.resolveAuthenticatedVideoPlayback(vidUrl)
                } else {
                    null to emptyMap()
                }
                _uiState.update {
                    it.copy(
                        isPollingReplay = false,
                        replayTimeline = timeline,
                        replayVideoUri = playback.first ?: it.replayVideoUri,
                        replayVideoHeaders = playback.second,
                        replayPositionSeconds = 0.0,
                        statusBannerMessage = "Historical video replay ready (${timeline.snapshots.ifEmpty { timeline.samples.ifEmpty { timeline.frames } }.size} snapshots)."
                    )
                }
            },
            onFailure = { err ->
                _uiState.update { it.copy(isPollingReplay = false, errorMessage = err.message) }
            }
        )
    }

    fun updateReplayPosition(seconds: Double) {
        val clamped = seconds.coerceAtLeast(0.0)
        _uiState.update { it.copy(replayPositionSeconds = clamped) }
        if (_uiState.value.useReplayFrameFallback) {
            val jid = _uiState.value.currentJob?.jobId ?: return
            viewModelScope.launch {
                repository.fetchJobFrameBitmap(jid, clamped).onSuccess { bmp ->
                    _uiState.update { it.copy(replayFallbackBitmap = bmp) }
                }
            }
        }
    }

    fun enableReplayFrameFallback() {
        val state = _uiState.value
        if (state.useReplayFrameFallback) return
        _uiState.update { it.copy(useReplayFrameFallback = true, isReplayPlaying = false) }
        val jid = state.currentJob?.jobId ?: return
        viewModelScope.launch {
            repository.fetchJobFrameBitmap(jid, state.replayPositionSeconds).onSuccess { bmp ->
                _uiState.update { it.copy(replayFallbackBitmap = bmp) }
            }
        }
    }

    fun selectReplaySpace(draftSpaceId: String?) {
        _uiState.update { it.copy(selectedReplaySpaceId = draftSpaceId) }
    }

    fun setReplayPlaying(playing: Boolean) {
        _uiState.update { it.copy(isReplayPlaying = playing) }
        replayFallbackLoopJob?.cancel()
        if (playing && _uiState.value.useReplayFrameFallback) {
            replayFallbackLoopJob = viewModelScope.launch {
                val jid = _uiState.value.currentJob?.jobId ?: return@launch
                val maxDur = _uiState.value.replayTimeline?.durationSeconds?.takeIf { it > 0 }
                    ?: _uiState.value.currentJob?.video?.durationSeconds
                    ?: 10.0
                while (isActive && _uiState.value.isReplayPlaying) {
                    val step = 0.5 * _uiState.value.replayPlaybackSpeed.toDouble()
                    var next = _uiState.value.replayPositionSeconds + step
                    if (next > maxDur) next = 0.0
                    _uiState.update { it.copy(replayPositionSeconds = next) }
                    repository.fetchJobFrameBitmap(jid, next).onSuccess { bmp ->
                        _uiState.update { it.copy(replayFallbackBitmap = bmp) }
                    }
                    delay((500.0 / _uiState.value.replayPlaybackSpeed.coerceAtLeast(0.5f)).toLong())
                }
            }
        }
    }

    fun updateMonitorSplitFraction(fraction: Float) {
        _uiState.update { it.copy(monitorSplitFraction = fraction.coerceIn(0.28f, 0.72f)) }
    }

    fun restartReplay() {
        updateReplayPosition(0.0)
        setReplayPlaying(false)
    }

    fun setReplaySpeed(speed: Float) {
        _uiState.update { it.copy(replayPlaybackSpeed = speed) }
    }

    fun toggleReplayVehiclesOverlay() {
        _uiState.update { it.copy(showReplayVehiclesOverlay = !it.showReplayVehiclesOverlay) }
    }

    fun toggleReplayPolygonsOverlay() {
        _uiState.update { it.copy(showReplayPolygonsOverlay = !it.showReplayPolygonsOverlay) }
    }

    fun toggleReplayOccupancyOverlay() {
        _uiState.update { it.copy(showReplayOccupancyOverlay = !it.showReplayOccupancyOverlay) }
    }

    fun verifySlotStatus(slotId: Int, status: String, reason: String? = null) {
        val cleanReason = reason?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Operator verification on Android Admin Portal"
        viewModelScope.launch {
            _uiState.update { it.copy(isUpdatingSlotId = slotId, errorMessage = null) }
            repository.updateSlotStatus(slotId, status, reason = cleanReason).fold(
                onSuccess = { res ->
                    _uiState.update {
                        it.copy(
                            isUpdatingSlotId = null,
                            statusBannerMessage = "Slot ${res.slotCode} verified as ${res.newStatus} ($cleanReason)."
                        )
                    }
                    refreshInventory()
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isUpdatingSlotId = null, errorMessage = err.message) }
                }
            )
        }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(statusBannerMessage = null, errorMessage = null) }
    }

    override fun onCleared() {
        uploadTaskJob?.cancel()
        jobPollJob?.cancel()
        replayPollJob?.cancel()
        replayFallbackLoopJob?.cancel()
        super.onCleared()
    }
}

fun extractReplayTransitions(timeline: OccupancyReplayTimelineDto?): List<ReplayTransitionItem> {
    if (timeline == null) return emptyList()
    return timeline.transitions.mapNotNull { elem ->
        val obj = elem as? JsonObject ?: return@mapNotNull null
        val ts = obj["timestamp_seconds"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
        val sid = obj["draft_space_id"]?.jsonPrimitive?.contentOrNull
            ?: obj["slot_code"]?.jsonPrimitive?.contentOrNull
            ?: return@mapNotNull null
        val fromSt = obj["previous_state"]?.jsonPrimitive?.contentOrNull
            ?: obj["from_state"]?.jsonPrimitive?.contentOrNull
            ?: "UNKNOWN"
        val toSt = obj["new_state"]?.jsonPrimitive?.contentOrNull
            ?: obj["to_state"]?.jsonPrimitive?.contentOrNull
            ?: "UNKNOWN"
        val tLabel = obj["track_label"]?.jsonPrimitive?.contentOrNull
            ?: obj["track_id"]?.jsonPrimitive?.contentOrNull?.let { "T-$it" }
        val vClass = obj["vehicle_class"]?.jsonPrimitive?.contentOrNull
        val reason = obj["transition_reason"]?.jsonPrimitive?.contentOrNull
        ReplayTransitionItem(ts, sid, fromSt, toSt, tLabel, vClass, reason)
    }
}

fun findNearestReplaySnapshot(
    timeline: OccupancyReplayTimelineDto?,
    timestampSeconds: Double
): OccupancyReplaySnapshotDto? {
    if (timeline == null) return null
    val list = timeline.snapshots.ifEmpty { timeline.samples.ifEmpty { timeline.frames } }
    if (list.isEmpty()) return timeline.latestSnapshot
    return list.minByOrNull { abs(it.timestampSeconds - timestampSeconds) } ?: timeline.latestSnapshot
}

/**
 * Pure Kotlin validation for invalid quadrilaterals, duplicate bay IDs, and excessive overlap
 * over the normalized frame coordinate space.
 */
fun evaluateLocalMappingWarnings(bays: List<EditableCandidateBay>): Pair<List<String>, String?> {
    val active = bays.filter { it.decision != "REJECTED" }
    val seenCodes = mutableMapOf<String, String>()
    for (b in active) {
        val code = b.slotCode.trim().uppercase()
        if (code.isBlank()) {
            return emptyList<String>() to "Every mapped bay must have a valid Bay ID."
        }
        val prev = seenCodes.put(code, b.candidateId)
        if (prev != null) {
            return emptyList<String>() to "Duplicate Bay ID '$code' detected. Rename one bay."
        }
        val poly = b.editedPolygonNorm
        if (poly.size < 3) {
            return emptyList<String>() to "Bay $code has fewer than 3 vertices."
        }
        if (polygonSignedAreaNorm(poly) < 0.0005) {
            return emptyList<String>() to "Bay $code polygon area is too small or degenerate."
        }
        if (isPolygonSelfIntersectingNorm(poly)) {
            return emptyList<String>() to "Bay $code polygon has self-intersecting edges."
        }
    }
    val overlaps = mutableListOf<String>()
    for (i in active.indices) {
        for (j in i + 1 until active.size) {
            val a = active[i]
            val b = active[j]
            val iou = estimatePolygonIouNorm(a.editedPolygonNorm, b.editedPolygonNorm)
            if (iou >= 0.25) {
                overlaps.add("${a.slotCode} ↔ ${b.slotCode} (${(iou * 100).toInt()}%)")
            }
        }
    }
    val warn = if (overlaps.isNotEmpty()) {
        "Overlapping bays detected: ${overlaps.joinToString(", ")}"
    } else null
    return overlaps to warn
}

private fun polygonSignedAreaNorm(poly: List<List<Double>>): Double {
    var sum = 0.0
    for (i in poly.indices) {
        val j = (i + 1) % poly.size
        val x1 = poly[i].getOrNull(0) ?: 0.0
        val y1 = poly[i].getOrNull(1) ?: 0.0
        val x2 = poly[j].getOrNull(0) ?: 0.0
        val y2 = poly[j].getOrNull(1) ?: 0.0
        sum += (x1 * y2) - (x2 * y1)
    }
    return abs(sum) * 0.5
}

private fun isPolygonSelfIntersectingNorm(poly: List<List<Double>>): Boolean {
    val n = poly.size
    if (n < 4) return false
    fun orient(ax: Double, ay: Double, bx: Double, by: Double, cx: Double, cy: Double): Double =
        (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)
    for (i in 0 until n) {
        val a = poly[i]
        val b = poly[(i + 1) % n]
        for (j in i + 2 until n) {
            if (i == 0 && j == n - 1) continue
            val c = poly[j]
            val d = poly[(j + 1) % n]
            val o1 = orient(a[0], a[1], b[0], b[1], c[0], c[1])
            val o2 = orient(a[0], a[1], b[0], b[1], d[0], d[1])
            val o3 = orient(c[0], c[1], d[0], d[1], a[0], a[1])
            val o4 = orient(c[0], c[1], d[0], d[1], b[0], b[1])
            if ((o1 > 0 && o2 < 0 || o1 < 0 && o2 > 0) && (o3 > 0 && o4 < 0 || o3 < 0 && o4 > 0)) {
                return true
            }
        }
    }
    return false
}

private fun estimatePolygonIouNorm(a: List<List<Double>>, b: List<List<Double>>): Double {
    if (a.size < 3 || b.size < 3) return 0.0
    val minX = minOf(a.minOf { it[0] }, b.minOf { it[0] })
    val maxX = maxOf(a.maxOf { it[0] }, b.maxOf { it[0] })
    val minY = minOf(a.minOf { it[1] }, b.minOf { it[1] })
    val maxY = maxOf(a.maxOf { it[1] }, b.maxOf { it[1] })
    if (a.maxOf { it[0] } <= b.minOf { it[0] } || b.maxOf { it[0] } <= a.minOf { it[0] } ||
        a.maxOf { it[1] } <= b.minOf { it[1] } || b.maxOf { it[1] } <= a.minOf { it[1] }) {
        return 0.0
    }
    val spanX = (maxX - minX).coerceAtLeast(1e-4)
    val spanY = (maxY - minY).coerceAtLeast(1e-4)
    val grid = 32
    var inter = 0
    var union = 0
    for (gy in 0 until grid) {
        val py = minY + ((gy + 0.5) / grid) * spanY
        for (gx in 0 until grid) {
            val px = minX + ((gx + 0.5) / grid) * spanX
            val inA = normPointInPoly(px, py, a)
            val inB = normPointInPoly(px, py, b)
            if (inA && inB) inter++
            if (inA || inB) union++
        }
    }
    return if (union > 0) inter.toDouble() / union.toDouble() else 0.0
}

private fun normPointInPoly(x: Double, y: Double, poly: List<List<Double>>): Boolean {
    var inside = false
    var j = poly.size - 1
    for (i in poly.indices) {
        val xi = poly[i].getOrNull(0) ?: 0.0
        val yi = poly[i].getOrNull(1) ?: 0.0
        val xj = poly[j].getOrNull(0) ?: 0.0
        val yj = poly[j].getOrNull(1) ?: 0.0
        val intersect = ((yi > y) != (yj > y)) &&
            (x < (xj - xi) * (y - yi) / ((yj - yi).let { if (abs(it) < 1e-9) 1e-9 else it }) + xi)
        if (intersect) inside = !inside
        j = i
    }
    return inside
}

/**
 * Reconstruct the synchronized BayMap items for a given replay timestamp from authoritative
 * timeline spaces/states (falling back cleanly to mapped draft bays when replay hasn't started).
 */
fun reconstructMonitorBayItems(
    state: AdminPortalUiState,
    timestampSeconds: Double
): List<FacilityLayoutBayItem> {
    val activeBays = state.editableBays.filter { it.decision != "REJECTED" && it.editedPolygonNorm.size >= 3 }
    val snap = findNearestReplaySnapshot(state.replayTimeline, timestampSeconds)
    val draftApprovedByCid = state.savedDraft?.approvedBays?.associateBy { it.candidateId }.orEmpty()
    val draftApprovedBySlotId = state.savedDraft?.approvedBays?.associateBy { it.draftSlotId }.orEmpty()
    val timelineApproved = state.replayTimeline?.approvedSpaces.orEmpty()

    if (timelineApproved.isNotEmpty()) {
        return timelineApproved.map { sp ->
            val meta = snap?.states?.get(sp.draftSpaceId)
            val snapSpace = snap?.spaces?.firstOrNull { it.draftSlotId == sp.draftSpaceId }
            val savedBay = draftApprovedBySlotId[sp.draftSpaceId]
            val editable = activeBays.firstOrNull {
                it.candidateId == (sp.sourceCandidateId ?: savedBay?.candidateId) ||
                    it.slotCode.equals(sp.slotCode ?: sp.displaySlotCode ?: "", true)
            }
            val overrideStatus = editable?.statusOverride?.takeIf { it.isNotBlank() }
            val rawStatus = when {
                overrideStatus != null -> overrideStatus
                meta != null -> meta.occupancyState
                snapSpace != null -> snapSpace.state
                else -> editable?.initialStatus ?: "UNKNOWN"
            }
            FacilityLayoutBayItem(
                bayKey = sp.draftSpaceId,
                slotCode = sp.displaySlotCode ?: sp.slotCode ?: savedBay?.slotCode ?: editable?.slotCode ?: sp.draftSpaceId,
                bayType = sp.bayType.takeIf { it.isNotBlank() } ?: savedBay?.bayType ?: editable?.bayType ?: "standard",
                state = mapOccupancyStringToSlotState(rawStatus),
                polygonNorm = sp.polygonNorm.ifEmpty { editable?.editedPolygonNorm },
                trackLabel = meta?.associatedTrackLabel ?: meta?.associatedTrackId?.let { "T-$it" } ?: snapSpace?.vehicleLabel,
                vehicleClass = meta?.associatedVehicleClass ?: editable?.detectedVehicleClass,
                occupancyConfidence = meta?.confidence ?: snapSpace?.confidence ?: editable?.detectedVehicleConfidence,
                pendingConfirmation = meta?.pendingConfirmation ?: false,
                pendingTrackLabel = meta?.pendingTrackLabel,
                isManualTrack = (meta?.associatedTrackSource == "MANUAL") || (meta?.associatedTrackLabel?.startsWith("M-") == true)
            )
        }
    }

    return activeBays.map { bay ->
        val draftSlotId = draftApprovedByCid[bay.candidateId]?.draftSlotId
        val meta = draftSlotId?.let { snap?.states?.get(it) }
        val rawStatus = bay.statusOverride?.takeIf { it.isNotBlank() }
            ?: meta?.occupancyState
            ?: bay.initialStatus
        FacilityLayoutBayItem(
            bayKey = draftSlotId ?: bay.candidateId,
            slotCode = bay.slotCode,
            bayType = bay.bayType,
            state = mapOccupancyStringToSlotState(rawStatus),
            polygonNorm = bay.editedPolygonNorm,
            trackLabel = meta?.associatedTrackLabel ?: meta?.associatedTrackId?.let { "T-$it" },
            vehicleClass = meta?.associatedVehicleClass ?: bay.detectedVehicleClass,
            occupancyConfidence = meta?.confidence ?: bay.detectedVehicleConfidence,
            pendingConfirmation = meta?.pendingConfirmation ?: false,
            pendingTrackLabel = meta?.pendingTrackLabel,
            isManualTrack = (meta?.associatedTrackSource == "MANUAL") || (meta?.associatedTrackLabel?.startsWith("M-") == true)
        )
    }
}

private fun mapOccupancyStringToSlotState(rawStatus: String): SlotState = when (rawStatus.uppercase()) {
    "AVAILABLE" -> SlotState.AVAILABLE
    "OCCUPIED" -> SlotState.OCCUPIED
    "RESERVED" -> SlotState.RESERVED
    "MAINTENANCE" -> SlotState.MAINTENANCE
    else -> SlotState.UNKNOWN
}
