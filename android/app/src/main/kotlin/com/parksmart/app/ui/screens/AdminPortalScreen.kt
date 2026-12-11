package com.parksmart.app.ui.screens

import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.graphics.graphicsLayer
import com.parksmart.app.ui.theme.BayPilotOccupancyRing
import com.parksmart.app.ui.theme.BayPilotScanningOverlay
import com.parksmart.app.ui.theme.ParkSmartMotion
import com.parksmart.app.ui.theme.bayPilotAdminTabTransform
import com.parksmart.app.ui.theme.bayPilotDialogReveal
import com.parksmart.app.ui.theme.bayPilotPressDepth
import com.parksmart.app.ui.theme.bayPilotStaggerEntrance
import com.parksmart.app.ui.theme.rememberAnimatedIntCount
import com.parksmart.app.ui.theme.rememberLifecycleActive
import com.parksmart.app.ui.theme.rememberReducedMotionEnabled
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.parksmart.app.data.model.SlotState
import com.parksmart.app.data.remote.dto.AdminAuditLogDto
import com.parksmart.app.data.remote.dto.AdminCameraDto
import com.parksmart.app.data.remote.dto.AdminFloorDto
import com.parksmart.app.data.remote.dto.AdminMallDto
import com.parksmart.app.data.remote.dto.AdminSlotDto
import com.parksmart.app.data.remote.dto.ManualVehicleTrackDto
import com.parksmart.app.data.remote.dto.SpaceDiscoveryJobDto
import com.parksmart.app.ui.components.FacilityLayoutBayItem
import com.parksmart.app.ui.components.PreservedPolygonBayMap
import com.parksmart.app.ui.components.StructuredFacilityLayoutMap
import com.parksmart.app.ui.components.VehicleOverlayLabelRequest
import com.parksmart.app.ui.components.VideoSeekSynchronizer
import com.parksmart.app.ui.components.computeVehicleOverlayPlacements
import com.parksmart.app.ui.theme.DisabledSurface
import com.parksmart.app.ui.theme.DisabledText
import com.parksmart.app.ui.components.performAccurateSeek
import com.parksmart.app.ui.components.primePausedVideoSurface
import com.parksmart.app.ui.theme.ParkingRefTokens
import com.parksmart.app.ui.theme.TabularNumberStyle
import com.parksmart.app.ui.viewmodel.AdminPortalUiState
import com.parksmart.app.ui.viewmodel.AdminViewModel
import com.parksmart.app.ui.viewmodel.AdminWorkspaceTab
import com.parksmart.app.ui.viewmodel.EditableCandidateBay
import com.parksmart.app.ui.viewmodel.ViewModelFactory
import com.parksmart.app.ui.viewmodel.extractReplayTransitions
import com.parksmart.app.ui.viewmodel.findNearestReplaySnapshot
import com.parksmart.app.ui.viewmodel.reconstructMonitorBayItems
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun AdminPortalScreen(
    adminEmail: String,
    adminName: String,
    onRevalidateRole: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: AdminViewModel = viewModel(factory = ViewModelFactory.getInstance(LocalContext.current))
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.initialize()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ParkingRefTokens.CanvasBg)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // 1. Admin Role Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(ParkingRefTokens.PrimaryActionBg),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.AdminPanelSettings,
                        contentDescription = null,
                        tint = ParkingRefTokens.PrimaryActionFg,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "BayPilot Operator",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = ParkingRefTokens.PrimaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "$adminName · $adminEmail",
                        fontSize = 11.5.sp,
                        color = ParkingRefTokens.SecondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(onClick = onRevalidateRole, modifier = Modifier.size(38.dp)) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Re-verify Admin Session",
                        tint = ParkingRefTokens.SecondaryText,
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(onClick = onSignOut, modifier = Modifier.size(38.dp)) {
                    Icon(
                        imageVector = Icons.Default.PowerSettingsNew,
                        contentDescription = "Sign Out",
                        tint = ParkingRefTokens.OccupiedRed,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }

        // 2. Tab Navigation Strip (animated high-contrast B&W pills)
        val reducedMotionTabs = rememberReducedMotionEnabled()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AdminWorkspaceTab.entries.forEach { tab ->
                val selected = state.activeTab == tab
                val tabInteraction = remember { MutableInteractionSource() }
                val tabBg by animateColorAsState(
                    targetValue = if (selected) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SurfaceCard,
                    animationSpec = tween(220),
                    label = "AdminTabBg_${tab.name}"
                )
                val tabBorder by animateColorAsState(
                    targetValue = if (selected) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SubtleBorder,
                    animationSpec = tween(220),
                    label = "AdminTabBorder_${tab.name}"
                )
                val tabFg by animateColorAsState(
                    targetValue = if (selected) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.SecondaryText,
                    animationSpec = tween(220),
                    label = "AdminTabFg_${tab.name}"
                )
                val tabScale by animateFloatAsState(
                    targetValue = if (!reducedMotionTabs && selected) 1.04f else 1f,
                    animationSpec = ParkSmartMotion.CornerPopSpring,
                    label = "AdminTabScale_${tab.name}"
                )
                Surface(
                    modifier = Modifier
                        .graphicsLayer {
                            scaleX = tabScale
                            scaleY = tabScale
                        }
                        .bayPilotPressDepth(tabInteraction, pressedScale = 0.93f)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = tabInteraction,
                            indication = null,
                            role = Role.Tab
                        ) { viewModel.selectTab(tab) },
                    shape = CircleShape,
                    color = tabBg,
                    border = BorderStroke(1.dp, tabBorder)
                ) {
                    Text(
                        text = tab.label,
                        fontSize = 12.5.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = tabFg,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }
        }

        // 3. Inline Feedback Banners
        state.errorMessage?.let { err ->
            AdminBanner(text = err, isError = true, onDismiss = { viewModel.dismissBanner() })
        }
        state.statusBannerMessage?.let { msg ->
            AdminBanner(text = msg, isError = false, onDismiss = { viewModel.dismissBanner() })
        }

        // 4. Tab Content Body with Direction-Aware & Zoom-Expand Spatial Transitions
        AnimatedContent(
            targetState = state.activeTab,
            transitionSpec = {
                bayPilotAdminTabTransform(
                    fromOrdinal = initialState.ordinal,
                    toOrdinal = targetState.ordinal,
                    reducedMotion = reducedMotionTabs
                )
            },
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            label = "AdminWorkspaceTabTransition"
        ) { currentTab ->
            when (currentTab) {
                AdminWorkspaceTab.AI_SETUP -> AdminAiSetupTab(state = state, viewModel = viewModel)
                AdminWorkspaceTab.NEW_MAP -> AdminNewMapTab(state = state, viewModel = viewModel)
                AdminWorkspaceTab.REVIEW_PUBLISH -> AdminReviewPublishTab(state = state, viewModel = viewModel)
                AdminWorkspaceTab.PARKING_LAYOUT -> AdminVisualParkingLayoutTab(state = state, viewModel = viewModel)
                AdminWorkspaceTab.REPLAY -> AdminHistoricalReplayTab(state = state, viewModel = viewModel)
                AdminWorkspaceTab.INVENTORY -> AdminInventoryTab(state = state, viewModel = viewModel)
            }
        }
    }
}

@Composable
private fun AdminAiSetupTab(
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Facility & Floor Selection Card
        AdminFacilityFloorSelector(
            malls = state.malls,
            floors = state.floors,
            selectedMallId = state.selectedMallId,
            selectedFloorId = state.selectedFloorId,
            onSelectMall = { viewModel.selectMall(it) },
            onSelectFloor = { viewModel.selectFloor(it) }
        )

        // Live Floor Inventory Midnight Graphite Hero Analytics Card (Count-Up + Occupancy Ring)
        val totalFloorSlots = state.floorSlots.size
        val availFloorSlots = state.floorSlots.count { it.physicalStatus.equals("AVAILABLE", true) }
        val occFloorSlots = state.floorSlots.count { it.physicalStatus.equals("OCCUPIED", true) }
        val unknFloorSlots = state.floorSlots.count {
            !it.physicalStatus.equals("AVAILABLE", true) && !it.physicalStatus.equals("OCCUPIED", true)
        }
        val animTotal = rememberAnimatedIntCount(totalFloorSlots, label = "AdminTotalKpi")
        val animAvail = rememberAnimatedIntCount(availFloorSlots, label = "AdminAvailKpi")
        val animOcc = rememberAnimatedIntCount(occFloorSlots, label = "AdminOccKpi")
        val animUnk = rememberAnimatedIntCount(unknFloorSlots, label = "AdminUnkKpi")

        Surface(
            modifier = Modifier
                .bayPilotStaggerEntrance(index = 0)
                .fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = ParkingRefTokens.MidnightGraphiteBg,
            border = BorderStroke(1.dp, ParkingRefTokens.AccentTeal.copy(alpha = 0.28f))
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "FACILITY COMMAND",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = ParkingRefTokens.SoftTeal,
                            letterSpacing = 0.9.sp
                        )
                        Text(
                            text = "Live Bay Telemetry",
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                    Surface(
                        shape = CircleShape,
                        color = ParkingRefTokens.AccentTeal.copy(alpha = 0.20f),
                        border = BorderStroke(1.dp, ParkingRefTokens.AccentTeal.copy(alpha = 0.55f))
                    ) {
                        Text(
                            text = if (totalFloorSlots > 0) "${(occFloorSlots * 100 / totalFloorSlots)}% USED" else "READY",
                            style = TabularNumberStyle.copy(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = ParkingRefTokens.SoftTeal
                            ),
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = ParkingRefTokens.GraphiteSurface,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))
                    ) {
                        Box(modifier = Modifier.padding(8.dp), contentAlignment = Alignment.Center) {
                            BayPilotOccupancyRing(
                                occupied = occFloorSlots,
                                available = availFloorSlots,
                                total = totalFloorSlots.coerceAtLeast(1),
                                size = 44.dp,
                                strokeWidth = 4.5.dp
                            )
                        }
                    }
                    listOf(
                        Triple("Total", animTotal.toString(), Color.White),
                        Triple("Avail", animAvail.toString(), ParkingRefTokens.AvailableGreen),
                        Triple("Occup", animOcc.toString(), ParkingRefTokens.OccupiedRed),
                        Triple("Other", animUnk.toString(), ParkingRefTokens.UnknownAmber)
                    ).forEach { (lbl, num, accent) ->
                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            color = ParkingRefTokens.GraphiteSurface,
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))
                        ) {
                            Column(
                                modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = num,
                                    style = TabularNumberStyle.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = accent)
                                )
                                Text(
                                    text = lbl,
                                    fontSize = 10.sp,
                                    color = ParkingRefTokens.SoftTeal.copy(alpha = 0.78f)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Dedicated Separate "New Map" Manual Multi-Bay Workflow Card
        Box(modifier = Modifier.bayPilotStaggerEntrance(index = 1)) {
            DashboardNewMapCard(
                onOpenNewMap = { viewModel.openNewMapWorkspace(startFresh = true) }
            )
        }

        // Video Upload Card (Upload -> Map Bays Manually, or optional AI Auto-Discover) with Scanning Border
        Box(
            modifier = Modifier
                .bayPilotStaggerEntrance(index = 2)
                .fillMaxWidth()
        ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = ParkingRefTokens.SurfaceCard,
            border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Parking Video & Bay Mapping",
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = ParkingRefTokens.PrimaryText
                )
                Text(
                    text = "Upload a parking video (.mp4, .mov, .m4v, .avi, .mkv), map parking bays accurately over any video frame, then monitor video + live BayMap simultaneously.",
                    fontSize = 12.sp,
                    color = ParkingRefTokens.SecondaryText
                )

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { videoPickerLauncher.launch(arrayOf("video/*")) },
                    shape = RoundedCornerShape(10.dp),
                    color = ParkingRefTokens.SecondaryBg,
                    border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.VideoFile,
                            contentDescription = null,
                            tint = ParkingRefTokens.PrimaryText,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (state.localVideo == null) "Select Parking Video from Device" else "Change Selected Video",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ParkingRefTokens.PrimaryText
                        )
                    }
                }

                // Selected Video Metadata Preview
                state.localVideo?.let { vid ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = ParkingRefTokens.CanvasBg,
                        border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (vid.thumbnail != null) {
                                Image(
                                    bitmap = vid.thumbnail.asImageBitmap(),
                                    contentDescription = "Selected Video Thumbnail",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(width = 80.dp, height = 54.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = vid.displayName,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = ParkingRefTokens.PrimaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val mb = vid.sizeBytes / (1024.0 * 1024.0)
                                val durSec = vid.durationMs / 1000.0
                                val fpsPart = if (vid.fps > 0.5) String.format(Locale.US, " · %.1f fps", vid.fps) else ""
                                val rotPart = if (vid.rotationDegrees != 0) " · Rot ${vid.rotationDegrees}°" else ""
                                Text(
                                    text = String.format(
                                        Locale.US,
                                        "%.1fs · %dx%d · %.2f MB%s%s",
                                        durSec,
                                        vid.width,
                                        vid.height,
                                        mb,
                                        fpsPart,
                                        rotPart
                                    ),
                                    fontSize = 11.5.sp,
                                    color = ParkingRefTokens.SecondaryText
                                )
                                vid.mimeType?.takeIf { it.isNotBlank() }?.let { mt ->
                                    Text(
                                        text = "Container/Codec: $mt",
                                        fontSize = 10.5.sp,
                                        color = ParkingRefTokens.MutedText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                // Upload & Analysis Progress
                if (state.isUploading || state.isPollingJob) {
                    val pct = if (state.isUploading) state.uploadProgress else (state.currentJob?.progressPct ?: 0) / 100f
                    val stageTag = state.currentJob?.lifecycleStage ?: state.currentJob?.status ?: "PROCESSING"
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LinearProgressIndicator(
                            progress = { pct.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(CircleShape),
                            color = ParkingRefTokens.BrightRouteBlue,
                            trackColor = ParkingRefTokens.ElevatedControl
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (state.isUploading) "Chunked Upload (${(pct * 100).toInt()}%)..." else "$stageTag: ${state.currentJob?.stageLabel ?: "Processing"}",
                                fontSize = 12.sp,
                                color = ParkingRefTokens.SecondaryText,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "Cancel",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ParkingRefTokens.OccupiedRed,
                                modifier = Modifier.clickable {
                                    if (state.isUploading) viewModel.cancelActiveUpload() else viewModel.cancelCurrentDiscoveryJob()
                                }
                            )
                        }
                    }
                }

                // Current Job Suitability / Retry Controls
                state.currentJob?.let { curJob ->
                    val suit = curJob.suitability
                    if (suit != null && (suit.qualityFlags.isNotEmpty() || curJob.requiresAdminAssistedMapping)) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = ParkingRefTokens.UnknownFill,
                            border = BorderStroke(1.dp, ParkingRefTokens.UnknownAmber.copy(alpha = 0.7f))
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "Video Quality: ${suit.motionClassification} · Flags: ${suit.qualityFlags.joinToString(", ").ifBlank { "ASSISTED_MAPPING" }}",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = ParkingRefTokens.UnknownAmber
                                )
                                (suit.limitations + suit.recommendations).take(3).forEach { line ->
                                    Text(
                                        text = "• $line",
                                        fontSize = 11.sp,
                                        color = ParkingRefTokens.SecondaryText
                                    )
                                }
                            }
                        }
                    }
                    if (!state.isPollingJob && curJob.status in listOf("FAILED", "CANCELLED")) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { viewModel.retryCurrentDiscoveryJob() },
                            shape = RoundedCornerShape(10.dp),
                            color = ParkingRefTokens.SurfaceCard,
                            border = BorderStroke(1.dp, ParkingRefTokens.BrightRouteBlue)
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Refresh, null, tint = ParkingRefTokens.BrightRouteBlue, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Retry AI Discovery on Uploaded Video",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = ParkingRefTokens.BrightRouteBlue
                                )
                            }
                        }
                    }
                }

                // Upload & Map Bays (Primary) + Optional AI Auto-Discover
                val canStart = state.localVideo != null && !state.isUploading && !state.isPollingJob
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = canStart, role = Role.Button) { viewModel.uploadVideoForManualMapping() },
                    shape = RoundedCornerShape(12.dp),
                    color = if (canStart) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.ElevatedControl
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.CloudUpload,
                            contentDescription = null,
                            tint = if (canStart) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.MutedText,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Upload Video & Map Bays Manually",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (canStart) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.MutedText
                        )
                    }
                }

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = canStart, role = Role.Button) { viewModel.uploadAndAnalyzeVideo() },
                    shape = RoundedCornerShape(12.dp),
                    color = ParkingRefTokens.SurfaceCard,
                    border = BorderStroke(1.dp, if (canStart) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SubtleBorder)
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Optional: Upload & AI Auto-Discover Bays",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (canStart) ParkingRefTokens.PrimaryText else ParkingRefTokens.MutedText
                        )
                    }
                }

                if (state.currentJob != null) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(role = Role.Button) { viewModel.selectTab(AdminWorkspaceTab.REVIEW_PUBLISH) },
                            shape = RoundedCornerShape(10.dp),
                            color = ParkingRefTokens.SecondaryBg,
                            border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("Map Bays", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ParkingRefTokens.PrimaryText)
                            }
                        }
                        if (state.savedDraft != null || state.replayTimeline != null) {
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(role = Role.Button) { viewModel.selectTab(AdminWorkspaceTab.REPLAY) },
                                shape = RoundedCornerShape(10.dp),
                                color = ParkingRefTokens.PrimaryActionBg
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("Monitor Video + BayMap", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ParkingRefTokens.PrimaryActionFg)
                                }
                            }
                        }
                    }
                }
            }
        }
            BayPilotScanningOverlay(
                active = state.isUploading || state.isPollingJob,
                accentColor = ParkingRefTokens.BrightRouteBlue,
                cornerRadius = 14.dp,
                modifier = Modifier.matchParentSize()
            )
        }

        // Saved Manual Maps (reopen cleanly anytime)
        SavedManualMapsSection(
            jobs = state.discoveryJobs,
            onReopen = { viewModel.openExistingJob(it) }
        )

        // Previous Discovery Jobs History
        if (state.discoveryJobs.isNotEmpty()) {
            Text(
                text = "Recent Discovery Jobs",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = ParkingRefTokens.PrimaryText
            )
            state.discoveryJobs.take(6).forEach { job ->
                DiscoveryJobHistoryRow(job = job, onOpen = { viewModel.openExistingJob(job) })
            }
        }
    }
}

