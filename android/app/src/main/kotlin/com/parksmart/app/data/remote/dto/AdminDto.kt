package com.parksmart.app.data.remote.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

// --- Admin Facility, Floor, Bay & Camera DTOs ---

@Serializable
data class AdminMallDto(
    @SerialName("id") val id: Int,
    @SerialName("name") val name: String,
    @SerialName("slug") val slug: String = "",
    @SerialName("city") val city: String = "",
    @SerialName("address") val address: String = "",
    @SerialName("base_hourly_rate") val baseHourlyRate: Double = 40.0,
    @SerialName("currency") val currency: String = "INR",
    @SerialName("total_floors") val totalFloors: Int = 0,
    @SerialName("total_capacity") val totalCapacity: Int = 0,
    @SerialName("available_count") val availableCount: Int = 0,
    @SerialName("occupied_count") val occupiedCount: Int = 0,
    @SerialName("maintenance_count") val maintenanceCount: Int = 0,
    @SerialName("unknown_count") val unknownCount: Int = 0,
    @SerialName("total_cameras") val totalCameras: Int = 0,
    @SerialName("online_cameras") val onlineCameras: Int = 0,
    @SerialName("status") val status: String = "UNKNOWN",
    @SerialName("is_active") val isActive: Boolean = true
)

@Serializable
data class AdminFloorDto(
    @SerialName("id") val id: Int,
    @SerialName("mall_id") val mallId: Int,
    @SerialName("mall_name") val mallName: String? = null,
    @SerialName("floor_code") val floorCode: String,
    @SerialName("name") val name: String,
    @SerialName("floor_level") val floorLevel: Int = 1,
    @SerialName("total_slots") val totalSlots: Int = 0,
    @SerialName("available_slots") val availableSlots: Int = 0,
    @SerialName("occupied_slots") val occupiedSlots: Int = 0,
    @SerialName("maintenance_slots") val maintenanceSlots: Int = 0,
    @SerialName("unknown_slots") val unknownSlots: Int = 0,
    @SerialName("is_active") val isActive: Boolean = true
)

@Serializable
data class AdminSlotDto(
    @SerialName("id") val id: Int,
    @SerialName("mall_id") val mallId: Int? = null,
    @SerialName("mall_name") val mallName: String? = null,
    @SerialName("floor_id") val floorId: Int,
    @SerialName("floor_code") val floorCode: String? = null,
    @SerialName("floor_name") val floorName: String? = null,
    @SerialName("zone_id") val zoneId: Int? = null,
    @SerialName("zone_code") val zoneCode: String? = null,
    @SerialName("slot_code") val slotCode: String,
    @SerialName("bay_type") val bayType: String = "standard",
    @SerialName("physical_status") val physicalStatus: String = "UNKNOWN",
    @SerialName("operational_status") val operationalStatus: String = "UNKNOWN",
    @SerialName("is_reserved") val isReserved: Boolean = false,
    @SerialName("has_active_session") val hasActiveSession: Boolean = false,
    @SerialName("camera_id") val cameraId: Int? = null,
    @SerialName("camera_code") val cameraCode: String? = null,
    @SerialName("camera_status") val cameraStatus: String = "NO_CAMERA",
    @SerialName("x_pos") val xPos: Double = 0.0,
    @SerialName("y_pos") val yPos: Double = 0.0,
    @SerialName("width") val width: Double = 45.0,
    @SerialName("height") val height: Double = 85.0,
    @SerialName("rotation") val rotation: Double = 0.0,
    @SerialName("is_active") val isActive: Boolean = true
)

@Serializable
data class AdminSlotStatusUpdateResponseDto(
    @SerialName("status") val status: String = "success",
    @SerialName("slot_id") val slotId: Int,
    @SerialName("slot_code") val slotCode: String,
    @SerialName("previous_status") val previousStatus: String,
    @SerialName("new_status") val newStatus: String,
    @SerialName("slot") val slot: AdminSlotDto? = null
)

