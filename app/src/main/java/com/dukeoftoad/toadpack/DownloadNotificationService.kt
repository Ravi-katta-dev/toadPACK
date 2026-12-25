package com.dukeoftoad.toadpack

import android.app.DownloadManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper

/** Tracks DownloadManager transfers and republishes them through toadPACK's own notification channel. */
class DownloadNotificationService : Service() {
    private val handler = Handler(Looper.getMainLooper())

    private data class Snapshot(
        val id: Long,
        val title: String,
        val status: Int,
        val downloaded: Long,
        val total: Long,
        val reason: Int
    )

    private val poll = object : Runnable {
        override fun run() = pollDownloads()
    }

    override fun onCreate() {
        super.onCreate()
        ToadNotifications.createChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val initial = buildSummaryNotification("Checking downloads…", 0L, 0L, true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(SUMMARY_ID, initial, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(SUMMARY_ID, initial)
        }
        handler.removeCallbacks(poll)
        handler.post(poll)
        return START_NOT_STICKY
    }

    private fun pollDownloads() {
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ids = prefs.getStringSet(KEY_IDS, emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.distinct()
        if (ids.isEmpty()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        val active = mutableListOf<Snapshot>()
        val manager = getSystemService(DownloadManager::class.java)
        ids.forEach { id ->
            val snapshot = runCatching {
                manager.query(DownloadManager.Query().setFilterById(id)).use { cursor ->
                    if (!cursor.moveToFirst()) null else Snapshot(
                        id = id,
                        title = cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)) ?: "File download",
                        status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                        downloaded = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                        total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)),
                        reason = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                    )
                }
            }.getOrNull()

            when (snapshot?.status) {
                DownloadManager.STATUS_PENDING, DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PAUSED ->
                    snapshot?.let { active += it; updateFileProgress(it) }
                DownloadManager.STATUS_SUCCESSFUL -> snapshot?.let { notifyFinished(it, failed = false) }
                DownloadManager.STATUS_FAILED -> snapshot?.let { notifyFinished(it, failed = true) }
                else -> Unit
            }
        }

        prefs.edit().putStringSet(KEY_IDS, active.map { it.id.toString() }.toSet()).apply()
        if (active.isEmpty()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        val total = active.sumOf { it.total.coerceAtLeast(0L) }
        val downloaded = active.sumOf { it.downloaded.coerceAtLeast(0L) }
        val determinate = active.all { it.total > 0L }
        val title = if (active.size == 1) "Downloading ${active.first().title}" else "Downloading ${active.size} files"
        postSummary(buildSummaryNotification(title, downloaded, total, !determinate))
        handler.removeCallbacks(poll)
        handler.postDelayed(poll, POLL_INTERVAL_MS)
    }

    private fun updateFileProgress(item: Snapshot) {
        val known = item.total > 0L
        val percent = if (known) ((item.downloaded * 100L) / item.total).toInt().coerceIn(0, 100) else 0
        val text = if (known) "${formatBytes(item.downloaded)} of ${formatBytes(item.total)} • $percent%"
            else "${formatBytes(item.downloaded)} downloaded"
        val notification = Notification.Builder(this, ToadNotifications.DOWNLOADS_CHANNEL)
            .setContentIntent(openAppIntent(item.id.toInt()))
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading ${item.title}")
            .setContentText(text)
            .setProgress(100, percent, !known)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .build()
        postProgress(item.id, notification)
    }

    private fun notifyFinished(item: Snapshot, failed: Boolean) {
        val title = if (failed) "Download failed: ${item.title}" else "Downloaded: ${item.title}"
        val detail = if (failed) "Android download error code ${item.reason}. Open toadPACK Library and retry."
            else "The file is saved and ready in toadPACK."
        val notification = Notification.Builder(this, ToadNotifications.DOWNLOADS_CHANNEL)
            .setContentIntent(openAppIntent(item.id.toInt()))
            .setSmallIcon(if (failed) android.R.drawable.stat_notify_error else android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(detail)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        postProgress(item.id, notification)
    }

    private fun buildSummaryNotification(title: String, downloaded: Long, total: Long, indeterminate: Boolean): Notification =
        Notification.Builder(this, ToadNotifications.DOWNLOADS_CHANNEL)
            .setContentIntent(openAppIntent(SUMMARY_ID))
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("toadPACK downloads")
            .setContentText(title + if (downloaded > 0L) " • ${formatBytes(downloaded)} saved" else "")
            .setProgress(
                100,
                if (total > 0L) ((downloaded.coerceAtMost(total) * 100L) / total).toInt() else 0,
                indeterminate
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

    private fun openAppIntent(requestCode: Int): PendingIntent = PendingIntent.getActivity(
        this,
        requestCode,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun postSummary(notification: Notification) {
        getSystemService(NotificationManager::class.java).notify(SUMMARY_ID, notification)
    }

    private fun postProgress(downloadId: Long, notification: Notification) {
        getSystemService(NotificationManager::class.java).notify(notificationId(downloadId), notification)
    }

    override fun onTimeout(startId: Int, foregroundServiceType: Int) {
        handler.removeCallbacks(poll)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    override fun onDestroy() {
        handler.removeCallbacks(poll)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val PREFS = "download_notification_tracking"
        private const val KEY_IDS = "download_ids"
        private const val SUMMARY_ID = 7600
        private const val ID_BASE = 1_000_000
        private const val POLL_INTERVAL_MS = 1000L

        private fun notificationId(id: Long): Int = ID_BASE + (id % 1_000_000L).toInt()

        private fun formatBytes(bytes: Long): String = when {
            bytes >= 1_000_000_000L -> "%.1f GB".format(bytes / 1_000_000_000.0)
            bytes >= 1_000_000L -> "%.0f MB".format(bytes / 1_000_000.0)
            else -> "%.0f KB".format(bytes / 1_000.0)
        }

        fun track(context: Context, downloadId: Long) {
            val app = context.applicationContext
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val ids = prefs.getStringSet(KEY_IDS, emptySet()).orEmpty().toMutableSet()
            ids += downloadId.toString()
            prefs.edit().putStringSet(KEY_IDS, ids).apply()
            val intent = Intent(app, DownloadNotificationService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) app.startForegroundService(intent) else app.startService(intent)
        }
    }
}