@Composable
private fun AdminReviewPublishTab(
    state: AdminPortalUiState,
    viewModel: AdminViewModel
) {
    val job = state.currentJob
    if (job == null) {
        Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(
                text = "Upload and analyze a parking video in AI Setup first to review candidate bay polygons.",
                fontSize = 14.sp,
                color = ParkingRefTokens.SecondaryText
            )
        }
        return
    }

    val selected = state.selectedCandidate
    val bmp = state.representativeBitmap
    val vidW = job.video?.width?.takeIf { it > 0 } ?: 16
    val vidH = job.video?.height?.takeIf { it > 0 } ?: 9
    val aspect = vidW.toFloat() / vidH.toFloat()
    val videoDuration = (job.video?.durationSeconds ?: 0.0).toFloat().coerceAtLeast(1f)

    var zoomScale by remember(job.jobId) { mutableFloatStateOf(1f) }
    var panOffset by remember(job.jobId) { mutableStateOf(Offset.Zero) }
    var sliderFrameSec by remember(job.jobId, state.representativeTimestampSec) {
        mutableFloatStateOf(state.representativeTimestampSec.toFloat())
    }

    val currentZoom by rememberUpdatedState(zoomScale)
    val currentPan by rememberUpdatedState(panOffset)
    val currentSelected by rememberUpdatedState(selected)
    val currentBays by rememberUpdatedState(state.editableBays)
    val isPreview by rememberUpdatedState(state.isPreviewLayoutMode)
    val isDrawMode by rememberUpdatedState(state.isDrawBayMode)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Publication Lifecycle Badge & Accept All
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Stage: ${state.publicationStatus}",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = when (state.publicationStatus) {
                        "PUBLISHED" -> ParkingRefTokens.AvailableGreen
                        "APPROVED" -> ParkingRefTokens.BrightRouteBlue
                        else -> ParkingRefTokens.UnknownAmber
                    }
                )
                val approvedCount = state.editableBays.count {
                    it.decision in listOf("ACCEPTED", "CORRECTED_AND_ACCEPTED", "MANUAL_ADDED")
                }
                Text(
                    text = "$approvedCount/${state.editableBays.size} bays active · v${state.savedDraft?.mappingVersion ?: 1} · Ref ${String.format(Locale.US, "%.1fs", state.representativeTimestampSec)}",
                    fontSize = 11.5.sp,
                    color = ParkingRefTokens.SecondaryText
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { viewModel.openReviewParkingLayout() },
                    shape = RoundedCornerShape(8.dp),
                    color = ParkingRefTokens.SurfaceCard,
                    border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
                ) {
                    Text(
                        text = "BayMap Preview",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ParkingRefTokens.PrimaryText,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                    )
                }
                if (state.editableBays.isNotEmpty()) {
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { viewModel.acceptAllProposedBays() },
                        shape = RoundedCornerShape(8.dp),
                        color = ParkingRefTokens.SurfaceCard,
                        border = BorderStroke(1.dp, ParkingRefTokens.AvailableGreen.copy(alpha = 0.7f))
                    ) {
                        Text(
                            text = "Accept All",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ParkingRefTokens.AvailableGreen,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }

        // Local Geometry / Overlap Warning Banner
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

        // Assisted / Manual Drawing Guidance Banner
        if (state.isDrawBayMode) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = ParkingRefTokens.SecondaryBg,
                border = BorderStroke(1.dp, ParkingRefTokens.PrimaryActionBg)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Draw 4-Corner Bay: tap corners on the video frame (${state.drawCornersInProgress.size}/4 placed).",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ParkingRefTokens.PrimaryText,
                        modifier = Modifier.weight(1f)
                    )
                    if (state.drawCornersInProgress.isNotEmpty()) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Clear",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = ParkingRefTokens.OccupiedRed,
                            modifier = Modifier.clickable { viewModel.clearDrawCorners() }
                        )
                    }
                }
            }
        } else if (job.requiresAdminAssistedMapping || state.editableBays.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = ParkingRefTokens.UnknownFill,
                border = BorderStroke(1.dp, ParkingRefTokens.UnknownAmber.copy(alpha = 0.7f))
            ) {
                Text(
                    text = "Tap 'Draw 4-Corner' or '+ Quick Bay' over a clean video frame to outline parking stalls accurately.",
                    fontSize = 11.5.sp,
                    color = ParkingRefTokens.UnknownAmber,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        // Canvas Mapping Toolbar: Draw 4-Corner, + Quick Bay, Undo/Redo, Rotate, Zoom, Preview
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ToolbarChip(
                label = if (state.isDrawBayMode) "Draw (${state.drawCornersInProgress.size}/4)" else "Draw 4-Corner",
                enabled = !state.isPreviewLayoutMode,
                highlighted = state.isDrawBayMode,
                onClick = { viewModel.toggleDrawBayMode() }
            )
            ToolbarChip(
                label = "+ Quick Bay",
                enabled = !state.isPreviewLayoutMode,
                highlighted = false,
                onClick = { viewModel.addManualBay() }
            )
            ToolbarChip(
                label = "Undo",
                enabled = state.canUndo,
                highlighted = false,
                onClick = { viewModel.undoBayEdit() }
            )
            ToolbarChip(
                label = "Redo",
                enabled = state.canRedo,
                highlighted = false,
                onClick = { viewModel.redoBayEdit() }
            )
            if (selected != null && !state.isDrawBayMode) {
                ToolbarChip(
                    label = "-15°",
                    enabled = true,
                    highlighted = false,
                    onClick = { viewModel.rotateSelectedBay(selected.candidateId, -15.0) }
                )
                ToolbarChip(
                    label = "+15°",
                    enabled = true,
                    highlighted = false,
                    onClick = { viewModel.rotateSelectedBay(selected.candidateId, 15.0) }
                )
            }
            ToolbarChip(
                label = "-",
                enabled = zoomScale > 1.05f,
                highlighted = false,
                onClick = {
                    val next = (zoomScale - 0.5f).coerceAtLeast(1f)
                    zoomScale = next
                    if (next <= 1.01f) panOffset = Offset.Zero
                }
            )
            ToolbarChip(
                label = String.format(Locale.US, "%.1fx+", zoomScale),
                enabled = zoomScale < 3.4f,
                highlighted = zoomScale > 1.05f,
                onClick = { zoomScale = (zoomScale + 0.5f).coerceAtMost(3.5f) }
            )
            if (zoomScale > 1.05f) {
                ToolbarChip(
                    label = "Reset",
                    enabled = true,
                    highlighted = false,
                    onClick = { zoomScale = 1f; panOffset = Offset.Zero }
                )
            }
            ToolbarChip(
                label = if (state.isPreviewLayoutMode) "Edit" else "Preview",
                enabled = true,
                highlighted = state.isPreviewLayoutMode,
                onClick = { viewModel.togglePreviewLayoutMode() }
            )
        }

        // Interactive Zoomable & Pannable Polygon Editor over Reference Video Frame
        var draggingCornerIdx by remember(job.jobId) { mutableIntStateOf(-1) }
        var isPanningCanvas by remember(job.jobId) { mutableStateOf(false) }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspect.coerceIn(0.45f, 2.50f))
                .clip(RoundedCornerShape(12.dp))
                .background(ParkingRefTokens.BayMapCanvasBg)
                .border(1.dp, ParkingRefTokens.SubtleBorder, RoundedCornerShape(12.dp))
                .pointerInput(job.jobId) {
                    detectTapGestures { offset ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val nx = (((offset.x - w / 2f - currentPan.x) / (w * currentZoom)) + 0.5f).toDouble()
                        val ny = (((offset.y - h / 2f - currentPan.y) / (h * currentZoom)) + 0.5f).toDouble()
                        if (isDrawMode && !isPreview) {
                            viewModel.addDrawBayCorner(nx, ny)
                        } else {
                            val hit = currentBays.firstOrNull { bay ->
                                pointInsidePoly(nx, ny, bay.editedPolygonNorm)
                            }
                            if (hit != null) {
                                viewModel.selectCandidate(hit.candidateId)
                            }
                        }
                    }
                }
                .pointerInput(job.jobId) {
                    detectDragGestures(
                        onDragStart = { startOffset ->
                            draggingCornerIdx = -1
                            isPanningCanvas = false
                            val cur = currentSelected
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            if (cur != null && !isPreview) {
                                var bestIdx = -1
                                var bestDist = Float.MAX_VALUE
                                cur.editedPolygonNorm.forEachIndexed { idx, pt ->
                                    val sx = (pt[0].toFloat() - 0.5f) * w * currentZoom + w / 2f + currentPan.x
                                    val sy = (pt[1].toFloat() - 0.5f) * h * currentZoom + h / 2f + currentPan.y
                                    val d = kotlin.math.hypot(sx - startOffset.x, sy - startOffset.y)
                                    if (d < 58f && d < bestDist) {
                                        bestDist = d
                                        bestIdx = idx
                                    }
                                }
                                if (bestIdx >= 0) {
                                    draggingCornerIdx = bestIdx
                                    viewModel.beginCornerEdit()
                                    return@detectDragGestures
                                }
                            }
                            if (currentZoom > 1.02f) {
                                isPanningCanvas = true
                            }
                        },
                        onDragEnd = {
                            draggingCornerIdx = -1
                            isPanningCanvas = false
                        },
                        onDragCancel = {
                            draggingCornerIdx = -1
                            isPanningCanvas = false
                        },
                        onDrag = { change, dragAmount ->
                            val cur = currentSelected
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            if (cur != null && draggingCornerIdx in cur.editedPolygonNorm.indices && !isPreview) {
                                change.consume()
                                val nx = (((change.position.x - w / 2f - currentPan.x) / (w * currentZoom)) + 0.5f).toDouble()
                                val ny = (((change.position.y - h / 2f - currentPan.y) / (h * currentZoom)) + 0.5f).toDouble()
                                viewModel.updateCandidateCorner(cur.candidateId, draggingCornerIdx, nx, ny)
                            } else if (isPanningCanvas && currentZoom > 1.02f) {
                                change.consume()
                                val maxPanX = (w * (currentZoom - 1f)) / 2f
                                val maxPanY = (h * (currentZoom - 1f)) / 2f
                                panOffset = Offset(
                                    x = (currentPan.x + dragAmount.x).coerceIn(-maxPanX, maxPanX),
                                    y = (currentPan.y + dragAmount.y).coerceIn(-maxPanY, maxPanY)
                                )
                            }
                        }
                    )
                }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = zoomScale
                        scaleY = zoomScale
                        translationX = panOffset.x
                        translationY = panOffset.y
                    }
            ) {
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Representative Frame",
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val idPaint = android.graphics.Paint().apply {
                        color = android.graphics.Color.WHITE
                        textSize = (22f / zoomScale.coerceAtLeast(1f)).coerceIn(13f, 24f)
                        isFakeBoldText = true
                        isAntiAlias = true
                        textAlign = android.graphics.Paint.Align.CENTER
                    }
                    val idBgPaint = android.graphics.Paint().apply {
                        color = android.graphics.Color.argb(195, 17, 17, 17)
                        style = android.graphics.Paint.Style.FILL
                    }

                    state.editableBays.forEach { bay ->
                        val poly = bay.editedPolygonNorm
                        if (poly.size >= 3) {
                            if (state.isPreviewLayoutMode && bay.decision == "REJECTED") return@forEach
                            val isSel = !state.isPreviewLayoutMode && bay.candidateId == selected?.candidateId
                            val strokeColor = when {
                                state.isPreviewLayoutMode -> ParkingRefTokens.AvailableGreen
                                isSel -> ParkingRefTokens.SelectedGold
                                bay.decision == "MANUAL_ADDED" -> ParkingRefTokens.SelectedGold
                                bay.decision == "CORRECTED_AND_ACCEPTED" -> Color.White
                                bay.decision == "ACCEPTED" -> ParkingRefTokens.AvailableGreen
                                bay.decision == "REJECTED" -> ParkingRefTokens.OccupiedRed
                                else -> ParkingRefTokens.UnknownAmber
                            }
                            val path = Path().apply {
                                poly.forEachIndexed { idx, p ->
                                    val x = p[0].toFloat() * w
                                    val y = p[1].toFloat() * h
                                    if (idx == 0) moveTo(x, y) else lineTo(x, y)
                                }
                                close()
                            }
                            drawPath(
                                path = path,
                                color = strokeColor.copy(alpha = if (state.isPreviewLayoutMode) 0.30f else if (isSel) 0.25f else 0.14f)
                            )
                            drawPath(
                                path = path,
                                color = strokeColor,
                                style = Stroke(width = (if (isSel) 4.2f else 2.4f) / zoomScale.coerceAtLeast(1f))
                            )
                            // Render Bay ID label directly over mapped polygon on the video frame
                            if (bay.decision != "REJECTED") {
                                val cxPx = (poly.sumOf { it[0] } / poly.size).toFloat() * w
                                val cyPx = (poly.sumOf { it[1] } / poly.size).toFloat() * h
                                val halfW = (idPaint.measureText(bay.slotCode) * 0.5f) + 8f
                                val textH = idPaint.textSize
                                drawContext.canvas.nativeCanvas.drawRoundRect(
                                    cxPx - halfW,
                                    cyPx - textH * 0.65f,
                                    cxPx + halfW,
                                    cyPx + textH * 0.45f,
                                    6f,
                                    6f,
                                    idBgPaint
                                )
                                drawContext.canvas.nativeCanvas.drawText(
                                    bay.slotCode,
                                    cxPx,
                                    cyPx + textH * 0.25f,
                                    idPaint
                                )
                            }
                            if (isSel) {
                                poly.forEach { p ->
                                    val cx = p[0].toFloat() * w
                                    val cy = p[1].toFloat() * h
                                    drawCircle(
                                        color = ParkingRefTokens.DarkInk,
                                        radius = 12f / zoomScale.coerceAtLeast(1f),
                                        center = Offset(cx, cy)
                                    )
                                    drawCircle(
                                        color = ParkingRefTokens.SelectedGold,
                                        radius = 9f / zoomScale.coerceAtLeast(1f),
                                        center = Offset(cx, cy)
                                    )
                                }
                            }
                        }
                    }

                    // Render in-progress 4-corner manual drawing overlay
                    val activeDraw = state.drawCornersInProgress
                    if (activeDraw.isNotEmpty()) {
                        for (i in 0 until activeDraw.size - 1) {
                            drawLine(
                                color = ParkingRefTokens.SelectedGold,
                                start = Offset(activeDraw[i][0].toFloat() * w, activeDraw[i][1].toFloat() * h),
                                end = Offset(activeDraw[i + 1][0].toFloat() * w, activeDraw[i + 1][1].toFloat() * h),
                                strokeWidth = 3.5f / zoomScale.coerceAtLeast(1f)
                            )
                        }
                        activeDraw.forEach { pt ->
                            val px = pt[0].toFloat() * w
                            val py = pt[1].toFloat() * h
                            drawCircle(color = ParkingRefTokens.DarkInk, radius = 12f / zoomScale.coerceAtLeast(1f), center = Offset(px, py))
                            drawCircle(color = ParkingRefTokens.SelectedGold, radius = 8.5f / zoomScale.coerceAtLeast(1f), center = Offset(px, py))
                        }
                    }
                }
            }
        }

        // Video Frame Selector (choose cleaner frame for occlusion/panning inspection)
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
                        text = String.format(Locale.US, "Frame Selector: %.1fs / %.1fs", sliderFrameSec, videoDuration),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = ParkingRefTokens.SecondaryText
                    )
                    if (state.isLoadingFrame) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = ParkingRefTokens.BrightRouteBlue)
                    } else {
                        Text(
                            text = "Load Frame",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ParkingRefTokens.BrightRouteBlue,
                            modifier = Modifier.clickable { viewModel.selectRepresentativeFrameTimestamp(sliderFrameSec.toDouble()) }
                        )
                    }
                }
                Slider(
                    value = sliderFrameSec.coerceIn(0f, videoDuration),
                    onValueChange = { sliderFrameSec = it },
                    onValueChangeFinished = { viewModel.selectRepresentativeFrameTimestamp(sliderFrameSec.toDouble()) },
                    valueRange = 0f..videoDuration,
                    colors = SliderDefaults.colors(
                        thumbColor = ParkingRefTokens.PureWhite,
                        activeTrackColor = ParkingRefTokens.BrightRouteBlue
                    ),
                    modifier = Modifier.height(28.dp)
                )
            }
        }

        // Candidate Selector Chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            state.editableBays.forEach { bay ->
                val isSel = bay.candidateId == selected?.candidateId
                val chipColor = when (bay.decision) {
                    "ACCEPTED" -> ParkingRefTokens.AvailableGreen
                    "CORRECTED_AND_ACCEPTED" -> ParkingRefTokens.BrightRouteBlue
                    "REJECTED" -> ParkingRefTokens.OccupiedRed
                    else -> ParkingRefTokens.UnknownAmber
                }
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { viewModel.selectCandidate(bay.candidateId) },
                    shape = RoundedCornerShape(10.dp),
                    color = if (isSel) ParkingRefTokens.SelectedFill else ParkingRefTokens.SurfaceCard,
                    border = BorderStroke(if (isSel) 1.6.dp else 1.dp, if (isSel) ParkingRefTokens.SelectedGold else chipColor.copy(alpha = 0.55f))
                ) {
                    Text(
                        text = bay.slotCode,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ParkingRefTokens.PrimaryText,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // Selected Candidate Inspector (Bay ID + Type + Decision + Validate Polygon)
        if (selected != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = ParkingRefTokens.SurfaceCard,
                border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Bay ${selected.candidateId} (Score ${String.format(Locale.US, "%.2f", selected.proposalScore)})",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ParkingRefTokens.PrimaryText,
                            modifier = Modifier.weight(1f)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Validate",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ParkingRefTokens.BrightRouteBlue,
                                modifier = Modifier.clickable { viewModel.validateSelectedPolygon() }
                            )
                            Text(
                                text = "Delete",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ParkingRefTokens.OccupiedRed,
                                modifier = Modifier.clickable { viewModel.deleteBay(selected.candidateId) }
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = selected.slotCode,
                            onValueChange = { viewModel.updateCandidateMetadata(selected.candidateId, it, selected.bayType) },
                            label = { Text("Bay Code") },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = ParkingRefTokens.PrimaryText,
                                unfocusedTextColor = ParkingRefTokens.PrimaryText,
                                focusedBorderColor = ParkingRefTokens.BrightRouteBlue,
                                unfocusedBorderColor = ParkingRefTokens.SubtleBorder
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("standard" to "Std", "ev" to "EV", "accessible" to "ADA").forEach { (typeKey, lbl) ->
                                val isType = selected.bayType == typeKey
                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { viewModel.updateCandidateMetadata(selected.candidateId, selected.slotCode, typeKey) },
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (isType) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SecondaryBg,
                                    border = BorderStroke(1.dp, if (isType) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SubtleBorder)
                                ) {
                                    Text(
                                        text = lbl,
                                        fontSize = 12.sp,
                                        fontWeight = if (isType) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isType) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.SecondaryText,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Orientation & Initial Status Controls
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Angle ${selected.angleDeg.toInt()}° · Initial:",
                            fontSize = 11.sp,
                            color = ParkingRefTokens.SecondaryText
                        )
                        listOf("UNKNOWN" to "UNKN", "AVAILABLE" to "AVAIL", "MAINTENANCE" to "MAINT").forEach { (stKey, stLbl) ->
                            val isInit = selected.initialStatus.equals(stKey, true)
                            Surface(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        viewModel.updateCandidateMetadata(
                                            selected.candidateId,
                                            selected.slotCode,
                                            selected.bayType,
                                            initialStatus = stKey
                                        )
                                    },
                                shape = RoundedCornerShape(8.dp),
                                color = if (isInit) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SecondaryBg,
                                border = BorderStroke(1.dp, if (isInit) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SubtleBorder)
                            ) {
                                Text(
                                    text = stLbl,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isInit) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.SecondaryText,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "ACCEPTED" to "Accept",
                            "CORRECTED_AND_ACCEPTED" to "Corrected",
                            "REJECTED" to "Reject"
                        ).forEach { (dec, label) ->
                            val isDec = selected.decision == dec || (dec == "ACCEPTED" && selected.decision == "MANUAL_ADDED")
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { viewModel.updateCandidateDecision(selected.candidateId, dec) },
                                shape = RoundedCornerShape(8.dp),
                                color = if (isDec) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SecondaryBg,
                                border = BorderStroke(1.dp, if (isDec) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SubtleBorder)
                            ) {
                                Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        text = label,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isDec) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.SecondaryText
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        PublicationWorkflowActions(state = state, viewModel = viewModel)
    }
}

@Composable
private fun PublicationWorkflowActions(
    state: AdminPortalUiState,
    viewModel: AdminViewModel
) {
    val activeCount = state.editableBays.count { it.decision != "REJECTED" }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Primary mapping submission action -> auto-opens Combined Video + BayMap Monitor
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(
                    enabled = !state.isSubmittingWorkflow && activeCount > 0,
                    role = Role.Button
                ) { viewModel.submitMappingAndOpenMonitor() },
            shape = RoundedCornerShape(12.dp),
            color = if (!state.isSubmittingWorkflow && activeCount > 0) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.ElevatedControl
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                Text(
                    text = if (state.isSubmittingWorkflow) "Submitting Mapping..." else "Submit Mapping & Open Video + BayMap Monitor ->",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (!state.isSubmittingWorkflow && activeCount > 0) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.MutedText
                )
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WorkflowActionButton(
                label = "Save Draft",
                enabled = !state.isSubmittingWorkflow,
                isPrimary = false,
                onClick = { viewModel.saveDraftLayout() },
                modifier = Modifier.weight(1f)
            )
            WorkflowActionButton(
                label = "2. Approve",
                enabled = !state.isSubmittingWorkflow && state.savedDraft != null,
                isPrimary = state.publicationStatus == "REVIEWED",
                onClick = { viewModel.approveDraftLayout() },
                modifier = Modifier.weight(1f)
            )
            WorkflowActionButton(
                label = "3. Publish Live",
                enabled = !state.isSubmittingWorkflow && state.publicationStatus in listOf("APPROVED", "PUBLISHED"),
                isPrimary = state.publicationStatus == "APPROVED",
                onClick = { viewModel.publishApprovedLayout() },
                modifier = Modifier.weight(1f)
            )
        }

        state.publishResult?.let { pub ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = ParkingRefTokens.AvailableFill,
                border = BorderStroke(1.dp, ParkingRefTokens.AvailableGreen)
            ) {
                Text(
                    text = "Published ${pub.totalPublished} bays to ${pub.mallName} (${pub.floorCode}). Initial bay status: UNKNOWN until camera/operator verifies.",
                    fontSize = 12.sp,
                    color = ParkingRefTokens.PrimaryText,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
    }
}

@Composable
private fun AdminVisualParkingLayoutTab(
    state: AdminPortalUiState,
    viewModel: AdminViewModel
) {
    val job = state.currentJob
    if (job == null && state.editableBays.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(
                text = "Upload and analyze a parking video in AI Setup first, then tap 'Review Parking Layout'.",
                fontSize = 14.sp,
                color = ParkingRefTokens.SecondaryText
            )
        }
        return
    }

    val activeBays = remember(state.editableBays) {
        state.editableBays.filter { it.decision != "REJECTED" && it.editedPolygonNorm.size >= 3 }
    }
    val replaySnap = findNearestReplaySnapshot(state.replayTimeline, state.replayPositionSeconds)
    val draftApprovedByCid = remember(state.savedDraft) {
        state.savedDraft?.approvedBays?.associateBy { it.candidateId }.orEmpty()
    }
    val publishedByCode = remember(state.floorSlots) {
        state.floorSlots.associateBy { it.slotCode.uppercase() }
    }
    var showCameraOverlay by remember { mutableStateOf(false) }

    val layoutItems = remember(activeBays, replaySnap, draftApprovedByCid, publishedByCode, state.isPreviewLayoutMode) {
        activeBays.map { bay ->
            val draftSlotId = draftApprovedByCid[bay.candidateId]?.draftSlotId
            val replayMeta = draftSlotId?.let { replaySnap?.states?.get(it) }
            val replaySpace = draftSlotId?.let { dsid -> replaySnap?.spaces?.firstOrNull { it.draftSlotId == dsid } }
            val publishedSlot = publishedByCode[bay.slotCode.uppercase()]

            // Occupancy source priority: explicit admin correction -> published inventory -> live replay -> static YOLO -> UNKNOWN
            val rawStatus = when {
                state.isPreviewLayoutMode -> "AVAILABLE"
                !bay.statusOverride.isNullOrBlank() -> bay.statusOverride
                publishedSlot != null && !publishedSlot.physicalStatus.equals("UNKNOWN", true) -> publishedSlot.physicalStatus
                replayMeta != null -> replayMeta.occupancyState
                replaySpace != null -> replaySpace.state
                else -> bay.aiOccupancyState
            }
            val slotState = when (rawStatus.uppercase()) {
                "AVAILABLE" -> SlotState.AVAILABLE
                "OCCUPIED" -> SlotState.OCCUPIED
                "RESERVED" -> SlotState.RESERVED
                "MAINTENANCE" -> SlotState.MAINTENANCE
                else -> SlotState.UNKNOWN
            }
            val trackLbl = replayMeta?.associatedTrackLabel
                ?: replayMeta?.associatedTrackId?.let { "T-$it" }
                ?: replaySpace?.vehicleLabel
            val vClass = replayMeta?.associatedVehicleClass ?: bay.detectedVehicleClass
            val vConf = replayMeta?.confidence ?: replaySpace?.confidence ?: bay.detectedVehicleConfidence

            FacilityLayoutBayItem(
                bayKey = bay.candidateId,
                slotCode = bay.slotCode,
                bayType = bay.bayType,
                state = slotState,
                polygonNorm = bay.editedPolygonNorm,
                trackLabel = trackLbl,
                vehicleClass = vClass,
                occupancyConfidence = vConf
            )
        }
    }

    val selectedBay = state.selectedCandidate ?: activeBays.firstOrNull()
    val selectedLayoutItem = selectedBay?.let { sb -> layoutItems.firstOrNull { it.bayKey == sb.candidateId } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Detected Parking Layout",
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = ParkingRefTokens.PrimaryText
                )
                Text(
                    text = "${activeBays.size} detected bays · Stage: ${state.publicationStatus}",
                    fontSize = 11.5.sp,
                    color = ParkingRefTokens.SecondaryText
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ToolbarChip(
                    label = "Facility Map",
                    enabled = true,
                    highlighted = !showCameraOverlay,
                    onClick = { showCameraOverlay = false }
                )
                ToolbarChip(
                    label = "Camera View",
                    enabled = state.representativeBitmap != null,
                    highlighted = showCameraOverlay,
                    onClick = { showCameraOverlay = true }
                )
            }
        }

        // Toolbar: + Add Bay, Undo, Redo, Preview
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ToolbarChip(label = "+ Add Bay", enabled = true, highlighted = false, onClick = { viewModel.addManualBay() })
            ToolbarChip(label = "Undo", enabled = state.canUndo, highlighted = false, onClick = { viewModel.undoBayEdit() })
            ToolbarChip(label = "Redo", enabled = state.canRedo, highlighted = false, onClick = { viewModel.redoBayEdit() })
            ToolbarChip(
                label = if (state.isPreviewLayoutMode) "Exit Preview" else "Preview",
                enabled = true,
                highlighted = state.isPreviewLayoutMode,
                onClick = { viewModel.togglePreviewLayoutMode() }
            )
            ToolbarChip(
                label = "Edit Corners",
                enabled = selectedBay != null,
                highlighted = false,
                onClick = { selectedBay?.let { viewModel.editBayCornersOnFrame(it.candidateId) } }
            )
        }

        if (activeBays.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth().height(220.dp),
                shape = RoundedCornerShape(16.dp),
                color = ParkingRefTokens.SecondaryBg,
                border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
            ) {
                Box(modifier = Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = "No active parking bays yet. Tap '+ Add Bay' or 'Accept All' in Review Bays.",
                        fontSize = 13.sp,
                        color = ParkingRefTokens.SecondaryText
                    )
                }
            }
        } else if (state.isManualGeometryLayout) {
            val vidW = job?.video?.width?.takeIf { it > 0 } ?: 16
            val vidH = job?.video?.height?.takeIf { it > 0 } ?: 9
            val srcAspect = (vidW.toFloat() / vidH.toFloat()).coerceIn(0.45f, 2.50f)
            PreservedPolygonBayMap(
                items = layoutItems,
                sourceAspectRatio = srcAspect,
                selectedBayKey = selectedBay?.candidateId,
                onBayClick = { item -> viewModel.selectCandidate(item.bayKey) },
                backgroundBitmap = if (showCameraOverlay) state.representativeBitmap else null,
                showTrackingBadges = true,
                showBayTypes = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp)
            )
        } else if (showCameraOverlay && state.representativeBitmap != null && job != null) {
            val vidW = job.video?.width?.takeIf { it > 0 } ?: 16
            val vidH = job.video?.height?.takeIf { it > 0 } ?: 9
            val aspect = (vidW.toFloat() / vidH.toFloat()).coerceIn(0.45f, 2.50f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(aspect)
                    .clip(RoundedCornerShape(16.dp))
                    .border(1.dp, ParkingRefTokens.SubtleBorder, RoundedCornerShape(16.dp))
                    .pointerInput(layoutItems) {
                        detectTapGestures { offset ->
                            val nx = (offset.x / size.width).toDouble()
                            val ny = (offset.y / size.height).toDouble()
                            val hit = layoutItems.firstOrNull { item ->
                                val p = item.polygonNorm ?: return@firstOrNull false
                                pointInsidePoly(nx, ny, p)
                            }
                            if (hit != null) viewModel.selectCandidate(hit.bayKey)
                        }
                    }
            ) {
                Image(
                    bitmap = state.representativeBitmap.asImageBitmap(),
                    contentDescription = "Detected Bays Camera Overlay",
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize()
                )
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    layoutItems.forEach { item ->
                        val poly = item.polygonNorm ?: return@forEach
                        if (poly.size < 3) return@forEach
                        val isSel = item.bayKey == selectedBay?.candidateId
                        val stColor = when {
                            isSel -> ParkingRefTokens.SelectedGold
                            item.state == SlotState.AVAILABLE -> ParkingRefTokens.AvailableGreen
                            item.state == SlotState.OCCUPIED -> ParkingRefTokens.OccupiedRed
                            item.state == SlotState.MAINTENANCE -> ParkingRefTokens.MaintenanceGrey
                            else -> ParkingRefTokens.UnknownAmber
                        }
                        val path = Path().apply {
                            poly.forEachIndexed { idx, p ->
                                val x = p[0].toFloat() * w
                                val y = p[1].toFloat() * h
                                if (idx == 0) moveTo(x, y) else lineTo(x, y)
                            }
                            close()
                        }
                        drawPath(path = path, color = stColor.copy(alpha = 0.24f))
                        drawPath(path = path, color = stColor, style = Stroke(width = if (isSel) 4.2f else 2.5f))
                    }
                }
            }
        } else {
            StructuredFacilityLayoutMap(
                items = layoutItems,
                selectedBayKey = selectedBay?.candidateId,
                onBayClick = { item -> viewModel.selectCandidate(item.bayKey) },
                showTrackingBadges = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp)
            )
        }

        // Visual Status Legend
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SummaryPill("Available: ${layoutItems.count { it.state == SlotState.AVAILABLE }}", ParkingRefTokens.AvailableGreen)
            SummaryPill("Occupied: ${layoutItems.count { it.state == SlotState.OCCUPIED }}", ParkingRefTokens.OccupiedRed)
            SummaryPill("Unknown: ${layoutItems.count { it.state == SlotState.UNKNOWN }}", ParkingRefTokens.UnknownAmber)
            val maintCnt = layoutItems.count { it.state == SlotState.MAINTENANCE }
            if (maintCnt > 0) {
                SummaryPill("Maint: $maintCnt", ParkingRefTokens.MaintenanceGrey)
            }
        }

        // Selected Bay Inspector & Controls
        if (selectedBay != null && selectedLayoutItem != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = ParkingRefTokens.SurfaceCard,
                border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Bay ${selectedBay.slotCode} · ${selectedLayoutItem.state.name}",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = ParkingRefTokens.PrimaryText
                            )
                            val trackTxt = buildString {
                                val t = selectedLayoutItem.trackLabel
                                val vc = selectedLayoutItem.vehicleClass
                                val conf = selectedLayoutItem.occupancyConfidence
                                if (t != null) {
                                    append("Tracked Vehicle: $t")
                                    if (vc != null) append(" ($vc)")
                                } else if (selectedLayoutItem.state == SlotState.OCCUPIED && vc != null) {
                                    append("AI Detected $vc inside bay")
                                } else {
                                    append("No vehicle currently linked")
                                }
                                if (conf != null) append(String.format(Locale.US, " · %.0f%%", conf * 100.0))
                            }
                            Text(
                                text = trackTxt,
                                fontSize = 11.5.sp,
                                color = if (selectedLayoutItem.state == SlotState.OCCUPIED) ParkingRefTokens.PrimaryText else ParkingRefTokens.SecondaryText
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { viewModel.deleteBay(selectedBay.candidateId) },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Remove Bay", tint = ParkingRefTokens.OccupiedRed, modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    // Bay Code + Bay Type (Std / EV / ADA)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = selectedBay.slotCode,
                            onValueChange = { viewModel.updateCandidateMetadata(selectedBay.candidateId, it, selectedBay.bayType) },
                            label = { Text("Bay ID") },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = ParkingRefTokens.PrimaryText,
                                unfocusedTextColor = ParkingRefTokens.PrimaryText,
                                focusedBorderColor = ParkingRefTokens.PrimaryActionBg,
                                unfocusedBorderColor = ParkingRefTokens.SubtleBorder
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("standard" to "Std", "ev" to "EV", "accessible" to "ADA").forEach { (typeKey, lbl) ->
                                val isType = selectedBay.bayType == typeKey
                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { viewModel.updateCandidateMetadata(selectedBay.candidateId, selectedBay.slotCode, typeKey) },
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (isType) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SecondaryBg,
                                    border = BorderStroke(1.dp, if (isType) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SubtleBorder)
                                ) {
                                    Text(
                                        text = lbl,
                                        fontSize = 12.sp,
                                        color = if (isType) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.SecondaryText,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Status Correction Chips
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "AVAILABLE" to "AVAIL",
                            "OCCUPIED" to "OCCUP",
                            "UNKNOWN" to "UNKN",
                            "MAINTENANCE" to "MAINT"
                        ).forEach { (stVal, stLbl) ->
                            val isAct = selectedLayoutItem.state.name == stVal
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { viewModel.setCandidateStatusOverride(selectedBay.candidateId, stVal) },
                                shape = RoundedCornerShape(8.dp),
                                color = if (isAct) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SecondaryBg,
                                border = BorderStroke(1.dp, if (isAct) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SubtleBorder)
                            ) {
                                Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        text = stLbl,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isAct) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.SecondaryText
                                    )
                                }
                            }
                        }
                    }

                    // Geometry & Orientation Controls
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { viewModel.rotateSelectedBay(selectedBay.candidateId, -15.0) },
                            shape = RoundedCornerShape(8.dp),
                            color = ParkingRefTokens.SecondaryBg,
                            border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
                        ) {
                            Row(modifier = Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.AutoMirrored.Filled.RotateLeft, null, tint = ParkingRefTokens.SecondaryText, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Rotate -15°", fontSize = 11.5.sp, color = ParkingRefTokens.PrimaryText)
                            }
                        }
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { viewModel.rotateSelectedBay(selectedBay.candidateId, 15.0) },
                            shape = RoundedCornerShape(8.dp),
                            color = ParkingRefTokens.SecondaryBg,
                            border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
                        ) {
                            Row(modifier = Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.AutoMirrored.Filled.RotateRight, null, tint = ParkingRefTokens.SecondaryText, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Rotate +15°", fontSize = 11.5.sp, color = ParkingRefTokens.PrimaryText)
                            }
                        }
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { viewModel.editBayCornersOnFrame(selectedBay.candidateId) },
                            shape = RoundedCornerShape(8.dp),
                            color = ParkingRefTokens.PrimaryActionBg
                        ) {
                            Row(modifier = Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Edit, null, tint = ParkingRefTokens.PrimaryActionFg, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Edit Polygons", fontSize = 11.5.sp, color = ParkingRefTokens.PrimaryActionFg)
                            }
                        }
                    }
                }
            }
        }

        PublicationWorkflowActions(state = state, viewModel = viewModel)
    }
}

