package com.parksmart.app.ui.screens

import android.media.MediaPlayer
import android.net.Uri
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import com.parksmart.app.ui.theme.ParkSmartMotion
import com.parksmart.app.ui.theme.rememberLifecycleActive
import com.parksmart.app.ui.theme.rememberReducedMotionEnabled
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.parksmart.app.data.model.SlotState
import com.parksmart.app.data.remote.dto.SpaceDiscoveryJobDto
import com.parksmart.app.ui.components.FacilityLayoutBayItem
import com.parksmart.app.ui.components.PreservedPolygonBayMap
import com.parksmart.app.ui.components.VideoSeekSynchronizer
import com.parksmart.app.ui.components.performAccurateSeek
import com.parksmart.app.ui.components.primePausedVideoSurface
import com.parksmart.app.ui.theme.ParkingRefTokens
import com.parksmart.app.ui.theme.TabularNumberStyle
import com.parksmart.app.ui.viewmodel.AdminPortalUiState
import com.parksmart.app.ui.viewmodel.AdminViewModel
import com.parksmart.app.ui.viewmodel.EditableCandidateBay
import com.parksmart.app.ui.viewmodel.PendingNewBayDraft
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * Separate Dashboard entry card for the "New Map" manual multi-bay workflow.
 */
@Composable
internal fun DashboardNewMapCard(
    onOpenNewMap: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = ParkingRefTokens.SurfaceCard,
        border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(ParkingRefTokens.SecondaryBg)
                        .border(1.dp, ParkingRefTokens.SubtleBorder, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Map,
                        contentDescription = null,
                        tint = ParkingRefTokens.PrimaryText,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "New Map — Manual Multi-Bay Mapping",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = ParkingRefTokens.PrimaryText
                    )
                    Text(
                        text = "Create unlimited 4-corner parking bays (Bay 01, Bay 02...) from any paused video frame.",
                        fontSize = 12.sp,
                        color = ParkingRefTokens.SecondaryText
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClick = onOpenNewMap),
                shape = RoundedCornerShape(12.dp),
                color = ParkingRefTokens.PrimaryActionBg
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        tint = ParkingRefTokens.PrimaryActionFg,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "New Map",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ParkingRefTokens.PrimaryActionFg
                    )
                }
            }
        }
    }
}

/**
 * Saved Manual Maps list on Admin Dashboard allowing quick reopen or monitoring.
 */
@Composable
internal fun SavedManualMapsSection(
    jobs: List<SpaceDiscoveryJobDto>,
    onReopen: (SpaceDiscoveryJobDto) -> Unit
) {
    val savedManualMaps = remember(jobs) {
        jobs.filter {
            (it.workflowType.equals("NEW_MAP", true) || it.mappingMode.equals("MANUAL", true)) &&
                it.draftSummary != null
        }
    }
    if (savedManualMaps.isEmpty()) return

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Saved Manual Maps (${savedManualMaps.size})",
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = ParkingRefTokens.PrimaryText
        )
        savedManualMaps.take(8).forEach { mapJob ->
            val summary = mapJob.draftSummary
            val displayName = summary?.mapName ?: mapJob.mapName ?: mapJob.video?.originalFilename ?: mapJob.jobId
            val baysCount = summary?.approvedCount ?: mapJob.approvedCount
            val version = summary?.mappingVersion ?: mapJob.mappingVersion ?: 1
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onReopen(mapJob) },
                shape = RoundedCornerShape(10.dp),
                color = ParkingRefTokens.SurfaceCard,
                border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = displayName,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ParkingRefTokens.PrimaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${mapJob.video?.originalFilename ?: "Video"} · $baysCount bays · v$version · ${mapJob.publicationStatus}",
                            fontSize = 11.5.sp,
                            color = ParkingRefTokens.SecondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Reopen",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = ParkingRefTokens.PrimaryText
                    )
                }
            }
        }
    }
}

