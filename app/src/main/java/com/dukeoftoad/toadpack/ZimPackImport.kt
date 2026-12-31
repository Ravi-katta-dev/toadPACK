package com.dukeoftoad.toadpack

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.kiwix.libkiwix.JNIKiwix
import org.kiwix.libzim.Archive
import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.util.UUID

internal data class ZimImportProgress(
    val copiedBytes: Long,
    val totalBytes: Long?,
    val bytesPerSec: Double = 0.0,
    val etaSeconds: Long? = null
) {
    val fraction: Float?
        get() = totalBytes?.takeIf { it > 0 }?.let { (copiedBytes.toFloat() / it).coerceIn(0f, 1f) }
}

internal data class ZimPackImportResult(val file: File, val hasFullTextIndex: Boolean)

internal fun sanitizeZimFileName(displayName: String): String {
    val name = displayName.substringAfterLast('/').substringAfterLast('\\')
    val base = name.substringBeforeLast('.', name)
        .replace(Regex("[^A-Za-z0-9._-]+"), "_")
        .trim('.', '_')
        .take(72)
        .ifBlank { "imported-pack" }
    return "$base.zim"
}

internal suspend fun importZimPack(
    context: Context,
    uri: Uri,
    onProgress: suspend (ZimImportProgress) -> Unit
): ZimPackImportResult = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    val (displayName, totalBytes) = resolver.query(
        uri,
        arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
        null,
        null,
        null
    )?.use { cursor ->
        if (cursor.moveToFirst()) {
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
            val name = if (nameIndex >= 0) cursor.getString(nameIndex) else null
            val size = if (sizeIndex >= 0) cursor.getLong(sizeIndex).takeIf { it > 0 } else null
            (name ?: uri.lastPathSegment.orEmpty()) to size
        } else uri.lastPathSegment.orEmpty() to null
    } ?: (uri.lastPathSegment.orEmpty() to null)

    val directory = context.getExternalFilesDir(null)
        ?: error("App storage is unavailable. Free device storage and try again.")
    check(directory.isDirectory || directory.mkdirs()) { "Could not create app storage for offline packs." }
    val temporary = File(directory, ".import-${UUID.randomUUID()}.part")
    try {
        var copiedBytes = 0L
        var lastReportBytes = 0L
        var lastReportTime = SystemClock.elapsedRealtime()
        val tracker = TransferRateTracker()
        val input = resolver.openInputStream(uri) ?: error("Could not open the selected file.")
        input.use { source ->
            temporary.outputStream().buffered().use { destination ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    destination.write(buffer, 0, count)
                    copiedBytes += count
                    val now = SystemClock.elapsedRealtime()
                    if (copiedBytes - lastReportBytes >= 512 * 1024 || now - lastReportTime >= 250) {
                        val snap = tracker.record("import", copiedBytes, totalBytes, now)
                        withContext(Dispatchers.Main.immediate) {
                            onProgress(ZimImportProgress(copiedBytes, totalBytes, snap.unitsPerSec, snap.etaSeconds))
                        }
                        lastReportBytes = copiedBytes
                        lastReportTime = now
                    }
                }
            }
        }
        require(copiedBytes > 0) { "The selected file is empty." }
        if (totalBytes != null && copiedBytes != totalBytes) {
            error("Import was incomplete: copied $copiedBytes of $totalBytes bytes.")
        }
        withContext(Dispatchers.Main.immediate) { onProgress(ZimImportProgress(copiedBytes, totalBytes)) }

        JNIKiwix(context.applicationContext)
        val (promotedFile, hasFullTextIndex) = validateAndPromoteZim(
            temporary = temporary,
            directory = directory,
            desiredName = sanitizeZimFileName(displayName)
        ) { file ->
            val archive = Archive(file.absolutePath)
            try {
                archive.hasFulltextIndex()
            } finally {
                archive.dispose()
            }
        }
        ZimPackImportResult(promotedFile, hasFullTextIndex)
    } finally {
        if (temporary.exists()) temporary.delete()
    }
}

internal fun <T> validateAndPromoteZim(
    temporary: File,
    directory: File,
    desiredName: String,
    validate: (File) -> T
): Pair<File, T> {
    try {
        val metadata = validate(temporary)
        val promoted = promoteWithoutReplacing(temporary, directory, desiredName)
        return promoted to metadata
    } finally {
        if (temporary.exists()) temporary.delete()
    }
}

internal fun promoteWithoutReplacing(temporary: File, directory: File, desiredName: String): File {
    val base = desiredName.removeSuffix(".zim")
    repeat(5) {
        val target = nextZimTarget(directory, desiredName, base)
        try {
            return Files.move(temporary.toPath(), target.toPath()).toFile()
        } catch (_: FileAlreadyExistsException) {
        }
    }
    error("Could not choose a unique filename for the imported pack.")
}

private fun nextZimTarget(directory: File, desiredName: String, base: String): File {
    val desired = File(directory, desiredName)
    if (!desired.exists()) return desired
    while (true) {
        val candidate = File(directory, "$base-${UUID.randomUUID().toString().take(8)}.zim")
        if (!candidate.exists()) return candidate
    }
}

@Composable
internal fun ZimPackImportControl(onImported: (ZimPackImportResult) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var importing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<ZimImportProgress?>(null) }
    var status by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !importing) scope.launch {
            importing = true
            progress = ZimImportProgress(0, null)
            status = "Copying and validating ZIM pack…"
            try {
                val result = importZimPack(context, uri) { progress = it }
                status = if (result.hasFullTextIndex) {
                    "Imported ${result.file.name}. Full-text search is available."
                } else {
                    "Imported ${result.file.name}. This pack supports title search only."
                }
                onImported(result)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                status = "Import failed: ${error.message ?: "the file is not a readable ZIM pack"}"
            } finally {
                importing = false
                progress = null
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(
            enabled = !importing,
            onClick = { picker.launch(arrayOf("application/octet-stream", "*/*")) },
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (importing) "Importing ZIM pack…" else "Import ZIM pack") }
        if (importing) {
            val fraction = progress?.fraction
            if (fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
            progress?.let { current ->
                val sizeText = "${formatTransferBytes(current.copiedBytes)} copied" +
                    (current.totalBytes?.let { " of ${formatTransferBytes(it)}" } ?: "")
                val speedEta = buildString {
                    if (current.bytesPerSec > 0.0) append(formatTransferSpeed(current.bytesPerSec))
                    if (current.totalBytes != null && current.etaSeconds != null) {
                        if (isNotEmpty()) append(" • ")
                        append(formatTransferEta(current.etaSeconds))
                    }
                }
                Text(if (speedEta.isNotBlank()) "$sizeText • $speedEta" else sizeText)
            }
        }
        if (status.isNotBlank()) StatusBanner(status, isError = status.startsWith("Import failed"))
    }
}

private fun formatImportBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1_000_000_000.0)
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
    else -> "%.0f KB".format(bytes / 1_000.0)
}