@Composable
private fun AdminHistoricalReplayTab(
    state: AdminPortalUiState,
    viewModel: AdminViewModel
) {
    val job = state.currentJob
    if (job == null) {
        Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(
                text = "Upload a video and submit your bay mapping in Map Bays to monitor live synchronized Video + BayMap.",
                fontSize = 14.sp,
                color = ParkingRefTokens.SecondaryText
            )
        }
        return
    }

    val vidW = job.video?.width?.takeIf { it > 0 } ?: 16
    val vidH = job.video?.height?.takeIf { it > 0 } ?: 9
    val vidAspect = (vidW.toFloat() / vidH.toFloat()).coerceIn(0.6f, 2.2f)
    val snapshot = findNearestReplaySnapshot(state.replayTimeline, state.replayPositionSeconds)
    val transitions = remember(state.replayTimeline) { extractReplayTransitions(state.replayTimeline) }
    val monitorBayItems = remember(state.editableBays, state.savedDraft, state.replayTimeline, snapshot, state.replayPositionSeconds) {
        reconstructMonitorBayItems(state, state.replayPositionSeconds)
    }
    val bayLabelByKey = remember(monitorBayItems) {
        monitorBayItems.associate { it.bayKey to it.slotCode }
    }
    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }
    var mediaPlayerRef by remember { mutableStateOf<MediaPlayer?>(null) }
    val seekSync = remember(state.replayVideoUri) {
        VideoSeekSynchronizer(
            onSettledPositionSeconds = { settledSec ->
                viewModel.updateReplayPosition(settledSec)
            },
            dispatchSeek = { targetMs, exact ->
                performAccurateSeek(videoViewRef, mediaPlayerRef, targetMs, exact)
            }
        )
    }

    LaunchedEffect(state.isReplayPlaying, videoViewRef, state.useReplayFrameFallback) {
        if (!state.useReplayFrameFallback) {
            while (state.isReplayPlaying) {
                if (!seekSync.isSeekInFlight) {
                    val posMs = mediaPlayerRef?.let { mp ->
                        try { if (mp.isPlaying) mp.currentPosition else null } catch (_: Exception) { null }
                    } ?: videoViewRef?.let { vv -> if (vv.isPlaying) vv.currentPosition else null }
                    if (posMs != null) {
                        viewModel.updateReplayPosition(posMs / 1000.0)
                    }
                }
                delay(120L)
            }
        }
    }

    LaunchedEffect(state.replayPlaybackSpeed, mediaPlayerRef) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                mediaPlayerRef?.let { mp ->
                    if (mp.isPlaying) {
                        mp.playbackParams = mp.playbackParams.setSpeed(state.replayPlaybackSpeed)
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    val overlaySpaces = remember(state.replayTimeline, snapshot, state.editableBays) {
        val approved = state.replayTimeline?.approvedSpaces.orEmpty()
        if (approved.isNotEmpty() && snapshot != null) {
            approved.map { sp ->
                Triple(
                    sp.draftSpaceId,
                    sp.polygonNorm,
                    snapshot.states[sp.draftSpaceId]?.occupancyState ?: "UNKNOWN"
                )
            }
        } else if (snapshot != null && snapshot.spaces.isNotEmpty()) {
            snapshot.spaces.map { Triple(it.draftSlotId, it.polygonNorm, it.state) }
        } else {
            state.editableBays
                .filter { it.decision != "REJECTED" && it.editedPolygonNorm.size >= 3 }
                .map { Triple(it.candidateId, it.editedPolygonNorm, it.initialStatus) }
        }
    }
    val polyCentroidById = remember(overlaySpaces) {
        overlaySpaces.mapNotNull { (sid, poly, _) ->
            if (poly.size < 3) null
            else {
                val cx = poly.sumOf { it[0] } / poly.size
                val cy = poly.sumOf { it[1] } / poly.size
                sid to (cx.toFloat() to cy.toFloat())
            }
        }.toMap()
    }
    val trackedVehicles = remember(snapshot) { snapshot?.trackedVehicles.orEmpty() }
    val trackTrailsById = remember(state.replayTimeline, snapshot?.frameIndex) {
        val curTime = snapshot?.timestampSeconds ?: 0.0
        val snaps = state.replayTimeline?.snapshots.orEmpty()
        if (snaps.isEmpty()) emptyMap<String, List<Pair<Float, Float>>>()
        else {
            val recent = snaps.filter { it.timestampSeconds <= curTime }.takeLast(14)
            val trailMap = mutableMapOf<String, MutableList<Pair<Float, Float>>>()
            recent.forEach { s ->
                s.trackedVehicles.forEachIndexed { idx, tv ->
                    val nb = tv.normBox
                    if (nb.size == 4) {
                        val key = tv.trackLabel ?: tv.trackId?.let { "T-$it" } ?: "V-${idx + 1}"
                        val gx = tv.groundContactNorm.getOrNull(0)?.toFloat() ?: ((nb[0] + nb[2]) * 0.5).toFloat()
                        val gy = tv.groundContactNorm.getOrNull(1)?.toFloat() ?: (nb[1] + 0.80 * (nb[3] - nb[1])).toFloat()
                        trailMap.getOrPut(key) { mutableListOf() }.add(gx to gy)
                    }
                }
            }
            trailMap
        }
    }
    val reducedMotion = rememberReducedMotionEnabled()
    val lifecycleActive = rememberLifecycleActive()
    val overlayDashPhase: Float = if (lifecycleActive && !reducedMotion && (trackedVehicles.isNotEmpty() || state.isDrawingManualVehicle || state.trackingMode == "AUTOMATIC")) {
        val dashTransition = rememberInfiniteTransition(label = "MonitorDashMotion")
        val ph by dashTransition.animateFloat(
            initialValue = 32f,
            targetValue = 0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "MonitorDashPhase"
        )
        ph
    } else {
        0f
    }
    val maxSec = (state.replayTimeline?.video?.durationSeconds?.takeIf { it > 0 }
        ?: state.replayTimeline?.durationSeconds?.takeIf { it > 0 }
        ?: job.video?.durationSeconds
        ?: 10.0).toFloat().coerceAtLeast(1f)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Tracking Mode Bar (Automatic | Manual | Hybrid) + Add Vehicle Manually + Run/Publish Strip
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = ParkingRefTokens.SecondaryBg,
            border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
        ) {
            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = ParkingRefTokens.UnknownAmber, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "MONITOR REPLAY (ISOLATED) · ${state.trackingMode} · v${state.savedDraft?.mappingVersion ?: 1}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ParkingRefTokens.PrimaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    ToolbarChip(
                        label = if (state.replayTimeline != null) "Re-run ${state.trackingMode.lowercase().replaceFirstChar { it.uppercase() }}" else "Run Tracking",
                        enabled = !state.isPollingReplay && state.savedDraft != null,
                        highlighted = state.replayTimeline == null,
                        onClick = { viewModel.startOccupancyReplay() }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf("AUTOMATIC" to "Automatic", "MANUAL" to "Manual", "HYBRID" to "Hybrid").forEach { (modeKey, modeLbl) ->
                        ToolbarChip(
                            label = modeLbl,
                            enabled = !state.isPollingReplay,
                            highlighted = state.trackingMode == modeKey,
                            onClick = { viewModel.selectTrackingMode(modeKey) }
                        )
                    }
                    ToolbarChip(
                        label = if (state.isDrawingManualVehicle) "Cancel Draw" else "+ Add Vehicle Manually",
                        enabled = !state.isPollingReplay && state.savedDraft != null,
                        highlighted = state.isDrawingManualVehicle,
                        onClick = {
                            if (state.isDrawingManualVehicle) {
                                viewModel.cancelManualVehicleDrawing()
                            } else {
                                if (!state.useReplayFrameFallback) videoViewRef?.pause()
                                viewModel.startAddVehicleManually()
                            }
                        }
                    )
                }
            }
        }

        if (state.isPollingReplay) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LinearProgressIndicator(
                    progress = { ((state.currentReplayJob?.progressPct ?: 12) / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                    color = ParkingRefTokens.PrimaryActionBg,
                    trackColor = ParkingRefTokens.ElevatedControl
                )
                Text(
                    text = state.currentReplayJob?.stageLabel ?: "Running YOLO + ByteTrack over mapped bays...",
                    fontSize = 11.sp,
                    color = ParkingRefTokens.SecondaryText
                )
            }
        }

        // Combined Synchronized Video + BayMap Resizable Split Stage (Portrait: top/bottom; Landscape: side-by-side)
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val isLandscape = maxWidth > 540.dp
            val splitHeightDp = if (isLandscape) 225.dp else 400.dp
            val frac = state.monitorSplitFraction.coerceIn(0.28f, 0.72f)

            var drawDragStart by remember(state.isDrawingManualVehicle) { mutableStateOf<Offset?>(null) }
            var drawDragCurrent by remember(state.isDrawingManualVehicle) { mutableStateOf<Offset?>(null) }
            val videoPanel: @Composable (Modifier) -> Unit = { panelMod ->
                Box(
                    modifier = panelMod
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black)
                        .border(
                            width = if (state.isDrawingManualVehicle) 2.dp else 1.dp,
                            color = if (state.isDrawingManualVehicle) Color(0xFF38BDF8) else ParkingRefTokens.SubtleBorder,
                            shape = RoundedCornerShape(12.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .aspectRatio(vidAspect)
                            .fillMaxSize()
                            .let { baseMod ->
                                if (state.isDrawingManualVehicle) {
                                    baseMod.pointerInput(state.isDrawingManualVehicle, vidAspect) {
                                        detectDragGestures(
                                            onDragStart = { start ->
                                                drawDragStart = Offset(
                                                    (start.x / size.width).coerceIn(0f, 1f),
                                                    (start.y / size.height).coerceIn(0f, 1f)
                                                )
                                                drawDragCurrent = drawDragStart
                                            },
                                            onDrag = { change, _ ->
                                                change.consume()
                                                drawDragCurrent = Offset(
                                                    (change.position.x / size.width).coerceIn(0f, 1f),
                                                    (change.position.y / size.height).coerceIn(0f, 1f)
                                                )
                                            },
                                            onDragEnd = {
                                                val s = drawDragStart
                                                val e = drawDragCurrent
                                                if (s != null && e != null) {
                                                    val x1 = minOf(s.x, e.x).toDouble()
                                                    val y1 = minOf(s.y, e.y).toDouble()
                                                    val x2 = maxOf(s.x, e.x).toDouble()
                                                    val y2 = maxOf(s.y, e.y).toDouble()
                                                    if ((x2 - x1) >= 0.015 && (y2 - y1) >= 0.015) {
                                                        viewModel.updatePendingManualBoxNorm(listOf(x1, y1, x2, y2))
                                                    }
                                                }
                                                drawDragStart = null
                                                drawDragCurrent = null
                                            },
                                            onDragCancel = {
                                                drawDragStart = null
                                                drawDragCurrent = null
                                            }
                                        )
                                    }
                                } else {
                                    baseMod.pointerInput(overlaySpaces) {
                                        detectTapGestures { offset ->
                                            val nx = (offset.x / size.width).toDouble()
                                            val ny = (offset.y / size.height).toDouble()
                                            val hit = overlaySpaces.firstOrNull { (_, poly, _) -> pointInsidePoly(nx, ny, poly) }
                                            viewModel.selectReplaySpace(hit?.first)
                                        }
                                    }
                                }
                            }
                    ) {
                        val uri = state.replayVideoUri
                        if (state.useReplayFrameFallback) {
                            val fb = state.replayFallbackBitmap ?: state.representativeBitmap
                            if (fb != null) {
                                Image(
                                    bitmap = fb.asImageBitmap(),
                                    contentDescription = "Video Frame Replay",
                                    contentScale = ContentScale.FillBounds,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        } else if (uri != null) {
                            AndroidView(
                                factory = { ctx ->
                                    VideoView(ctx).apply {
                                        seekSync.resetForNewMedia(state.replayPositionSeconds)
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
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                                try {
                                                    mp.playbackParams = mp.playbackParams.setSpeed(state.replayPlaybackSpeed)
                                                } catch (_: Exception) {
                                                }
                                            }
                                            primePausedVideoSurface(this, mp, state.isReplayPlaying)
                                            seekSync.onMediaPrepared(state.replayPositionSeconds)
                                            if (state.isReplayPlaying && !isPlaying) {
                                                start()
                                            }
                                        }
                                        setOnErrorListener { _, _, _ ->
                                            viewModel.enableReplayFrameFallback()
                                            true
                                        }
                                        videoViewRef = this
                                    }
                                },
                                update = { vv -> videoViewRef = vv },
                                modifier = Modifier.fillMaxSize()
                            )
                        }

                        Canvas(modifier = Modifier.fillMaxSize()) {
                        val w = size.width
                        val h = size.height
                        if (state.showReplayPolygonsOverlay || state.showReplayOccupancyOverlay) {
                            overlaySpaces.forEach { (sid, poly, rawState) ->
                                if (poly.size >= 3) {
                                    val isSel = sid == state.selectedReplaySpaceId
                                    val occColor = when (rawState.uppercase()) {
                                        "AVAILABLE" -> ParkingRefTokens.AvailableGreen
                                        "OCCUPIED" -> ParkingRefTokens.OccupiedRed
                                        else -> ParkingRefTokens.UnknownAmber
                                    }
                                    val strokeColor = when {
                                        isSel -> ParkingRefTokens.SelectedGold
                                        state.showReplayOccupancyOverlay -> occColor
                                        else -> Color.White
                                    }
                                    val path = Path().apply {
                                        poly.forEachIndexed { idx, p ->
                                            val x = p[0].toFloat() * w
                                            val y = p[1].toFloat() * h
                                            if (idx == 0) moveTo(x, y) else lineTo(x, y)
                                        }
                                        close()
                                    }
                                    if (state.showReplayOccupancyOverlay) {
                                        drawPath(path = path, color = occColor.copy(alpha = if (isSel) 0.40f else 0.20f))
                                    }
                                    drawPath(
                                        path = path,
                                        color = strokeColor,
                                        style = Stroke(width = if (isSel) 4.2f else 2.4f)
                                    )
                                }
                            }
                        }

                        if (state.showReplayVehiclesOverlay) {
                            val denseScene = trackedVehicles.size > 4
                            val superDense = trackedVehicles.size > 12
                            val labelPaint = android.graphics.Paint().apply {
                                color = android.graphics.Color.WHITE
                                textSize = when {
                                    superDense -> (h * 0.028f).coerceIn(13f, 17f)
                                    denseScene -> (h * 0.032f).coerceIn(15f, 20f)
                                    else -> (h * 0.038f).coerceIn(18f, 26f)
                                }
                                isFakeBoldText = true
                                isAntiAlias = true
                                typeface = android.graphics.Typeface.DEFAULT_BOLD
                            }
                            val bgPaint = android.graphics.Paint().apply {
                                color = android.graphics.Color.argb(228, 11, 15, 25)
                                style = android.graphics.Paint.Style.FILL
                            }
                            val manualBgPaint = android.graphics.Paint().apply {
                                color = android.graphics.Color.argb(232, 12, 74, 110)
                                style = android.graphics.Paint.Style.FILL
                            }
                            val borderPaint = android.graphics.Paint().apply {
                                color = android.graphics.Color.argb(195, 255, 255, 255)
                                style = android.graphics.Paint.Style.STROKE
                                strokeWidth = 1.2f
                            }
                            data class DrawnVehicleRenderMeta(
                                val boxColor: Int,
                                val isManual: Boolean,
                                val caption: String
                            )
                            val labelRequests = mutableListOf<VehicleOverlayLabelRequest>()
                            val metaByIdentity = mutableMapOf<String, DrawnVehicleRenderMeta>()

                            trackedVehicles.forEachIndexed { idx, tv ->
                                val nb = tv.normBox
                                if (nb.size == 4) {
                                    val x1 = nb[0].toFloat() * w
                                    val y1 = nb[1].toFloat() * h
                                    val x2 = nb[2].toFloat() * w
                                    val y2 = nb[3].toFloat() * h
                                    val isManual = tv.isManual || tv.trackSource.equals("MANUAL", ignoreCase = true)
                                    val isStationary = tv.motionState.equals("STATIONARY", ignoreCase = true)
                                    val boxColor = when {
                                        isManual -> Color(0xFF38BDF8)
                                        isStationary -> ParkingRefTokens.AvailableGreen
                                        else -> ParkingRefTokens.SelectedGold
                                    }

                                    val boxW = (x2 - x1).coerceAtLeast(2f)
                                    val boxH = (y2 - y1).coerceAtLeast(2f)
                                    drawRect(
                                        color = boxColor,
                                        topLeft = Offset(x1, y1),
                                        size = Size(boxW, boxH),
                                        style = Stroke(
                                            width = if (isManual) 3.4f else 2.8f,
                                            pathEffect = if (isManual) PathEffect.dashPathEffect(floatArrayOf(12f, 6f), overlayDashPhase) else null
                                        )
                                    )
                                    // Crisp futuristic target lock-on corner L-brackets around every active vehicle
                                    val bracketLen = minOf(boxW, boxH) * 0.22f
                                    if (bracketLen >= 6f) {
                                        val bPath = androidx.compose.ui.graphics.Path().apply {
                                            moveTo(x1, y1 + bracketLen); lineTo(x1, y1); lineTo(x1 + bracketLen, y1)
                                            moveTo(x2 - bracketLen, y1); lineTo(x2, y1); lineTo(x2, y1 + bracketLen)
                                            moveTo(x1, y2 - bracketLen); lineTo(x1, y2); lineTo(x1 + bracketLen, y2)
                                            moveTo(x2 - bracketLen, y2); lineTo(x2, y2); lineTo(x2, y2 - bracketLen)
                                        }
                                        drawPath(
                                            path = bPath,
                                            color = Color.White.copy(alpha = 0.92f),
                                            style = Stroke(width = 3.2f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                                        )
                                    }
                                    // Corner reticle accents for Manual cyan handles
                                    if (isManual) {
                                        val handleR = 4.5f
                                        listOf(Offset(x1, y1), Offset(x2, y1), Offset(x2, y2), Offset(x1, y2)).forEach { corner ->
                                            drawCircle(color = Color.Black, radius = handleR + 1.5f, center = corner)
                                            drawCircle(color = Color(0xFF38BDF8), radius = handleR, center = corner)
                                        }
                                    }

                                    // Progressive trajectory trail drawn behind vehicle
                                    val tKey = tv.trackLabel ?: tv.trackId?.let { "T-$it" } ?: "V-${idx + 1}"
                                    val trail = trackTrailsById[tKey].orEmpty()
                                    if (trail.size >= 2) {
                                        for (ti in 0 until trail.size - 1) {
                                            val fade = ((ti + 1).toFloat() / trail.size.toFloat()).coerceIn(0.15f, 0.9f)
                                            drawLine(
                                                color = boxColor.copy(alpha = fade * 0.72f),
                                                start = Offset(trail[ti].first * w, trail[ti].second * h),
                                                end = Offset(trail[ti + 1].first * w, trail[ti + 1].second * h),
                                                strokeWidth = 2.6f
                                            )
                                        }
                                    }

                                    val gx = (tv.groundContactNorm.getOrNull(0)?.toFloat() ?: ((nb[0] + nb[2]) / 2.0).toFloat()) * w
                                    val gy = (tv.groundContactNorm.getOrNull(1)?.toFloat() ?: (nb[1] + 0.80 * (nb[3] - nb[1])).toFloat()) * h
                                    drawCircle(color = boxColor, radius = 6f, center = Offset(gx, gy))
                                    drawCircle(color = Color.White, radius = 2.8f, center = Offset(gx, gy))

                                    val assocSid = tv.associatedSlotId
                                    if (assocSid != null && state.showReplayOccupancyOverlay) {
                                        polyCentroidById[assocSid]?.let { (cxN, cyN) ->
                                            val tx = cxN * w
                                            val ty = cyN * h
                                            val linkCol = if (isManual) Color(0xFF38BDF8) else ParkingRefTokens.SelectedGold
                                            drawLine(
                                                color = linkCol,
                                                start = Offset(gx, gy),
                                                end = Offset(tx, ty),
                                                strokeWidth = 3.0f,
                                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f), overlayDashPhase)
                                            )
                                            drawCircle(color = linkCol, radius = 5.2f, center = Offset(tx, ty))
                                        }
                                    }

                                    val tTag = tv.trackLabel ?: tv.trackId?.let { "T-$it" } ?: "V-${idx + 1}"
                                    val confPct = if (isManual) "" else tv.confidence?.let { "${(it * 100.0).toInt()}%" } ?: ""
                                    val motionTag = when {
                                        isManual && tv.interpolated -> "MAN·INT"
                                        isManual -> "MANUAL"
                                        tv.trackRecovered -> "RECOV"
                                        isStationary -> "PARK"
                                        tv.motionState.equals("MOVING", true) -> "MOVE"
                                        else -> "TRK"
                                    }
                                    val assocDisplay = assocSid?.let { bayLabelByKey[it] ?: it.removePrefix("DRAFT-") }
                                    val caption = when {
                                        superDense -> {
                                            // Keep full unclipped vehicle identity (`T-10`..`T-31` / `MAN M-1`)
                                            val prefix = if (isManual) "MAN $tTag" else tTag
                                            if (assocDisplay != null && trackedVehicles.size <= 16) "$prefix→$assocDisplay" else prefix
                                        }
                                        denseScene -> {
                                            val prefix = if (isManual) "MAN $tTag" else tTag
                                            if (assocDisplay != null) "$prefix→$assocDisplay" else prefix
                                        }
                                        else -> buildString {
                                            if (isManual) append("MANUAL · ")
                                            append("$tTag · ${tv.vehicleClass}")
                                            if (confPct.isNotEmpty()) append(" $confPct")
                                            if (assocDisplay != null) append(" → $assocDisplay")
                                            append(" [$motionTag]")
                                        }
                                    }
                                    val reqKey = "${idx}_$tTag"
                                    metaByIdentity[reqKey] = DrawnVehicleRenderMeta(
                                        boxColor = if (isManual) android.graphics.Color.rgb(56, 189, 248) else android.graphics.Color.WHITE,
                                        isManual = isManual,
                                        caption = caption
                                    )
                                    labelRequests.add(
                                        VehicleOverlayLabelRequest(
                                            trackIdentity = reqKey,
                                            caption = caption,
                                            boxLeft = x1,
                                            boxTop = y1,
                                            boxRight = x2,
                                            boxBottom = y2,
                                            measuredTextWidthPx = labelPaint.measureText(caption)
                                        )
                                    )
                                }
                            }

                            val placedLabels = computeVehicleOverlayPlacements(
                                requests = labelRequests,
                                canvasWidth = w,
                                canvasHeight = h,
                                textHeightPx = labelPaint.textSize,
                                pillPadX = if (superDense) 4f else 5f,
                                pillPadY = if (superDense) 2.5f else 3.5f,
                                hudSafeRightPx = w * 0.42f,
                                hudSafeBottomPx = h * 0.14f
                            )
                            placedLabels.forEach { placedItem ->
                                val meta = metaByIdentity[placedItem.trackIdentity] ?: return@forEach
                                val r = placedItem.rect
                                drawContext.canvas.nativeCanvas.drawRect(
                                    r.left, r.top, r.right, r.bottom,
                                    if (meta.isManual) manualBgPaint else bgPaint
                                )
                                drawContext.canvas.nativeCanvas.drawRect(
                                    r.left, r.top, r.right, r.bottom,
                                    borderPaint
                                )
                                labelPaint.color = meta.boxColor
                                val padX = if (superDense) 4f else 5f
                                drawContext.canvas.nativeCanvas.drawText(
                                    placedItem.caption,
                                    r.left + padX,
                                    r.bottom - (if (superDense) 3.5f else 4.5f),
                                    labelPaint
                                )
                            }
                        }

                        // Pending interactive Manual Vehicle Box draw preview
                        val previewBox: List<Float>? = when {
                            drawDragStart != null && drawDragCurrent != null -> {
                                val s = drawDragStart!!
                                val e = drawDragCurrent!!
                                listOf(minOf(s.x, e.x), minOf(s.y, e.y), maxOf(s.x, e.x), maxOf(s.y, e.y))
                            }
                            state.pendingManualBoxNorm?.size == 4 -> {
                                state.pendingManualBoxNorm.map { it.toFloat() }
                            }
                            else -> null
                        }
                        if (state.isDrawingManualVehicle && previewBox != null) {
                            val px1 = previewBox[0] * w
                            val py1 = previewBox[1] * h
                            val px2 = previewBox[2] * w
                            val py2 = previewBox[3] * h
                            drawRect(
                                color = Color(0x3338BDF8),
                                topLeft = Offset(px1, py1),
                                size = Size((px2 - px1).coerceAtLeast(2f), (py2 - py1).coerceAtLeast(2f))
                            )
                            drawRect(
                                color = Color(0xFF38BDF8),
                                topLeft = Offset(px1, py1),
                                size = Size((px2 - px1).coerceAtLeast(2f), (py2 - py1).coerceAtLeast(2f)),
                                style = Stroke(width = 3.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 6f), 0f))
                            )
                        }
                    }
                    }

                    // Video Timestamp HUD Badge
                    Surface(
                        modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                        shape = RoundedCornerShape(6.dp),
                        color = Color(0xCC111111)
                    ) {
                        Text(
                            text = String.format(Locale.US, "VIDEO · %.1fs / %.1fs", state.replayPositionSeconds, maxSec),
                            style = TabularNumberStyle.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White),
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                    BayPilotScanningOverlay(
                        active = state.isPollingReplay || (state.trackingMode == "AUTOMATIC" && state.isReplayPlaying),
                        accentColor = ParkingRefTokens.SelectedGold,
                        cornerRadius = 12.dp,
                        modifier = Modifier.matchParentSize()
                    )
                }
            }

            val bayMapPanel: @Composable (Modifier) -> Unit = { panelMod ->
                Box(modifier = panelMod.bayPilotStaggerEntrance(index = 1, slidePx = 38f)) {
                    if (state.isManualGeometryLayout) {
                        PreservedPolygonBayMap(
                            items = monitorBayItems,
                            sourceAspectRatio = vidAspect,
                            selectedBayKey = state.selectedReplaySpaceId,
                            onBayClick = { item -> viewModel.selectReplaySpace(item.bayKey) },
                            backgroundBitmap = null,
                            showTrackingBadges = true,
                            showBayTypes = true,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        StructuredFacilityLayoutMap(
                            items = monitorBayItems,
                            selectedBayKey = state.selectedReplaySpaceId,
                            onBayClick = { item -> viewModel.selectReplaySpace(item.bayKey) },
                            showTrackingBadges = true,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Surface(
                        modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                        shape = RoundedCornerShape(6.dp),
                        color = Color(0xCC111111)
                    ) {
                        Text(
                            text = "LIVE BAYMAP · ${monitorBayItems.size} BAYS",
                            style = TabularNumberStyle.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White),
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            if (isLandscape) {
                Row(
                    modifier = Modifier.fillMaxWidth().height(splitHeightDp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    videoPanel(Modifier.weight(frac).fillMaxHeight())
                    // Vertical draggable split handle
                    Box(
                        modifier = Modifier
                            .width(24.dp)
                            .fillMaxHeight()
                            .pointerInput(splitHeightDp) {
                                detectHorizontalDragGestures { change, dragAmount ->
                                    change.consume()
                                    val delta = dragAmount / size.width.coerceAtLeast(360).toFloat() * 0.08f
                                    viewModel.updateMonitorSplitFraction(state.monitorSplitFraction + delta)
                                }
                            }
                            .pointerInput(Unit) {
                                detectTapGestures(onDoubleTap = { viewModel.updateMonitorSplitFraction(0.50f) })
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .width(4.dp)
                                .height(42.dp)
                                .clip(CircleShape)
                                .background(ParkingRefTokens.SubtleBorder)
                        )
                    }
                    bayMapPanel(Modifier.weight(1f - frac).fillMaxHeight())
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth().height(splitHeightDp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    videoPanel(Modifier.fillMaxWidth().weight(frac))
                    // Horizontal draggable split handle between stacked Video & BayMap
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(26.dp)
                            .pointerInput(splitHeightDp) {
                                detectVerticalDragGestures { change, dragAmount ->
                                    change.consume()
                                    val deltaFrac = dragAmount / 1200f
                                    viewModel.updateMonitorSplitFraction(state.monitorSplitFraction + deltaFrac)
                                }
                            }
                            .pointerInput(Unit) {
                                detectTapGestures(onDoubleTap = { viewModel.updateMonitorSplitFraction(0.46f) })
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.DragHandle,
                                contentDescription = "Resize Video and BayMap Panels",
                                tint = ParkingRefTokens.SecondaryText,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Drag to resize split · Double-tap reset",
                                fontSize = 10.sp,
                                color = ParkingRefTokens.MutedText
                            )
                        }
                    }
                    bayMapPanel(Modifier.fillMaxWidth().weight(1f - frac))
                }
            }
        }

        // Synchronized Playback Bar (drives BOTH Video and BayMap simultaneously)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            IconButton(
                onClick = {
                    if (state.useReplayFrameFallback) {
                        viewModel.setReplayPlaying(!state.isReplayPlaying)
                    } else {
                        val vv = videoViewRef
                        if (vv != null) {
                            if (vv.isPlaying) {
                                vv.pause()
                                viewModel.setReplayPlaying(false)
                            } else {
                                vv.start()
                                viewModel.setReplayPlaying(true)
                            }
                        }
                    }
                },
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(ParkingRefTokens.PrimaryActionBg)
            ) {
                Icon(
                    imageVector = if (state.isReplayPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = "Play/Pause Synchronized Monitor",
                    tint = ParkingRefTokens.PrimaryActionFg,
                    modifier = Modifier.size(20.dp)
                )
            }
            IconButton(
                onClick = {
                    if (!state.useReplayFrameFallback) {
                        videoViewRef?.pause()
                        seekSync.requestSeekSeconds(0.0, exact = true)
                    }
                    viewModel.restartReplay()
                },
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(ParkingRefTokens.SurfaceCard)
                    .border(1.dp, ParkingRefTokens.SubtleBorder, CircleShape)
            ) {
                Icon(
                    imageVector = Icons.Default.Replay,
                    contentDescription = "Restart Replay",
                    tint = ParkingRefTokens.PrimaryText,
                    modifier = Modifier.size(17.dp)
                )
            }
            Slider(
                value = state.replayPositionSeconds.toFloat().coerceIn(0f, maxSec),
                onValueChange = { sec ->
                    viewModel.updateReplayPosition(sec.toDouble())
                    if (!state.useReplayFrameFallback) {
                        seekSync.requestSeekSeconds(sec.toDouble(), exact = true)
                    }
                },
                onValueChangeFinished = {
                    if (!state.useReplayFrameFallback) {
                        seekSync.requestSeekSeconds(state.replayPositionSeconds, exact = true)
                    }
                },
                valueRange = 0f..maxSec,
                colors = SliderDefaults.colors(
                    thumbColor = ParkingRefTokens.PrimaryActionBg,
                    activeTrackColor = ParkingRefTokens.PrimaryActionBg,
                    inactiveTrackColor = ParkingRefTokens.SubtleBorder
                ),
                modifier = Modifier.weight(1f)
            )
            Text(
                text = String.format(Locale.US, "%.1fs", state.replayPositionSeconds),
                style = TabularNumberStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ParkingRefTokens.PrimaryText)
            )
        }

        // Speed + Step + Overlay Toggles
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ToolbarChip(
                label = "-1s",
                enabled = state.replayPositionSeconds > 0.1,
                highlighted = false,
                onClick = {
                    val t = (state.replayPositionSeconds - 1.0).coerceAtLeast(0.0)
                    viewModel.updateReplayPosition(t)
                    if (!state.useReplayFrameFallback) seekSync.requestSeekSeconds(t, exact = true)
                }
            )
            ToolbarChip(
                label = "+1s",
                enabled = state.replayPositionSeconds < maxSec - 0.1,
                highlighted = false,
                onClick = {
                    val t = (state.replayPositionSeconds + 1.0).coerceAtMost(maxSec.toDouble())
                    viewModel.updateReplayPosition(t)
                    if (!state.useReplayFrameFallback) seekSync.requestSeekSeconds(t, exact = true)
                }
            )
            listOf(0.5f, 1.0f, 1.5f, 2.0f).forEach { spd ->
                val isSpd = kotlin.math.abs(state.replayPlaybackSpeed - spd) < 0.05f
                ToolbarChip(
                    label = "${spd}x",
                    enabled = true,
                    highlighted = isSpd,
                    onClick = { viewModel.setReplaySpeed(spd) }
                )
            }
            ToolbarChip(
                label = "Boxes & IDs",
                enabled = true,
                highlighted = state.showReplayVehiclesOverlay,
                onClick = { viewModel.toggleReplayVehiclesOverlay() }
            )
            ToolbarChip(
                label = "Bays",
                enabled = true,
                highlighted = state.showReplayPolygonsOverlay,
                onClick = { viewModel.toggleReplayPolygonsOverlay() }
            )
            ToolbarChip(
                label = "Occ",
                enabled = true,
                highlighted = state.showReplayOccupancyOverlay,
                onClick = { viewModel.toggleReplayOccupancyOverlay() }
            )
            if (!state.useReplayFrameFallback && state.replayTimeline != null) {
                ToolbarChip(
                    label = "Frame Mode",
                    enabled = true,
                    highlighted = false,
                    onClick = { viewModel.enableReplayFrameFallback() }
                )
            }
        }

        // Interactive Manual Vehicle Keyframe Editor Card when "+ Add Vehicle Manually" / "+ Keyframe" is active
        if (state.isDrawingManualVehicle) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = ParkingRefTokens.SurfaceCard,
                border = BorderStroke(1.5.dp, Color(0xFF38BDF8))
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (state.selectedManualTrackId != null)
                            "Add/Adjust Keyframe · ${state.selectedManualTrackId} @ ${String.format(Locale.US, "%.2fs", state.replayPositionSeconds)}"
                        else
                            "Add Vehicle Manually @ ${String.format(Locale.US, "%.2fs", state.replayPositionSeconds)}",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = ParkingRefTokens.PrimaryText
                    )
                    Text(
                        text = if (state.pendingManualBoxNorm != null)
                            "Bounding box set (${String.format(Locale.US, "%.2f, %.2f → %.2f, %.2f", state.pendingManualBoxNorm[0], state.pendingManualBoxNorm[1], state.pendingManualBoxNorm[2], state.pendingManualBoxNorm[3])}). Confirm class & bay below."
                        else
                            "Step 1: Pause & drag diagonally across the vehicle on the video frame above to draw its box.",
                        fontSize = 11.5.sp,
                        color = if (state.pendingManualBoxNorm != null) ParkingRefTokens.AvailableGreen else ParkingRefTokens.UnknownAmber
                    )
                    OutlinedTextField(
                        value = state.pendingManualTrackId,
                        onValueChange = { if (state.selectedManualTrackId == null) viewModel.updatePendingManualTrackId(it) },
                        enabled = state.selectedManualTrackId == null,
                        label = { Text("Unique Manual Track ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Vehicle Class", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = ParkingRefTokens.SecondaryText)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("car" to "Car", "motorcycle" to "Motorcycle", "bus" to "Bus", "truck" to "Truck").forEach { (clsKey, clsLbl) ->
                            ToolbarChip(
                                label = clsLbl,
                                enabled = true,
                                highlighted = state.pendingManualVehicleClass.equals(clsKey, true),
                                onClick = { viewModel.updatePendingManualVehicleClass(clsKey) }
                            )
                        }
                    }
                    Text("Associate With Mapped Bay", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = ParkingRefTokens.SecondaryText)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ToolbarChip(
                            label = "Aisle / Unassigned",
                            enabled = true,
                            highlighted = state.pendingManualSpaceId == null,
                            onClick = { viewModel.updatePendingManualSpaceId(null) }
                        )
                        monitorBayItems.forEach { bay ->
                            val bayRef = bay.bayKey
                            ToolbarChip(
                                label = bay.slotCode,
                                enabled = true,
                                highlighted = state.pendingManualSpaceId == bayRef || state.pendingManualSpaceId == bay.slotCode,
                                onClick = { viewModel.updatePendingManualSpaceId(bayRef) }
                            )
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = { viewModel.cancelManualVehicleDrawing() },
                            colors = ButtonDefaults.textButtonColors(contentColor = ParkingRefTokens.PrimaryText),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Cancel", color = ParkingRefTokens.PrimaryText, fontWeight = FontWeight.SemiBold)
                        }
                        val canSaveKeyframe = state.pendingManualBoxNorm != null && !state.isSavingManualTracks
                        Button(
                            onClick = { viewModel.savePendingManualKeyframe() },
                            enabled = canSaveKeyframe,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ParkingRefTokens.PrimaryActionBg,
                                contentColor = ParkingRefTokens.PrimaryActionFg,
                                disabledContainerColor = DisabledSurface,
                                disabledContentColor = DisabledText
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = if (state.isSavingManualTracks) "Saving..." else "Save Keyframe",
                                color = if (canSaveKeyframe) ParkingRefTokens.PrimaryActionFg else DisabledText,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }

        // Saved Manual Tracks & Keyframe Corrections Manager
        if (state.manualTracks.isNotEmpty() || state.trackingMode != "AUTOMATIC") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = ParkingRefTokens.SurfaceCard,
                border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Manual Tracks (${state.manualTracks.size}) · ${state.trackingMode}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ParkingRefTokens.PrimaryText
                        )
                        ToolbarChip(
                            label = "Apply & Run ${state.trackingMode.lowercase().replaceFirstChar { it.uppercase() }}",
                            enabled = !state.isPollingReplay && state.savedDraft != null,
                            highlighted = true,
                            onClick = { viewModel.startOccupancyReplay() }
                        )
                    }
                    if (state.manualTracks.isEmpty()) {
                        Text(
                            text = "No manual vehicles added yet. Tap '+ Add Vehicle Manually' above on any paused video frame.",
                            fontSize = 11.sp,
                            color = ParkingRefTokens.SecondaryText
                        )
                    } else {
                        state.manualTracks.forEach { mt ->
                            val kTimes = mt.keyframes.joinToString("→") { String.format(Locale.US, "%.1fs", it.timestampSeconds) }
                            val bayTxt = mt.associatedSpaceId?.let { bayLabelByKey[it] ?: it.removePrefix("DRAFT-") } ?: "Aisle"
                            val exitTxt = mt.exitTimestampSeconds?.let { String.format(Locale.US, " · exit %.1fs", it) } ?: ""
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp),
                                color = ParkingRefTokens.SecondaryBg,
                                border = BorderStroke(1.dp, Color(0x6638BDF8))
                            ) {
                                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = "MANUAL · ${mt.manualTrackId} (${mt.vehicleClass}) → $bayTxt · kf[$kTimes]$exitTxt",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = ParkingRefTokens.PrimaryText
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        ToolbarChip(
                                            label = "Seek",
                                            enabled = mt.keyframes.isNotEmpty(),
                                            highlighted = false,
                                            onClick = {
                                                val t = mt.keyframes.firstOrNull()?.timestampSeconds ?: 0.0
                                                viewModel.updateReplayPosition(t)
                                                if (!state.useReplayFrameFallback) seekSync.requestSeekSeconds(t, exact = true)
                                            }
                                        )
                                        ToolbarChip(
                                            label = "+ Keyframe Here",
                                            enabled = !state.isSavingManualTracks,
                                            highlighted = false,
                                            onClick = {
                                                if (!state.useReplayFrameFallback) videoViewRef?.pause()
                                                viewModel.startAddKeyframeForManualTrack(mt.manualTrackId)
                                            }
                                        )
                                        ToolbarChip(
                                            label = "Mark Exit Here",
                                            enabled = !state.isSavingManualTracks,
                                            highlighted = false,
                                            onClick = { viewModel.markManualTrackExitHere(mt.manualTrackId) }
                                        )
                                        ToolbarChip(
                                            label = "Delete",
                                            enabled = !state.isSavingManualTracks,
                                            highlighted = false,
                                            onClick = { viewModel.deleteManualTrack(mt.manualTrackId) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Live Synchronized Counts (Available, Occupied, Pending, Tracked, Unkn)
        snapshot?.let { snap ->
            val availCount = monitorBayItems.count { it.state == SlotState.AVAILABLE && !it.pendingConfirmation }
            val occCount = monitorBayItems.count { it.state == SlotState.OCCUPIED }
            val pendCount = monitorBayItems.count { it.pendingConfirmation && it.state != SlotState.OCCUPIED }
            val unkCount = monitorBayItems.count { it.state == SlotState.UNKNOWN && !it.pendingConfirmation }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SummaryPill("Avail: $availCount", ParkingRefTokens.AvailableGreen, Modifier.weight(1f))
                SummaryPill("Occup: $occCount", ParkingRefTokens.OccupiedRed, Modifier.weight(1f))
                if (pendCount > 0) {
                    SummaryPill("Pend: $pendCount", ParkingRefTokens.UnknownAmber, Modifier.weight(1f))
                }
                SummaryPill("Trk: ${trackedVehicles.size}", ParkingRefTokens.PrimaryText, Modifier.weight(1f))
                if (unkCount > 0) {
                    SummaryPill("Unkn: $unkCount", ParkingRefTokens.UnknownAmber, Modifier.weight(1f))
                }
            }

            // Live Detection & ByteTrack Diagnostics Strip
            val detCount = snap.detectionCount.takeIf { it > 0 || trackedVehicles.isEmpty() } ?: trackedVehicles.size
            val actTracks = snap.activeTrackCount.takeIf { it > 0 || trackedVehicles.isEmpty() } ?: trackedVehicles.size
            val trackerStatus = snap.trackerStatus ?: if (actTracks > 0) "TRACKING" else "IDLE"
            val inferFps = state.replayTimeline?.performanceMetrics?.processingFps
                ?: state.replayTimeline?.video?.fps
                ?: job.video?.fps
                ?: 0.0
            val detMode = snap.detectorMode ?: "YOLO_ACTIVE"
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = ParkingRefTokens.SurfaceCard,
                border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = String.format(Locale.US, "Frame #%d · %.2fs", snap.frameIndex, snap.timestampSeconds),
                            style = TabularNumberStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = ParkingRefTokens.PrimaryText)
                        )
                        Text(
                            text = "Publish Layout →",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = ParkingRefTokens.PrimaryText,
                            modifier = Modifier.clickable { viewModel.selectTab(AdminWorkspaceTab.REVIEW_PUBLISH) }
                        )
                    }
                    Text(
                        text = String.format(
                            Locale.US,
                            "Detections: %d · Active Tracks: %d · Lost: %d · Inference: %.1f fps",
                            detCount,
                            actTracks,
                            snap.lostTrackCount,
                            inferFps
                        ),
                        style = TabularNumberStyle.copy(fontSize = 10.5.sp, color = ParkingRefTokens.SecondaryText)
                    )
                    Text(
                        text = "Tracker: $trackerStatus · Detector: $detMode · Status: ${snap.detectionStatus ?: "OK"}",
                        fontSize = 10.5.sp,
                        color = if (trackerStatus == "RECOVERING") ParkingRefTokens.UnknownAmber else ParkingRefTokens.AvailableGreen
                    )
                }
            }

            if (trackedVehicles.isNotEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = ParkingRefTokens.SurfaceCard,
                    border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Tracked Vehicles & Bay Associations (${trackedVehicles.size})",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ParkingRefTokens.PrimaryText
                        )
                        trackedVehicles.take(6).forEach { tv ->
                            val tTag = tv.trackLabel ?: tv.trackId?.let { "T-$it" } ?: "V"
                            val assocText = tv.associatedSlotId?.let { "Associated -> ${it.removePrefix("DRAFT-")}" } ?: "Aisle / Unassigned"
                            val motionText = tv.motionState ?: "TRACKED"
                            val confStr = tv.confidence?.let { String.format(Locale.US, " · %.0f%%", it * 100.0) } ?: ""
                            Text(
                                text = "$tTag (${tv.vehicleClass}$confStr) · $motionText · $assocText",
                                fontSize = 11.sp,
                                fontWeight = if (tv.associatedSlotId != null) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (tv.associatedSlotId != null) ParkingRefTokens.PrimaryText else ParkingRefTokens.SecondaryText
                            )
                        }
                    }
                }
            }

            // Selected Replay Bay Inspector
            val selId = state.selectedReplaySpaceId
            if (!selId.isNullOrBlank()) {
                val meta = snap.states[selId]
                val sp = snap.spaces.firstOrNull { it.draftSlotId == selId }
                val bayItem = monitorBayItems.firstOrNull { it.bayKey == selId }
                val st = meta?.occupancyState ?: sp?.state ?: bayItem?.state?.name ?: "UNKNOWN"
                val conf = meta?.confidence ?: sp?.confidence
                val linkedVehicle = trackedVehicles.firstOrNull { it.associatedSlotId == selId }
                val trackInfo = meta?.associatedTrackLabel
                    ?: linkedVehicle?.trackLabel
                    ?: linkedVehicle?.trackId?.let { "T-$it" }
                val clsInfo = meta?.associatedVehicleClass ?: linkedVehicle?.vehicleClass
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = ParkingRefTokens.SurfaceCard,
                    border = BorderStroke(1.dp, ParkingRefTokens.SelectedGold)
                ) {
                    Text(
                        text = buildString {
                            append("Bay ${bayItem?.slotCode ?: selId} · Status: $st")
                            if (meta?.pendingConfirmation == true && st != "OCCUPIED") append(" (PENDING)")
                            if (trackInfo != null) {
                                append(" · Vehicle $trackInfo")
                                if (clsInfo != null) append(" ($clsInfo)")
                            }
                            if (conf != null) append(String.format(Locale.US, " · Confidence %.2f", conf))
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ParkingRefTokens.PrimaryText,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        }

        // Interactive Occupancy Transition Events Timeline
        if (transitions.isNotEmpty()) {
            Text(
                text = "Occupancy Events (${transitions.size})",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = ParkingRefTokens.PrimaryText
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                transitions.take(15).forEachIndexed { idx, ev ->
                    Surface(
                        modifier = Modifier
                            .bayPilotStaggerEntrance(index = idx, stepDelayMs = 20, slidePx = 10f)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                viewModel.updateReplayPosition(ev.timestampSeconds)
                                if (!state.useReplayFrameFallback) {
                                    seekSync.requestSeekSeconds(ev.timestampSeconds, exact = true)
                                }
                            },
                        shape = RoundedCornerShape(8.dp),
                        color = ParkingRefTokens.SurfaceCard,
                        border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val trackSuffix = ev.trackLabel?.let { lbl ->
                                val vc = ev.vehicleClass?.let { " ($it)" } ?: ""
                                " · $lbl$vc"
                            } ?: ""
                            Text(
                                text = String.format(Locale.US, "%.1fs · %s%s", ev.timestampSeconds, ev.spaceId, trackSuffix),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ParkingRefTokens.PrimaryText,
                                modifier = Modifier.weight(1f, fill = false),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "${ev.fromState} -> ${ev.toState}",
                                fontSize = 11.5.sp,
                                color = when (ev.toState.uppercase()) {
                                    "OCCUPIED" -> ParkingRefTokens.OccupiedRed
                                    "AVAILABLE" -> ParkingRefTokens.AvailableGreen
                                    else -> ParkingRefTokens.UnknownAmber
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminInventoryTab(
    state: AdminPortalUiState,
    viewModel: AdminViewModel
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AdminFacilityFloorSelector(
            malls = state.malls,
            floors = state.floors,
            selectedMallId = state.selectedMallId,
            selectedFloorId = state.selectedFloorId,
            onSelectMall = { viewModel.selectMall(it) },
            onSelectFloor = { viewModel.selectFloor(it) }
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Floor Bays (${state.floorSlots.size})",
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = ParkingRefTokens.PrimaryText
            )
            Text(
                text = "Refresh",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = ParkingRefTokens.BrightRouteBlue,
                modifier = Modifier.clickable { viewModel.refreshInventory() }
            )
        }

        var pendingOverridePrompt by remember { mutableStateOf<Pair<AdminSlotDto, String>?>(null) }
        var overrideReasonText by remember { mutableStateOf("Operator verification on Android Admin Portal") }

        pendingOverridePrompt?.let { (targetSlot, targetStatus) ->
            AdminSlotOverrideDialog(
                slotCode = targetSlot.slotCode,
                targetStatus = targetStatus,
                reasonText = overrideReasonText,
                isUpdating = state.isUpdatingSlotId != null,
                onReasonChange = { overrideReasonText = it },
                onConfirm = {
                    viewModel.verifySlotStatus(targetSlot.id, targetStatus, overrideReasonText)
                    pendingOverridePrompt = null
                },
                onDismiss = { pendingOverridePrompt = null }
            )
        }

        state.floorSlots.forEachIndexed { idx, slot ->
            Box(modifier = Modifier.bayPilotStaggerEntrance(index = idx, stepDelayMs = 22, slidePx = 12f)) {
                AdminSlotRow(
                    slot = slot,
                    isUpdating = state.isUpdatingSlotId == slot.id,
                    onSetStatus = { status ->
                        overrideReasonText = when (status) {
                            "MAINTENANCE" -> "Scheduled bay maintenance"
                            "OCCUPIED" -> "Vehicle parked confirmed"
                            "AVAILABLE" -> "Verified clear on-site"
                            else -> "Sensor verification pending"
                        }
                        pendingOverridePrompt = slot to status
                    }
                )
            }
        }

        if (state.slotAuditLogs.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Manual Override Audit History (${state.slotAuditLogs.size})",
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = ParkingRefTokens.PrimaryText
            )
            state.slotAuditLogs.take(8).forEachIndexed { idx, log ->
                Surface(
                    modifier = Modifier
                        .bayPilotStaggerEntrance(index = idx, stepDelayMs = 24, slidePx = 10f)
                        .fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = ParkingRefTokens.SurfaceCard,
                    border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "${log.entityId ?: "Bay"} · ${log.actor ?: "Admin"} · ${log.timestamp?.take(19)?.replace('T', ' ') ?: ""}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ParkingRefTokens.PrimaryText
                        )
                        Text(
                            text = log.details ?: log.action,
                            fontSize = 11.sp,
                            color = ParkingRefTokens.SecondaryText
                        )
                    }
                }
            }
        }

        if (state.cameras.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Cameras (${state.cameras.size})",
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = ParkingRefTokens.PrimaryText
            )
            state.cameras.forEach { cam ->
                AdminCameraRow(cam)
            }
        }
    }
}

@Composable
private fun AdminSlotRow(
    slot: AdminSlotDto,
    isUpdating: Boolean,
    onSetStatus: (String) -> Unit
) {
    val badgeColor = when (slot.physicalStatus.uppercase()) {
        "AVAILABLE" -> ParkingRefTokens.AvailableGreen
        "OCCUPIED" -> ParkingRefTokens.OccupiedRed
        "MAINTENANCE" -> ParkingRefTokens.MaintenanceGrey
        else -> ParkingRefTokens.UnknownAmber
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = ParkingRefTokens.SurfaceCard,
        border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "${slot.slotCode} · ${slot.bayType.uppercase()}",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ParkingRefTokens.PrimaryText
                    )
                    Text(
                        text = "Status: ${slot.physicalStatus} · Cam: ${slot.cameraCode ?: "None"} (${slot.cameraStatus})",
                        fontSize = 11.5.sp,
                        color = badgeColor
                    )
                }
                if (isUpdating) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = ParkingRefTokens.BrightRouteBlue)
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("AVAILABLE", "OCCUPIED", "UNKNOWN", "MAINTENANCE").forEach { st ->
                    val isCur = slot.physicalStatus.equals(st, true)
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = !isUpdating && !isCur) { onSetStatus(st) },
                        shape = RoundedCornerShape(8.dp),
                        color = if (isCur) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SecondaryBg,
                        border = BorderStroke(1.dp, if (isCur) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SubtleBorder)
                    ) {
                        Box(modifier = Modifier.padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                            val shortStatus = when (st) {
                                "AVAILABLE" -> "AVAIL"
                                "OCCUPIED" -> "OCCUP"
                                "UNKNOWN" -> "UNKN"
                                "MAINTENANCE" -> "MAINT"
                                else -> st.take(5)
                            }
                            Text(
                                text = shortStatus,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                color = if (isCur) ParkingRefTokens.PrimaryActionFg else ParkingRefTokens.SecondaryText
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminCameraRow(cam: AdminCameraDto) {
    val isOnline = cam.status.equals("ONLINE", true)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = ParkingRefTokens.SurfaceCard,
        border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    imageVector = Icons.Default.Videocam,
                    contentDescription = null,
                    tint = if (isOnline) ParkingRefTokens.AvailableGreen else ParkingRefTokens.UnknownAmber,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(cam.cameraCode, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ParkingRefTokens.PrimaryText)
                    Text("${cam.sourceType} · ${cam.name}", fontSize = 11.5.sp, color = ParkingRefTokens.SecondaryText)
                }
            }
            Text(
                text = cam.status,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                color = if (isOnline) ParkingRefTokens.AvailableGreen else ParkingRefTokens.UnknownAmber
            )
        }
    }
}