@Composable
internal fun AdminNewMapTab(
    state: AdminPortalUiState,
    viewModel: AdminViewModel
) {
    val videoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.onVideoPicked(uri)
        }
    }

    var showVideoSourceChooser by remember { mutableStateOf(state.currentJob == null) }
    var isPickingVideoFrame by remember { mutableStateOf(false) }
    var isEditingSelectedCorners by remember { mutableStateOf(false) }
    var showClearConfirmDialog by remember { mutableStateOf(false) }

    val job = state.currentJob
    LaunchedEffect(job?.jobId) {
        if (job != null) {
            showVideoSourceChooser = false
            isPickingVideoFrame = false
            isEditingSelectedCorners = false
        }
    }

    if (showClearConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showClearConfirmDialog = false },
            containerColor = ParkingRefTokens.SurfaceCard,
            title = {
                Text(
                    text = "Clear All Mapped Bays?",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = ParkingRefTokens.PrimaryText
                )
            },
            text = {
                Text(
                    text = "This removes all ${state.editableBays.size} mapped bay(s) from the current map workspace. You can still restore them with Undo.",
                    fontSize = 13.sp,
                    color = ParkingRefTokens.SecondaryText
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirmDialog = false
                        viewModel.clearNewMap()
                    }
                ) {
                    Text("Clear Map", color = ParkingRefTokens.OccupiedRed, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirmDialog = false }) {
                    Text("Cancel", color = ParkingRefTokens.PrimaryText)
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header + Total Bays Mapped Counter + Change Video Toggle
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "New Map Studio",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = ParkingRefTokens.PrimaryText
                )
                val activeCount = state.editableBays.count { it.decision != "REJECTED" }
                val subTxt = if (job == null) {
                    "Upload or select an existing video to begin"
                } else {
                    "Mapped Bays: $activeCount · Ref ${String.format(Locale.US, "%.1fs", state.representativeTimestampSec)}"
                }
                Text(
                    text = subTxt,
                    style = TabularNumberStyle.copy(fontSize = 11.5.sp, color = ParkingRefTokens.SecondaryText)
                )
            }
            if (job != null) {
                ToolbarChip(
                    label = if (showVideoSourceChooser) "Hide Video Picker" else "Change Video",
                    enabled = true,
                    highlighted = showVideoSourceChooser,
                    onClick = { showVideoSourceChooser = !showVideoSourceChooser }
                )
            }
        }

        // Video Source Chooser (Upload New OR Select Existing Uploaded Video)
        if (job == null || showVideoSourceChooser) {
            NewMapVideoSourceCard(
                state = state,
                viewModel = viewModel,
                onPickVideo = { videoPickerLauncher.launch(arrayOf("video/*")) }
            )
        }

        if (job == null) {
            return@Column
        }

        // Map Name Card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = ParkingRefTokens.SurfaceCard,
            border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = state.newMapName,
                    onValueChange = { viewModel.updateNewMapName(it) },
                    label = { Text("Map Name (optional)") },
                    placeholder = { Text(job.video?.originalFilename ?: "e.g. Exhibition North Lot") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = ParkingRefTokens.PrimaryText,
                        unfocusedTextColor = ParkingRefTokens.PrimaryText,
                        focusedBorderColor = ParkingRefTokens.AccentTeal,
                        unfocusedBorderColor = ParkingRefTokens.SubtleBorder,
                        focusedLabelColor = ParkingRefTokens.AccentTeal
                    ),
                    modifier = Modifier.weight(1f)
                )
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "${job.video?.width ?: 0}×${job.video?.height ?: 0}",
                        style = TabularNumberStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ParkingRefTokens.PrimaryText)
                    )
                    Text(
                        text = "v${state.savedDraft?.mappingVersion ?: job.mappingVersion ?: 1}",
                        fontSize = 11.sp,
                        color = ParkingRefTokens.SecondaryText
                    )
                }
            }
        }

        // Mode Switcher: Drawing Background Frame vs Live Video Playback Frame Selector
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(role = Role.Tab) { isPickingVideoFrame = false },
                shape = RoundedCornerShape(10.dp),
                color = if (!isPickingVideoFrame) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SurfaceCard,
                border = BorderStroke(1.dp, if (!isPickingVideoFrame) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SubtleBorder)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "Map Canvas",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (!isPickingVideoFrame) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.PrimaryText
                    )
                }
            }
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(role = Role.Tab) {
                        isPickingVideoFrame = true
                        viewModel.discardPendingNewBay()
                    },
                shape = RoundedCornerShape(10.dp),
                color = if (isPickingVideoFrame) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SurfaceCard,
                border = BorderStroke(1.dp, if (isPickingVideoFrame) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SubtleBorder)
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Videocam,
                        contentDescription = null,
                        tint = if (isPickingVideoFrame) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.PrimaryText,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "Video Frame Picker",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isPickingVideoFrame) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.PrimaryText
                    )
                }
            }
        }

        if (isPickingVideoFrame) {
            NewMapVideoFramePicker(
                job = job,
                state = state,
                viewModel = viewModel,
                onFrameCaptured = { ts ->
                    viewModel.captureNewMapVideoFrame(ts)
                    isPickingVideoFrame = false
                }
            )
        } else {
            NewMapDrawingAndPreviewSection(
                job = job,
                state = state,
                viewModel = viewModel,
                isEditingSelectedCorners = isEditingSelectedCorners,
                onToggleEditSelectedCorners = { isEditingSelectedCorners = !isEditingSelectedCorners },
                onRequestClearMap = { showClearConfirmDialog = true }
            )
        }
    }
}

