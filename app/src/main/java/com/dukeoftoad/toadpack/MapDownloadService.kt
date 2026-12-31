package com.dukeoftoad.toadpack

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionStatus
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class MapDownloadService : Service() {
    override fun onCreate() {
        super.onCreate()
        ToadNotifications.createChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val openApp = PendingIntent.getActivity(
            this,
            7302,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setContentIntent(openApp)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("toadPACK offline maps")
            .setContentText("Saving map tiles for offline use")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, foregroundServiceType: Int) {
        stopForeground(STOP_FOREGROUND_REMOVE)
        val openApp = PendingIntent.getActivity(
            this,
            TIMEOUT_NOTIFICATION_ID,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        getSystemService(NotificationManager::class.java).notify(
            TIMEOUT_NOTIFICATION_ID,
            Notification.Builder(this, CHANNEL)
                .setContentIntent(openApp)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("Map download needs attention")
                .setContentText("Android reached the background time limit. Open toadPACK to check saved areas and resume if needed.")
                .setAutoCancel(true)
                .build()
        )
        stopSelf(startId)
    }

    override fun onDestroy() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL = ToadNotifications.MAPS_CHANNEL
        private const val NOTIFICATION_ID = 7302
        private const val TIMEOUT_NOTIFICATION_ID = 7303
        private const val COMPLETED_NOTIFICATION_ID = 7304
        private const val FAILED_NOTIFICATION_ID = 7305
        private val stateGeneration = AtomicInteger(0)

        private fun openAppIntent(context: Context, requestCode: Int): PendingIntent = PendingIntent.getActivity(
            context,
            requestCode,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        fun updateProgress(
            context: Context,
            areaName: String,
            completed: Long,
            required: Long,
            savedSize: String,
            requiredIsPrecise: Boolean,
            rateText: String = "",
            etaText: String = ""
        ) {
            val app = context.applicationContext
            val knownTotal = required > 0L && requiredIsPrecise
            val percent = if (knownTotal) ((completed * 100L) / required).toInt().coerceIn(0, 100) else 0
            val detail = buildString {
                if (knownTotal) append("$completed of $required ($percent%)")
                else append("$completed resources")
                if (rateText.isNotBlank()) append(" • $rateText")
                if (knownTotal && etaText.isNotBlank()) append(" • $etaText")
                append(" • $savedSize saved")
            }
            val notification = Notification.Builder(app, CHANNEL)
                .setContentIntent(openAppIntent(app, NOTIFICATION_ID))
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("Saving offline map: $areaName")
                .setContentText(detail)
                .setProgress(100, percent, !knownTotal)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .build()
            app.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
        }

        fun notifyCompleted(context: Context, areaName: String, savedSize: String) {
            val app = context.applicationContext
            if (!ToadNotifications.hasPermission(app)) return
            val notification = Notification.Builder(app, ToadNotifications.MAPS_ALERTS_CHANNEL)
                .setContentIntent(openAppIntent(app, COMPLETED_NOTIFICATION_ID))
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Offline map ready")
                .setContentText("$areaName saved for offline use ($savedSize).")
                .setProgress(100, 100, false)
                .setAutoCancel(true)
                .build()
            app.getSystemService(NotificationManager::class.java).notify(COMPLETED_NOTIFICATION_ID, notification)
        }

        fun notifyFailed(context: Context, areaName: String, reason: String) {
            val app = context.applicationContext
            if (!ToadNotifications.hasPermission(app)) return
            val notification = Notification.Builder(app, ToadNotifications.MAPS_ALERTS_CHANNEL)
                .setContentIntent(openAppIntent(app, FAILED_NOTIFICATION_ID))
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle("Offline map download needs attention")
                .setContentText("$areaName: $reason")
                .setAutoCancel(true)
                .build()
            app.getSystemService(NotificationManager::class.java).notify(FAILED_NOTIFICATION_ID, notification)
        }

        fun start(context: Context) {
            stateGeneration.incrementAndGet()
            val app = context.applicationContext
            val intent = Intent(app, MapDownloadService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) app.startForegroundService(intent) else app.startService(intent)
        }

        fun stop(context: Context) {
            stateGeneration.incrementAndGet()
            val app = context.applicationContext
            app.stopService(Intent(app, MapDownloadService::class.java))
        }

        fun reconcile(context: Context) {
            val app = context.applicationContext
            val generation = stateGeneration.incrementAndGet()
            runCatching {
                OfflineManager.getInstance(app).listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
                    override fun onList(offlineRegions: Array<OfflineRegion>?) {
                        val regions = offlineRegions.orEmpty()
                        if (regions.isEmpty()) {
                            if (stateGeneration.compareAndSet(generation, generation + 1)) {
                                app.stopService(Intent(app, MapDownloadService::class.java))
                            }
                            return
                        }
                        val pending = AtomicInteger(regions.size)
                        val hasActive = AtomicBoolean(false)
                        val statusFailed = AtomicBoolean(false)
                        fun finishedOne() {
                            if (pending.decrementAndGet() == 0 && stateGeneration.get() == generation) {
                                if (hasActive.get()) start(app)
                                else if (!statusFailed.get() && stateGeneration.compareAndSet(generation, generation + 1)) {
                                    app.stopService(Intent(app, MapDownloadService::class.java))
                                }
                            }
                        }
                        regions.forEach { region ->
                            region.getStatus(object : OfflineRegion.OfflineRegionStatusCallback {
                                override fun onStatus(status: OfflineRegionStatus?) {
                                    if (status?.downloadState == OfflineRegion.STATE_ACTIVE) hasActive.set(true)
                                    finishedOne()
                                }
                                override fun onError(error: String?) { statusFailed.set(true); finishedOne() }
                            })
                        }
                    }

                    override fun onError(error: String) {
                    }
                })
            }
        }
    }
}
