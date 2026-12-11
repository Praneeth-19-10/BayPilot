package com.parksmart.app.data.local

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.parksmart.app.data.remote.dto.UserResponseDto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Thread-safe, secure token and session manager.
 * Stores JWT access tokens in hardware-backed EncryptedSharedPreferences where available,
 * and maintains reactive session state. Passwords are NEVER persisted.
 */
class AuthTokenManager(context: Context) {

    interface SessionLifecycleListener {
        fun onSessionSaved(previousUserId: Int?, newUserId: Int, token: String)
        fun onSessionCleared(outgoingUserId: Int?)
    }

    private val appContext: Context = context.applicationContext
    private val tag = "ParkSmartAuthToken"
    private val json = Json { ignoreUnknownKeys = true }
    private val sessionListeners = CopyOnWriteArraySet<SessionLifecycleListener>()

    fun addSessionListener(listener: SessionLifecycleListener) {
        sessionListeners.add(listener)
    }

    fun removeSessionListener(listener: SessionLifecycleListener) {
        sessionListeners.remove(listener)
    }

    private val prefs: SharedPreferences = try {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "parksmart_secure_session",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (e: Exception) {
        Log.w(tag, "EncryptedSharedPreferences unavailable; falling back to private prefs", e)
        context.getSharedPreferences("parksmart_session_fallback", Context.MODE_PRIVATE)
    }

    private val _tokenState = MutableStateFlow<String?>(getPersistedToken())
    val tokenState: StateFlow<String?> = _tokenState.asStateFlow()

    private val _currentUser = MutableStateFlow<UserResponseDto?>(getPersistedUser())
    val currentUser: StateFlow<UserResponseDto?> = _currentUser.asStateFlow()

    fun getAccessToken(): String? = _tokenState.value

    fun hasValidSession(): Boolean = !_tokenState.value.isNullOrBlank()

    fun saveSession(token: String, user: UserResponseDto) {
        val previousUserId = _currentUser.value?.id
        if (previousUserId != null && previousUserId != user.id) {
            try {
                com.parksmart.app.notifications.NotificationScheduler.getInstance(appContext).onUserLogout(previousUserId)
            } catch (e: Exception) {
                Log.w(tag, "Failed to run logout cleanup for previous user $previousUserId", e)
            }
        }
        prefs.edit()
            .putString(KEY_ACCESS_TOKEN, token)
            .putString(KEY_USER_PROFILE, json.encodeToString(UserResponseDto.serializer(), user))
            .commit()

        _tokenState.value = token
        _currentUser.value = user
        sessionListeners.forEach { listener ->
            try {
                listener.onSessionSaved(previousUserId, user.id, token)
            } catch (e: Exception) {
                Log.w(tag, "Session listener error on saveSession", e)
            }
        }
    }

    fun updateCurrentUser(user: UserResponseDto) {
        prefs.edit()
            .putString(KEY_USER_PROFILE, json.encodeToString(UserResponseDto.serializer(), user))
            .apply()
        _currentUser.value = user
    }

    fun clearSession() {
        val outgoingUserId = _currentUser.value?.id
        if (outgoingUserId != null) {
            try {
                com.parksmart.app.notifications.NotificationScheduler.getInstance(appContext).onUserLogout(outgoingUserId)
            } catch (e: Exception) {
                Log.w(tag, "Failed to run logout cleanup for outgoing user $outgoingUserId", e)
            }
        }
        prefs.edit()
            .remove(KEY_ACCESS_TOKEN)
            .remove(KEY_USER_PROFILE)
            .commit()

        _tokenState.value = null
        _currentUser.value = null
        sessionListeners.forEach { listener ->
            try {
                listener.onSessionCleared(outgoingUserId)
            } catch (e: Exception) {
                Log.w(tag, "Session listener error on clearSession", e)
            }
        }
    }

    private fun getPersistedToken(): String? {
        return prefs.getString(KEY_ACCESS_TOKEN, null)
    }

    private fun getPersistedUser(): UserResponseDto? {
        val raw = prefs.getString(KEY_USER_PROFILE, null) ?: return null
        return try {
            json.decodeFromString(UserResponseDto.serializer(), raw)
        } catch (e: Exception) {
            Log.e(tag, "Failed to decode cached user profile", e)
            null
        }
    }

    companion object {
        private const val KEY_ACCESS_TOKEN = "ps_jwt_access_token"
        private const val KEY_USER_PROFILE = "ps_cached_user_profile"

        @Volatile
        private var instance: AuthTokenManager? = null

        fun getInstance(context: Context): AuthTokenManager {
            return instance ?: synchronized(this) {
                instance ?: AuthTokenManager(context.applicationContext).also { instance = it }
            }
        }

        fun resetForTesting() {
            instance = null
        }
    }
}