@Composable
private fun NewMapVideoSourceCard(
    state: AdminPortalUiState,
    viewModel: AdminViewModel,
    onPickVideo: () -> Unit
) {
    val existingVideos = remember(state.discoveryJobs) {
        val seen = mutableSetOf<String>()
        state.discoveryJobs.filter { job ->
            val sha = job.video?.sha256?.takeIf { it.isNotBlank() } ?: job.video?.originalFilename ?: job.jobId
            job.video != null && seen.add(sha)
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = ParkingRefTokens.SurfaceCard,
        border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "1. Select or Upload Parking Video",
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold,
                color = ParkingRefTokens.PrimaryText
            )

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onPickVideo),
                shape = RoundedCornerShape(10.dp),
                color = ParkingRefTokens.SecondaryBg,
                border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.VideoFile, null, tint = ParkingRefTokens.PrimaryText, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = state.localVideo?.let { "Selected: ${it.displayName} (Tap to change)" }
                            ?: "Choose Video from Phone Storage",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ParkingRefTokens.PrimaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (state.isUploading) {
                LinearProgressIndicator(
                    progress = { state.uploadProgress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                    color = ParkingRefTokens.AccentTeal,
                    trackColor = ParkingRefTokens.SoftTeal
                )
            }

            val canUpload = state.localVideo != null && !state.isUploading && !state.isPollingJob
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = canUpload, role = Role.Button) { viewModel.uploadVideoForNewMap() },
                shape = RoundedCornerShape(10.dp),
                color = if (canUpload) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.ElevatedControl
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.CloudUpload,
                        contentDescription = null,
                        tint = if (canUpload) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.MutedText,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (state.isUploading) "Uploading Video..." else "Upload Video for New Map",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (canUpload) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.MutedText
                    )
                }
            }

            if (existingVideos.isNotEmpty()) {
                Text(
                    text = "Or Reuse an Uploaded Video on Server",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ParkingRefTokens.SecondaryText
                )
                existingVideos.take(5).forEach { srcJob ->
                    val v = srcJob.video
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = !state.isUploading && !state.isPollingJob) {
                                viewModel.selectExistingVideoForNewMap(srcJob)
                            },
                        shape = RoundedCornerShape(10.dp),
                        color = ParkingRefTokens.SecondaryBg,
                        border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = v?.originalFilename ?: srcJob.jobId,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = ParkingRefTokens.PrimaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${v?.width ?: 0}×${v?.height ?: 0} · ${String.format(Locale.US, "%.1fs", v?.durationSeconds ?: 0.0)}",
                                    fontSize = 11.sp,
                                    color = ParkingRefTokens.SecondaryText
                                )
                            }
                            Text(
                                text = "Use Video",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = ParkingRefTokens.PrimaryText
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NewMapVideoFramePicker(
    job: SpaceDiscoveryJobDto,
    state: AdminPortalUiState,
    viewModel: AdminViewModel,
    onFrameCaptured: (Double) -> Unit
) {
    val vidW = job.video?.width?.takeIf { it > 0 } ?: 16
    val vidH = job.video?.height?.takeIf { it > 0 } ?: 9
    val aspect = (vidW.toFloat() / vidH.toFloat()).coerceIn(0.45f, 2.50f)
    val maxSec = (job.video?.durationSeconds ?: 10.0).toFloat().coerceAtLeast(1f)
    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }
    var mediaPlayerRef by remember { mutableStateOf<MediaPlayer?>(null) }
    val seekSync = remember(state.replayVideoUri) {
        VideoSeekSynchronizer(
            onSettledPositionSeconds = { settledSec ->
                viewModel.updateNewMapVideoPosition(settledSec)
            },
            dispatchSeek = { targetMs, exact ->
                performAccurateSeek(videoViewRef, mediaPlayerRef, targetMs, exact)
            }
        )
    }

    LaunchedEffect(state.isNewMapVideoPlaying, videoViewRef) {
        while (state.isNewMapVideoPlaying) {
            if (!seekSync.isSeekInFlight) {
                val posMs = mediaPlayerRef?.let { mp ->
                    try { if (mp.isPlaying) mp.currentPosition else null } catch (_: Exception) { null }
                } ?: videoViewRef?.let { vv -> if (vv.isPlaying) vv.currentPosition else null }
                if (posMs != null) {
                    viewModel.updateNewMapVideoPosition(posMs / 1000.0)
                }
            }
            delay(120L)
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = ParkingRefTokens.SurfaceCard,
        border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "Play and pause at a clear unobstructed frame, then use that frame as your map background.",
                fontSize = 12.sp,
                color = ParkingRefTokens.SecondaryText
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(aspect)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                val uri = state.replayVideoUri
                if (uri != null) {
                    AndroidView(
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                seekSync.resetForNewMedia(state.newMapVideoPositionSec)
                                setVideoURI(uri, state.replayVideoHeaders)
                                setOnPreparedListener { mp ->
                                    mp.isLooping = true
                                    mediaPlayerRef = mp
                                    mp.setOnSeekCompleteListener { completedMp ->
                                        val settledMs = try {
                                            completedMp.currentPosition
                                        } catch (_: Exception) {
                                            seekSync.activeTargetMs
                                        }
                                        seekSync.onSeekCompleted(settledMs)
                                    }
                                    primePausedVideoSurface(this, mp, state.isNewMapVideoPlaying)
                                    seekSync.onMediaPrepared(state.newMapVideoPositionSec.coerceAtLeast(0.001))
                                }
                                videoViewRef = this
                            }
                        },
                        update = { vv -> videoViewRef = vv },
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Surface(
                    modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                    shape = RoundedCornerShape(6.dp),
                    color = Color(0xCC0B0F19)
                ) {
                    Text(
                        text = String.format(Locale.US, "FRAME · %.1fs / %.1fs", state.newMapVideoPositionSec, maxSec),
                        style = TabularNumberStyle.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = Color.White),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = {
                        val vv = videoViewRef
                        if (vv != null) {
                            if (vv.isPlaying) {
                                vv.pause()
                                viewModel.setNewMapVideoPlaying(false)
                            } else {
                                vv.start()
                                viewModel.setNewMapVideoPlaying(true)
                            }
                        }
                    },
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(ParkingRefTokens.PrimaryActionBg)
                ) {
                    Icon(
                        imageVector = if (state.isNewMapVideoPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = "Play/Pause Video",
                        tint = ParkingRefTokens.PrimaryActionFg,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Slider(
                    value = state.newMapVideoPositionSec.toFloat().coerceIn(0f, maxSec),
                    onValueChange = { sec ->
                        viewModel.updateNewMapVideoPosition(sec.toDouble())
                        seekSync.requestSeekSeconds(sec.toDouble(), exact = true)
                    },
                    onValueChangeFinished = {
                        seekSync.requestSeekSeconds(state.newMapVideoPositionSec, exact = true)
                    },
                    valueRange = 0f..maxSec,
                    colors = SliderDefaults.colors(
                        thumbColor = ParkingRefTokens.PrimaryActionBg,
                        activeTrackColor = ParkingRefTokens.PrimaryActionBg,
                        inactiveTrackColor = ParkingRefTokens.SubtleBorder
                    ),
                    modifier = Modifier.weight(1f)
                )
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ToolbarChip("-1s", state.newMapVideoPositionSec > 0.1, false) {
                    val t = (state.newMapVideoPositionSec - 1.0).coerceAtLeast(0.0)
                    viewModel.updateNewMapVideoPosition(t)
                    seekSync.requestSeekSeconds(t, exact = true)
                }
                ToolbarChip("+1s", state.newMapVideoPositionSec < maxSec - 0.1, false) {
                    val t = (state.newMapVideoPositionSec + 1.0).coerceAtMost(maxSec.toDouble())
                    viewModel.updateNewMapVideoPosition(t)
                    seekSync.requestSeekSeconds(t, exact = true)
                }
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = !state.isLoadingFrame, role = Role.Button) {
                        videoViewRef?.pause()
                        viewModel.setNewMapVideoPlaying(false)
                        onFrameCaptured(state.newMapVideoPositionSec)
                    },
                shape = RoundedCornerShape(10.dp),
                color = ParkingRefTokens.PrimaryActionBg
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (state.isLoadingFrame) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = ParkingRefTokens.PrimaryActionFg)
                    } else {
                        Icon(Icons.Default.CameraAlt, null, tint = ParkingRefTokens.PrimaryActionFg, modifier = Modifier.size(17.dp))
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = String.format(Locale.US, "Pause & Use Frame (%.1fs) as Background", state.newMapVideoPositionSec),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ParkingRefTokens.PrimaryActionFg
                    )
                }
            }
        }
    }
}