@Serializable
data class AdminCameraDto(
    @SerialName("id") val id: Int,
    @SerialName("mall_id") val mallId: Int,
    @SerialName("floor_id") val floorId: Int,
    @SerialName("camera_code") val cameraCode: String,
    @SerialName("name") val name: String,
    @SerialName("source_type") val sourceType: String = "VIDEO_FILE",
    @SerialName("status") val status: String = "OFFLINE",
    @SerialName("confidence_threshold") val confidenceThreshold: Double = 0.35,
    @SerialName("last_heartbeat") val lastHeartbeat: String? = null
)

// --- AI Space Discovery & Review DTOs ---

@Serializable
data class SpaceDiscoveryVideoMetaDto(
    @SerialName("original_filename") val originalFilename: String? = null,
    @SerialName("extension") val extension: String? = null,
    @SerialName("format") val format: String? = null,
    @SerialName("codec") val codec: String? = null,
    @SerialName("size_bytes") val sizeBytes: Long = 0L,
    @SerialName("width") val width: Int = 0,
    @SerialName("height") val height: Int = 0,
    @SerialName("fps") val fps: Double = 0.0,
    @SerialName("frame_count") val frameCount: Int = 0,
    @SerialName("duration_seconds") val durationSeconds: Double = 0.0,
    @SerialName("rotation_degrees") val rotationDegrees: Int = 0,
    @SerialName("is_vfr") val isVfr: Boolean = false,
    @SerialName("is_portrait") val isPortrait: Boolean = false,
    @SerialName("aspect_ratio") val aspectRatio: Double? = null,
    @SerialName("sha256") val sha256: String? = null
)

@Serializable
data class SpaceDiscoverySuitabilityDto(
    @SerialName("is_suitable_for_auto_discovery") val isSuitableForAutoDiscovery: Boolean = true,
    @SerialName("motion_classification") val motionClassification: String = "STATIC",
    @SerialName("scene_cuts_detected") val sceneCutsDetected: Int = 0,
    @SerialName("median_camera_shift_px") val medianCameraShiftPx: Double = 0.0,
    @SerialName("blur_laplacian_var") val blurLaplacianVar: Double = 0.0,
    @SerialName("mean_luminance") val meanLuminance: Double = 0.0,
    @SerialName("quality_flags") val qualityFlags: List<String> = emptyList(),
    @SerialName("limitations") val limitations: List<String> = emptyList(),
    @SerialName("recommendations") val recommendations: List<String> = emptyList(),
    @SerialName("best_frame_timestamp_seconds") val bestFrameTimestampSeconds: Double = 0.0
)

@Serializable
data class SpaceDiscoveryCandidateDto(
    @SerialName("candidate_id") val candidateId: String,
    @SerialName("row_id") val rowId: String? = null,
    @SerialName("status") val status: String = "NEEDS_REVIEW",
    @SerialName("proposal_score") val proposalScore: Double = 0.0,
    @SerialName("score_method") val scoreMethod: String? = null,
    @SerialName("polygon_norm") val polygonNorm: List<List<Double>> = emptyList(),
    @SerialName("review_reasons") val reviewReasons: List<String> = emptyList(),
    @SerialName("ai_occupancy_state") val aiOccupancyState: String? = null,
    @SerialName("detected_vehicle_class") val detectedVehicleClass: String? = null,
    @SerialName("detected_vehicle_confidence") val detectedVehicleConfidence: Double? = null
)

