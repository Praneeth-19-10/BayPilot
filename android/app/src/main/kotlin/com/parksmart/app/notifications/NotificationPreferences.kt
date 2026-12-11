package com.parksmart.app.notifications

import android.content.Context
import android.content.SharedPreferences
import com.parksmart.app.data.local.AuthTokenManager

/**
 * Manages user-scoped notification preferences, account-scoped deduplication history,
 * and device-level accessibility settings.
 *
 * Account Scoping Architecture:
 * - Notification category preferences are scoped per account: "u_${userId}_pref_${category}".
 * - Deduplication keys are scoped per account: "u_${userId}_sent_${key}".
 *   They survive logout and re-login to guarantee that already-delivered reminders are not repeated.
 * - Posted notification IDs are tracked per account ("u_${userId}_posted_notifs") and cleared on logout.
 * - Global accessibility preferences (reduced motion, haptic feedback) remain device-level.
 */
class NotificationPreferences private constructor(private val context: Context) {

    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    private fun getActiveUserId(): Int? {
        return try {
            val tokenManager = AuthTokenManager.getInstance(context)
            if (!tokenManager.hasValidSession()) return null
            tokenManager.currentUser.value?.id?.takeIf { it > 0 }
        } catch (e: Exception) {
            null
        }
    }

    // --- Account-Scoped Category Preferences ---

    fun isExpiryRemindersEnabled(userId: Int? = null): Boolean {
        val uid = userId ?: getActiveUserId()
        return if (uid != null && uid > 0) {
            prefs.getBoolean("u_${uid}_pref_expiry_reminders", true)
        } else {
            false
        }
    }

    fun setExpiryRemindersEnabled(userId: Int? = null, enabled: Boolean) {
        val uid = userId ?: getActiveUserId()
        if (uid != null && uid > 0) {
            prefs.edit().putBoolean("u_${uid}_pref_expiry_reminders", enabled).apply()
        }
    }

    fun isGracePeriodAlertsEnabled(userId: Int? = null): Boolean {
        val uid = userId ?: getActiveUserId()
        return if (uid != null && uid > 0) {
            prefs.getBoolean("u_${uid}_pref_grace_alerts", true)
        } else {
            false
        }
    }

    fun setGracePeriodAlertsEnabled(userId: Int? = null, enabled: Boolean) {
        val uid = userId ?: getActiveUserId()
        if (uid != null && uid > 0) {
            prefs.edit().putBoolean("u_${uid}_pref_grace_alerts", enabled).apply()
        }
    }

    fun isOverstayWarningsEnabled(userId: Int? = null): Boolean {
        val uid = userId ?: getActiveUserId()
        return if (uid != null && uid > 0) {
            prefs.getBoolean("u_${uid}_pref_overstay_warnings", true)
        } else {
            false
        }
    }

    fun setOverstayWarningsEnabled(userId: Int? = null, enabled: Boolean) {
        val uid = userId ?: getActiveUserId()
        if (uid != null && uid > 0) {
            prefs.edit().putBoolean("u_${uid}_pref_overstay_warnings", enabled).apply()
        }
    }

    fun isCheckInAlertsEnabled(userId: Int? = null): Boolean {
        val uid = userId ?: getActiveUserId()
        return if (uid != null && uid > 0) {
            prefs.getBoolean("u_${uid}_pref_checkin_alerts", true)
        } else {
            false
        }
    }

    fun setCheckInAlertsEnabled(userId: Int? = null, enabled: Boolean) {
        val uid = userId ?: getActiveUserId()
        if (uid != null && uid > 0) {
            prefs.edit().putBoolean("u_${uid}_pref_checkin_alerts", enabled).apply()
        }
    }

    var expiryReminders: Boolean
        get() = isExpiryRemindersEnabled()
        set(value) = setExpiryRemindersEnabled(enabled = value)

    var gracePeriodAlerts: Boolean
        get() = isGracePeriodAlertsEnabled()
        set(value) = setGracePeriodAlertsEnabled(enabled = value)

    var overstayWarnings: Boolean
        get() = isOverstayWarningsEnabled()
        set(value) = setOverstayWarningsEnabled(enabled = value)

    var checkInAlerts: Boolean
        get() = isCheckInAlertsEnabled()
        set(value) = setCheckInAlertsEnabled(enabled = value)

    // --- Device-Global Accessibility Settings ---

    var reducedMotion: Boolean
        get() = prefs.getBoolean(KEY_REDUCED_MOTION, false)
        set(value) = prefs.edit().putBoolean(KEY_REDUCED_MOTION, value).apply()

    var hapticFeedback: Boolean
        get() = prefs.getBoolean(KEY_HAPTIC, true)
        set(value) = prefs.edit().putBoolean(KEY_HAPTIC, value).apply()

