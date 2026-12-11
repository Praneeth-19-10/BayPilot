package com.parksmart.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.parksmart.app.data.model.ActiveSessionDetail
import com.parksmart.app.data.model.Booking
import com.parksmart.app.data.model.Mall
import com.parksmart.app.data.remote.ws.ConnectionStatus
import com.parksmart.app.data.repository.ParkSmartRepository
import com.parksmart.app.notifications.NotificationScheduler
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class HomeUiState(
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val malls: List<Mall> = emptyList(),
    val filteredMalls: List<Mall> = emptyList(),
    val activeSession: ActiveSessionDetail? = null,
    val activeBooking: Booking? = null,
    val unreadNotificationCount: Int = 0,
    val searchQuery: String = "",
    val selectedFilter: String = "All Facilities",
    val errorMessage: String? = null,
    val isLiveBackendData: Boolean = false,
    val connectionStatus: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val lastUpdatedMillis: Long? = null
)

class HomeViewModel(
    private val repository: ParkSmartRepository,
    enablePolling: Boolean = true,
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
    private val freshnessWindowMs: Long = DEFAULT_FRESHNESS_WINDOW_MS
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private var pollingJob: Job? = null
    private var loadJob: Job? = null
    private var activeLoadMutationVersion: Long = -1L
    private var pendingResyncAfterInflight: Boolean = false
    private var lastSyncedMutationVersion: Long = repository.mutationVersion
    private var boundUserId: Int? = repository.currentUser.value?.id

    init {
        // Isolate user-scoped Home cards when session clears or account switches
        viewModelScope.launch {
            repository.currentUser.collect { user ->
                val incomingUserId = user?.id
                if (incomingUserId != boundUserId) {
                    boundUserId = incomingUserId
                    if (incomingUserId == null) {
                        _uiState.update {
                            it.copy(
                                activeSession = null,
                                activeBooking = null,
                                unreadNotificationCount = 0
                            )
                        }
                    } else {
                        _uiState.update {
                            it.copy(
                                activeSession = null,
                                activeBooking = null,
                                unreadNotificationCount = 0
                            )
                        }
                        loadData(silentSync = true)
                    }
                }
            }
        }

        // Observe authoritative WebSocket connection telemetry
        viewModelScope.launch {
            repository.webSocketClient.connectionStatus.collect { status ->
                _uiState.update { it.copy(connectionStatus = status) }
            }
        }

        // Listen for live occupancy and session events to trigger incremental sync
        viewModelScope.launch {
            repository.webSocketClient.events.collect {
                if (!repository.isLoggedIn() || repository.currentUser.value?.id != boundUserId) {
                    return@collect
                }
                // Debounce / refresh data silently without full-screen spinners
                loadData(silentSync = true)
            }
        }

        // Initial authoritative data load
        loadData()

        // Fallback polling: polls every 30 seconds to guarantee fresh numbers even if WS is blocked
        if (enablePolling) {
            startPolling()
        }
    }

    /**
     * Triggers a silent refresh only when cached Home data is missing/non-live, older than the
     * freshness threshold, or invalidated by a subsequent reservation/session/notification mutation.
     * In-flight requests are coalesced so returning to Home never fires redundant duplicate batches.
     */
    fun refreshIfStale(force: Boolean = false) {
        val state = _uiState.value
        val hasPendingMutation = repository.mutationVersion != lastSyncedMutationVersion
        val ageMs = state.lastUpdatedMillis?.let { nowProvider() - it } ?: Long.MAX_VALUE
        val isStale = state.malls.isEmpty() || !state.isLiveBackendData || ageMs >= freshnessWindowMs
        if (force || hasPendingMutation || isStale) {
            loadData(silentSync = state.malls.isNotEmpty())
        }
    }

    fun loadData(isRefresh: Boolean = false, silentSync: Boolean = false) {
        val capturedMutationVersion = repository.mutationVersion
        val existingJob = loadJob
        if (existingJob?.isActive == true) {
            if (isRefresh || capturedMutationVersion != activeLoadMutationVersion) {
                pendingResyncAfterInflight = true
            }
            return
        }

        activeLoadMutationVersion = capturedMutationVersion
        pendingResyncAfterInflight = false

        loadJob = viewModelScope.launch {
            if (!silentSync) {
                _uiState.update {
                    if (isRefresh) it.copy(isRefreshing = true, errorMessage = null)
                    else it.copy(isLoading = it.malls.isEmpty(), errorMessage = null)
                }
            }

            // 1. Fetch Malls from verified backend
            val mallsResult = repository.getMalls()
            mallsResult.fold(
                onSuccess = { mallsList ->
                    _uiState.update { state ->
                        state.copy(
                            isLoading = false,
                            isRefreshing = false,
                            malls = mallsList,
                            filteredMalls = filterMalls(mallsList, state.searchQuery, state.selectedFilter),
                            isLiveBackendData = true,
                            errorMessage = null,
                            lastUpdatedMillis = nowProvider()
                        )
                    }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isRefreshing = false,
                            errorMessage = if (it.malls.isEmpty()) error.message else null,
                            isLiveBackendData = false
                        )
                    }
                }
            )

            // 2. Fetch Active Parking Session (authoritative live session)
            val sessionResult = repository.getActiveSession()
            val activeSession = sessionResult.getOrNull()
            _uiState.update { it.copy(activeSession = activeSession) }

            // 3. Fetch User Reservations for hold reminder reconciliation and upcoming hold card
            val resResult = repository.getMyReservations()
            resResult.onSuccess { bookings ->
                val upcoming = bookings.firstOrNull { it.status == "CONFIRMED" }
                val currentUserId = repository.currentUser.value?.id
                if (currentUserId != null) {
                    NotificationScheduler.getInstance(repository.appContext).reconcileReservations(bookings, currentUserId)
                }
                _uiState.update { it.copy(activeBooking = upcoming) }
            }

            // 4. Fetch Unread Notifications Count
            val notifsResult = repository.getNotifications()
            notifsResult.onSuccess { notifs ->
                val unread = notifs.count { !it.isRead }
                _uiState.update { it.copy(unreadNotificationCount = unread) }
            }

            if (mallsResult.isSuccess && sessionResult.isSuccess && resResult.isSuccess && notifsResult.isSuccess) {
                lastSyncedMutationVersion = capturedMutationVersion
            }

            val shouldResync = pendingResyncAfterInflight || repository.mutationVersion != lastSyncedMutationVersion
            pendingResyncAfterInflight = false
            loadJob = null
            if (shouldResync && repository.mutationVersion != capturedMutationVersion) {
                loadData(silentSync = true)
            }
        }
    }

    private fun startPolling() {
        pollingJob?.cancel()
        pollingJob = viewModelScope.launch {
            while (isActive) {
                delay(30_000)
                loadData(silentSync = true)
            }
        }
    }

    fun stopPolling() {
        pollingJob?.cancel()
        pollingJob = null
    }

    fun onSearchQueryChanged(query: String) {
        _uiState.update { state ->
            state.copy(
                searchQuery = query,
                filteredMalls = filterMalls(state.malls, query, state.selectedFilter)
            )
        }
    }

    fun onFilterSelected(filter: String) {
        _uiState.update { state ->
            state.copy(
                selectedFilter = filter,
                filteredMalls = filterMalls(state.malls, state.searchQuery, filter)
            )
        }
    }

    fun clearSearch() {
        onSearchQueryChanged("")
    }

    fun clearAllFilters() {
        _uiState.update { state ->
            state.copy(
                searchQuery = "",
                selectedFilter = "All Facilities",
                filteredMalls = filterMalls(state.malls, "", "All Facilities")
            )
        }
    }

    private fun filterMalls(malls: List<Mall>, query: String, filter: String): List<Mall> {
        val queryTrimmed = query.trim()
        return malls.filter { mall ->
            val matchesQuery = queryTrimmed.isBlank() ||
                    mall.name.contains(queryTrimmed, ignoreCase = true) ||
                    mall.address.contains(queryTrimmed, ignoreCase = true) ||
                    mall.city.contains(queryTrimmed, ignoreCase = true)

            val matchesFilter = when (filter) {
                "EV Charging" -> mall.evChargingAvailable
                "Accessible Parking" -> mall.accessibleParkingAvailable
                "Available Spots" -> mall.availableSpots > 0
                else -> true
            }

            matchesQuery && matchesFilter
        }
    }

    override fun onCleared() {
        super.onCleared()
        pollingJob?.cancel()
        loadJob?.cancel()
    }

    companion object {
        const val DEFAULT_FRESHNESS_WINDOW_MS = 10_000L
    }
}