@Serializable
data class SpaceDiscoveryDraftSummaryDto(
    @SerialName("draft_id") val draftId: String? = null,
    @SerialName("map_id") val mapId: String? = null,
    @SerialName("map_name") val mapName: String? = null,
    @SerialName("workflow_type") val workflowType: String? = null,
    @SerialName("mapping_version") val mappingVersion: Int = 1,
    @SerialName("mapping_source") val mappingSource: String? = null,
    @SerialName("reference_timestamp_seconds") val referenceTimestampSeconds: Double? = null,
    @SerialName("publication_status") val publicationStatus: String = "REVIEWED",
    @SerialName("approved_count") val approvedCount: Int = 0,
    @SerialName("rejected_count") val rejectedCount: Int = 0,
    @SerialName("pending_count") val pendingCount: Int = 0,
    @SerialName("reviewed_at") val reviewedAt: String? = null,
    @SerialName("approved_at") val approvedAt: String? = null,
    @SerialName("published_at") val publishedAt: String? = null,
    @SerialName("published_slot_count") val publishedSlotCount: Int = 0,
    @SerialName("is_production_mapping") val isProductionMapping: Boolean = false
)

@Serializable
data class SpaceDiscoveryJobDto(
    @SerialName("job_id") val jobId: String,
    @SerialName("map_id") val mapId: String? = null,
    @SerialName("map_name") val mapName: String? = null,
    @SerialName("workflow_type") val workflowType: String? = null,
    @SerialName("mapping_mode") val mappingMode: String? = null,
    @SerialName("mapping_version") val mappingVersion: Int? = null,
    @SerialName("status") val status: String,
    @SerialName("lifecycle_stage") val lifecycleStage: String? = null,
    @SerialName("processing_version") val processingVersion: String? = null,
    @SerialName("publication_status") val publicationStatus: String = "DRAFT",
    @SerialName("stage_label") val stageLabel: String? = null,
    @SerialName("progress_pct") val progressPct: Int = 0,
    @SerialName("cancel_requested") val cancelRequested: Boolean = false,
    @SerialName("duplicate_reused") val duplicateReused: Boolean = false,
    @SerialName("mall_id") val mallId: Int? = null,
    @SerialName("mall_name") val mallName: String? = null,
    @SerialName("floor_id") val floorId: Int? = null,
    @SerialName("floor_code") val floorCode: String? = null,
    @SerialName("floor_name") val floorName: String? = null,
    @SerialName("video") val video: SpaceDiscoveryVideoMetaDto? = null,
    @SerialName("video_url") val videoUrl: String? = null,
    @SerialName("suitability") val suitability: SpaceDiscoverySuitabilityDto? = null,
    @SerialName("requires_admin_assisted_mapping") val requiresAdminAssistedMapping: Boolean = false,
    @SerialName("candidate_count") val candidateCount: Int = 0,
    @SerialName("approved_count") val approvedCount: Int = 0,
    @SerialName("rejected_count") val rejectedCount: Int = 0,
    @SerialName("artifact_urls") val artifactUrls: Map<String, String> = emptyMap(),
    @SerialName("draft_summary") val draftSummary: SpaceDiscoveryDraftSummaryDto? = null,
    @SerialName("candidates") val candidates: List<SpaceDiscoveryCandidateDto> = emptyList(),
    @SerialName("prototype_disclaimer") val prototypeDisclaimer: String? = null,
    @SerialName("error_message") val errorMessage: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("completed_at") val completedAt: String? = null
)

@Serializable
data class SpaceDiscoveryUploadInitRequestDto(
    @SerialName("filename") val filename: String,
    @SerialName("total_bytes") val totalBytes: Long,
    @SerialName("sha256") val sha256: String,
    @SerialName("mall_id") val mallId: Int? = null,
    @SerialName("floor_id") val floorId: Int? = null,
    @SerialName("chunk_size") val chunkSize: Int = 524288,
    @SerialName("allow_duplicate") val allowDuplicate: Boolean = false,
    @SerialName("workflow_type") val workflowType: String? = null,
    @SerialName("map_name") val mapName: String? = null
)

@Serializable
data class SpaceDiscoveryForkManualMapRequestDto(
    @SerialName("mall_id") val mallId: Int? = null,
    @SerialName("floor_id") val floorId: Int? = null,
    @SerialName("map_name") val mapName: String? = null
)

