package com.parksmart.app.data.remote.ws

import com.parksmart.app.data.local.AuthTokenManager

/**
 * Single session-level coordinator for the authenticated customer's app-wide WebSocket connection.
 *
 * Ensures:
 * - Only one WebSocket connection exists for the current authenticated user.
 * - Unauthenticated launches and Splash/Auth states do not open a connection.
 * - Logout, 401 session invalidation, and account switching promptly disconnect the previous connection.
 * - Navigating across customer screens preserves the shared connection.
 * - Foreground resume restores missing connections once without creating duplicates.
 */
class WebSocketSessionManager(
    private val tokenManager: AuthTokenManager,
    private val webSocketClient: ParkingWebSocketClient
) : AuthTokenManager.SessionLifecycleListener {

    private val lock = Any()
    private var isAuthenticatedSessionActive: Boolean = false
    private var isInForeground: Boolean = true
    private var activeUserId: Int? = tokenManager.currentUser.value?.id
    private var activeToken: String? = tokenManager.getAccessToken()

    init {
        tokenManager.addSessionListener(this)
    }

    /**
     * Marks the current authenticated session as verified/ready for live telemetry
     * (after login, registration, offline fallback confirmation, or Splash token validation)
     * and establishes a single connection if in foreground.
     */
    fun onAuthenticatedSessionReady() {
        val tokenToConnect: String?
        synchronized(lock) {
            val token = tokenManager.getAccessToken()
            val user = tokenManager.currentUser.value
            if (token.isNullOrBlank() || user == null) {
                isAuthenticatedSessionActive = false
                activeUserId = null
                activeToken = null
                webSocketClient.disconnect()
                return
            }

            val accountChanged = (activeUserId != null && activeUserId != user.id) ||
                (activeToken != null && activeToken != token)
            if (accountChanged) {
                webSocketClient.disconnect()
            }

            isAuthenticatedSessionActive = true
            activeUserId = user.id
            activeToken = token
            tokenToConnect = if (isInForeground) token else null
        }

        if (tokenToConnect != null) {
            webSocketClient.connect(tokenToConnect)
        }
    }

    /**
     * Ensures a single active connection exists for a valid authenticated customer.
     * Safe to invoke idempotently from foreground transitions or screens after auth restoration.
     */
    fun ensureConnected() {
        val tokenToConnect: String?
        synchronized(lock) {
            val token = tokenManager.getAccessToken()
            val user = tokenManager.currentUser.value
            if (token.isNullOrBlank() || user == null) {
                isAuthenticatedSessionActive = false
                activeUserId = null
                activeToken = null
                webSocketClient.disconnect()
                return
            }

            val accountChanged = (activeUserId != null && activeUserId != user.id) ||
                (activeToken != null && activeToken != token)
            if (accountChanged) {
                webSocketClient.disconnect()
            }

            isAuthenticatedSessionActive = true
            activeUserId = user.id
            activeToken = token
            tokenToConnect = if (isInForeground) token else null
        }

        if (tokenToConnect != null) {
            webSocketClient.connect(tokenToConnect)
        }
    }

    fun onForeground() {
        val tokenToConnect: String?
        synchronized(lock) {
            isInForeground = true
            val token = tokenManager.getAccessToken()
            val user = tokenManager.currentUser.value
            if (!isAuthenticatedSessionActive || token.isNullOrBlank() || user == null) {
                if (token.isNullOrBlank() || user == null) {
                    webSocketClient.disconnect()
                }
                return
            }
            activeUserId = user.id
            activeToken = token
            tokenToConnect = token
        }
        webSocketClient.connect(tokenToConnect)
    }

    fun onBackground() {
        synchronized(lock) {
            isInForeground = false
        }
        webSocketClient.disconnect()
    }

    override fun onSessionSaved(previousUserId: Int?, newUserId: Int, token: String) {
        val tokenToReconnect: String?
        synchronized(lock) {
            val switchedAccount = (previousUserId != null && previousUserId != newUserId) ||
                (activeUserId != null && activeUserId != newUserId) ||
                (activeToken != null && activeToken != token)

            if (switchedAccount) {
                webSocketClient.disconnect()
            }

            activeUserId = newUserId
            activeToken = token
            tokenToReconnect = if (isAuthenticatedSessionActive && isInForeground && token.isNotBlank()) {
                token
            } else {
                null
            }
        }

        if (tokenToReconnect != null) {
            webSocketClient.connect(tokenToReconnect)
        }
    }

    override fun onSessionCleared(outgoingUserId: Int?) {
        synchronized(lock) {
            isAuthenticatedSessionActive = false
            activeUserId = null
            activeToken = null
        }
        webSocketClient.disconnect()
    }

    fun release() {
        tokenManager.removeSessionListener(this)
    }
}
