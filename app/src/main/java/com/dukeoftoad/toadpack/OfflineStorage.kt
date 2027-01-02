package com.dukeoftoad.toadpack

import android.content.Context
import android.os.StatFs
import java.io.File
import java.util.Locale

internal enum class ZimFlavor(val label: String) {
    MINI("Mini • intros"),
    NOPIC("NoPic • text only"),
    MAXI("Maxi • full + images"),
    STANDARD("Standard")
}

internal data class StorageCheck(
    val hasEnoughSpace: Boolean,
    val shouldWarn: Boolean,
    val message: String
)

internal data class StorageBreakdown(
    val zimBytes: Long,
    val savedPagesBytes: Long,
    val safetySourcesBytes: Long,
    val overlaysBytes: Long,
    val freeBytes: Long
) {
    val totalUsedBytes: Long
        get() = zimBytes + savedPagesBytes + safetySourcesBytes + overlaysBytes
}

internal fun detectZimFlavor(fileName: String, title: String = ""): ZimFlavor {
    val combined = "${fileName.lowercase(Locale.ROOT)} ${title.lowercase(Locale.ROOT)}"
    return when {
        Regex("(^|[^a-z0-9])mini([^a-z0-9]|$)").containsMatchIn(combined) -> ZimFlavor.MINI
        Regex("(^|[^a-z0-9])nopic([^a-z0-9]|$)").containsMatchIn(combined) -> ZimFlavor.NOPIC
        Regex("(^|[^a-z0-9])maxi([^a-z0-9]|$)").containsMatchIn(combined) -> ZimFlavor.MAXI
        else -> ZimFlavor.STANDARD
    }
}

internal fun friendlyZimDisplayName(fileName: String): String {
    val stem = fileName.removeSuffix(".zim").removeSuffix(".ZIM")
    val dateMatch = Regex("_(\\d{4}-\\d{2})$").find(stem)
    val dateSuffix = dateMatch?.groupValues?.get(1)?.let { " ($it)" }.orEmpty()
    val withoutDate = dateMatch?.let { stem.removeRange(it.range) } ?: stem
    val cleaned = withoutDate
        .replace(Regex("_(mini|nopic|maxi)$", RegexOption.IGNORE_CASE), "")
        .replace("_all", "")
        .replace(Regex("_en($|_)", RegexOption.IGNORE_CASE), " ")
        .replace('_', ' ')
        .trim()
        .split(Regex("\\s+"))
        .filter(String::isNotBlank)
        .joinToString(" ") { word -> word.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() } }
    return (cleaned.ifBlank { stem } + dateSuffix).trim()
}

internal fun evaluateStorageForDownload(packSizeBytes: Long?, freeBytes: Long): StorageCheck {
    if (packSizeBytes == null || packSizeBytes <= 0L) {
        return StorageCheck(
            hasEnoughSpace = freeBytes > 0L,
            shouldWarn = false,
            message = ""
        )
    }
    val requiredWithMargin = (packSizeBytes * 1.2).toLong()
    return when {
        freeBytes < packSizeBytes -> StorageCheck(
            hasEnoughSpace = false,
            shouldWarn = true,
            message = "Low storage: this pack needs ${formatTransferBytes(packSizeBytes)}, but only ${formatTransferBytes(freeBytes)} is free."
        )
        freeBytes < requiredWithMargin -> StorageCheck(
            hasEnoughSpace = true,
            shouldWarn = true,
            message = "Storage will be tight: ${formatTransferBytes(packSizeBytes)} download with ${formatTransferBytes(freeBytes)} free."
        )
        else -> StorageCheck(
            hasEnoughSpace = true,
            shouldWarn = false,
            message = ""
        )
    }
}

internal fun availableStorageBytes(context: Context): Long = runCatching {
    val target = context.getExternalFilesDir(null) ?: context.filesDir
    val stat = StatFs(target.absolutePath)
    stat.availableBytes
}.getOrDefault(0L)

private fun dirBytes(dir: File?, filter: (File) -> Boolean = { it.isFile }): Long =
    dir?.listFiles().orEmpty().filter(filter).sumOf { it.length() }

internal fun storageBreakdown(context: Context): StorageBreakdown {
    val zimBytes = dirBytes(context.getExternalFilesDir(null)) {
        it.isFile && it.name.endsWith(".zim", ignoreCase = true)
    }
    val savedPagesBytes = dirBytes(File(context.getExternalFilesDir(null), "saved-pages")) {
        it.isFile && (it.extension.equals("html", true) || it.name == "index.json")
    }
    val safetySourcesBytes = dirBytes(context.getExternalFilesDir("safety-sources"))
    val overlaysBytes = dirBytes(File(context.filesDir, "overlays")) {
        it.isFile && it.extension.equals("geojson", true)
    }
    val freeBytes = availableStorageBytes(context)
    return StorageBreakdown(zimBytes, savedPagesBytes, safetySourcesBytes, overlaysBytes, freeBytes)
}
