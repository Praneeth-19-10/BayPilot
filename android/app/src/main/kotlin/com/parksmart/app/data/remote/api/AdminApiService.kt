package com.parksmart.app.data.remote.api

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
import com.parksmart.app.data.remote.dto.OccupancyReplayStartRequestDto
import com.parksmart.app.data.remote.dto.OccupancyReplayTimelineDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryAnalyzeRequestDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryApproveRequestDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryDraftResponseDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryDraftSaveRequestDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryForkManualMapRequestDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryJobDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryPublishRequestDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryPublishResponseDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryUploadChunkResponseDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryUploadCompleteRequestDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryUploadInitRequestDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryUploadInitResponseDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryValidatePolygonRequestDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryValidatePolygonResponseDto
import okhttp3.MultipartBody
import okhttp3.RequestBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * Role-isolated Retrofit service containing exclusively Administrator endpoints.
 * Customers must never invoke these routes (also enforced server-side via get_current_active_admin).
 */
interface AdminApiService {

    @GET("api/admin/malls")
    suspend fun getAdminMalls(): Response<List<AdminMallDto>>

    @GET("api/admin/floors")
    suspend fun getAdminFloors(
        @Query("mall_id") mallId: Int? = null
    ): Response<List<AdminFloorDto>>

    @GET("api/admin/slots")
    suspend fun getAdminSlots(
        @Query("floor_id") floorId: Int? = null,
        @Query("mall_id") mallId: Int? = null
    ): Response<List<AdminSlotDto>>

    @PUT("api/admin/slots/{slot_id}/status")
    suspend fun updateSlotStatus(
        @Path("slot_id") slotId: Int,
        @Query("status_in") statusIn: String,
        @Query("reason") reason: String? = null
    ): Response<AdminSlotStatusUpdateResponseDto>

    @GET("api/cameras")
    suspend fun getCameras(): Response<List<AdminCameraDto>>

    // --- AI Space Discovery & Boundary Review ---

    @Multipart
    @POST("api/admin/space-discovery/upload")
    suspend fun uploadDiscoveryVideo(
        @Part file: MultipartBody.Part,
        @Part("mall_id") mallId: RequestBody? = null,
        @Part("floor_id") floorId: RequestBody? = null
    ): Response<SpaceDiscoveryJobDto>

    @POST("api/admin/space-discovery/upload/init")
    suspend fun initChunkedUpload(
        @Body body: SpaceDiscoveryUploadInitRequestDto
    ): Response<SpaceDiscoveryUploadInitResponseDto>

    @PUT("api/admin/space-discovery/upload/{upload_session_id}/chunk")
    suspend fun uploadChunk(
        @Path("upload_session_id") uploadSessionId: String,
        @Query("offset") chunkOffset: Long,
        @Body chunk: RequestBody
    ): Response<SpaceDiscoveryUploadChunkResponseDto>

    @POST("api/admin/space-discovery/upload/{upload_session_id}/complete")
    suspend fun completeChunkedUpload(
        @Path("upload_session_id") uploadSessionId: String,
        @Body body: SpaceDiscoveryUploadCompleteRequestDto = SpaceDiscoveryUploadCompleteRequestDto()
    ): Response<SpaceDiscoveryJobDto>

    @POST("api/admin/space-discovery/jobs/{job_id}/fork-manual-map")
    suspend fun forkManualMapFromJob(
        @Path("job_id") jobId: String,
        @Body body: SpaceDiscoveryForkManualMapRequestDto = SpaceDiscoveryForkManualMapRequestDto()
    ): Response<SpaceDiscoveryJobDto>

    @DELETE("api/admin/space-discovery/upload/{upload_session_id}")
    suspend fun cancelChunkedUpload(
        @Path("upload_session_id") uploadSessionId: String
    ): Response<SpaceDiscoveryUploadChunkResponseDto>

    @GET("api/admin/space-discovery/jobs")
    suspend fun listDiscoveryJobs(): Response<List<SpaceDiscoveryJobDto>>

    @GET("api/admin/space-discovery/jobs/{job_id}")
    suspend fun getDiscoveryJob(
        @Path("job_id") jobId: String
    ): Response<SpaceDiscoveryJobDto>

    @POST("api/admin/space-discovery/jobs/{job_id}/analyze")
    suspend fun startDiscoveryAnalysis(
        @Path("job_id") jobId: String,
        @Body body: SpaceDiscoveryAnalyzeRequestDto = SpaceDiscoveryAnalyzeRequestDto()
    ): Response<SpaceDiscoveryJobDto>

    @POST("api/admin/space-discovery/jobs/{job_id}/retry")
    suspend fun retryDiscoveryAnalysis(
        @Path("job_id") jobId: String,
        @Body body: SpaceDiscoveryAnalyzeRequestDto = SpaceDiscoveryAnalyzeRequestDto()
    ): Response<SpaceDiscoveryJobDto>