@Serializable
data class SpaceDiscoveryUploadInitResponseDto(
    @SerialName("upload_session_id") val uploadSessionId: String? = null,
    @SerialName("duplicate_reused") val duplicateReused: Boolean = false,
    @SerialName("bytes_received") val bytesReceived: Long = 0L,
    @SerialName("total_bytes") val totalBytes: Long = 0L,
    @SerialName("chunk_size_recommended") val chunkSizeRecommended: Int = 524288,
    @SerialName("job") val job: SpaceDiscoveryJobDto? = null
)

@Serializable
data class SpaceDiscoveryUploadChunkResponseDto(
    @SerialName("upload_session_id") val uploadSessionId: String,
    @SerialName("bytes_received") val bytesReceived: Long = 0L,
    @SerialName("total_size_bytes") val totalSizeBytes: Long = 0L,
    @SerialName("complete") val complete: Boolean = false,
    @SerialName("cancelled") val cancelled: Boolean = false
)

@Serializable
data class SpaceDiscoveryUploadCompleteRequestDto(
    @SerialName("sha256") val sha256: String? = null,
    @SerialName("allow_duplicate") val allowDuplicate: Boolean = false
)

@Serializable
data class SpaceDiscoveryManualBayInputDto(
    @SerialName("candidate_id") val candidateId: String? = null,
    @SerialName("polygon_norm") val polygonNorm: List<List<Double>>,
    @SerialName("slot_code") val slotCode: String? = null,
    @SerialName("bay_type") val bayType: String = "standard",
    @SerialName("angle_deg") val angleDeg: Double = 0.0,
    @SerialName("initial_status") val initialStatus: String = "UNKNOWN",
    @SerialName("zone_id") val zoneId: Int? = null,
    @SerialName("note") val note: String? = null
)

@Serializable
data class SpaceDiscoveryAnalyzeRequestDto(
    @SerialName("sample_count") val sampleCount: Int = 12
)

@Serializable
data class SpaceDiscoveryValidatePolygonRequestDto(
    @SerialName("polygon_norm") val polygonNorm: List<List<Double>>,
    @SerialName("other_polygons") val otherPolygons: List<List<List<Double>>> = emptyList()
)

@Serializable
data class SpaceDiscoveryValidatePolygonResponseDto(
    @SerialName("valid") val valid: Boolean = false,
    @SerialName("reason") val reason: String? = null,
    @SerialName("polygon_norm") val polygonNorm: List<List<Double>>? = null
)

@Serializable
data class SpaceDiscoveryDecisionInputDto(
    @SerialName("candidate_id") val candidateId: String,
    @SerialName("decision") val decision: String,
    @SerialName("corrected_polygon_norm") val correctedPolygonNorm: List<List<Double>>? = null,
    @SerialName("slot_code") val slotCode: String? = null,
    @SerialName("bay_type") val bayType: String? = null,
    @SerialName("angle_deg") val angleDeg: Double? = null,
    @SerialName("initial_status") val initialStatus: String? = null,
    @SerialName("zone_id") val zoneId: Int? = null,
    @SerialName("note") val note: String? = null
)

@Serializable
data class SpaceDiscoveryDraftSaveRequestDto(
    @SerialName("mall_id") val mallId: Int? = null,
    @SerialName("floor_id") val floorId: Int? = null,
    @SerialName("camera_id") val cameraId: Int? = null,
    @SerialName("camera_code") val cameraCode: String? = null,
    @SerialName("reference_timestamp_seconds") val referenceTimestampSeconds: Double? = null,
    @SerialName("reject_overlaps") val rejectOverlaps: Boolean = false,
    @SerialName("decisions") val decisions: List<SpaceDiscoveryDecisionInputDto>,
    @SerialName("manual_bays") val manualBays: List<SpaceDiscoveryManualBayInputDto> = emptyList(),
    @SerialName("notes") val notes: String? = null,
    @SerialName("map_name") val mapName: String? = null,
    @SerialName("workflow_type") val workflowType: String? = null
)