@Composable
private fun AdminFacilityFloorSelector(
    malls: List<AdminMallDto>,
    floors: List<AdminFloorDto>,
    selectedMallId: Int?,
    selectedFloorId: Int?,
    onSelectMall: (Int) -> Unit,
    onSelectFloor: (Int) -> Unit
) {
    var mallMenuOpen by remember { mutableStateOf(false) }
    var floorMenuOpen by remember { mutableStateOf(false) }
    val activeMall = malls.firstOrNull { it.id == selectedMallId } ?: malls.firstOrNull()
    val activeFloor = floors.firstOrNull { it.id == selectedFloorId } ?: floors.firstOrNull()

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(modifier = Modifier.weight(1f)) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = malls.isNotEmpty()) { mallMenuOpen = true },
                shape = RoundedCornerShape(10.dp),
                color = ParkingRefTokens.SurfaceCard,
                border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = activeMall?.name ?: "Select Facility",
                        fontSize = 12.5.sp,
                        color = ParkingRefTokens.PrimaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    val mallChevRot by animateFloatAsState(
                        targetValue = if (mallMenuOpen) 180f else 0f,
                        animationSpec = tween(220),
                        label = "AdminMallChev"
                    )
                    Icon(
                        Icons.Default.KeyboardArrowDown,
                        null,
                        tint = ParkingRefTokens.SecondaryText,
                        modifier = Modifier.size(16.dp).graphicsLayer { rotationZ = mallChevRot }
                    )
                }
            }
            DropdownMenu(expanded = mallMenuOpen, onDismissRequest = { mallMenuOpen = false }) {
                malls.forEach { m ->
                    DropdownMenuItem(
                        text = { Text(m.name, fontSize = 13.sp) },
                        onClick = { mallMenuOpen = false; onSelectMall(m.id) }
                    )
                }
            }
        }

        Box(modifier = Modifier.weight(0.75f)) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = floors.isNotEmpty()) { floorMenuOpen = true },
                shape = RoundedCornerShape(10.dp),
                color = ParkingRefTokens.SurfaceCard,
                border = BorderStroke(1.dp, ParkingRefTokens.SubtleBorder)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = activeFloor?.let { "${it.floorCode} · ${it.name}" } ?: "Floor",
                        fontSize = 12.5.sp,
                        color = ParkingRefTokens.PrimaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    val floorChevRot by animateFloatAsState(
                        targetValue = if (floorMenuOpen) 180f else 0f,
                        animationSpec = tween(220),
                        label = "AdminFloorChev"
                    )
                    Icon(
                        Icons.Default.KeyboardArrowDown,
                        null,
                        tint = ParkingRefTokens.SecondaryText,
                        modifier = Modifier.size(16.dp).graphicsLayer { rotationZ = floorChevRot }
                    )
                }
            }
            DropdownMenu(expanded = floorMenuOpen, onDismissRequest = { floorMenuOpen = false }) {
                floors.forEach { fl ->
                    DropdownMenuItem(
                        text = { Text("${fl.floorCode} · ${fl.name} (${fl.totalSlots} bays)", fontSize = 13.sp) },
                        onClick = { floorMenuOpen = false; onSelectFloor(fl.id) }
                    )
                }
            }
        }
    }
}

