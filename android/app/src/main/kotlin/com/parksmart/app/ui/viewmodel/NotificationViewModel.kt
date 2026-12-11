package com.parksmart.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.parksmart.app.data.model.NotificationCategory
import com.parksmart.app.data.model.NotificationItem
import com.parksmart.app.data.repository.ParkSmartRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

enum class NotificationFilter(val label: String) {
    ALL("All"),
    UNREAD("Unread"),
    RESERVATIONS("Bookings"),
    SESSIONS("Sessions"),
    ALERTS("Alerts")
}

sealed interface NotificationNavigationTarget {
    data object Bookings : NotificationNavigationTarget
    data object ActiveSession : NotificationNavigationTarget
    data class DetailOnly(val notification: NotificationItem, val reason: String? = null) : NotificationNavigationTarget
}

data class NotificationUiState(
    val isLoading: Boolean = false,
    val notifications: List<NotificationItem> = emptyList(),
    val groupedNotifications: Map<String, List<NotificationItem>> = emptyMap(),
    val selectedFilter: NotificationFilter = NotificationFilter.ALL,
    val unreadCount: Int = 0,
    val markingIds: Set<Int> = emptySet(),
    val isMarkingAll: Boolean = false,
    val errorMessage: String? = null,
    val ownerUserId: Int? = null
)