@Serializable
data class SpaceDiscoveryOverlapDto(
    @SerialName("a_id") val aId: String = "",
    @SerialName("b_id") val bId: String = "",
    @SerialName("a_code") val aCode: String? = null,
    @SerialName("b_code") val bCode: String? = null,
    @SerialName("iou") val iou: Double = 0.0
)

@Serializable
data class SpaceDiscoveryApprovedBayDto(
    @SerialName("candidate_id") val candidateId: String,
    @SerialName("draft_slot_id") val draftSlotId: String,
    @SerialName("slot_code") val slotCode: String? = null,
    @SerialName("bay_type") val bayType: String = "standard",
    @SerialName("angle_deg") val angleDeg: Double = 0.0,
    @SerialName("initial_status") val initialStatus: String = "UNKNOWN",
    @SerialName("decision") val decision: String,
    @SerialName("active_polygon_norm") val activePolygonNorm: List<List<Double>> = emptyList()
)

@Serializable
data class SpaceDiscoveryDecisionRecordDto(
    @SerialName("candidate_id") val candidateId: String,
    @SerialName("decision") val decision: String
)

@Serializable
data class SpaceDiscoveryDraftResponseDto(
    @SerialName("draft_id") val draftId: String,
    @SerialName("map_id") val mapId: String? = null,
    @SerialName("map_name") val mapName: String? = null,
    @SerialName("workflow_type") val workflowType: String? = null,
    @SerialName("job_id") val jobId: String,
    @SerialName("mapping_version") val mappingVersion: Int = 1,
    @SerialName("mapping_source") val mappingSource: String? = null,
    @SerialName("reference_timestamp_seconds") val referenceTimestampSeconds: Double? = null,
    @SerialName("publication_status") val publicationStatus: String = "REVIEWED",
    @SerialName("is_production_mapping") val isProductionMapping: Boolean = false,
    @SerialName("approved_bays") val approvedBays: List<SpaceDiscoveryApprovedBayDto> = emptyList(),
    @SerialName("overlapping_pairs") val overlappingPairs: List<SpaceDiscoveryOverlapDto> = emptyList(),
    @SerialName("rejected_entries") val rejectedEntries: List<SpaceDiscoveryDecisionRecordDto> = emptyList(),
    @SerialName("decisions") val decisions: List<SpaceDiscoveryDecisionRecordDto> = emptyList(),
    @SerialName("reviewed_at") val reviewedAt: String? = null,
    @SerialName("approved_at") val approvedAt: String? = null,
    @SerialName("published_at") val publishedAt: String? = null
)

@Serializable
data class SpaceDiscoveryApproveRequestDto(
    @SerialName("mall_id") val mallId: Int? = null,
    @SerialName("floor_id") val floorId: Int? = null
)

@Serializable
data class SpaceDiscoveryPublishRequestDto(
    @SerialName("mall_id") val mallId: Int? = null,
    @SerialName("floor_id") val floorId: Int? = null,
    @SerialName("camera_id") val cameraId: Int? = null,
    @SerialName("camera_code") val cameraCode: String? = null,
    @SerialName("zone_id") val zoneId: Int? = null
)

@Serializable
data class SpaceDiscoveryPublishedSlotDto(
    @SerialName("id") val id: Int,
    @SerialName("slot_code") val slotCode: String,
    @SerialName("bay_type") val bayType: String = "standard",
    @SerialName("physical_status") val physicalStatus: String = "UNKNOWN",
    @SerialName("polygon_coordinates") val polygonCoordinates: List<List<Double>>? = null
)

@Serializable
data class SpaceDiscoveryPublishResponseDto(
    @SerialName("job_id") val jobId: String,
    @SerialName("draft_id") val draftId: String,
    @SerialName("publication_status") val publicationStatus: String = "PUBLISHED",
    @SerialName("mall_id") val mallId: Int,
    @SerialName("mall_name") val mallName: String,
    @SerialName("floor_id") val floorId: Int,
    @SerialName("floor_code") val floorCode: String,
    @SerialName("camera_id") val cameraId: Int,
    @SerialName("camera_code") val cameraCode: String,
    @SerialName("camera_status") val cameraStatus: String = "OFFLINE",
    @SerialName("created_count") val createdCount: Int = 0,
    @SerialName("updated_count") val updatedCount: Int = 0,
    @SerialName("total_published") val totalPublished: Int = 0,
    @SerialName("published_at") val publishedAt: String? = null,
    @SerialName("slots") val slots: List<SpaceDiscoveryPublishedSlotDto> = emptyList()
)