@Composable
private fun DiscoveryJobHistoryRow(
    job: SpaceDiscoveryJobDto,
    onOpen: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onOpen),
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
                    text = "${job.video?.originalFilename ?: job.jobId} · ${job.floorCode ?: "Unassigned"}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ParkingRefTokens.PrimaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${job.status} · Publication: ${job.publicationStatus} (${maxOf(job.candidateCount, job.candidates.size)} candidates)",
                    fontSize = 11.5.sp,
                    color = ParkingRefTokens.SecondaryText
                )
            }
            Text(
                text = "Open",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = ParkingRefTokens.BrightRouteBlue
            )
        }
    }
}

@Composable
internal fun WorkflowActionButton(
    label: String,
    enabled: Boolean,
    isPrimary: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = when {
        !enabled -> ParkingRefTokens.ElevatedControl
        isPrimary -> ParkingRefTokens.PrimaryActionBg
        else -> ParkingRefTokens.SurfaceCard
    }
    val fg = when {
        !enabled -> ParkingRefTokens.MutedText
        isPrimary -> ParkingRefTokens.PrimaryActionFg
        else -> ParkingRefTokens.PrimaryText
    }
    Surface(
        modifier = modifier
            .height(42.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = bg,
        border = if (!isPrimary && enabled) BorderStroke(1.dp, ParkingRefTokens.SubtleBorder) else null
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun SummaryPill(text: String, color: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.6f))
    ) {
        Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
            Text(text, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = color)
        }
    }
}