@Composable
private fun NewMapDrawingAndPreviewSection(
    job: SpaceDiscoveryJobDto,
    state: AdminPortalUiState,
    viewModel: AdminViewModel,
    isEditingSelectedCorners: Boolean,
    onToggleEditSelectedCorners: () -> Unit,
    onRequestClearMap: () -> Unit
) {
    val pending = state.pendingNewBay
    val selected = state.selectedCandidate
    val bmp = state.representativeBitmap
    val vidW = job.video?.width?.takeIf { it > 0 } ?: 16
    val vidH = job.video?.height?.takeIf { it > 0 } ?: 9
    val aspect = (vidW.toFloat() / vidH.toFloat()).coerceIn(0.45f, 2.50f)
    val videoDuration = (job.video?.durationSeconds ?: 0.0).toFloat().coerceAtLeast(1f)

    var zoomScale by remember(job.jobId) { mutableFloatStateOf(1f) }
    var panOffset by remember(job.jobId) { mutableStateOf(Offset.Zero) }
    var sliderFrameSec by remember(job.jobId, state.representativeTimestampSec) {
        mutableFloatStateOf(state.representativeTimestampSec.toFloat())
    }

    val currentZoom by rememberUpdatedState(zoomScale)
    val currentPan by rememberUpdatedState(panOffset)
    val currentPending by rememberUpdatedState(pending)
    val currentSelected by rememberUpdatedState(selected)
    val currentBays by rememberUpdatedState(state.editableBays)
    val isPreview by rememberUpdatedState(state.isPreviewLayoutMode)
    val isEditCorners by rememberUpdatedState(isEditingSelectedCorners)

    // Prominent + Create New Bay CTA (always visible when not currently pending a 4-corner draw)
    if (pending == null && !state.isPreviewLayoutMode) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button) { viewModel.startNewMapBayDrawing() },
            shape = RoundedCornerShape(12.dp),
            color = ParkingRefTokens.PrimaryActionBg
        ) {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Add, null, tint = ParkingRefTokens.PrimaryActionFg, modifier = Modifier.size(19.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Create New Bay",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = ParkingRefTokens.PrimaryActionFg
                )
            }
        }
    }

    // Active Drawing Instructions Card
    if (pending != null) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = ParkingRefTokens.SurfaceCard,
            border = BorderStroke(1.5.dp, ParkingRefTokens.PrimaryActionBg)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (pending.isCompleteQuad) {
                            "${pending.slotCode} Ready (4/4 corners placed)"
                        } else {
                            "Drawing ${pending.slotCode}: Tap corner ${pending.cornersNorm.size + 1} of 4"
                        },
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = ParkingRefTokens.PrimaryText,
                        modifier = Modifier.weight(1f)
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (pending.isCompleteQuad) {
                            Surface(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(role = Role.Button) { viewModel.confirmAndSavePendingBay() },
                                shape = RoundedCornerShape(8.dp),
                                color = ParkingRefTokens.PrimaryActionBg
                            ) {
                                Text(
                                    text = "Confirm Bay",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = ParkingRefTokens.PrimaryActionFg,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                        if (pending.cornersNorm.isNotEmpty()) {
                            Text(
                                text = "Undo Point",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ParkingRefTokens.AccentTeal,
                                modifier = Modifier.clickable { viewModel.undoPendingNewBayCorner() }
                            )
                        }
                        Text(
                            text = "Discard",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ParkingRefTokens.OccupiedRed,
                            modifier = Modifier.clickable { viewModel.discardPendingNewBay() }
                        )
                    }
                }
                if (state.pendingNewBayWarning != null) {
                    Text(
                        text = state.pendingNewBayWarning,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ParkingRefTokens.OccupiedRed
                    )
                }
            }
        }
    }

    // Local Overlap / Geometry Warning Banner
    state.localPolygonWarning?.let { warn ->
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = ParkingRefTokens.OccupiedFill,
            border = BorderStroke(1.dp, ParkingRefTokens.OccupiedRed.copy(alpha = 0.7f))
        ) {
            Text(
                text = warn,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = ParkingRefTokens.OccupiedRed,
                modifier = Modifier.padding(10.dp)
            )
        }
    }

    // Mapping Controls Toolbar: Undo, Redo, Edit Corners, Zoom/Pan, Clear Map, Preview Map
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ToolbarChip("Undo", state.canUndo, false) { viewModel.undoBayEdit() }
        ToolbarChip("Redo", state.canRedo, false) { viewModel.redoBayEdit() }
        if (pending == null && selected != null && !state.isPreviewLayoutMode) {
            ToolbarChip(
                label = if (isEditingSelectedCorners) "Done Corners" else "Edit 4 Corners",
                enabled = true,
                highlighted = isEditingSelectedCorners,
                onClick = onToggleEditSelectedCorners
            )
        }
        ToolbarChip("-", zoomScale > 1.05f, false) {
            val next = (zoomScale - 0.5f).coerceAtLeast(1f)
            zoomScale = next
            if (next <= 1.01f) panOffset = Offset.Zero
        }
        ToolbarChip(
            label = String.format(Locale.US, "%.1fx+", zoomScale),
            enabled = zoomScale < 3.4f,
            highlighted = zoomScale > 1.05f
        ) { zoomScale = (zoomScale + 0.5f).coerceAtMost(3.5f) }
        if (zoomScale > 1.05f) {
            ToolbarChip("Reset", true, false) { zoomScale = 1f; panOffset = Offset.Zero }
        }
        ToolbarChip(
            label = if (state.isPreviewLayoutMode) "Back to Edit" else "Preview Map",
            enabled = state.editableBays.isNotEmpty() && pending == null,
            highlighted = state.isPreviewLayoutMode
        ) { viewModel.togglePreviewLayoutMode() }
        ToolbarChip(
            label = "Clear Map",
            enabled = state.editableBays.isNotEmpty() || pending != null,
            highlighted = false,
            onClick = onRequestClearMap
        )
    }

    // Either Map Preview (preserving true polygon shapes/positions/angles) OR Interactive 4-Corner Frame Canvas
    if (state.isPreviewLayoutMode) {
        val activeBays = remember(state.editableBays) {
            state.editableBays.filter { it.decision != "REJECTED" && it.editedPolygonNorm.size >= 3 }
        }
        val previewItems = remember(activeBays) {
            activeBays.map { bay ->
                FacilityLayoutBayItem(
                    bayKey = bay.candidateId,
                    slotCode = bay.slotCode,
                    bayType = bay.bayType,
                    state = SlotState.AVAILABLE,
                    polygonNorm = bay.editedPolygonNorm
                )
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = ParkingRefTokens.SurfaceCard,
            border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Map Preview · True Quadrilateral Layout",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = ParkingRefTokens.PrimaryText
                    )
                    Text(
                        text = "${activeBays.size} bays",
                        style = TabularNumberStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ParkingRefTokens.AvailableGreen)
                    )
                }
                PreservedPolygonBayMap(
                    items = previewItems,
                    sourceAspectRatio = aspect,
                    selectedBayKey = selected?.candidateId,
                    onBayClick = { viewModel.selectCandidate(it.bayKey) },
                    backgroundBitmap = bmp,
                    showTrackingBadges = false,
                    showBayTypes = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspect)
                )
            }
        }
    } else {
        val reducedMotion = rememberReducedMotionEnabled()
        val lifecycleActive = rememberLifecycleActive()
        val cornerCount = pending?.cornersNorm?.size ?: 0
        val cornerSpring = remember(pending?.slotCode, cornerCount) {
            Animatable(if (reducedMotion) 1f else 0.35f)
        }
        val segProgress = remember(pending?.slotCode, cornerCount) {
            Animatable(if (reducedMotion) 1f else 0f)
        }
        val quadReveal = remember(pending?.slotCode, pending?.isCompleteQuad) {
            Animatable(if (reducedMotion) 1f else 0f)
        }
        LaunchedEffect(pending?.slotCode, cornerCount, reducedMotion) {
            if (reducedMotion || cornerCount == 0) return@LaunchedEffect
            cornerSpring.snapTo(0.35f)
            cornerSpring.animateTo(1f, ParkSmartMotion.CornerPopSpring)
        }
        LaunchedEffect(pending?.slotCode, cornerCount, reducedMotion) {
            if (reducedMotion || cornerCount < 2) return@LaunchedEffect
            segProgress.snapTo(0f)
            segProgress.animateTo(1f, tween(220, easing = ParkSmartMotion.FuturisticEase))
        }
        LaunchedEffect(pending?.slotCode, pending?.isCompleteQuad, reducedMotion) {
            if (reducedMotion || pending?.isCompleteQuad != true) return@LaunchedEffect
            quadReveal.snapTo(0f)
            quadReveal.animateTo(1f, tween(320, easing = ParkSmartMotion.FuturisticEase))
        }

        val selPulseAlpha = if (!selected?.candidateId.isNullOrBlank() && lifecycleActive && !reducedMotion) {
            val transition = rememberInfiniteTransition(label = "NewMapSelPulse")
            val a by transition.animateFloat(
                initialValue = 0.20f,
                targetValue = 0.40f,
                animationSpec = infiniteRepeatable(
                    animation = tween(1150, easing = ParkSmartMotion.FuturisticEase),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "NewMapSelAlpha"
            )
            a
        } else {
            0.28f
        }

        val animatedZoom by animateFloatAsState(
            targetValue = zoomScale,
            animationSpec = if (reducedMotion) tween(1) else ParkSmartMotion.SnappySpring,
            label = "NewMapZoomSmooth"
        )

        var draggingCornerIdx by remember(job.jobId) { mutableIntStateOf(-1) }
        var isPanningCanvas by remember(job.jobId) { mutableStateOf(false) }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspect)
                .clip(RoundedCornerShape(12.dp))
                .background(ParkingRefTokens.BayMapCanvasBg)
                .border(1.dp, ParkingRefTokens.SubtleBorder, RoundedCornerShape(12.dp))
                .pointerInput(job.jobId) {
                    detectTapGestures { offset ->
                        if (isPreview) return@detectTapGestures
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val nx = (((offset.x - w / 2f - currentPan.x) / (w * currentZoom)) + 0.5f).toDouble()
                        val ny = (((offset.y - h / 2f - currentPan.y) / (h * currentZoom)) + 0.5f).toDouble()
                        val actPending = currentPending
                        if (actPending != null) {
                            if (actPending.cornersNorm.size < 4) {
                                viewModel.addNewMapCorner(nx, ny)
                            }
                        } else {
                            val hit = currentBays.firstOrNull { bay ->
                                bay.decision != "REJECTED" && pointInsidePoly(nx, ny, bay.editedPolygonNorm)
                            }
                            if (hit != null) {
                                viewModel.selectCandidate(hit.candidateId)
                            }
                        }
                    }
                }
                .pointerInput(job.jobId) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (isPreview) return@awaitEachGesture
                        val startOffset = down.position
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val actPending = currentPending
                        val ptsToDrag: List<List<Double>>? = when {
                            actPending != null && actPending.cornersNorm.isNotEmpty() -> actPending.cornersNorm
                            currentSelected != null -> currentSelected!!.editedPolygonNorm
                            else -> null
                        }
                        var bestIdx = -1
                        if (ptsToDrag != null) {
                            var bestDist = Float.MAX_VALUE
                            ptsToDrag.forEachIndexed { idx, pt ->
                                val sx = (pt[0].toFloat() - 0.5f) * w * currentZoom + w / 2f + currentPan.x
                                val sy = (pt[1].toFloat() - 0.5f) * h * currentZoom + h / 2f + currentPan.y
                                val d = kotlin.math.hypot(sx - startOffset.x, sy - startOffset.y)
                                if (d < 62f && d < bestDist) {
                                    bestDist = d
                                    bestIdx = idx
                                }
                            }
                        }
                        val shouldPan = bestIdx < 0 && currentZoom > 1.02f
                        if (bestIdx < 0 && !shouldPan) {
                            // Leave event unconsumed so outer verticalScroll works smoothly over canvas
                            return@awaitEachGesture
                        }
                        draggingCornerIdx = bestIdx
                        isPanningCanvas = shouldPan
                        var begunCornerUndo = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val delta = change.positionChange()
                            if (delta != Offset.Zero) {
                                change.consume()
                                val pendingNow = currentPending
                                if (pendingNow != null && draggingCornerIdx in pendingNow.cornersNorm.indices) {
                                    val nx = (((change.position.x - w / 2f - currentPan.x) / (w * currentZoom)) + 0.5f).toDouble()
                                    val ny = (((change.position.y - h / 2f - currentPan.y) / (h * currentZoom)) + 0.5f).toDouble()
                                    viewModel.updatePendingNewBayCorner(draggingCornerIdx, nx, ny)
                                } else if (pendingNow == null && currentSelected != null && draggingCornerIdx in currentSelected!!.editedPolygonNorm.indices) {
                                    if (!begunCornerUndo) {
                                        viewModel.beginCornerEdit()
                                        begunCornerUndo = true
                                    }
                                    val nx = (((change.position.x - w / 2f - currentPan.x) / (w * currentZoom)) + 0.5f).toDouble()
                                    val ny = (((change.position.y - h / 2f - currentPan.y) / (h * currentZoom)) + 0.5f).toDouble()
                                    viewModel.updateCandidateCorner(currentSelected!!.candidateId, draggingCornerIdx, nx, ny)
                                } else if (isPanningCanvas && currentZoom > 1.02f) {
                                    val maxPanX = (w * (currentZoom - 1f)) / 2f
                                    val maxPanY = (h * (currentZoom - 1f)) / 2f
                                    panOffset = Offset(
                                        x = (currentPan.x + delta.x).coerceIn(-maxPanX, maxPanX),
                                        y = (currentPan.y + delta.y).coerceIn(-maxPanY, maxPanY)
                                    )
                                }
                            }
                        }
                        draggingCornerIdx = -1
                        isPanningCanvas = false
                    }
                }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = animatedZoom
                        scaleY = animatedZoom
                        translationX = panOffset.x
                        translationY = panOffset.y
                    }
            ) {
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "New Map Selected Reference Frame",
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val idPaint = android.graphics.Paint().apply {
                        color = android.graphics.Color.WHITE
                        textSize = (20f / zoomScale.coerceAtLeast(1f)).coerceIn(12f, 22f)
                        isFakeBoldText = true
                        isAntiAlias = true
                        textAlign = android.graphics.Paint.Align.CENTER
                    }
                    val idBgPaint = android.graphics.Paint().apply {
                        color = android.graphics.Color.argb(215, 16, 23, 32)
                        style = android.graphics.Paint.Style.FILL
                    }
                    val numPaint = android.graphics.Paint().apply {
                        color = android.graphics.Color.parseColor("#101720")
                        textSize = (16f / zoomScale.coerceAtLeast(1f)).coerceIn(11f, 18f)
                        isFakeBoldText = true
                        isAntiAlias = true
                        textAlign = android.graphics.Paint.Align.CENTER
                    }

                    // Render all saved bays preserving exact 4-corner coordinates
                    state.editableBays.forEach { bay ->
                        if (bay.decision == "REJECTED" || bay.editedPolygonNorm.size < 3) return@forEach
                        val isSel = pending == null && bay.candidateId == selected?.candidateId
                        val strokeCol = if (isSel) ParkingRefTokens.SelectedGold else ParkingRefTokens.AvailableGreen
                        val poly = bay.editedPolygonNorm
                        val path = Path().apply {
                            poly.forEachIndexed { idx, p ->
                                val px = p[0].toFloat() * w
                                val py = p[1].toFloat() * h
                                if (idx == 0) moveTo(px, py) else lineTo(px, py)
                            }
                            close()
                        }
                        drawPath(path = path, color = strokeCol.copy(alpha = if (isSel) selPulseAlpha else 0.16f))
                        drawPath(path = path, color = strokeCol, style = Stroke(width = (if (isSel) 4.2f else 2.5f) / zoomScale.coerceAtLeast(1f)))

                        val cxPx = (poly.sumOf { it[0] } / poly.size).toFloat() * w
                        val cyPx = (poly.sumOf { it[1] } / poly.size).toFloat() * h
                        val typeTag = if (bay.bayType.equals("standard", true)) "" else " · ${if (bay.bayType.equals("accessible", true)) "ADA" else bay.bayType.uppercase()}"
                        val labelTxt = "${bay.slotCode}$typeTag"
                        val halfW = (idPaint.measureText(labelTxt) * 0.5f) + 7f
                        val textH = idPaint.textSize
                        drawContext.canvas.nativeCanvas.drawRoundRect(
                            cxPx - halfW, cyPx - textH * 0.65f,
                            cxPx + halfW, cyPx + textH * 0.45f,
                            6f, 6f, idBgPaint
                        )
                        drawContext.canvas.nativeCanvas.drawText(labelTxt, cxPx, cyPx + textH * 0.25f, idPaint)

                        if (isSel) {
                            poly.forEachIndexed { idx, p ->
                                val px = p[0].toFloat() * w
                                val py = p[1].toFloat() * h
                                val r = if (isEditingSelectedCorners) 15f else 11.5f
                                drawCircle(color = ParkingRefTokens.DarkInk, radius = (r + 2f) / zoomScale.coerceAtLeast(1f), center = Offset(px, py))
                                drawCircle(color = ParkingRefTokens.SelectedGold, radius = r / zoomScale.coerceAtLeast(1f), center = Offset(px, py))
                                if (isEditingSelectedCorners) {
                                    drawContext.canvas.nativeCanvas.drawText("${idx + 1}", px, py + numPaint.textSize * 0.34f, numPaint)
                                }
                            }
                        }
                    }

                    // Render in-progress sequential 4-corner quadrilateral for + Create New Bay (animated)
                    if (pending != null && pending.cornersNorm.isNotEmpty()) {
                        val pts = pending.cornersNorm
                        if (pts.size >= 2) {
                            for (i in 0 until pts.size - 1) {
                                val frac = if (i == pts.size - 2) segProgress.value else 1f
                                val sx = pts[i][0].toFloat() * w
                                val sy = pts[i][1].toFloat() * h
                                val ex = sx + (pts[i + 1][0].toFloat() * w - sx) * frac
                                val ey = sy + (pts[i + 1][1].toFloat() * h - sy) * frac
                                drawLine(
                                    color = ParkingRefTokens.SelectedGold,
                                    start = Offset(sx, sy),
                                    end = Offset(ex, ey),
                                    strokeWidth = 3.8f / zoomScale.coerceAtLeast(1f)
                                )
                            }
                        }
                        if (pts.size == 4) {
                            val rFrac = quadReveal.value.coerceIn(0f, 1f)
                            val closeStartX = pts[3][0].toFloat() * w
                            val closeStartY = pts[3][1].toFloat() * h
                            val closeEndX = closeStartX + (pts[0][0].toFloat() * w - closeStartX) * rFrac
                            val closeEndY = closeStartY + (pts[0][1].toFloat() * h - closeStartY) * rFrac
                            drawLine(
                                color = ParkingRefTokens.SelectedGold,
                                start = Offset(closeStartX, closeStartY),
                                end = Offset(closeEndX, closeEndY),
                                strokeWidth = 3.8f / zoomScale.coerceAtLeast(1f)
                            )
                            val quadPath = Path().apply {
                                pts.forEachIndexed { idx, p ->
                                    val px = p[0].toFloat() * w
                                    val py = p[1].toFloat() * h
                                    if (idx == 0) moveTo(px, py) else lineTo(px, py)
                                }
                                close()
                            }
                            drawPath(path = quadPath, color = ParkingRefTokens.SelectedGold.copy(alpha = 0.24f * rFrac))
                            drawPath(path = quadPath, color = ParkingRefTokens.SelectedGold.copy(alpha = rFrac), style = Stroke(width = 3.8f / zoomScale.coerceAtLeast(1f)))

                            val cxPx = (pts.sumOf { it[0] } / 4.0).toFloat() * w
                            val cyPx = (pts.sumOf { it[1] } / 4.0).toFloat() * h
                            val halfW = ((idPaint.measureText(pending.slotCode) * 0.5f) + 8f) * (0.7f + 0.3f * rFrac)
                            val textH = idPaint.textSize
                            idBgPaint.alpha = (200 * rFrac).toInt().coerceIn(0, 255)
                            idPaint.alpha = (255 * rFrac).toInt().coerceIn(0, 255)
                            drawContext.canvas.nativeCanvas.drawRoundRect(
                                cxPx - halfW, cyPx - textH * 0.65f,
                                cxPx + halfW, cyPx + textH * 0.45f,
                                6f, 6f, idBgPaint
                            )
                            drawContext.canvas.nativeCanvas.drawText(pending.slotCode, cxPx, cyPx + textH * 0.25f, idPaint)
                            idBgPaint.alpha = 200
                            idPaint.alpha = 255
                        }
                        pts.forEachIndexed { idx, pt ->
                            val px = pt[0].toFloat() * w
                            val py = pt[1].toFloat() * h
                            val ptScale = if (idx == pts.lastIndex) cornerSpring.value else 1f
                            drawCircle(color = ParkingRefTokens.DarkInk, radius = (16f * ptScale) / zoomScale.coerceAtLeast(1f), center = Offset(px, py))
                            drawCircle(color = ParkingRefTokens.SelectedGold, radius = (13f * ptScale) / zoomScale.coerceAtLeast(1f), center = Offset(px, py))
                            drawContext.canvas.nativeCanvas.drawText("${idx + 1}", px, py + numPaint.textSize * 0.34f, numPaint)
                        }
                    }
                }
            }
        }
    }

    // Pending Bay Confirmation Card (shown when 4 points placed via + Create New Bay)
    if (pending != null && pending.isCompleteQuad) {
        NewMapPendingBayConfirmCard(pending = pending, viewModel = viewModel)
    }

    // Frame Timestamp Scrubber (quick background refinement without leaving canvas)
    if (!state.isPreviewLayoutMode && pending == null) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = ParkingRefTokens.SurfaceCard,
            border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = String.format(Locale.US, "Background Frame: %.1fs / %.1fs", sliderFrameSec, videoDuration),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = ParkingRefTokens.SecondaryText
                    )
                    if (state.isLoadingFrame) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = ParkingRefTokens.PrimaryActionBg)
                    } else {
                        Text(
                            text = "Load Frame",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = ParkingRefTokens.BrightRouteBlue,
                            modifier = Modifier.clickable { viewModel.captureNewMapVideoFrame(sliderFrameSec.toDouble()) }
                        )
                    }
                }
                Slider(
                    value = sliderFrameSec.coerceIn(0f, videoDuration),
                    onValueChange = { sliderFrameSec = it },
                    onValueChangeFinished = { viewModel.captureNewMapVideoFrame(sliderFrameSec.toDouble()) },
                    valueRange = 0f..videoDuration,
                    colors = SliderDefaults.colors(
                        thumbColor = ParkingRefTokens.PrimaryActionBg,
                        activeTrackColor = ParkingRefTokens.PrimaryActionBg,
                        inactiveTrackColor = ParkingRefTokens.SubtleBorder
                    ),
                    modifier = Modifier.height(28.dp)
                )
            }
        }
    }

    // Horizontal Selector Strip of All Mapped Bays (supports unlimited N bays cleanly)
    val activeBaysList = state.editableBays.filter { it.decision != "REJECTED" }
    if (activeBaysList.isNotEmpty()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            activeBaysList.forEach { bay ->
                val isSel = bay.candidateId == selected?.candidateId
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { viewModel.selectCandidate(bay.candidateId) },
                    shape = RoundedCornerShape(10.dp),
                    color = if (isSel) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SurfaceCard,
                    border = BorderStroke(1.dp, if (isSel) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SubtleBorder)
                ) {
                    Text(
                        text = bay.slotCode,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isSel) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.PrimaryText,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }

    // Selected Bay Inspector (Change ID, Standard/EV/ADA Type, Edit 4 Corners, Delete)
    if (pending == null && selected != null && selected.decision != "REJECTED") {
        NewMapSelectedBayInspector(
            bay = selected,
            isEditingCorners = isEditingSelectedCorners,
            onToggleEditCorners = onToggleEditSelectedCorners,
            viewModel = viewModel
        )
    }

    // Save Draft & Submit Map Actions
    val activeCount = activeBaysList.size
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WorkflowActionButton(
            label = "Save Draft",
            enabled = !state.isSubmittingWorkflow && activeCount > 0,
            isPrimary = false,
            onClick = { viewModel.saveNewMapDraft() },
            modifier = Modifier.weight(1f)
        )
        WorkflowActionButton(
            label = if (state.isSubmittingWorkflow) "Submitting..." else "Submit Map ($activeCount)",
            enabled = !state.isSubmittingWorkflow && activeCount > 0,
            isPrimary = true,
            onClick = { viewModel.submitNewMap() },
            modifier = Modifier.weight(1.35f)
        )
    }

    // Post-Submit Actions: Open BayMap & Start Monitoring
    if (state.newMapSubmittedSuccess && state.savedDraft != null) {
        val draft = state.savedDraft
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = ParkingRefTokens.AvailableFill,
            border = BorderStroke(1.2.dp, ParkingRefTokens.AvailableGreen)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.CheckCircle, null, tint = ParkingRefTokens.AvailableGreen, modifier = Modifier.size(19.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Map Submitted · ${draft.mapName ?: draft.mapId ?: draft.draftId}",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = ParkingRefTokens.PrimaryText
                        )
                        Text(
                            text = "${draft.approvedBays.size} bays · v${draft.mappingVersion} · ${vidW}×${vidH} · Reopen anytime from Dashboard",
                            fontSize = 11.5.sp,
                            color = ParkingRefTokens.SecondaryText
                        )
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(role = Role.Button) { viewModel.openNewMapBayMap() },
                        shape = RoundedCornerShape(10.dp),
                        color = ParkingRefTokens.SurfaceCard,
                        border = BorderStroke(1.dp, ParkingRefTokens.PrimaryActionBg)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "Open BayMap",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = ParkingRefTokens.PrimaryText
                            )
                        }
                    }
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(role = Role.Button) { viewModel.startNewMapMonitoring() },
                        shape = RoundedCornerShape(10.dp),
                        color = ParkingRefTokens.PrimaryActionBg
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "Start Monitoring",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = ParkingRefTokens.PrimaryActionFg
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NewMapPendingBayConfirmCard(
    pending: PendingNewBayDraft,
    viewModel: AdminViewModel
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = ParkingRefTokens.SurfaceCard,
        border = BorderStroke(1.2.dp, ParkingRefTokens.PrimaryActionBg)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = pending.slotCode,
                    onValueChange = { viewModel.updatePendingNewBayMetadata(it, pending.bayType) },
                    label = { Text("Bay ID") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = ParkingRefTokens.PrimaryText,
                        unfocusedTextColor = ParkingRefTokens.PrimaryText,
                        focusedBorderColor = ParkingRefTokens.AccentTeal,
                        unfocusedBorderColor = ParkingRefTokens.SubtleBorder,
                        focusedLabelColor = ParkingRefTokens.AccentTeal
                    ),
                    modifier = Modifier.weight(1f)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("standard" to "Std", "ev" to "EV", "accessible" to "ADA").forEach { (key, lbl) ->
                        val active = pending.bayType == key
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { viewModel.updatePendingNewBayMetadata(pending.slotCode, key) },
                            shape = RoundedCornerShape(8.dp),
                            color = if (active) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SecondaryBg,
                            border = BorderStroke(1.dp, if (active) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SubtleBorder)
                        ) {
                            Text(
                                text = lbl,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (active) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.SecondaryText,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(role = Role.Button) { viewModel.confirmAndSavePendingBay() },
                shape = RoundedCornerShape(10.dp),
                color = ParkingRefTokens.PrimaryActionBg
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "Confirm & Save ${pending.slotCode}",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = ParkingRefTokens.PrimaryActionFg
                    )
                }
            }
        }
    }
}

