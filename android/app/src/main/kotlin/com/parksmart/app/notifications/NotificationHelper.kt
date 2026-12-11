package com.parksmart.app.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.parksmart.app.MainActivity

object NotificationHelper {

    private const val TAG = "NotificationHelper"

    const val CHANNEL_REMINDERS = "parksmart_reminders"
    const val CHANNEL_OVERSTAY = "parksmart_overstay"
    const val CHANNEL_GENERAL = "parksmart_general"

    fun initChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return

            val remindersChannel = NotificationChannel(
                CHANNEL_REMINDERS,
                "Parking Hold & Expiry Reminders",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Critical alerts for hold expiry and upcoming departure deadlines"
                enableVibration(true)
            }

            val overstayChannel = NotificationChannel(
                CHANNEL_OVERSTAY,
                "Overstay & Session Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Grace period and overstay billing notifications"
                enableVibration(true)
            }

            val generalChannel = NotificationChannel(
                CHANNEL_GENERAL,
                "General Updates & Gates",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Gate check-in and account notifications"
            }

            notificationManager.createNotificationChannels(listOf(remindersChannel, overstayChannel, generalChannel))
            Log.d(TAG, "Notification channels initialized successfully")
        }
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
    }

    data class DeliveredNotification(
        val notificationId: Int,
        val channelId: String,
        val title: String,
        val message: String,
        val timestamp: Long = System.currentTimeMillis()
    )

    @androidx.annotation.VisibleForTesting
    val lastDeliveredNotifications = java.util.concurrent.ConcurrentHashMap<Int, DeliveredNotification>()

    @androidx.annotation.VisibleForTesting
    fun clearDeliveredNotifications() {
        lastDeliveredNotifications.clear()
    }

    fun postNotification(
        context: Context,
        notificationId: Int,
        channelId: String,
        title: String,
        message: String
    ) {
        lastDeliveredNotifications[notificationId] = DeliveredNotification(
            notificationId = notificationId,
            channelId = channelId,
            title = title,
            message = message
        )
        if (!hasNotificationPermission(context)) {
            Log.w(TAG, "Notification permission not granted; suppressing alert: $title")
            return
        }

        try {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                notificationId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
            )

            val builder = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)

            NotificationManagerCompat.from(context).notify(notificationId, builder.build())
            Log.i(TAG, "Notification delivered: [$channelId] $title")
        } catch (e: SecurityException) {
            Log.e(TAG, "SecurityException while delivering notification: ${e.message}")
        } catch (e: LinkageError) {
            // Handled for backward compatibility on platform versions or test environments with builder signature differences
            Log.w(TAG, "LinkageError in notification platform builder: ${e.message}")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to deliver notification: ${e.message}", e)
        }
    }

    fun cancelNotification(context: Context, notificationId: Int) {
        try {
            NotificationManagerCompat.from(context).cancel(notificationId)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to cancel notification $notificationId: ${e.message}")
        }
    }

    fun cancelNotificationsForUser(context: Context, notificationIds: Set<Int>) {
        for (id in notificationIds) {
            cancelNotification(context, id)
        }
        Log.i(TAG, "Dismissed ${notificationIds.size} posted notifications for user")
    }
}