@Composable
private fun AdminBanner(
    text: String,
    isError: Boolean,
    onDismiss: () -> Unit
) {
    val accent = if (isError) ParkingRefTokens.OccupiedRed else ParkingRefTokens.AvailableGreen
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clickable(onClick = onDismiss),
        shape = RoundedCornerShape(10.dp),
        color = if (isError) ParkingRefTokens.OccupiedFill else ParkingRefTokens.AvailableFill,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.7f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (isError) Icons.Default.Cancel else Icons.Default.CheckCircle,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = text, fontSize = 12.sp, color = ParkingRefTokens.PrimaryText, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
internal fun ToolbarChip(
    label: String,
    enabled: Boolean,
    highlighted: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(8.dp),
        color = when {
            !enabled -> ParkingRefTokens.ElevatedControl.copy(alpha = 0.45f)
            highlighted -> ParkingRefTokens.PrimaryActionBg
            else -> ParkingRefTokens.SurfaceCard
        },
        border = BorderStroke(
            1.dp,
            if (highlighted) ParkingRefTokens.PrimaryActionBg else ParkingRefTokens.SubtleBorder
        )
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            color = when {
                !enabled -> ParkingRefTokens.MutedText
                highlighted -> ParkingRefTokens.PrimaryActionFg
                else -> ParkingRefTokens.PrimaryText
            },
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
        )
    }
}