@Composable
private fun NewMapSelectedBayInspector(
    bay: EditableCandidateBay,
    isEditingCorners: Boolean,
    onToggleEditCorners: () -> Unit,
    viewModel: AdminViewModel
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = ParkingRefTokens.SurfaceCard,
        border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Selected: ${bay.slotCode}",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = ParkingRefTokens.PrimaryText,
                    modifier = Modifier.weight(1f)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (isEditingCorners) "Done Corners" else "Edit 4 Corners",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ParkingRefTokens.AccentTeal,
                        modifier = Modifier.clickable(onClick = onToggleEditCorners)
                    )
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Delete Selected Bay",
                        tint = ParkingRefTokens.OccupiedRed,
                        modifier = Modifier
                            .size(20.dp)
                            .clickable { viewModel.deleteBay(bay.candidateId) }
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = bay.slotCode,
                    onValueChange = { viewModel.updateCandidateMetadata(bay.candidateId, it, bay.bayType) },
                    label = { Text("Bay ID") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = ParkingRefTokens.PrimaryText,
                        unfocusedTextColor = ParkingRefTokens.PrimaryText,
                        focusedBorderColor = ParkingRefTokens.AccentTeal,
                        unfocusedBorderColor = ParkingRefTokens.SubtleBorder,
                        focusedLabelColor = ParkingRefTokens.AccentTeal
                    ),
                    modifier = Modifier.weight(1f)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("standard" to "Std", "ev" to "EV", "accessible" to "ADA").forEach { (key, lbl) ->
                        val active = bay.bayType == key
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { viewModel.updateCandidateMetadata(bay.candidateId, bay.slotCode, key) },
                            shape = RoundedCornerShape(8.dp),
                            color = if (active) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SecondaryBg,
                            border = BorderStroke(1.dp, if (active) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SubtleBorder)
                        ) {
                            Text(
                                text = lbl,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (active) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.SecondaryText,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }

            val coordsSummary = bay.editedPolygonNorm.joinToString("  ") { pt ->
                String.format(Locale.US, "(%.2f, %.2f)", pt.getOrElse(0) { 0.0 }, pt.getOrElse(1) { 0.0 })
            }
            Text(
                text = "Corners: $coordsSummary",
                style = TabularNumberStyle.copy(fontSize = 10.5.sp, color = ParkingRefTokens.SecondaryText),
                maxLines = 2
            )
        }
    }
}
