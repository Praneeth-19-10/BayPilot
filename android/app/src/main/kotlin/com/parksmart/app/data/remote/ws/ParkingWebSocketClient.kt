package com.parksmart.app.data.remote.ws

import android.content.Context
import android.util.Log
import com.parksmart.app.BuildConfig
import com.parksmart.app.data.remote.NetworkClient
import com.parksmart.app.data.remote.dto.WebSocketEventDto
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

enum class ConnectionStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING
}

interface WebSocketTransport {
    fun open(request: Request, listener: WebSocketListener): WebSocket
}

private class OkHttpWebSocketTransport(
    private val okHttpClient: OkHttpClient
) : WebSocketTransport {
    override fun open(request: Request, listener: WebSocketListener): WebSocket {
        return okHttpClient.newWebSocket(request, listener)
    }
}

/**
 * Authoritative WebSocket client connected to FastAPI /ws/parking channel.
 * Handles heartbeats, exponential reconnection backoff, generation-isolated socket callbacks,
 * and emits real-time slot occupancy events.
 */
class ParkingWebSocketClient(
    private val context: Context,
    private val transport: WebSocketTransport,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val enableHeartbeat: Boolean = true
) {

    constructor(
        context: Context,
        okHttpClient: OkHttpClient = NetworkClient.getOkHttpClient(context)
    ) : this(
        context = context,
        transport = OkHttpWebSocketTransport(okHttpClient),
        ioDispatcher = Dispatchers.IO,
        enableHeartbeat = true
    )

    private val tag = "ParkSmartWebSocket"
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val stateLock = Any()

    private val _connectionStatus = MutableStateFlow(ConnectionStatus.DISCONNECTED)
    val connectionStatus: StateFlow<ConnectionStatus> = _connectionStatus.asStateFlow()

    private val _events = MutableSharedFlow<WebSocketEventDto>(extraBufferCapacity = 64)
    val events: SharedFlow<WebSocketEventDto> = _events.asSharedFlow()

    private var webSocket: WebSocket? = null
    private var pingJob: Job? = null
    private var reconnectJob: Job? = null
    private var shouldReconnect = false
    private var reconnectAttempt = 0
    private var connectionGeneration = 0L
    private var activeAccessToken: String? = null

    fun connect(accessToken: String? = null) {
        val socketToClose: WebSocket?
        val request: Request
        val generation: Long

        synchronized(stateLock) {
            val normalizedToken = accessToken?.takeIf { it.isNotBlank() }
            val tokenChanged = normalizedToken != null &&
                activeAccessToken != null &&
                normalizedToken != activeAccessToken

            val currentStatus = _connectionStatus.value
            if (!tokenChanged &&
                (currentStatus == ConnectionStatus.CONNECTED || currentStatus == ConnectionStatus.CONNECTING) &&
                webSocket != null
            ) {
                return
            }

            if (normalizedToken != null) {
                activeAccessToken = normalizedToken
            }

            shouldReconnect = true
            reconnectAttempt = 0
            reconnectJob?.cancel()
            reconnectJob = null
            stopHeartbeatLocked()

            socketToClose = webSocket
            webSocket = null
            generation = ++connectionGeneration
            _connectionStatus.value = ConnectionStatus.CONNECTING

            request = buildConnectionRequestLocked()
        }

        closeQuietly(socketToClose, "Replacing WebSocket connection")
        openSocket(request, generation)
    }

    private fun buildConnectionRequestLocked(): Request {
        val wsUrl = NetworkClient.getEffectiveWsUrl(context)
        Log.i(tag, "Connecting to parking telemetry stream at: $wsUrl")
        val builder = Request.Builder().url(wsUrl)
        activeAccessToken?.let { token ->
            builder.header("Authorization", "Bearer $token")
        }
        return builder.build()
    }

    private fun openSocket(request: Request, generation: Long) {
        val openedSocket = transport.open(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                synchronized(stateLock) {
                    if (generation != connectionGeneration) return
                    Log.i(tag, "Authoritative WebSocket connection established successfully")
                    _connectionStatus.value = ConnectionStatus.CONNECTED
                    reconnectAttempt = 0
                    startHeartbeatLocked(webSocket, generation)
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text == "pong") return
                synchronized(stateLock) {
                    if (generation != connectionGeneration) return
                }
                try {
                    val event = NetworkClient.jsonConfig.decodeFromString(WebSocketEventDto.serializer(), text)
                    Log.d(tag, "Received telemetry event: ${event.type ?: event.eventType} for slot: ${event.slotCode}")
                    _events.tryEmit(event)
                } catch (e: Exception) {
                    Log.w(tag, "Ignored unparseable WebSocket message: $text", e)
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                synchronized(stateLock) {
                    if (generation != connectionGeneration) return
                    Log.i(tag, "WebSocket closing code=$code reason=$reason")
                    stopHeartbeatLocked()
                    _connectionStatus.value = ConnectionStatus.DISCONNECTED
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                synchronized(stateLock) {
                    if (generation != connectionGeneration) return
                    Log.i(tag, "WebSocket closed code=$code reason=$reason")
                    stopHeartbeatLocked()
                    this@ParkingWebSocketClient.webSocket = null
                    _connectionStatus.value = ConnectionStatus.DISCONNECTED
                    scheduleReconnectLocked(generation)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                synchronized(stateLock) {
                    if (generation != connectionGeneration) return
                    Log.w(tag, "WebSocket failure: ${t.message}")
                    stopHeartbeatLocked()
                    this@ParkingWebSocketClient.webSocket = null
                    _connectionStatus.value = ConnectionStatus.DISCONNECTED
                    scheduleReconnectLocked(generation)
                }
            }
        })

        synchronized(stateLock) {
            if (generation == connectionGeneration) {
                webSocket = openedSocket
            } else {
                closeQuietly(openedSocket, "Stale WebSocket superseded before registration")
            }
        }
    }

    private fun startHeartbeatLocked(socket: WebSocket, generation: Long) {
        stopHeartbeatLocked()
        if (!enableHeartbeat) return
        pingJob = scope.launch {
            while (isActive) {
                delay(20_000)
                val shouldSend = synchronized(stateLock) {
                    generation == connectionGeneration && shouldReconnect
                }
                if (!shouldSend) break
                try {
                    socket.send("ping")
                } catch (e: Exception) {
                    Log.w(tag, "Failed to send heartbeat ping", e)
                    break
                }
            }
        }
    }

    private fun stopHeartbeatLocked() {
        pingJob?.cancel()
        pingJob = null
    }

    private fun scheduleReconnectLocked(generation: Long) {
        if (!shouldReconnect || generation != connectionGeneration) return
        reconnectJob?.cancel()
        reconnectAttempt++
        val backoffMs = (minOf(1 shl (reconnectAttempt - 1), 30) * 1000L).coerceAtLeast(2000L)
        Log.i(tag, "Scheduling WebSocket reconnect attempt #$reconnectAttempt in ${backoffMs}ms")
        _connectionStatus.value = ConnectionStatus.RECONNECTING
        reconnectJob = scope.launch {
            delay(backoffMs)
            val nextConnection: Pair<Request, Long>? = synchronized(stateLock) {
                if (shouldReconnect && generation == connectionGeneration) {
                    val nextGen = ++connectionGeneration
                    _connectionStatus.value = if (reconnectAttempt > 0) ConnectionStatus.RECONNECTING else ConnectionStatus.CONNECTING
                    buildConnectionRequestLocked() to nextGen
                } else {
                    null
                }
            }
            if (nextConnection != null) {
                openSocket(nextConnection.first, nextConnection.second)
            } else {
                Log.d(tag, "Skipped stale reconnect attempt")
            }
        }
    }

    fun disconnect() {
        val socketToClose: WebSocket?
        synchronized(stateLock) {
            shouldReconnect = false
            ++connectionGeneration
            reconnectAttempt = 0
            activeAccessToken = null
            stopHeartbeatLocked()
            reconnectJob?.cancel()
            reconnectJob = null
            socketToClose = webSocket
            webSocket = null
            _connectionStatus.value = ConnectionStatus.DISCONNECTED
        }
        closeQuietly(socketToClose, "Normal Client Disconnect")
    }

    private fun closeQuietly(socket: WebSocket?, reason: String) {
        if (socket == null) return
        try {
            socket.close(1000, reason)
        } catch (e: Exception) {
            Log.w(tag, "Error closing WebSocket: ${e.message}")
        }
    }

    @androidx.annotation.VisibleForTesting
    fun emitEventForTesting(event: WebSocketEventDto) {
        _events.tryEmit(event)
    }

    @androidx.annotation.VisibleForTesting
    fun setConnectionStatusForTesting(status: ConnectionStatus) {
        synchronized(stateLock) {
            _connectionStatus.value = status
        }
    }
}
