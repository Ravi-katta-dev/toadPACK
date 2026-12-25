package com.dukeoftoad.toadpack

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

internal object ToadNotifications {
    const val ALERTS_CHANNEL = "toadpack_alerts"
    const val MAPS_CHANNEL = "toadpack_map_downloads"
    const val DOWNLOADS_CHANNEL = "toadpack_file_downloads"
    const val SOS_NOTIFICATION_ID = 1001
    private const val PREFS = "notification_preferences"
    private const val SOS_ENABLED = "sos_notifications_enabled"
    private const val FILE_DOWNLOADS_ENABLED = "file_download_notifications_enabled"

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(ALERTS_CHANNEL, "Emergency alerts", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "SOS torch state and important emergency-kit alerts"
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(MAPS_CHANNEL, "Offline map downloads", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shows active offline map downloads. Android requires this ongoing foreground-service notification."
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(DOWNLOADS_CHANNEL, "File downloads", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Progress, completion, and failure alerts for toadPACK knowledge packs and safety references."
            }
        )
    }

    fun fileDownloadAlertsEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(FILE_DOWNLOADS_ENABLED, true)

    fun setFileDownloadAlertsEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(FILE_DOWNLOADS_ENABLED, enabled).apply()
    }

    fun sosAlertsEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(SOS_ENABLED, true)

    fun setSosAlertsEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(SOS_ENABLED, enabled).apply()
    }

    fun hasPermission(context: Context): Boolean {
        val appEnabled = context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        return appEnabled && (Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
    }

    fun notifySosState(context: Context, active: Boolean): Boolean {
        if (!sosAlertsEnabled(context) || !hasPermission(context)) return false
        val openApp = PendingIntent.getActivity(
            context, SOS_NOTIFICATION_ID,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(context, ALERTS_CHANNEL)
            .setContentIntent(openApp)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(if (active) "toadPACK SOS light active" else "toadPACK SOS light stopped")
            .setContentText(if (active) "The SOS torch pattern is running. Open toadPACK to stop it." else "The SOS torch pattern has stopped.")
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(SOS_NOTIFICATION_ID, notification)
        return true
    }

    fun openAppNotificationSettings(context: Context) {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
        }
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun openChannelSettings(context: Context, channelId: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startActivity(
                Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    .putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } else openAppNotificationSettings(context)
    }
}

@Composable
internal fun NotificationSettingsScreen() {
    val context = LocalContext.current
    var permissionGranted by remember { mutableStateOf(ToadNotifications.hasPermission(context)) }
    var sosEnabled by remember { mutableStateOf(ToadNotifications.sosAlertsEnabled(context)) }
    var fileDownloadsEnabled by remember { mutableStateOf(ToadNotifications.fileDownloadAlertsEnabled(context)) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        permissionGranted = ToadNotifications.hasPermission(context)
    }

    LaunchedEffect(Unit) {
        permissionGranted = ToadNotifications.hasPermission(context)
        sosEnabled = ToadNotifications.sosAlertsEnabled(context)
        fileDownloadsEnabled = ToadNotifications.fileDownloadAlertsEnabled(context)
        ToadNotifications.createChannels(context)
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Notifications", style = MaterialTheme.typography.headlineMedium)
        Text(
            "toadPACK creates and manages its Android notification channels. Android still controls the final permission and channel-level behavior.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (permissionGranted) "Notifications are allowed" else "Notifications are blocked",
                    style = MaterialTheme.typography.titleMedium)
                Text(
                    if (permissionGranted) "toadPACK can post alerts when its channel and app settings allow them."
                    else "Allow notifications so SOS state alerts and other app alerts can reach you.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!permissionGranted) {
                    Button(onClick = {
                        if (Build.VERSION.SDK_INT >= 33) permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        else ToadNotifications.openAppNotificationSettings(context)
                    }) { Text("Allow notifications") }
                    OutlinedButton(onClick = { ToadNotifications.openAppNotificationSettings(context) }) {
                        Text("Open Android notification settings")
                    }
                } else {
                    OutlinedButton(onClick = { ToadNotifications.openAppNotificationSettings(context) }) {
                        Text("Manage all toadPACK notifications")
                    }
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("SOS state alerts", style = MaterialTheme.typography.titleMedium)
                        Text("Show a notification when the SOS torch starts or stops.", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = sosEnabled, onCheckedChange = {
                        sosEnabled = it
                        ToadNotifications.setSosAlertsEnabled(context, it)
                    })
                }
                OutlinedButton(onClick = { ToadNotifications.openChannelSettings(context, ToadNotifications.ALERTS_CHANNEL) }) {
                    Text("Configure emergency-alert channel")
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("File download alerts", style = MaterialTheme.typography.titleMedium)
                        Text("Show progress and completion for knowledge packs and safety references.", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = fileDownloadsEnabled, onCheckedChange = {
                        fileDownloadsEnabled = it
                        ToadNotifications.setFileDownloadAlertsEnabled(context, it)
                    })
                }
                OutlinedButton(onClick = { ToadNotifications.openChannelSettings(context, ToadNotifications.DOWNLOADS_CHANNEL) }) {
                    Text("Configure file-download channel")
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Offline map downloads", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Android requires an ongoing notification while map downloads run as a foreground service. You can control its visibility and sound in Android's channel settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(onClick = { ToadNotifications.openChannelSettings(context, ToadNotifications.MAPS_CHANNEL) }) {
                    Text("Configure map-download channel")
                }
            }
        }
    }
}
