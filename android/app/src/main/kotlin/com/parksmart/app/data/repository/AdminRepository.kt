package com.parksmart.app.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.remote.NetworkClient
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
import com.parksmart.app.data.remote.dto.SpaceDiscoveryUploadCompleteRequestDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryUploadInitRequestDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryValidatePolygonRequestDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryValidatePolygonResponseDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.source
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.coroutineContext

data class LocalVideoSelection(
    val uri: Uri,
    val displayName: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val fps: Double = 0.0,
    val rotationDegrees: Int = 0,
    val mimeType: String? = null,
    val thumbnail: Bitmap? = null
)

class AdminRepository(
    private val context: Context,
    private val api: AdminApiService = NetworkClient.getAdminApiService(context),
    private val tokenManager: AuthTokenManager = AuthTokenManager.getInstance(context)
) {
    private val appContext: Context = context.applicationContext
    private val prefs = appContext.getSharedPreferences("baypilot_admin_prefs", Context.MODE_PRIVATE)

    fun persistActiveJobId(jobId: String?) {
        prefs.edit().apply {
            if (jobId.isNullOrBlank()) remove("active_discovery_job_id")
            else putString("active_discovery_job_id", jobId)
        }.apply()
    }

    fun getPersistedActiveJobId(): String? = prefs.getString("active_discovery_job_id", null)

    fun persistUploadSessionId(sessionId: String?) {
        prefs.edit().apply {
            if (sessionId.isNullOrBlank()) remove("active_upload_session_id")
            else putString("active_upload_session_id", sessionId)
        }.apply()
    }

    fun getPersistedUploadSessionId(): String? = prefs.getString("active_upload_session_id", null)

    suspend fun getAdminMalls(): Result<List<AdminMallDto>> = safeCall { api.getAdminMalls() }

    suspend fun getAdminFloors(mallId: Int? = null): Result<List<AdminFloorDto>> =
        safeCall { api.getAdminFloors(mallId) }

    suspend fun getAdminSlots(floorId: Int? = null, mallId: Int? = null): Result<List<AdminSlotDto>> =
        safeCall { api.getAdminSlots(floorId, mallId) }

    suspend fun updateSlotStatus(
        slotId: Int,
        newStatus: String,
        reason: String? = "Verified by facility administrator"
    ): Result<AdminSlotStatusUpdateResponseDto> =
        safeCall { api.updateSlotStatus(slotId, newStatus, reason) }

    suspend fun getCameras(): Result<List<AdminCameraDto>> = safeCall { api.getCameras() }

    suspend fun listDiscoveryJobs(): Result<List<SpaceDiscoveryJobDto>> = safeCall { api.listDiscoveryJobs() }

    suspend fun getDiscoveryJob(jobId: String): Result<SpaceDiscoveryJobDto> = safeCall { api.getDiscoveryJob(jobId) }

    suspend fun inspectSelectedVideo(uri: Uri): Result<LocalVideoSelection> = withContext(Dispatchers.IO) {
        try {
            var name = "parking_video.mp4"
            var sizeBytes = 0L
            appContext.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) {
                        cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        sizeBytes = cursor.getLong(sizeIdx)
                    }
                }
            }
            if (sizeBytes <= 0L) {
                try {
                    appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                        if (afd.length > 0L) sizeBytes = afd.length
                    }
                } catch (_: Exception) {
                }
            }
            val resolverMime = appContext.contentResolver.getType(uri)
            var mimeType: String? = resolverMime
            var durationMs = 0L
            var width = 0
            var height = 0
            var fps = 0.0
            var rotationDeg = 0
            var thumb: Bitmap? = null
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(appContext, uri)
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                rotationDeg = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                if (rotationDeg == 90 || rotationDeg == 270) {
                    width = rawH
                    height = rawW
                } else {
                    width = rawW
                    height = rawH
                }
                val metaMime = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
                if (!metaMime.isNullOrBlank()) mimeType = metaMime
                val capFps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toDoubleOrNull()
                val frameCount = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toDoubleOrNull()
                } else null
                fps = when {
                    capFps != null && capFps > 0.5 -> capFps
                    frameCount != null && durationMs > 0L -> frameCount / (durationMs / 1000.0)
                    else -> 0.0
                }
                thumb = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: retriever.getFrameAtTime(-1L)
            } catch (_: Exception) {
                // Metadata fallback if codec does not expose preview frame
            } finally {
                try {
                    retriever.release()
                } catch (_: Exception) {
                }
            }
            Result.success(
                LocalVideoSelection(
                    uri = uri,
                    displayName = name,
                    sizeBytes = sizeBytes,
                    durationMs = durationMs,
                    width = width,
                    height = height,
                    fps = fps,
                    rotationDegrees = rotationDeg,
                    mimeType = mimeType,
                    thumbnail = thumb
                )
            )
        } catch (e: Exception) {
            Result.failure(Exception(e.message ?: "Failed to inspect selected video"))
        }
    }

    suspend fun uploadDiscoveryVideo(
        uri: Uri,
        displayName: String,
        mallId: Int?,
        floorId: Int?,
        allowDuplicate: Boolean = false,
        workflowType: String? = null,
        mapName: String? = null,
        onProgress: (Float) -> Unit
    ): Result<SpaceDiscoveryJobDto> = withContext(Dispatchers.IO) {
        val safeName = displayName.replace("[^A-Za-z0-9._-]".toRegex(), "_")
        val tempFile = File(appContext.cacheDir, "upload_${System.currentTimeMillis()}_$safeName")
        var activeUploadSessionId: String? = null
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buf = ByteArray(65536)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buf)
                        if (read == -1) break
                        output.write(buf, 0, read)
                        digest.update(buf, 0, read)
                    }
                }
            } ?: return@withContext Result.failure(Exception("Cannot read selected video stream from device."))

            val totalBytes = tempFile.length()
            if (totalBytes <= 0L) {
                return@withContext Result.failure(Exception("Selected video file is empty (0 bytes)."))
            }
            val shaHex = digest.digest().joinToString("") { "%02X".format(Locale.US, it) }

            val initResp = api.initChunkedUpload(
                SpaceDiscoveryUploadInitRequestDto(
                    filename = displayName,
                    totalBytes = totalBytes,
                    sha256 = shaHex,
                    mallId = mallId,
                    floorId = floorId,
                    chunkSize = 524288,
                    allowDuplicate = allowDuplicate,
                    workflowType = workflowType,
                    mapName = mapName
                )
            )
            if (!initResp.isSuccessful || initResp.body() == null) {
                val msg = parseError(initResp.errorBody()?.string()) ?: "Upload init failed (${initResp.code()})"
                return@withContext Result.failure(ApiException(initResp.code(), msg))
            }
            val initBody = initResp.body()!!
            if (initBody.duplicateReused && initBody.job != null) {
                onProgress(1f)
                persistActiveJobId(initBody.job.jobId)
                return@withContext Result.success(initBody.job)
            }
            val sessionId = initBody.uploadSessionId
                ?: return@withContext Result.failure(Exception("Server did not return an upload session ID."))
            activeUploadSessionId = sessionId
            persistUploadSessionId(sessionId)

            val chunkSize = initBody.chunkSizeRecommended.coerceIn(65536, 1024 * 1024)
            val octetType = "application/octet-stream".toMediaType()
            val chunkBuf = ByteArray(chunkSize)
            var offset = 0L
            FileInputStream(tempFile).use { fis ->
                while (offset < totalBytes) {
                    coroutineContext.ensureActive()
                    val read = fis.read(chunkBuf)
                    if (read <= 0) break
                    val payloadBytes = if (read == chunkBuf.size) chunkBuf else chunkBuf.copyOf(read)
                    var sent = false
                    var lastErr: Exception? = null
                    for (attempt in 1..3) {
                        coroutineContext.ensureActive()
                        try {
                            val reqBody = payloadBytes.toRequestBody(octetType, 0, payloadBytes.size)
                            val chunkResp = api.uploadChunk(sessionId, offset, reqBody)
                            if (chunkResp.isSuccessful) {
                                sent = true
                                break
                            } else {
                                val errMsg = parseError(chunkResp.errorBody()?.string())
                                    ?: "Chunk upload failed (${chunkResp.code()})"
                                // Only retry on 5xx server faults; fail fast on 4xx validation errors
                                if (chunkResp.code() in 400..499) {
                                    return@withContext Result.failure(ApiException(chunkResp.code(), errMsg))
                                }
                                lastErr = ApiException(chunkResp.code(), errMsg)
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (ioe: IOException) {
                            lastErr = ioe
                        }
                        delay(350L * attempt)
                    }
                    if (!sent) {
                        return@withContext Result.failure(lastErr ?: Exception("Chunk upload interrupted after retries"))
                    }
                    offset += payloadBytes.size
                    onProgress((offset.toFloat() / totalBytes.toFloat()).coerceIn(0.02f, 0.96f))
                }
            }

            val compResp = api.completeChunkedUpload(
                sessionId,
                SpaceDiscoveryUploadCompleteRequestDto(sha256 = shaHex, allowDuplicate = allowDuplicate)
            )
            persistUploadSessionId(null)
            activeUploadSessionId = null
            if (compResp.isSuccessful && compResp.body() != null) {
                val job = compResp.body()!!
                persistActiveJobId(job.jobId)
                onProgress(1f)
                Result.success(job)
            } else {
                Result.failure(Exception(parseError(compResp.errorBody()?.string()) ?: "Upload verification failed (${compResp.code()})"))
            }
        } catch (ce: CancellationException) {
            if (!activeUploadSessionId.isNullOrBlank()) {
                try { api.cancelChunkedUpload(activeUploadSessionId) } catch (_: Exception) {}
                persistUploadSessionId(null)
            }
            throw ce
        } catch (e: Exception) {
            Result.failure(Exception(e.message ?: "Video upload error"))
        } finally {
            tempFile.delete()
        }
    }

    suspend fun forkManualMapFromJob(
        sourceJobId: String,
        mallId: Int?,
        floorId: Int?,
        mapName: String? = null
    ): Result<SpaceDiscoveryJobDto> =
        safeCall { api.forkManualMapFromJob(sourceJobId, SpaceDiscoveryForkManualMapRequestDto(mallId, floorId, mapName)) }

    suspend fun retryAnalysis(jobId: String, sampleCount: Int = 12): Result<SpaceDiscoveryJobDto> =
        safeCall { api.retryDiscoveryAnalysis(jobId, SpaceDiscoveryAnalyzeRequestDto(sampleCount)) }

    suspend fun fetchJobFrameBitmap(jobId: String, timestampSeconds: Double): Result<Bitmap> =
        fetchArtifactBitmap("/api/admin/space-discovery/jobs/$jobId/frame?timestamp_seconds=${String.format(Locale.US, "%.2f", timestampSeconds)}")

    suspend fun startAnalysis(jobId: String, sampleCount: Int = 12): Result<SpaceDiscoveryJobDto> =
        safeCall { api.startDiscoveryAnalysis(jobId, SpaceDiscoveryAnalyzeRequestDto(sampleCount)) }

    suspend fun cancelJob(jobId: String): Result<SpaceDiscoveryJobDto> =
        safeCall { api.cancelDiscoveryJob(jobId) }

    suspend fun validatePolygon(
        jobId: String,
        polygonNorm: List<List<Double>>,
        otherPolygons: List<List<List<Double>>> = emptyList()
    ): Result<SpaceDiscoveryValidatePolygonResponseDto> =
        safeCall { api.validateDiscoveryPolygon(jobId, SpaceDiscoveryValidatePolygonRequestDto(polygonNorm, otherPolygons)) }

    suspend fun saveDraft(jobId: String, request: SpaceDiscoveryDraftSaveRequestDto): Result<SpaceDiscoveryDraftResponseDto> =
        safeCall { api.saveDiscoveryDraft(jobId, request) }

    suspend fun getDraft(jobId: String): Result<SpaceDiscoveryDraftResponseDto> =
        safeCall { api.getDiscoveryDraft(jobId) }

    suspend fun approveLayout(jobId: String, mallId: Int?, floorId: Int?): Result<SpaceDiscoveryDraftResponseDto> =
        safeCall { api.approveDiscoveryLayout(jobId, SpaceDiscoveryApproveRequestDto(mallId, floorId)) }

    suspend fun publishLayout(jobId: String, request: SpaceDiscoveryPublishRequestDto): Result<SpaceDiscoveryPublishResponseDto> =
        safeCall { api.publishDiscoveryLayout(jobId, request) }

    suspend fun getAdminAuditLogs(
        limit: Int = 40,
        action: String? = null,
        entityId: String? = null
    ): Result<List<AdminAuditLogDto>> = safeCall { api.getAdminAuditLogs(limit, action, entityId) }

    suspend fun getManualTracks(jobId: String): Result<ManualVehicleTracksResponseDto> =
        safeCall { api.getManualTracks(jobId) }

    suspend fun saveManualTracks(
        jobId: String,
        tracks: List<ManualVehicleTrackDto>
    ): Result<ManualVehicleTracksResponseDto> =
        safeCall { api.saveManualTracks(jobId, ManualVehicleTracksSaveRequestDto(tracks)) }

    suspend fun upsertManualTrack(
        jobId: String,
        track: ManualVehicleTrackDto
    ): Result<ManualVehicleTrackUpsertResponseDto> =
        safeCall { api.upsertManualTrack(jobId, track) }

    suspend fun deleteManualTrack(
        jobId: String,
        manualTrackId: String
    ): Result<ManualVehicleTrackDeleteResponseDto> =
        safeCall { api.deleteManualTrack(jobId, manualTrackId) }

    suspend fun startOccupancyReplay(
        jobId: String,
        req: OccupancyReplayStartRequestDto = OccupancyReplayStartRequestDto()
    ): Result<OccupancyReplayJobDto> = safeCall { api.startOccupancyReplay(jobId, req) }

    suspend fun listOccupancyReplays(jobId: String): Result<List<OccupancyReplayJobDto>> =
        safeCall { api.listOccupancyReplays(jobId) }

    suspend fun getOccupancyReplayStatus(jobId: String, replayId: String): Result<OccupancyReplayJobDto> =
        safeCall { api.getOccupancyReplayStatus(jobId, replayId) }

    suspend fun getOccupancyReplayTimeline(jobId: String, replayId: String): Result<OccupancyReplayTimelineDto> =
        safeCall { api.getOccupancyReplayTimeline(jobId, replayId) }

    suspend fun fetchArtifactBitmap(relativeOrAbsoluteUrl: String): Result<Bitmap> = withContext(Dispatchers.IO) {
        try {
            val fullUrl = resolveBackendUrl(relativeOrAbsoluteUrl)
            val request = Request.Builder().url(fullUrl).get().build()
            NetworkClient.getStreamingOkHttpClient(appContext).newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(Exception("Artifact load failed (${resp.code})"))
                }
                val bytes = resp.body?.bytes() ?: return@withContext Result.failure(Exception("Empty artifact"))
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?: return@withContext Result.failure(Exception("Failed to decode image artifact"))
                Result.success(bmp)
            }
        } catch (e: Exception) {
            Result.failure(Exception(e.message ?: "Artifact network error"))
        }
    }

    /**
     * Resolves video stream URL plus Bearer authorization headers so MediaPlayer/VideoView can
     * play authenticated uploaded MP4 ranges directly, and optionally cache locally if needed.
     */
    fun resolveAuthenticatedVideoPlayback(relativeOrAbsoluteUrl: String): Pair<Uri, Map<String, String>> {
        val url = resolveBackendUrl(relativeOrAbsoluteUrl)
        val token = tokenManager.getAccessToken()
        val headers = if (!token.isNullOrBlank()) mapOf("Authorization" to "Bearer $token") else emptyMap()
        return Uri.parse(url) to headers
    }

    private fun resolveBackendUrl(relativeOrAbsoluteUrl: String): String {
        if (relativeOrAbsoluteUrl.startsWith("http://") || relativeOrAbsoluteUrl.startsWith("https://")) {
            return relativeOrAbsoluteUrl
        }
        val base = NetworkClient.getEffectiveBaseUrl(appContext).trimEnd('/')
        val path = if (relativeOrAbsoluteUrl.startsWith("/")) relativeOrAbsoluteUrl else "/$relativeOrAbsoluteUrl"
        return "$base$path"
    }

    private suspend inline fun <T> safeCall(crossinline call: suspend () -> retrofit2.Response<T>): Result<T> {
        return try {
            val response = call()
            if (response.isSuccessful && response.body() != null) {
                Result.success(response.body()!!)
            } else {
                val msg = parseError(response.errorBody()?.string()) ?: "Admin request failed (${response.code()})"
                Result.failure(ApiException(response.code(), msg))
            }
        } catch (e: Exception) {
            Result.failure(Exception(e.message ?: "Network error"))
        }
    }

    private fun parseError(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return try {
            val json = JSONObject(raw)
            when {
                json.has("detail") -> json.get("detail").toString()
                json.has("message") -> json.getString("message")
                else -> raw
            }
        } catch (_: Exception) {
            raw
        }
    }

    companion object {
        @Volatile
        private var instance: AdminRepository? = null

        fun getInstance(context: Context): AdminRepository {
            return instance ?: synchronized(this) {
                instance ?: AdminRepository(context.applicationContext).also { instance = it }
            }
        }
    }
}

private class ProgressFileRequestBody(
    private val file: File,
    private val mediaType: MediaType,
    private val totalBytes: Long,
    private val onProgress: (Float) -> Unit
) : RequestBody() {
    override fun contentType(): MediaType = mediaType
    override fun contentLength(): Long = totalBytes
    override fun writeTo(sink: BufferedSink) {
        file.source().use { source ->
            var uploaded = 0L
            val buffer = okio.Buffer()
            while (true) {
                val read = source.read(buffer, 8192L)
                if (read == -1L) break
                sink.write(buffer, read)
                uploaded += read
                onProgress((uploaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 0.99f))
            }
        }
    }
}
