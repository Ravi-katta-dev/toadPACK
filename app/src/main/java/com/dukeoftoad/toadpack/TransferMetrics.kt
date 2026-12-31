package com.dukeoftoad.toadpack

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.roundToLong

internal data class TransferSnapshot(
    val done: Long,
    val total: Long?,
    val unitsPerSec: Double,
    val etaSeconds: Long?,
    val fraction: Float?,
    val stalled: Boolean
)

/**
 * Tracks transfer speed with EWMA smoothing and computes conservative ETA.
 * Pure Kotlin (no Android framework dependency) so it can be unit-tested on the JVM.
 */
internal class TransferRateTracker(
    private val alpha: Double = 0.25,
    private val stallThresholdMillis: Long = 10_000L
) {
    private data class Sample(
        val lastDone: Long,
        val lastTimeMillis: Long,
        val lastProgressTimeMillis: Long,
        val smoothedRate: Double
    )

    private val samples = mutableMapOf<String, Sample>()

    fun record(key: String, done: Long, total: Long?, nowMillis: Long): TransferSnapshot {
        val validTotal = total?.takeIf { it > 0L }
        val fraction = validTotal?.let { (done.toFloat() / it.toFloat()).coerceIn(0f, 1f) }
        val previous = samples[key]

        if (previous == null || done < previous.lastDone) {
            samples[key] = Sample(done, nowMillis, nowMillis, 0.0)
            return TransferSnapshot(done, validTotal, 0.0, null, fraction, stalled = false)
        }

        val elapsedMillis = (nowMillis - previous.lastTimeMillis).coerceAtLeast(0L)
        val deltaDone = done - previous.lastDone

        val (rate, lastProgressMillis) = if (deltaDone > 0L && elapsedMillis > 0L) {
            val instantRate = deltaDone.toDouble() / (elapsedMillis.toDouble() / 1_000.0)
            val blended = if (previous.smoothedRate <= 0.0) {
                instantRate
            } else {
                alpha * instantRate + (1.0 - alpha) * previous.smoothedRate
            }
            blended to nowMillis
        } else {
            val idleMillis = nowMillis - previous.lastProgressTimeMillis
            val decayed = if (idleMillis >= stallThresholdMillis) 0.0 else previous.smoothedRate
            decayed to previous.lastProgressTimeMillis
        }

        samples[key] = Sample(done, nowMillis, lastProgressMillis, rate)
        val stalled = validTotal != null && done < validTotal &&
            (nowMillis - lastProgressMillis) >= stallThresholdMillis
        val etaSeconds = if (!stalled && validTotal != null && done < validTotal && rate > 0.0) {
            ((validTotal - done).toDouble() / rate).roundToLong().coerceAtLeast(0L)
        } else {
            null
        }
        return TransferSnapshot(done, validTotal, rate, etaSeconds, fraction, stalled)
    }

    fun remove(key: String) {
        samples.remove(key)
    }

    fun clear() {
        samples.clear()
    }
}

internal fun formatTransferBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000L -> String.format(Locale.US, "%.2f GB", bytes / 1_000_000_000.0)
    bytes >= 1_000_000L -> String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
    bytes >= 1_000L -> String.format(Locale.US, "%.0f KB", bytes / 1_000.0)
    else -> "$bytes B"
}

internal fun formatTransferSpeed(bytesPerSec: Double): String = when {
    bytesPerSec <= 0.0 -> "—"
    bytesPerSec >= 1_000_000.0 -> String.format(Locale.US, "%.1f MB/s", bytesPerSec / 1_000_000.0)
    bytesPerSec >= 1_000.0 -> String.format(Locale.US, "%.0f KB/s", bytesPerSec / 1_000.0)
    else -> String.format(Locale.US, "%.0f B/s", bytesPerSec)
}

internal fun formatResourceSpeed(resourcesPerSec: Double): String = when {
    resourcesPerSec <= 0.0 -> "—"
    resourcesPerSec >= 10.0 -> String.format(Locale.US, "%.0f res/s", resourcesPerSec)
    else -> String.format(Locale.US, "%.1f res/s", resourcesPerSec)
}

internal fun formatTransferEta(etaSeconds: Long?): String {
    if (etaSeconds == null || etaSeconds < 0L) return "Calculating…"
    val hours = etaSeconds / 3600L
    val minutes = (etaSeconds % 3600L) / 60L
    val seconds = etaSeconds % 60L
    return when {
        hours > 0L -> String.format(Locale.US, "~%dh %02dm left", hours, minutes)
        minutes > 0L -> String.format(Locale.US, "~%dm %02ds left", minutes, seconds)
        else -> "~${seconds}s left"
    }
}

/**
 * Maps Android DownloadManager status & reason constants without requiring the Android runtime in unit tests.
 */
internal fun downloadManagerReasonText(status: Int, reason: Int): String = when (status) {
    4 -> when (reason) { // DownloadManager.STATUS_PAUSED
        1 -> "Waiting to retry"
        2 -> "Waiting for network"
        3 -> "Waiting for Wi-Fi"
        else -> "Paused"
    }
    16 -> when (reason) { // DownloadManager.STATUS_FAILED
        1001 -> "File error on storage"
        1002 -> "Unhandled HTTP redirect"
        1004 -> "HTTP data error"
        1005 -> "Too many redirects"
        1006 -> "Insufficient storage space"
        1007 -> "Storage device not found"
        1008 -> "Cannot resume interrupted download"
        1009 -> "File already exists"
        in 400..599 -> "Server returned HTTP $reason"
        else -> "Download failed (code $reason)"
    }
    else -> ""
}

@Composable
internal fun TransferProgressCard(
    title: String,
    statusLabel: String,
    reasonText: String = "",
    snapshot: TransferSnapshot?,
    inProgress: Boolean,
    isFailed: Boolean = false,
    onCancel: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(
                    statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                )
            }
            if (inProgress) {
                val fraction = snapshot?.fraction
                if (fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
            }
            if (snapshot != null && (inProgress || isFailed || snapshot.done > 0L)) {
                val progressText = buildString {
                    append(formatTransferBytes(snapshot.done))
                    if (snapshot.total != null) {
                        val pct = ((snapshot.fraction ?: 0f) * 100f).toInt().coerceIn(0, 100)
                        append(" of ${formatTransferBytes(snapshot.total)} ($pct%)")
                    } else {
                        append(" transferred")
                    }
                }
                val rateEta = if (inProgress) {
                    if (snapshot.stalled) "Stalled — waiting for data"
                    else buildString {
                        append(formatTransferSpeed(snapshot.unitsPerSec))
                        if (snapshot.total != null) append(" • ${formatTransferEta(snapshot.etaSeconds)}")
                    }
                } else ""
                Text(progressText, style = MaterialTheme.typography.labelSmall)
                if (rateEta.isNotBlank()) {
                    Text(rateEta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (reasonText.isNotBlank()) {
                Text(
                    reasonText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (onCancel != null || onRetry != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (onRetry != null) TextButton(onClick = onRetry) { Text("Retry") }
                    if (onCancel != null) TextButton(onClick = onCancel) { Text("Cancel") }
                }
            }
        }
    }
}
