package com.parksmart.app.data.remote

import java.net.URI

enum class DebugEndpointProfile(
    val key: String,
    val displayName: String,
    val baseUrl: String,
    val wsUrl: String
) {
    COMPILED_DEFAULT(
        key = "compiled",
        displayName = "Build Default",
        baseUrl = "",
        wsUrl = ""
    ),
    EMULATOR(
        key = "emulator",
        displayName = "Android Emulator (10.0.2.2)",
        baseUrl = "http://10.0.2.2:8000/",
        wsUrl = "ws://10.0.2.2:8000/ws/parking"
    ),
    USB_REVERSE(
        key = "usb",
        displayName = "Physical Device USB (adb reverse)",
        baseUrl = "http://127.0.0.1:8000/",
        wsUrl = "ws://127.0.0.1:8000/ws/parking"
    );

    companion object {
        fun fromKey(key: String?): DebugEndpointProfile {
            return entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) }
                ?: COMPILED_DEFAULT
        }
    }
}

data class ResolvedEndpoints(
    val baseUrl: String,
    val wsUrl: String,
    val profileKey: String,
    val isDebugOverride: Boolean = false
)

/**
 * Validates release API & WebSocket endpoint configuration against HTTPS/WSS,
 * credential-embedding, local/emulator, and placeholder-domain requirements,
 * and resolves debug endpoint profiles cleanly without hardcoded UI literals.
 */
object EndpointConfigValidator {

    const val EMULATOR_BASE_URL = "http://10.0.2.2:8000/"
    const val EMULATOR_WS_URL = "ws://10.0.2.2:8000/ws/parking"
    const val USB_REVERSE_BASE_URL = "http://127.0.0.1:8000/"
    const val USB_REVERSE_WS_URL = "ws://127.0.0.1:8000/ws/parking"

    fun resolveDebugEndpoints(
        profile: String?,
        customBaseUrl: String?,
        customWsUrl: String?,
        compiledBaseUrl: String = EMULATOR_BASE_URL,
        compiledWsUrl: String = EMULATOR_WS_URL
    ): ResolvedEndpoints {
        val customBase = customBaseUrl?.trim()?.takeIf { it.isNotBlank() }
        val customWs = customWsUrl?.trim()?.takeIf { it.isNotBlank() }
        val normalizedProfile = profile?.trim()?.lowercase()?.takeIf { it.isNotBlank() }

        if (customBase != null || customWs != null) {
            val effectiveBase = normalizeDebugBaseUrl(customBase ?: compiledBaseUrl)
            val effectiveWs = customWs ?: deriveWsUrlFromBaseUrl(effectiveBase)
            return ResolvedEndpoints(
                baseUrl = effectiveBase,
                wsUrl = effectiveWs,
                profileKey = "custom",
                isDebugOverride = true
            )
        }

        return when (normalizedProfile) {
            DebugEndpointProfile.USB_REVERSE.key -> ResolvedEndpoints(
                baseUrl = USB_REVERSE_BASE_URL,
                wsUrl = USB_REVERSE_WS_URL,
                profileKey = DebugEndpointProfile.USB_REVERSE.key,
                isDebugOverride = true
            )
            DebugEndpointProfile.EMULATOR.key -> ResolvedEndpoints(
                baseUrl = EMULATOR_BASE_URL,
                wsUrl = EMULATOR_WS_URL,
                profileKey = DebugEndpointProfile.EMULATOR.key,
                isDebugOverride = true
            )
            else -> ResolvedEndpoints(
                baseUrl = normalizeDebugBaseUrl(compiledBaseUrl.ifBlank { EMULATOR_BASE_URL }),
                wsUrl = compiledWsUrl.ifBlank { EMULATOR_WS_URL },
                profileKey = DebugEndpointProfile.COMPILED_DEFAULT.key,
                isDebugOverride = false
            )
        }
    }

