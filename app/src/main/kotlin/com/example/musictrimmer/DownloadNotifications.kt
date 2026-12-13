package com.example.musictrimmer

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

private const val DOWNLOAD_CHANNEL = "downloads"
private const val FOREGROUND_NOTIFICATION_ID = 8100

internal object DownloadNotifications {
    fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                DOWNLOAD_CHANNEL,
                "Downloads",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Progress for clips being downloaded"
                setSound(null, null)
                enableVibration(false)
            }
            manager(context).createNotificationChannel(channel)
        }
    }

    fun update(context: Context, item: Item, percent: Int?) {
        createChannel(context)
        if (item.active) {
            DownloadProgressService.refresh(context)
        } else if (canPost(context)) {
            manager(context).notify(item.id.toInt(), build(context, item, percent))
        }
    }

    fun cancel(context: Context, itemId: Long) {
        manager(context).cancel(itemId.toInt())
    }

    fun build(context: Context, item: Item, percent: Int?): Notification {
        createChannel(context)
        val notificationIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = item.name.substringAfter(" - ", item.name)
        val detail = when {
            item.failed -> "Download failed: ${item.state.removePrefix("Failed: ").take(80)}"
            item.state == "Saved" -> "Download complete • ${item.range}"
            item.state == "Starting" -> "Preparing • ${item.range}"
            item.state == "Saving" -> "Trimming and saving • ${item.range}"
            percent != null -> "${item.range} • $percent%"
            else -> "${item.range} • Downloading…"
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, DOWNLOAD_CHANNEL)
        } else {
            Notification.Builder(context)
        }
        return builder
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(title)
            .setContentText(detail)
            .setContentIntent(notificationIntent)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setOnlyAlertOnce(true)
            .setOngoing(item.active)
            .setAutoCancel(!item.active)
            .setProgress(
                if (item.active) 100 else 0,
                if (item.active) (percent ?: 0).coerceIn(0, 100) else 0,
                item.active && percent == null,
            )
            .build()
    }

    fun canPost(context: Context): Boolean {
        val permissionGranted = Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return permissionGranted && manager(context).areNotificationsEnabled()
    }

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
}

class DownloadProgressService : Service() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val item = Store.items.firstOrNull { it.active }
        if (item == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val percent = Store.progress[item.id]?.times(100)?.toInt()
        val notification = DownloadNotifications.build(this, item, percent)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                FOREGROUND_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(FOREGROUND_NOTIFICATION_ID, notification)
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        fun start(context: Context) {
            DownloadNotifications.createChannel(context)
            val intent = Intent(context, DownloadProgressService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }

        fun refresh(context: Context) {
            val item = Store.items.firstOrNull { it.active }
            if (item == null) {
                context.stopService(Intent(context, DownloadProgressService::class.java))
                manager(context).cancel(FOREGROUND_NOTIFICATION_ID)
                return
            }
            val percent = Store.progress[item.id]?.times(100)?.toInt()
            DownloadNotifications.createChannel(context)
            val notification = DownloadNotifications.build(context, item, percent)
            manager(context).notify(FOREGROUND_NOTIFICATION_ID, notification)
        }

        private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
    }
}