// --- Manual & Hybrid Vehicle Tracking DTOs ---

@Serializable
data class ManualVehicleKeyframeDto(
    @SerialName("timestamp_seconds") val timestampSeconds: Double,
    @SerialName("norm_box") val normBox: List<Double>,
    @SerialName("associated_space_id") val associatedSpaceId: String? = null
)

@Serializable
data class ManualVehicleTrackDto(
    @SerialName("manual_track_id") val manualTrackId: String,
    @SerialName("track_label") val trackLabel: String? = null,
    @SerialName("vehicle_class") val vehicleClass: String = "car",
    @SerialName("associated_space_id") val associatedSpaceId: String? = null,
    @SerialName("replaces_track_id") val replacesTrackId: Int? = null,
    @SerialName("exit_timestamp_seconds") val exitTimestampSeconds: Double? = null,
    @SerialName("notes") val notes: String? = null,
    @SerialName("keyframes") val keyframes: List<ManualVehicleKeyframeDto> = emptyList(),
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null
)

@Serializable
data class ManualVehicleTracksSaveRequestDto(
    @SerialName("manual_tracks") val manualTracks: List<ManualVehicleTrackDto>
)

@Serializable
data class ManualVehicleTracksResponseDto(
    @SerialName("job_id") val jobId: String = "",
    @SerialName("manual_tracks") val manualTracks: List<ManualVehicleTrackDto> = emptyList(),
    @SerialName("count") val count: Int = 0
)

@Serializable
data class ManualVehicleTrackUpsertResponseDto(
    @SerialName("job_id") val jobId: String = "",
    @SerialName("track") val track: ManualVehicleTrackDto? = null,
    @SerialName("manual_tracks") val manualTracks: List<ManualVehicleTrackDto> = emptyList(),
    @SerialName("count") val count: Int = 0
)

@Serializable
data class ManualVehicleTrackDeleteResponseDto(
    @SerialName("job_id") val jobId: String = "",
    @SerialName("deleted_manual_track_id") val deletedManualTrackId: String = "",
    @SerialName("manual_tracks") val manualTracks: List<ManualVehicleTrackDto> = emptyList(),
    @SerialName("count") val count: Int = 0
)

@Serializable
data class AdminAuditLogDto(
    @SerialName("id") val id: Int,
    @SerialName("user_id") val userId: Int? = null,
    @SerialName("actor") val actor: String? = null,
    @SerialName("role") val role: String? = null,
    @SerialName("action") val action: String,
    @SerialName("entity_type") val entityType: String? = null,
    @SerialName("entity_id") val entityId: String? = null,
    @SerialName("details") val details: String? = null,
    @SerialName("timestamp") val timestamp: String? = null
)

// --- Uploaded Video Historical Occupancy Replay DTOs ---

@Serializable
data class OccupancyReplayStartRequestDto(
    @SerialName("processing_fps") val processingFps: Double = 6.0,
    @SerialName("confidence_threshold") val confidenceThreshold: Double = 0.25,
    @SerialName("confirmation_threshold") val confirmationThreshold: Int = 2,
    @SerialName("unknown_threshold") val unknownThreshold: Int = 2,
    @SerialName("tracking_mode") val trackingMode: String = "AUTOMATIC"
)