    fun isNotificationCategoryEnabled(category: String, userId: Int? = null): Boolean {
        val uid = userId ?: getActiveUserId()
        if (uid == null || uid <= 0) return false
        return when (category) {
            "reminders" -> isExpiryRemindersEnabled(uid)
            "grace" -> isGracePeriodAlertsEnabled(uid)
            "overstay" -> isOverstayWarningsEnabled(uid)
            "checkin" -> isCheckInAlertsEnabled(uid)
            else -> true
        }
    }

    // --- Account-Scoped Deduplication History (Persists across logout) ---

    fun isNotificationSent(userId: Int, key: String): Boolean {
        if (userId <= 0) return false
        return prefs.getBoolean("u_${userId}_sent_$key", false)
    }

    fun markNotificationSent(userId: Int, key: String) {
        if (userId <= 0) return
        prefs.edit()
            .putBoolean("u_${userId}_sent_$key", true)
            .putLong("u_${userId}_sent_${key}_ts", System.currentTimeMillis())
            .apply()
    }

    fun clearNotificationSent(userId: Int, key: String) {
        prefs.edit()
            .remove("u_${userId}_sent_$key")
            .remove("u_${userId}_sent_${key}_ts")
            .apply()
    }

    /**
     * Safely prunes deduplication history for a specific reservation once it reaches
     * a terminal state (CONFIRMED, CHECKED_IN, CANCELLED, or EXPIRED).
     */
    fun pruneReservationDeduplication(userId: Int, reservationId: Int) {
        val editor = prefs.edit()
        val prefix = "u_${userId}_sent_hold_${reservationId}_"
        for (entry in prefs.all.keys) {
            if (entry.startsWith(prefix)) {
                editor.remove(entry)
            }
        }
        editor.apply()
    }

    /**
     * Prunes historical deduplication entries older than 48 hours (TTL policy).
     */
    fun pruneExpiredDeduplicationKeys(userId: Int, nowMillis: Long = System.currentTimeMillis(), ttlMillis: Long = 48 * 3600 * 1000L) {
        val editor = prefs.edit()
        val tsPrefix = "u_${userId}_sent_"
        val tsSuffix = "_ts"
        for ((key, value) in prefs.all) {
            if (key.startsWith(tsPrefix) && key.endsWith(tsSuffix) && value is Long) {
                if (nowMillis - value > ttlMillis) {
                    val baseKey = key.removeSuffix(tsSuffix)
                    editor.remove(key)
                    editor.remove(baseKey)
                }
            }
        }
        editor.apply()
    }

    // --- Posted Notification Registry (Dismissed from system bar on logout) ---

    fun recordPostedNotification(userId: Int, notificationId: Int) {
        if (userId <= 0) return
        val key = "u_${userId}_posted_notifs"
        val existing = prefs.getStringSet(key, emptySet())?.toMutableSet() ?: mutableSetOf()
        existing.add(notificationId.toString())
        prefs.edit().putStringSet(key, existing).apply()
    }

    fun getPostedNotificationIds(userId: Int): Set<Int> {
        if (userId <= 0) return emptySet()
        val key = "u_${userId}_posted_notifs"
        val raw = prefs.getStringSet(key, emptySet()) ?: emptySet()
        return raw.mapNotNull { it.toIntOrNull() }.toSet()
    }

    fun clearPostedNotifications(userId: Int) {
        if (userId <= 0) return
        prefs.edit().remove("u_${userId}_posted_notifs").apply()
    }

    // Legacy fallback overloads
    fun isNotificationSent(key: String): Boolean = prefs.getBoolean("sent_$key", false)
    fun markNotificationSent(key: String) { prefs.edit().putBoolean("sent_$key", true).apply() }
    fun clearNotificationSent(key: String) { prefs.edit().remove("sent_$key").apply() }

    companion object {
        private const val PREFS_NAME = "parksmart_notification_prefs"
        private const val KEY_EXPIRY_REMINDERS = "key_expiry_reminders"
        private const val KEY_GRACE_ALERTS = "key_grace_alerts"
        private const val KEY_OVERSTAY_WARNINGS = "key_overstay_warnings"
        private const val KEY_CHECKIN_ALERTS = "key_checkin_alerts"
        private const val KEY_REDUCED_MOTION = "key_reduced_motion"
        private const val KEY_HAPTIC = "key_haptic"

        @Volatile
        private var instance: NotificationPreferences? = null

        fun getInstance(context: Context): NotificationPreferences {
            return instance ?: synchronized(this) {
                instance ?: NotificationPreferences(context.applicationContext).also { instance = it }
            }
        }
    }
}