class NotificationViewModel(
    private val repository: ParkSmartRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        NotificationUiState(ownerUserId = repository.currentUser.value?.id)
    )
    val uiState: StateFlow<NotificationUiState> = _uiState.asStateFlow()

    init {
        loadNotifications()
        observeAccountSwitch()
    }

    private fun observeAccountSwitch() {
        viewModelScope.launch {
            repository.currentUser.collect { user ->
                val newId = user?.id
                if (newId != _uiState.value.ownerUserId) {
                    _uiState.update {
                        NotificationUiState(ownerUserId = newId)
                    }
                    if (newId != null) {
                        loadNotifications()
                    }
                }
            }
        }
    }

    fun loadNotifications() {
        val activeUid = repository.currentUser.value?.id
        if (!repository.isLoggedIn() || activeUid == null || activeUid <= 0) {
            _uiState.update {
                NotificationUiState(
                    isLoading = false,
                    errorMessage = "Authentication required to load notifications.",
                    ownerUserId = null
                )
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null, ownerUserId = activeUid) }
            val result = repository.getNotifications()
            result.fold(
                onSuccess = { items ->
                    val latestUid = repository.currentUser.value?.id
                    if (!repository.isLoggedIn() || latestUid == null || latestUid != activeUid) {
                        return@fold
                    }
                    val ownedItems = items.filter { it.userId == activeUid }
                    val unread = ownedItems.count { !it.isRead }
                    val grouped = applyFilterAndGroup(ownedItems, _uiState.value.selectedFilter)
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            notifications = ownedItems,
                            groupedNotifications = grouped,
                            unreadCount = unread,
                            errorMessage = null,
                            ownerUserId = activeUid
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = err.message ?: "Failed to load notifications"
                        )
                    }
                }
            )
        }
    }

    fun selectFilter(filter: NotificationFilter) {
        _uiState.update { state ->
            state.copy(
                selectedFilter = filter,
                groupedNotifications = applyFilterAndGroup(state.notifications, filter)
            )
        }
    }

    fun markAsRead(notificationId: Int, onComplete: ((Boolean) -> Unit)? = null) {
        val currentState = _uiState.value
        val target = currentState.notifications.find { it.id == notificationId } ?: return
        if (target.isRead || notificationId in currentState.markingIds) {
            onComplete?.invoke(true)
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    markingIds = it.markingIds + notificationId,
                    errorMessage = null
                )
            }
            val result = repository.markNotificationRead(notificationId)
            result.fold(
                onSuccess = {
                    _uiState.update { state ->
                        val updated = state.notifications.map {
                            if (it.id == notificationId) it.copy(isRead = true) else it
                        }
                        state.copy(
                            notifications = updated,
                            groupedNotifications = applyFilterAndGroup(updated, state.selectedFilter),
                            unreadCount = updated.count { !it.isRead },
                            markingIds = state.markingIds - notificationId,
                            errorMessage = null
                        )
                    }
                    onComplete?.invoke(true)
                },
                onFailure = { err ->
                    // Never mark locally as permanently read when backend request fails
                    _uiState.update { state ->
                        state.copy(
                            markingIds = state.markingIds - notificationId,
                            errorMessage = err.message ?: "Failed to mark notification as read"
                        )
                    }
                    onComplete?.invoke(false)
                }
            )
        }
    }

    fun markAllAsRead(onComplete: ((Boolean) -> Unit)? = null) {
        val currentState = _uiState.value
        if (currentState.isMarkingAll || currentState.unreadCount == 0) return

        viewModelScope.launch {
            _uiState.update { it.copy(isMarkingAll = true, errorMessage = null) }
            val result = repository.markAllNotificationsRead()
            result.fold(
                onSuccess = {
                    _uiState.update { state ->
                        val updated = state.notifications.map { it.copy(isRead = true) }
                        state.copy(
                            notifications = updated,
                            groupedNotifications = applyFilterAndGroup(updated, state.selectedFilter),
                            unreadCount = 0,
                            isMarkingAll = false,
                            errorMessage = null
                        )
                    }
                    onComplete?.invoke(true)
                },
                onFailure = { err ->
                    // Preserve unread state cleanly when backend fails
                    _uiState.update { state ->
                        state.copy(
                            isMarkingAll = false,
                            errorMessage = err.message ?: "Failed to mark all notifications as read"
                        )
                    }
                    onComplete?.invoke(false)
                }
            )
        }
    }

    /**
     * Marks notification read if unread and safely resolves a verified in-app destination
     * belonging to the authenticated account. Falls back to DetailOnly when unknown or unavailable.
     */
    fun onNotificationClicked(
        notification: NotificationItem,
        onTargetResolved: (NotificationNavigationTarget) -> Unit
    ) {
        val activeUserId = repository.currentUser.value?.id
        if (!repository.isLoggedIn() || activeUserId == null || activeUserId <= 0 || notification.userId != activeUserId) {
            onTargetResolved(
                NotificationNavigationTarget.DetailOnly(
                    notification = notification,
                    reason = "Notification does not belong to the active account."
                )
            )
            return
        }

        if (!notification.isRead) {
            markAsRead(notification.id)
        }

        viewModelScope.launch {
            val target = resolveVerifiedNavigationTarget(notification, activeUserId)
            onTargetResolved(target)
        }
    }

    private suspend fun resolveVerifiedNavigationTarget(
        notification: NotificationItem,
        activeUserId: Int
    ): NotificationNavigationTarget {
        val refCode = notification.referenceCode
        val combinedText = "${notification.title} ${notification.message}".lowercase()

        val looksLikeSession = notification.type == NotificationCategory.SESSION ||
            refCode?.startsWith("SES-") == true ||
            "grace period" in combinedText ||
            "overstay" in combinedText ||
            "checked in" in combinedText ||
            "parking window" in combinedText

        val looksLikeReservation = notification.type == NotificationCategory.RESERVATION ||
            refCode?.startsWith("RES-") == true ||
            "reservation" in combinedText ||
            "hold" in combinedText ||
            "fastpass" in combinedText ||
            "booking" in combinedText

        if (looksLikeSession) {
            val activeSession = repository.getActiveSession().getOrNull()
            val ownsActiveSession = activeSession != null &&
                activeSession.userId == activeUserId &&
                (refCode == null || !refCode.startsWith("SES-") || activeSession.sessionCode.equals(refCode, ignoreCase = true))

            if (ownsActiveSession) {
                return NotificationNavigationTarget.ActiveSession
            }

            // Session already completed or historical — route to Bookings History if user has past sessions
            val history = repository.getSessionHistory().getOrNull().orEmpty()
                .filter { it.userId == activeUserId }
            val matchesHistory = history.isNotEmpty() &&
                (refCode == null || !refCode.startsWith("SES-") || history.any { it.sessionCode.equals(refCode, ignoreCase = true) })
            if (matchesHistory) {
                return NotificationNavigationTarget.Bookings
            }
            return NotificationNavigationTarget.DetailOnly(
                notification = notification,
                reason = "This parking session is no longer active."
            )
        }

        if (looksLikeReservation) {
            val reservations = repository.getMyReservations().getOrNull().orEmpty()
                .filter { it.userId == null || it.userId == activeUserId }
            val hasMatching = reservations.isNotEmpty() &&
                (refCode == null || !refCode.startsWith("RES-") || reservations.any { it.reservationCode.equals(refCode, ignoreCase = true) })
            if (hasMatching) {
                return NotificationNavigationTarget.Bookings
            }
            return NotificationNavigationTarget.DetailOnly(
                notification = notification,
                reason = "Referenced reservation is unavailable for the signed-in account."
            )
        }

        return NotificationNavigationTarget.DetailOnly(notification = notification)
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    private fun applyFilterAndGroup(
        items: List<NotificationItem>,
        filter: NotificationFilter
    ): Map<String, List<NotificationItem>> {
        val filtered = when (filter) {
            NotificationFilter.ALL -> items
            NotificationFilter.UNREAD -> items.filter { !it.isRead }
            NotificationFilter.RESERVATIONS -> items.filter { it.type == NotificationCategory.RESERVATION }
            NotificationFilter.SESSIONS -> items.filter { it.type == NotificationCategory.SESSION }
            NotificationFilter.ALERTS -> items.filter { it.type == NotificationCategory.ALERT }
        }
        return groupNotificationsByDate(filtered)
    }

    private fun groupNotificationsByDate(items: List<NotificationItem>): Map<String, List<NotificationItem>> {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val yesterday = today.minusDays(1)

        val map = linkedMapOf<String, MutableList<NotificationItem>>(
            "Today" to mutableListOf(),
            "Yesterday" to mutableListOf(),
            "Earlier" to mutableListOf()
        )

        for (item in items) {
            val instant = parseIsoToInstant(item.createdAt)
            if (instant == null) {
                map["Earlier"]?.add(item)
                continue
            }
            val itemDate = instant.atZone(zone).toLocalDate()
            when (itemDate) {
                today -> map["Today"]?.add(item)
                yesterday -> map["Yesterday"]?.add(item)
                else -> map["Earlier"]?.add(item)
            }
        }
        return map.filterValues { it.isNotEmpty() }
    }

    private fun parseIsoToInstant(iso: String?): Instant? {
        if (iso.isNullOrBlank()) return null
        val trimmed = iso.trim()
        return runCatching { Instant.parse(trimmed) }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(trimmed).toInstant() }.getOrNull()
            ?: runCatching {
                LocalDateTime.parse(trimmed.replace(' ', 'T'), DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                    .toInstant(ZoneOffset.UTC)
            }.getOrNull()
    }
}