internal fun pointInsidePoly(x: Double, y: Double, poly: List<List<Double>>): Boolean {
    if (poly.size < 3) return false
    var inside = false
    var j = poly.size - 1
    for (i in poly.indices) {
        val xi = poly[i].getOrNull(0) ?: 0.0
        val yi = poly[i].getOrNull(1) ?: 0.0
        val xj = poly[j].getOrNull(0) ?: 0.0
        val yj = poly[j].getOrNull(1) ?: 0.0
        val intersect = ((yi > y) != (yj > y)) &&
            (x < (xj - xi) * (y - yi) / ((yj - yi).let { if (kotlin.math.abs(it) < 1e-9) 1e-9 else it }) + xi)
        if (intersect) inside = !inside
        j = i
    }
    return inside
}

@Composable
internal fun AdminSlotOverrideDialog(
    slotCode: String,
    targetStatus: String,
    reasonText: String,
    isUpdating: Boolean,
    onReasonChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val canConfirmOverride = reasonText.isNotBlank() && !isUpdating
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.bayPilotDialogReveal(),
        containerColor = ParkingRefTokens.SurfaceCard,
        titleContentColor = ParkingRefTokens.PrimaryText,
        textContentColor = ParkingRefTokens.SecondaryText,
        title = {
            Text(
                text = "Override $slotCode → $targetStatus",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = ParkingRefTokens.PrimaryText
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Every manual status override is logged with operator identity, timestamp, and reason.",
                    fontSize = 12.sp,
                    color = ParkingRefTokens.SecondaryText
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("Verified clear on-site", "Vehicle parked confirmed", "Maintenance work", "Sensor occlusion").forEach { preset ->
                        ToolbarChip(
                            label = preset,
                            enabled = true,
                            highlighted = reasonText == preset,
                            onClick = { onReasonChange(preset) }
                        )
                    }
                }
                OutlinedTextField(
                    value = reasonText,
                    onValueChange = onReasonChange,
                    label = { Text("Audit Reason") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = ParkingRefTokens.PrimaryText,
                        unfocusedTextColor = ParkingRefTokens.PrimaryText,
                        focusedBorderColor = ParkingRefTokens.AccentTeal,
                        unfocusedBorderColor = ParkingRefTokens.SubtleBorder,
                        focusedLabelColor = ParkingRefTokens.AccentTeal,
                        unfocusedLabelColor = ParkingRefTokens.SecondaryText
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = canConfirmOverride,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ParkingRefTokens.PrimaryActionBg,
                    contentColor = ParkingRefTokens.PrimaryActionFg,
                    disabledContainerColor = DisabledSurface,
                    disabledContentColor = DisabledText
                )
            ) {
                Text(
                    text = "Confirm Override",
                    color = if (canConfirmOverride) ParkingRefTokens.PrimaryActionFg else DisabledText,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = ParkingRefTokens.PrimaryText)
            ) {
                Text(
                    text = "Cancel",
                    color = ParkingRefTokens.PrimaryText,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    )
}
