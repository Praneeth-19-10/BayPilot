package com.parksmart.app.data.remote

import android.content.Context
import android.util.Log
import com.parksmart.app.BuildConfig
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.remote.api.AdminApiService
import com.parksmart.app.data.remote.api.ParkSmartApiService
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit

/**
 * Singleton provider for Retrofit and OkHttp networking clients.
 * Attaches JWT Bearer authentication, handles 401 token invalidation,
 * enforces release HTTPS/WSS rules, and supports debug-only endpoint selection.
 */
object NetworkClient {

    private const val TAG = "ParkSmartNetwork"
    private const val PREFS_DEBUG_ENDPOINT = "baypilot_debug_endpoint_prefs"
    private const val KEY_DEBUG_PROFILE = "debug_endpoint_profile"
    private const val KEY_DEBUG_BASE_URL = "debug_custom_base_url"
    private const val KEY_DEBUG_WS_URL = "debug_custom_ws_url"

    val jsonConfig = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
        encodeDefaults = true
    }

    private var apiServiceInstance: ParkSmartApiService? = null
    private var adminApiServiceInstance: AdminApiService? = null
    private var okHttpClientInstance: OkHttpClient? = null
    private var streamingOkHttpClientInstance: OkHttpClient? = null
    private var activeBaseUrl: String? = null
    private var activeAdminBaseUrl: String? = null

    fun resolveEndpoints(context: Context): ResolvedEndpoints {
        if (!BuildConfig.DEBUG) {
            EndpointConfigValidator.requireValidReleaseConfigIfRelease(
                isDebug = false,
                baseUrl = BuildConfig.BASE_URL,
                wsUrl = BuildConfig.WS_URL
            )
            return ResolvedEndpoints(
                baseUrl = BuildConfig.BASE_URL,
                wsUrl = BuildConfig.WS_URL,
                profileKey = "release",
                isDebugOverride = false
            )
        }

        val prefs = context.applicationContext.getSharedPreferences(PREFS_DEBUG_ENDPOINT, Context.MODE_PRIVATE)
        val savedProfile = prefs.getString(KEY_DEBUG_PROFILE, null)
        val customBase = prefs.getString(KEY_DEBUG_BASE_URL, null)
        val customWs = prefs.getString(KEY_DEBUG_WS_URL, null)

        return EndpointConfigValidator.resolveDebugEndpoints(
            profile = savedProfile,
            customBaseUrl = customBase,
            customWsUrl = customWs,
            compiledBaseUrl = BuildConfig.BASE_URL,
            compiledWsUrl = BuildConfig.WS_URL
        )
    }

    fun getEffectiveBaseUrl(context: Context): String = resolveEndpoints(context).baseUrl

    fun getEffectiveWsUrl(context: Context): String = resolveEndpoints(context).wsUrl

    fun getEffectiveEndpointDisplay(context: Context): String {
        return EndpointConfigValidator.formatEndpointDisplay(getEffectiveBaseUrl(context))
    }

    fun getSelectedDebugProfile(context: Context): DebugEndpointProfile {
        if (!BuildConfig.DEBUG) return DebugEndpointProfile.COMPILED_DEFAULT
        val prefs = context.applicationContext.getSharedPreferences(PREFS_DEBUG_ENDPOINT, Context.MODE_PRIVATE)
        return DebugEndpointProfile.fromKey(prefs.getString(KEY_DEBUG_PROFILE, null))
    }

    /**
     * Updates the debug-only connectivity profile (e.g. Emulator vs USB Reverse) and rebuilds
     * Retrofit on next API call. Ignored completely in release builds.
     */
    fun setDebugEndpointProfile(context: Context, profile: DebugEndpointProfile) {
        if (!BuildConfig.DEBUG) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_DEBUG_ENDPOINT, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        if (profile == DebugEndpointProfile.COMPILED_DEFAULT) {
            editor.remove(KEY_DEBUG_PROFILE)
                .remove(KEY_DEBUG_BASE_URL)
                .remove(KEY_DEBUG_WS_URL)
        } else {
            editor.putString(KEY_DEBUG_PROFILE, profile.key)
                .remove(KEY_DEBUG_BASE_URL)
                .remove(KEY_DEBUG_WS_URL)
        }
        editor.commit()
        resetCachedClients()
    }

    fun setCustomDebugEndpoints(context: Context, baseUrl: String, wsUrl: String? = null) {
        if (!BuildConfig.DEBUG) return
        val normalizedBase = EndpointConfigValidator.normalizeDebugBaseUrl(baseUrl)
        val resolvedWs = wsUrl?.trim()?.takeIf { it.isNotBlank() }
            ?: EndpointConfigValidator.deriveWsUrlFromBaseUrl(normalizedBase)
        context.applicationContext
            .getSharedPreferences(PREFS_DEBUG_ENDPOINT, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DEBUG_PROFILE, "custom")
            .putString(KEY_DEBUG_BASE_URL, normalizedBase)
            .putString(KEY_DEBUG_WS_URL, resolvedWs)
            .commit()
        resetCachedClients()
    }

    fun resetCachedClients() {
        synchronized(this) {
            apiServiceInstance = null
            adminApiServiceInstance = null
            activeBaseUrl = null
            activeAdminBaseUrl = null
        }
    }

    fun resetForTesting(context: Context? = null) {
        synchronized(this) {
            apiServiceInstance = null
            adminApiServiceInstance = null
            okHttpClientInstance = null
            streamingOkHttpClientInstance = null
            activeBaseUrl = null
            activeAdminBaseUrl = null
        }
        if (context != null && BuildConfig.DEBUG) {
            context.applicationContext
                .getSharedPreferences(PREFS_DEBUG_ENDPOINT, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .commit()
        }
    }

    fun getOkHttpClient(context: Context): OkHttpClient {
        return okHttpClientInstance ?: synchronized(this) {
            okHttpClientInstance ?: buildOkHttpClient(context).also { okHttpClientInstance = it }
        }
    }

    fun getStreamingOkHttpClient(context: Context): OkHttpClient {
        return streamingOkHttpClientInstance ?: synchronized(this) {
            streamingOkHttpClientInstance ?: getOkHttpClient(context).newBuilder()
                .apply {
                    interceptors().removeAll { it is HttpLoggingInterceptor }
                }
                .addInterceptor(
                    HttpLoggingInterceptor().apply {
                        level = if (BuildConfig.DEBUG) HttpLoggingInterceptor.Level.HEADERS else HttpLoggingInterceptor.Level.NONE
                    }
                )
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .writeTimeout(180, TimeUnit.SECONDS)
                .build()
                .also { streamingOkHttpClientInstance = it }
        }
    }

    fun getApiService(context: Context): ParkSmartApiService {
        val desiredBaseUrl = getEffectiveBaseUrl(context)
        return synchronized(this) {
            val current = apiServiceInstance
            if (current != null && activeBaseUrl == desiredBaseUrl) {
                current
            } else {
                buildRetrofit(context, desiredBaseUrl)
                    .create(ParkSmartApiService::class.java)
                    .also {
                        apiServiceInstance = it
                        activeBaseUrl = desiredBaseUrl
                    }
            }
        }
    }

    fun getAdminApiService(context: Context): AdminApiService {
        val desiredBaseUrl = getEffectiveBaseUrl(context)
        return synchronized(this) {
            val current = adminApiServiceInstance
            if (current != null && activeAdminBaseUrl == desiredBaseUrl) {
                current
            } else {
                buildRetrofit(context, desiredBaseUrl, useStreamingClient = true)
                    .create(AdminApiService::class.java)
                    .also {
                        adminApiServiceInstance = it
                        activeAdminBaseUrl = desiredBaseUrl
                    }
            }
        }
    }

    private fun buildOkHttpClient(context: Context): OkHttpClient {
        val appContext = context.applicationContext

        val authInterceptor = Interceptor { chain ->
            val tokenManager = AuthTokenManager.getInstance(appContext)
            val original = chain.request()
            val token = tokenManager.getAccessToken()

            val requestBuilder = original.newBuilder()
            if (!token.isNullOrBlank() && original.header("Authorization") == null) {
                requestBuilder.header("Authorization", "Bearer $token")
            }

            val response = chain.proceed(requestBuilder.build())

            // If the server returns 401 Unauthorized on an authenticated request, clear session
            if (response.code == 401 && !token.isNullOrBlank()) {
                val path = original.url.encodedPath
                // Do not auto-clear if login itself returned 401 (invalid credentials)
                if (!path.endsWith("/login")) {
                    Log.w(TAG, "Received 401 Unauthorized on $path; clearing expired session")
                    tokenManager.clearSession()
                }
            }

            response
        }

        val loggingInterceptor = HttpLoggingInterceptor().apply {
            level = if (BuildConfig.DEBUG) {
                HttpLoggingInterceptor.Level.BODY
            } else {
                HttpLoggingInterceptor.Level.NONE
            }
        }

        return OkHttpClient.Builder()
            .addInterceptor(authInterceptor)
            .addInterceptor(loggingInterceptor)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private fun buildRetrofit(
        context: Context,
        resolvedBaseUrl: String,
        useStreamingClient: Boolean = false
    ): Retrofit {
        val resolved = resolveEndpoints(context)
        EndpointConfigValidator.requireValidReleaseConfigIfRelease(
            isDebug = BuildConfig.DEBUG,
            baseUrl = resolved.baseUrl,
            wsUrl = resolved.wsUrl
        )

        val contentType = "application/json".toMediaType()
        val client = if (useStreamingClient) getStreamingOkHttpClient(context) else getOkHttpClient(context)

        val baseUrl = resolvedBaseUrl.let {
            if (it.endsWith("/")) it else "$it/"
        }

        Log.i(TAG, "Configuring Retrofit with authoritative base URL: $baseUrl (profile=${resolved.profileKey})")

        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(jsonConfig.asConverterFactory(contentType))
            .build()
    }
}