    fun normalizeDebugBaseUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        require(trimmed.isNotBlank()) { "Debug base URL cannot be blank." }
        val uri = URI(trimmed)
        val scheme = uri.scheme?.lowercase()
        require(scheme == "http" || scheme == "https") {
            "Debug base URL must use http:// or https:// (got '${uri.scheme ?: "none"}')."
        }
        require(!uri.host.isNullOrBlank()) { "Debug base URL must include a valid host." }
        return if (trimmed.endsWith("/")) trimmed else "$trimmed/"
    }

    fun deriveWsUrlFromBaseUrl(baseUrl: String): String {
        val normalized = normalizeDebugBaseUrl(baseUrl)
        val uri = URI(normalized)
        val wsScheme = if (uri.scheme.equals("https", ignoreCase = true)) "wss" else "ws"
        val portSegment = if (uri.port > 0) ":${uri.port}" else ""
        return "$wsScheme://${uri.host}$portSegment/ws/parking"
    }

    fun formatEndpointDisplay(url: String?): String {
        val trimmed = url?.trim().orEmpty()
        if (trimmed.isBlank()) return "configured server"
        return try {
            val uri = URI(trimmed)
            val host = uri.host
            if (!host.isNullOrBlank()) {
                if (uri.port > 0) "$host:${uri.port}" else host
            } else {
                trimmed
            }
        } catch (_: Exception) {
            trimmed
        }
    }

    private val blockedExactHosts = setOf(
        "localhost",
        "127.0.0.1",
        "0.0.0.0",
        "::1",
        "10.0.2.2",
        "parksmart.mobility",
        "api.parksmart.mobility",
        "example.com",
        "example.org",
        "example.net"
    )

    private val blockedSuffixes = listOf(
        ".local",
        ".localhost",
        ".internal",
        ".example",
        ".test",
        ".invalid",
        ".parksmart.mobility",
        ".example.com",
        ".example.org",
        ".example.net"
    )

    private val blockedMarkers = setOf("placeholder", "yourdomain", "changeme", "dummy", "fake")

    fun validateReleaseEndpoints(rawBaseUrl: String?, rawWsUrl: String?): String? {
        val baseErr = validateSingleUrl(
            raw = rawBaseUrl,
            requiredScheme = "https",
            label = "BAYPILOT_RELEASE_BASE_URL",
            requireTrailingSlash = true,
            requirePath = false
        )
        if (baseErr != null) return baseErr

        return validateSingleUrl(
            raw = rawWsUrl,
            requiredScheme = "wss",
            label = "BAYPILOT_RELEASE_WS_URL",
            requireTrailingSlash = false,
            requirePath = true
        )
    }

    fun requireValidReleaseConfigIfRelease(isDebug: Boolean, baseUrl: String?, wsUrl: String?) {
        if (isDebug) return
        val error = validateReleaseEndpoints(baseUrl, wsUrl)
        if (error != null) {
            throw IllegalStateException("Invalid release endpoint configuration: $error")
        }
    }

    private fun validateSingleUrl(
        raw: String?,
        requiredScheme: String,
        label: String,
        requireTrailingSlash: Boolean,
        requirePath: Boolean
    ): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isBlank()) {
            return "$label is missing or blank."
        }
        if (trimmed.any { it.isWhitespace() || it == '"' || it == '\\' }) {
            return "$label contains invalid whitespace or escape characters."
        }
        val uri = try {
            URI(trimmed)
        } catch (e: Exception) {
            return "$label is not a valid URI: ${e.message}"
        }
        if (!uri.scheme.equals(requiredScheme, ignoreCase = false)) {
            return "$label must use the '$requiredScheme://' scheme (got '${uri.scheme ?: "none"}')."
        }
        if (!uri.userInfo.isNullOrBlank() || (uri.rawAuthority?.contains('@') == true)) {
            return "$label must not embed credentials or userinfo."
        }
        val host = uri.host?.lowercase()?.trim('.').orEmpty()
        if (host.isBlank() || !host.contains('.')) {
            return "$label must specify a valid public hostname."
        }
        val hostTokens = host.split('.', '-', '_').filter { it.isNotBlank() }.toSet()
        if (
            host in blockedExactHosts ||
            blockedSuffixes.any { host.endsWith(it) } ||
            hostTokens.any { it in blockedMarkers }
        ) {
            return "$label cannot use placeholder, loopback, emulator, or local hostname '$host'."
        }
        if (requireTrailingSlash && !trimmed.endsWith("/")) {
            return "$label must end with '/'."
        }
        if (requirePath && (uri.path.isNullOrBlank() || uri.path == "/")) {
            return "$label must include a WebSocket path such as '/ws/parking'."
        }
        return null
    }
}
