package com.parksmart.app.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.graphics.graphicsLayer
import com.parksmart.app.ui.theme.AccentTeal
import com.parksmart.app.ui.theme.BayPilotPulsingDot
import com.parksmart.app.ui.theme.ParkSmartMotion
import com.parksmart.app.ui.theme.SoftTeal
import com.parksmart.app.ui.theme.bayPilotDialogReveal
import com.parksmart.app.ui.theme.bayPilotPressDepth
import com.parksmart.app.ui.theme.bayPilotStaggerEntrance
import com.parksmart.app.ui.theme.rememberReducedMotionEnabled
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.parksmart.app.data.model.NotificationCategory
import com.parksmart.app.data.model.NotificationItem
import com.parksmart.app.ui.components.GlassCard
import com.parksmart.app.ui.theme.AvailableParking
import com.parksmart.app.ui.theme.ElevatedSurface
import com.parksmart.app.ui.theme.MainBackground
import com.parksmart.app.ui.theme.OccupiedParking
import com.parksmart.app.ui.theme.PrimaryAccent
import com.parksmart.app.ui.theme.PrimaryCardSurface
import com.parksmart.app.ui.theme.PrimaryText
import com.parksmart.app.ui.theme.SecondaryAccent
import com.parksmart.app.ui.theme.SecondaryBackground
import com.parksmart.app.ui.theme.SecondaryText
import com.parksmart.app.ui.theme.SubtleBorders
import com.parksmart.app.ui.viewmodel.NotificationFilter
import com.parksmart.app.ui.viewmodel.NotificationNavigationTarget
import com.parksmart.app.ui.viewmodel.NotificationViewModel
import com.parksmart.app.ui.viewmodel.ViewModelFactory
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun NotificationScreen(
    onBack: () -> Unit,
    onNavigateToBookings: () -> Unit = {},
    onNavigateToActiveSession: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: NotificationViewModel = viewModel(factory = ViewModelFactory.getInstance(LocalContext.current))
) {
    val state by viewModel.uiState.collectAsState()
    var detailDialogTarget by remember { mutableStateOf<NotificationNavigationTarget.DetailOnly?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MainBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // 1. Header Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(ElevatedSurface)
                        .border(1.dp, SubtleBorders, CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Default.ArrowBack,
                        contentDescription = "Back",
                        tint = PrimaryText,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = "Notifications",
                        fontSize = 18.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = PrimaryText,
                        maxLines = 1,
                        softWrap = false
                    )
                    Text(
                        text = when {
                            state.unreadCount > 0 -> "${state.unreadCount} unread update${if (state.unreadCount == 1) "" else "s"}"
                            state.notifications.isNotEmpty() -> "All ${state.notifications.size} caught up"
                            else -> "Account activity & parking alerts"
                        },
                        fontSize = 12.sp,
                        color = if (state.unreadCount > 0) PrimaryAccent else SecondaryText
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { viewModel.loadNotifications() },
                    enabled = !state.isLoading,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(ElevatedSurface)
                        .border(1.dp, SubtleBorders, CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Refresh",
                        tint = PrimaryText,
                        modifier = Modifier.size(18.dp)
                    )
                }

                if (state.unreadCount > 0) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(PrimaryAccent.copy(alpha = 0.16f))
                            .border(1.dp, PrimaryAccent.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                            .clickable(enabled = !state.isMarkingAll) { viewModel.markAllAsRead() }
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (state.isMarkingAll) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    color = PrimaryAccent,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.DoneAll,
                                    contentDescription = null,
                                    tint = PrimaryAccent,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "Mark all read",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = PrimaryAccent
                            )
                        }
                    }
                }
            }
        }

        // 2. Category Filter Chips with Spring Scale & Ice Teal Highlights
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(NotificationFilter.entries) { filter ->
                val isSelected = state.selectedFilter == filter
                val chipLabel = if (filter == NotificationFilter.UNREAD && state.unreadCount > 0) {
                    "${filter.label} (${state.unreadCount})"
                } else {
                    filter.label
                }
                val chipBg by animateColorAsState(
                    targetValue = if (isSelected) SoftTeal else ElevatedSurface,
                    animationSpec = tween(220),
                    label = "NotifFilterBg_${filter.name}"
                )
                val chipBorder by animateColorAsState(
                    targetValue = if (isSelected) AccentTeal else SubtleBorders,
                    animationSpec = tween(220),
                    label = "NotifFilterBorder_${filter.name}"
                )
                val chipScale by animateFloatAsState(
                    targetValue = if (isSelected) 1.045f else 1f,
                    animationSpec = ParkSmartMotion.CornerPopSpring,
                    label = "NotifFilterScale_${filter.name}"
                )
                val chipInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .graphicsLayer {
                            scaleX = chipScale
                            scaleY = chipScale
                        }
                        .bayPilotPressDepth(chipInteraction, pressedScale = 0.94f)
                        .clip(RoundedCornerShape(18.dp))
                        .background(chipBg)
                        .border(
                            1.dp,
                            chipBorder,
                            RoundedCornerShape(18.dp)
                        )
                        .clickable(
                            interactionSource = chipInteraction,
                            indication = null
                        ) { viewModel.selectFilter(filter) }
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = chipLabel,
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) AccentTeal else SecondaryText
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // 3. Inline Error Banner
        state.errorMessage?.let { err ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(OccupiedParking.copy(alpha = 0.14f))
                    .border(1.dp, OccupiedParking, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 9.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = OccupiedParking,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = err,
                            fontSize = 12.sp,
                            color = PrimaryText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Retry",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = PrimaryAccent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { viewModel.loadNotifications() }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                        IconButton(
                            onClick = { viewModel.clearError() },
                            modifier = Modifier.size(26.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Dismiss",
                                tint = OccupiedParking,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }
        }

        // 4. Body
        when {
            state.isLoading && state.notifications.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = PrimaryAccent)
                }
            }
            state.groupedNotifications.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    NotificationEmptyStateCard(
                        selectedFilter = state.selectedFilter,
                        onShowAll = { viewModel.selectFilter(NotificationFilter.ALL) },
                        onRefresh = { viewModel.loadNotifications() }
                    )
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 36.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    state.groupedNotifications.forEach { (dateLabel, itemsInGroup) ->
                        item(key = "header_$dateLabel") {
                            Text(
                                text = dateLabel.uppercase(),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = SecondaryText,
                                letterSpacing = 1.sp,
                                modifier = Modifier.padding(top = 6.dp, bottom = 2.dp, start = 4.dp)
                            )
                        }

                        itemsIndexed(itemsInGroup, key = { _, n -> n.id }) { nIdx, notification ->
                            Box(modifier = Modifier.bayPilotStaggerEntrance(index = nIdx.coerceAtMost(8))) {
                                NotificationRowCard(
                                    notification = notification,
                                    isMarking = notification.id in state.markingIds,
                                    onMarkRead = { viewModel.markAsRead(notification.id) },
                                    onClick = {
                                        viewModel.onNotificationClicked(notification) { target ->
                                            when (target) {
                                                NotificationNavigationTarget.Bookings -> onNavigateToBookings()
                                                NotificationNavigationTarget.ActiveSession -> onNavigateToActiveSession()
                                                is NotificationNavigationTarget.DetailOnly -> detailDialogTarget = target
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    detailDialogTarget?.let { target ->
        NotificationDetailDialog(
            target = target,
            onDismiss = { detailDialogTarget = null }
        )
    }
}

@Composable
private fun NotificationEmptyStateCard(
    selectedFilter: NotificationFilter,
    onShowAll: () -> Unit,
    onRefresh: () -> Unit
) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(PrimaryAccent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Notifications,
                    contentDescription = null,
                    tint = PrimaryAccent,
                    modifier = Modifier.size(28.dp)
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = if (selectedFilter == NotificationFilter.ALL) {
                    "No Notifications Yet"
                } else {
                    "No ${selectedFilter.label} Updates"
                },
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = PrimaryText
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (selectedFilter == NotificationFilter.ALL) {
                    "Reservation confirmations, hold reminders, grace alerts, and session updates for your account will appear here."
                } else {
                    "There are currently no notifications matching the ${selectedFilter.label.lowercase()} filter."
                },
                fontSize = 13.sp,
                color = SecondaryText,
                lineHeight = 19.sp
            )
            Spacer(modifier = Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (selectedFilter != NotificationFilter.ALL) {
                    TextButton(onClick = onShowAll) {
                        Text("Show All", color = PrimaryAccent, fontWeight = FontWeight.SemiBold)
                    }
                }
                TextButton(onClick = onRefresh) {
                    Text("Refresh", color = SecondaryAccent, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun NotificationRowCard(
    notification: NotificationItem,
    isMarking: Boolean,
    onMarkRead: () -> Unit,
    onClick: () -> Unit
) {
    val style = categoryVisualStyle(notification.type)
    val isUnread = !notification.isRead
    val cardBg = if (isUnread) PrimaryCardSurface else ElevatedSurface.copy(alpha = 0.6f)
    val cardBorder = if (isUnread) style.accent.copy(alpha = 0.45f) else SubtleBorders

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(cardBg)
            .border(1.dp, cardBorder, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top
        ) {
            // Left Category Icon
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(style.accent.copy(alpha = if (isUnread) 0.2f else 0.1f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = style.icon,
                    contentDescription = style.label,
                    tint = style.accent,
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                // Header row: Category badge + Ref code + Unread dot
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(style.accent.copy(alpha = 0.14f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = style.label.uppercase(),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = style.accent,
                                letterSpacing = 0.6.sp
                            )
                        }

                        notification.referenceCode?.let { ref ->
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(ElevatedSurface)
                                    .border(1.dp, SubtleBorders, RoundedCornerShape(5.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = ref,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = PrimaryText
                                )
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (isUnread) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(PrimaryAccent)
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = "Open notification",
                            tint = SecondaryText,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = notification.title,
                    fontSize = 14.sp,
                    fontWeight = if (isUnread) FontWeight.Bold else FontWeight.SemiBold,
                    color = PrimaryText
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = notification.message,
                    fontSize = 12.sp,
                    color = SecondaryText,
                    lineHeight = 17.sp
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = formatNotificationTimestamp(notification.createdAt),
                        fontSize = 11.sp,
                        color = SecondaryText.copy(alpha = 0.85f)
                    )

                    if (isUnread) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(PrimaryAccent.copy(alpha = 0.14f))
                                .clickable(enabled = !isMarking, onClick = onMarkRead)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (isMarking) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(11.dp),
                                        color = PrimaryAccent,
                                        strokeWidth = 1.8.dp
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                        tint = PrimaryAccent,
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Mark Read",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = PrimaryAccent
                                )
                            }
                        }
                    } else {
                        Text(
                            text = "Read",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = AvailableParking.copy(alpha = 0.8f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationDetailDialog(
    target: NotificationNavigationTarget.DetailOnly,
    onDismiss: () -> Unit
) {
    val notification = target.notification
    val style = categoryVisualStyle(notification.type)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SecondaryBackground,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = style.icon,
                    contentDescription = null,
                    tint = style.accent,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = notification.title,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = PrimaryText
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                notification.referenceCode?.let { ref ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(ElevatedSurface)
                            .border(1.dp, SubtleBorders, RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "Reference: $ref",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = SecondaryAccent
                        )
                    }
                }
                Text(
                    text = notification.message,
                    fontSize = 13.sp,
                    color = PrimaryText,
                    lineHeight = 19.sp
                )
                Text(
                    text = "Received ${formatNotificationTimestamp(notification.createdAt)}",
                    fontSize = 11.sp,
                    color = SecondaryText
                )
                target.reason?.let { note ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(ElevatedSurface)
                            .padding(10.dp)
                    ) {
                        Text(
                            text = note,
                            fontSize = 11.sp,
                            color = SecondaryText,
                            lineHeight = 16.sp
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = PrimaryAccent, fontWeight = FontWeight.SemiBold)
            }
        }
    )
}

private data class NotificationCategoryStyle(
    val label: String,
    val icon: ImageVector,
    val accent: Color
)

private fun categoryVisualStyle(category: NotificationCategory): NotificationCategoryStyle {
    return when (category) {
        NotificationCategory.RESERVATION -> NotificationCategoryStyle(
            label = "Booking",
            icon = Icons.Default.DirectionsCar,
            accent = PrimaryAccent
        )
        NotificationCategory.SESSION -> NotificationCategoryStyle(
            label = "Session",
            icon = Icons.Default.AccessTime,
            accent = AvailableParking
        )
        NotificationCategory.ALERT -> NotificationCategoryStyle(
            label = "Alert",
            icon = Icons.Default.Warning,
            accent = OccupiedParking
        )
        NotificationCategory.SYSTEM -> NotificationCategoryStyle(
            label = "System",
            icon = Icons.Default.NotificationsActive,
            accent = SecondaryAccent
        )
    }
}

private fun formatNotificationTimestamp(iso: String?): String {
    if (iso.isNullOrBlank()) return "Just now"
    val trimmed = iso.trim()
    val instant = runCatching { Instant.parse(trimmed) }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(trimmed).toInstant() }.getOrNull()
        ?: runCatching {
            LocalDateTime.parse(trimmed.replace(' ', 'T'), DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                .toInstant(ZoneOffset.UTC)
        }.getOrNull()
        ?: return trimmed

    return DateTimeFormatter.ofPattern("MMM d, hh:mm a", Locale.getDefault())
        .withZone(ZoneId.systemDefault())
        .format(instant)
}