@Serializable
data class ReplayTrackedVehicleDto(
    @SerialName("track_id") val trackId: Int? = null,
    @SerialName("track_label") val trackLabel: String? = null,
    @SerialName("manual_track_id") val manualTrackId: String? = null,
    @SerialName("track_source") val trackSource: String? = null,
    @SerialName("is_manual") val isManual: Boolean = false,
    @SerialName("interpolated") val interpolated: Boolean = false,
    @SerialName("class") val vehicleClass: String = "car",
    @SerialName("confidence") val confidence: Double? = null,
    @SerialName("norm_box") val normBox: List<Double> = emptyList(),
    @SerialName("ground_contact_norm") val groundContactNorm: List<Double> = emptyList(),
    @SerialName("footprint_norm_box") val footprintNormBox: List<Double> = emptyList(),
    @SerialName("motion_state") val motionState: String? = null,
    @SerialName("speed_norm_per_sec") val speedNormPerSec: Double? = null,
    @SerialName("associated_slot_id") val associatedSlotId: String? = null,
    @SerialName("association_score") val associationScore: Double? = null,
    @SerialName("track_recovered") val trackRecovered: Boolean = false,
    @SerialName("timestamp_seconds") val timestampSeconds: Double? = null
)

@Serializable
data class OccupancyReplaySpaceStateDto(
    @SerialName("draft_slot_id") val draftSlotId: String = "",
    @SerialName("candidate_id") val candidateId: String? = null,
    @SerialName("polygon_norm") val polygonNorm: List<List<Double>> = emptyList(),
    @SerialName("state") val state: String = "UNKNOWN",
    @SerialName("confidence") val confidence: Double? = null,
    @SerialName("vehicle_label") val vehicleLabel: String? = null
)

@Serializable
data class OccupancyReplayApprovedSpaceDto(
    @SerialName("draft_space_id") val draftSpaceId: String,
    @SerialName("slot_code") val slotCode: String? = null,
    @SerialName("display_slot_code") val displaySlotCode: String? = null,
    @SerialName("bay_type") val bayType: String = "standard",
    @SerialName("source_candidate_id") val sourceCandidateId: String? = null,
    @SerialName("decision") val decision: String? = null,
    @SerialName("polygon_norm") val polygonNorm: List<List<Double>> = emptyList()
)

@Serializable
data class OccupancyReplaySpaceMetaDto(
    @SerialName("draft_space_id") val draftSpaceId: String = "",
    @SerialName("slot_code") val slotCode: String? = null,
    @SerialName("bay_type") val bayType: String? = null,
    @SerialName("source_candidate_id") val sourceCandidateId: String? = null,
    @SerialName("occupancy_state") val occupancyState: String = "UNKNOWN",
    @SerialName("pending_confirmation") val pendingConfirmation: Boolean = false,
    @SerialName("pending_track_label") val pendingTrackLabel: String? = null,
    @SerialName("confidence") val confidence: Double? = null,
    @SerialName("associated_track_id") val associatedTrackId: Int? = null,
    @SerialName("associated_track_label") val associatedTrackLabel: String? = null,
    @SerialName("associated_vehicle_class") val associatedVehicleClass: String? = null,
    @SerialName("associated_track_source") val associatedTrackSource: String? = null,
    @SerialName("transition_reason") val transitionReason: String? = null
)

@Serializable
data class ReplayPerformanceMetricsDto(
    @SerialName("frames_processed") val framesProcessed: Int = 0,
    @SerialName("total_processing_seconds") val totalProcessingSeconds: Double = 0.0,
    @SerialName("processing_fps") val processingFps: Double = 0.0,
    @SerialName("avg_inference_latency_ms") val avgInferenceLatencyMs: Double = 0.0
)