    @POST("api/admin/space-discovery/jobs/{job_id}/cancel")
    suspend fun cancelDiscoveryJob(
        @Path("job_id") jobId: String
    ): Response<SpaceDiscoveryJobDto>

    @POST("api/admin/space-discovery/jobs/{job_id}/validate-polygon")
    suspend fun validateDiscoveryPolygon(
        @Path("job_id") jobId: String,
        @Body body: SpaceDiscoveryValidatePolygonRequestDto
    ): Response<SpaceDiscoveryValidatePolygonResponseDto>

    @POST("api/admin/space-discovery/jobs/{job_id}/draft")
    suspend fun saveDiscoveryDraft(
        @Path("job_id") jobId: String,
        @Body body: SpaceDiscoveryDraftSaveRequestDto
    ): Response<SpaceDiscoveryDraftResponseDto>

    @GET("api/admin/space-discovery/jobs/{job_id}/draft")
    suspend fun getDiscoveryDraft(
        @Path("job_id") jobId: String
    ): Response<SpaceDiscoveryDraftResponseDto>

    @POST("api/admin/space-discovery/jobs/{job_id}/approve")
    suspend fun approveDiscoveryLayout(
        @Path("job_id") jobId: String,
        @Body body: SpaceDiscoveryApproveRequestDto = SpaceDiscoveryApproveRequestDto()
    ): Response<SpaceDiscoveryDraftResponseDto>

    @POST("api/admin/space-discovery/jobs/{job_id}/publish")
    suspend fun publishDiscoveryLayout(
        @Path("job_id") jobId: String,
        @Body body: SpaceDiscoveryPublishRequestDto = SpaceDiscoveryPublishRequestDto()
    ): Response<SpaceDiscoveryPublishResponseDto>

    // --- Historical Uploaded Video Occupancy Replay ---

    @POST("api/admin/space-discovery/jobs/{job_id}/occupancy-replay")
    suspend fun startOccupancyReplay(
        @Path("job_id") jobId: String,
        @Body body: OccupancyReplayStartRequestDto = OccupancyReplayStartRequestDto()
    ): Response<OccupancyReplayJobDto>

    @GET("api/admin/space-discovery/jobs/{job_id}/occupancy-replays")
    suspend fun listOccupancyReplays(
        @Path("job_id") jobId: String
    ): Response<List<OccupancyReplayJobDto>>

    @GET("api/admin/space-discovery/jobs/{job_id}/occupancy-replay/{replay_id}")
    suspend fun getOccupancyReplayStatus(
        @Path("job_id") jobId: String,
        @Path("replay_id") replayId: String
    ): Response<OccupancyReplayJobDto>

    @GET("api/admin/space-discovery/jobs/{job_id}/occupancy-replay/{replay_id}/timeline")
    suspend fun getOccupancyReplayTimeline(
        @Path("job_id") jobId: String,
        @Path("replay_id") replayId: String
    ): Response<OccupancyReplayTimelineDto>

    @GET("api/admin/space-discovery/jobs/{job_id}/occupancy-replay/{replay_id}/snapshot")
    suspend fun getOccupancyReplaySnapshot(
        @Path("job_id") jobId: String,
        @Path("replay_id") replayId: String,
        @Query("timestamp_seconds") timestampSeconds: Double? = null
    ): Response<OccupancyReplaySnapshotDto>

    @GET("api/admin/audit-logs")
    suspend fun getAdminAuditLogs(
        @Query("limit") limit: Int = 40,
        @Query("action") action: String? = null,
        @Query("entity_id") entityId: String? = null
    ): Response<List<AdminAuditLogDto>>

    @GET("api/admin/space-discovery/jobs/{job_id}/manual-tracks")
    suspend fun getManualTracks(
        @Path("job_id") jobId: String
    ): Response<ManualVehicleTracksResponseDto>

    @PUT("api/admin/space-discovery/jobs/{job_id}/manual-tracks")
    suspend fun saveManualTracks(
        @Path("job_id") jobId: String,
        @Body body: ManualVehicleTracksSaveRequestDto
    ): Response<ManualVehicleTracksResponseDto>

    @POST("api/admin/space-discovery/jobs/{job_id}/manual-tracks")
    suspend fun upsertManualTrack(
        @Path("job_id") jobId: String,
        @Body body: ManualVehicleTrackDto
    ): Response<ManualVehicleTrackUpsertResponseDto>

    @DELETE("api/admin/space-discovery/jobs/{job_id}/manual-tracks/{manual_track_id}")
    suspend fun deleteManualTrack(
        @Path("job_id") jobId: String,
        @Path("manual_track_id") manualTrackId: String
    ): Response<ManualVehicleTrackDeleteResponseDto>

    @POST("api/admin/space-discovery/jobs/{job_id}/occupancy-replay/{replay_id}/cancel")
    suspend fun cancelOccupancyReplay(
        @Path("job_id") jobId: String,
        @Path("replay_id") replayId: String
    ): Response<OccupancyReplayJobDto>
}