@Serializable
data class OccupancyReplaySnapshotDto(
    @SerialName("timestamp_seconds") val timestampSeconds: Double = 0.0,
    @SerialName("frame_index") val frameIndex: Int = 0,
    @SerialName("tracking_mode") val trackingMode: String? = null,
    @SerialName("detection_status") val detectionStatus: String? = null,
    @SerialName("detector_status") val detectorStatus: String? = null,
    @SerialName("detector_mode") val detectorMode: String? = null,
    @SerialName("detection_count") val detectionCount: Int = 0,
    @SerialName("reliable_vehicle_count") val reliableVehicleCount: Int = 0,
    @SerialName("uncertain_vehicle_count") val uncertainVehicleCount: Int = 0,
    @SerialName("active_track_count") val activeTrackCount: Int = 0,
    @SerialName("active_ai_track_count") val activeAiTrackCount: Int = 0,
    @SerialName("active_manual_track_count") val activeManualTrackCount: Int = 0,
    @SerialName("lost_track_count") val lostTrackCount: Int = 0,
    @SerialName("recovered_track_count") val recoveredTrackCount: Int = 0,
    @SerialName("tracker_status") val trackerStatus: String? = null,
    @SerialName("tracked_vehicles") val trackedVehicles: List<ReplayTrackedVehicleDto> = emptyList(),
    @SerialName("summary_counts") val summaryCounts: Map<String, Int> = emptyMap(),
    @SerialName("counts") val counts: Map<String, Int> = emptyMap(),
    @SerialName("states") val states: Map<String, OccupancyReplaySpaceMetaDto> = emptyMap(),
    @SerialName("spaces") val spaces: List<OccupancyReplaySpaceStateDto> = emptyList()
)

@Serializable
data class OccupancyReplayTimelineDto(
    @SerialName("replay_id") val replayId: String = "",
    @SerialName("job_id") val jobId: String = "",
    @SerialName("draft_id") val draftId: String? = null,
    @SerialName("tracking_mode") val trackingMode: String = "AUTOMATIC",
    @SerialName("manual_track_count") val manualTrackCount: Int = 0,
    @SerialName("manual_tracks") val manualTracks: List<ManualVehicleTrackDto> = emptyList(),
    @SerialName("duration_seconds") val durationSeconds: Double = 0.0,
    @SerialName("video") val video: SpaceDiscoveryVideoMetaDto? = null,
    @SerialName("source_type") val sourceType: String = "UPLOADED_VIDEO_REPLAY",
    @SerialName("tracking_summary") val trackingSummary: JsonElement? = null,
    @SerialName("performance_metrics") val performanceMetrics: ReplayPerformanceMetricsDto? = null,
    @SerialName("approved_spaces") val approvedSpaces: List<OccupancyReplayApprovedSpaceDto> = emptyList(),
    @SerialName("latest_snapshot") val latestSnapshot: OccupancyReplaySnapshotDto? = null,
    @SerialName("snapshots") val snapshots: List<OccupancyReplaySnapshotDto> = emptyList(),
    @SerialName("samples") val samples: List<OccupancyReplaySnapshotDto> = emptyList(),
    @SerialName("frames") val frames: List<OccupancyReplaySnapshotDto> = emptyList(),
    @SerialName("transitions") val transitions: List<JsonElement> = emptyList()
)

@Serializable
data class OccupancyReplayJobDto(
    @SerialName("replay_id") val replayId: String,
    @SerialName("job_id") val jobId: String,
    @SerialName("draft_id") val draftId: String? = null,
    @SerialName("source_type") val sourceType: String = "UPLOADED_VIDEO_REPLAY",
    @SerialName("tracking_mode") val trackingMode: String = "AUTOMATIC",
    @SerialName("manual_track_count") val manualTrackCount: Int = 0,
    @SerialName("is_live_cctv") val isLiveCctv: Boolean = false,
    @SerialName("status") val status: String,
    @SerialName("stage_label") val stageLabel: String? = null,
    @SerialName("progress_pct") val progressPct: Int = 0,
    @SerialName("frames_processed") val framesProcessed: Int = 0,
    @SerialName("total_sampled_frames") val totalSampledFrames: Int = 0,
    @SerialName("approved_spaces_count") val approvedSpacesCount: Int = 0,
    @SerialName("transition_count") val transitionCount: Int = 0,
    @SerialName("latest_snapshot") val latestSnapshot: OccupancyReplaySnapshotDto? = null,
    @SerialName("error_message") val errorMessage: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("completed_at") val completedAt: String? = null
)
