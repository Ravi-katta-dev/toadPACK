package com.dukeoftoad.toadpack

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Xml
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import org.jsoup.Jsoup
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.kiwix.libkiwix.JNIKiwix
import org.kiwix.libzim.Archive
import org.kiwix.libzim.Query
import org.kiwix.libzim.Searcher
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URL

private const val BASE = "https://zim.local/"

private data class SavedBookmark(val file: String, val path: String, val title: String)
private data class DownloadInfo(val id: Long, val status: Int, val reason: Int, val downloaded: Long, val total: Long)
private data class CatalogEntry(
    val title: String,
    val summary: String,
    val language: String,
    val updatedDate: String,
    val sizeBytes: Long?,
    val downloadUrl: String,
    val fileName: String
)
private data class ZimSearchOutcome(val results: List<Pair<String, String>>, val error: String? = null)

private fun readBookmarks(context: Context): List<SavedBookmark> {
    val prefs = context.getSharedPreferences("library", Context.MODE_PRIVATE)
    val rawJson = prefs.getString("bookmarks_json", null)
    if (rawJson != null) {
        return runCatching {
            val array = org.json.JSONArray(rawJson)
            List(array.length()) { index ->
                val obj = array.getJSONObject(index)
                SavedBookmark(obj.getString("file"), obj.getString("path"), obj.optString("title"))
            }
        }.getOrDefault(emptyList())
    }
    // One-time migration from legacy pipe-delimited StringSet
    val legacy = prefs.getStringSet("bookmarks", emptySet()).orEmpty().mapNotNull { value ->
        val parts = value.split("|", limit = 3)
        if (parts.size == 3) SavedBookmark(parts[0], parts[1], parts[2]) else null
    }
    if (legacy.isNotEmpty()) {
        writeBookmarks(prefs, legacy)
        prefs.edit().remove("bookmarks").apply()
    }
    return legacy
}

private fun writeBookmarks(prefs: android.content.SharedPreferences, bookmarks: List<SavedBookmark>) {
    val array = org.json.JSONArray()
    bookmarks.forEach { bookmark ->
        array.put(
            org.json.JSONObject()
                .put("file", bookmark.file)
                .put("path", bookmark.path)
                .put("title", bookmark.title)
        )
    }
    prefs.edit().putString("bookmarks_json", array.toString()).apply()
}

private fun saveBookmark(context: Context, bookmark: SavedBookmark) {
    val prefs = context.getSharedPreferences("library", Context.MODE_PRIVATE)
    val updated = readBookmarks(context).filterNot { it.file == bookmark.file && it.path == bookmark.path } + bookmark
    writeBookmarks(prefs, updated)
}

private fun removeBookmark(context: Context, bookmark: SavedBookmark) {
    val prefs = context.getSharedPreferences("library", Context.MODE_PRIVATE)
    val updated = readBookmarks(context).filterNot { it.file == bookmark.file && it.path == bookmark.path }
    writeBookmarks(prefs, updated)
}

private fun downloadInfoSnapshot(context: Context): Map<String, DownloadInfo> = buildMap {
    val manager = context.getSystemService(DownloadManager::class.java)
    manager.query(DownloadManager.Query()).use { c ->
        while (c.moveToNext()) {
            val title = c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)) ?: continue
            put(title, DownloadInfo(
                c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)),
                c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)),
                c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            ))
        }
    }
}

private data class SafetySource(
    val title: String,
    val publisher: String,
    val category: String,
    val summary: String,
    val url: String,
    val fileName: String,
    val mimeType: String
)

private val safetySources = listOf(
    SafetySource(
        "Campfire safety",
        "National Fire Protection Association",
        "Fire & Shelter",
        "Tip sheet covering safe campfire placement, extinguishing, and burn prevention.",
        "https://www.nfpa.org/-/media/project/storefront/catalog/files/safety-tip-sheets/campingfiresafetytips.pdf?rev=336561416e104186a41a40b07cdc7b8d",
        "nfpa-campfire-safety.pdf",
        "application/pdf"
    ),
    SafetySource(
        "Emergency preparedness (Are You Ready?)",
        "Ready.gov / FEMA",
        "Weather & Hazards",
        "Comprehensive FEMA citizen preparedness manual for disasters and household planning.",
        "https://www.ready.gov/sites/default/files/2021-11/are-you-ready-guide.pdf",
        "readygov-emergency-preparedness.pdf",
        "application/pdf"
    ),
    SafetySource(
        "Power outage & carbon monoxide safety",
        "US Centers for Disease Control and Prevention",
        "Water & Utilities",
        "Preventing CO poisoning, keeping food safe, and handling generators during outages.",
        "https://www.cdc.gov/natural-disasters/response/what-to-do-protect-yourself-during-a-power-outage.html",
        "cdc-power-outage-safety.html",
        "text/html"
    ),
    SafetySource(
        "Boil-water advisory & disinfection",
        "US Centers for Disease Control and Prevention",
        "Water & Utilities",
        "How to make drinking water safe during advisories, contamination, or outages.",
        "https://www.cdc.gov/natural-disasters/psa-toolkit/boil-water-advisory.html",
        "cdc-boil-water-advisory.html",
        "text/html"
    ),
    SafetySource(
        "Heat-related illnesses guide",
        "US Centers for Disease Control and Prevention",
        "First aid",
        "Recognizing and responding to heat stroke, heat exhaustion, cramps, and dehydration.",
        "https://www.cdc.gov/heat-health/about/heat-related-illnesses.html",
        "cdc-heat-related-illnesses.html",
        "text/html"
    ),
    SafetySource(
        "Winter weather & frostbite prevention",
        "US Centers for Disease Control and Prevention",
        "First aid",
        "Staying warm, preventing hypothermia, and recognizing frostbite warning signs.",
        "https://www.cdc.gov/winter-weather/prevention/index.html",
        "cdc-winter-weather-prevention.html",
        "text/html"
    ),
    SafetySource(
        "Flood safety & preparedness",
        "Ready.gov / FEMA",
        "Weather & Hazards",
        "Evacuation guidance, floodwater hazards, and post-flood recovery basics.",
        "https://www.ready.gov/floods",
        "readygov-floods.html",
        "text/html"
    ),
    SafetySource(
        "Earthquake safety",
        "Ready.gov / FEMA",
        "Weather & Hazards",
        "Drop, Cover, and Hold On steps plus aftershock and building safety.",
        "https://www.ready.gov/earthquakes",
        "readygov-earthquakes.html",
        "text/html"
    ),
    SafetySource(
        "Electrical safety after disasters",
        "US Centers for Disease Control and Prevention",
        "Fire & Shelter",
        "Downed power-line safety, wet equipment hazards, and shock prevention.",
        "https://www.cdc.gov/natural-disasters/psa-toolkit/electrical-safety.html",
        "cdc-electrical-safety.html",
        "text/html"
    ),
    SafetySource(
        "Burn and scald first aid",
        "NHS",
        "First aid",
        "Immediate cooling, dressing guidance, and urgent-care warning signs for burns.",
        "https://www.nhs.uk/conditions/Burns-and-scalds/",
        "nhs-burns-and-scalds.html",
        "text/html"
    )
)

private data class CuratedPack(
    val group: String,
    val label: String,
    val catalogName: String,
    val preferredFlavor: ZimFlavor = ZimFlavor.STANDARD,
    val hint: String = ""
)

private val curatedPacks = listOf(
    CuratedPack("Field & Medical", "WikiMed (medicine)", "wikipedia_en_medicine", ZimFlavor.MAXI, "Medical & first-aid encyclopedia"),
    CuratedPack("Field & Medical", "WikiMed Mini", "wikipedia_en_medicine", ZimFlavor.MINI, "Lightweight medical reference"),
    CuratedPack("Field & Medical", "Appropedia", "appropedia_en_all", ZimFlavor.STANDARD, "Water, shelter, off-grid & survival tech"),
    CuratedPack("Field & Medical", "iFixit repair guides", "ifixit_en_all", ZimFlavor.STANDARD, "Offline repair & troubleshooting manuals"),
    CuratedPack("Wikipedia (Real Offline Editions)", "Simple English Wikipedia (Mini)", "wikipedia_en_simple_all", ZimFlavor.MINI, "Intros & infoboxes; compact"),
    CuratedPack("Wikipedia (Real Offline Editions)", "Simple English Wikipedia (NoPic)", "wikipedia_en_simple_all", ZimFlavor.NOPIC, "Full text, no images"),
    CuratedPack("Wikipedia (Real Offline Editions)", "Wikipedia (Mini)", "wikipedia_en_all", ZimFlavor.MINI, "Full English Wikipedia intros & infoboxes"),
    CuratedPack("Wikipedia (Real Offline Editions)", "Wikipedia (NoPic)", "wikipedia_en_all", ZimFlavor.NOPIC, "Full text, no images (large)"),
    CuratedPack("Wikipedia (Real Offline Editions)", "Wikipedia (Maxi)", "wikipedia_en_all", ZimFlavor.MAXI, "Full text + images (very large)"),
    CuratedPack("Travel & Reference", "Wikivoyage", "wikivoyage_en_all", ZimFlavor.STANDARD, "Global regions & travel reference"),
    CuratedPack("Travel & Reference", "Wiktionary", "wiktionary_en_all", ZimFlavor.NOPIC, "Offline English dictionary"),
    CuratedPack("Testing Only", "Wikipedia: top 100 (100-article test pack)", "wikipedia_en_100", ZimFlavor.STANDARD, "Tiny sample pack for smoke testing only")
)

private data class ResolvedPack(val url: String, val sizeBytes: Long?, val fileName: String)

private fun latestPack(name: String, preferredFlavor: ZimFlavor = ZimFlavor.STANDARD): ResolvedPack {
    require(name.matches(Regex("[a-z0-9_]+"))) { "Invalid pack catalogue name." }
    val connection = URL("https://library.kiwix.org/catalog/v2/entries?name=$name&count=25")
        .openConnection() as java.net.HttpURLConnection
    connection.connectTimeout = 10_000
    connection.readTimeout = 20_000
    val links = mutableListOf<Triple<ZimFlavor, Long?, String>>()
    try {
        require(connection.responseCode in 200..299) { "Kiwix catalogue returned HTTP ${connection.responseCode}." }
        connection.inputStream.use { input ->
            val parser = Xml.newPullParser()
            parser.setInput(input, null)
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == XmlPullParser.START_TAG && parser.name == "link" &&
                    parser.getAttributeValue(null, "type") == "application/x-zim"
                ) {
                    val href = parser.getAttributeValue(null, "href")?.removeSuffix(".meta4") ?: continue
                    val parsed = Uri.parse(href)
                    if (parsed.scheme != "https" || parsed.host.isNullOrBlank()) continue
                    val fileName = parsed.lastPathSegment.orEmpty()
                    val size = parser.getAttributeValue(null, "length")?.toLongOrNull()
                    links += Triple(detectZimFlavor(fileName), size, href)
                }
            }
        }
    } finally {
        connection.disconnect()
    }
    val preferred = if (preferredFlavor == ZimFlavor.STANDARD) links else links.filter { it.first == preferredFlavor }
    val pool = preferred.ifEmpty { links }
    val chosen = pool.minByOrNull { it.second ?: Long.MAX_VALUE } ?: error("Pack not found in catalog")
    val fileName = Uri.parse(chosen.third).lastPathSegment.orEmpty()
    return ResolvedPack(chosen.third, chosen.second, fileName)
}

private fun searchKiwixCatalog(query: String, englishOnly: Boolean): List<CatalogEntry> {
    val encoded = java.net.URLEncoder.encode(query.trim(), Charsets.UTF_8.name())
    val langParam = if (englishOnly) "&lang=eng" else ""
    val connection = URL("https://library.kiwix.org/catalog/v2/entries?q=$encoded$langParam&count=20")
        .openConnection() as java.net.HttpURLConnection
    connection.connectTimeout = 10_000
    connection.readTimeout = 20_000
    val results = mutableListOf<CatalogEntry>()
    try {
        require(connection.responseCode in 200..299) { "Kiwix catalogue returned HTTP ${connection.responseCode}." }
        connection.inputStream.use { input ->
            val parser = Xml.newPullParser()
            parser.setInput(input, null)
            var inEntry = false
            var currentTag = ""
            var title = ""
            var summary = ""
            var language = ""
            var updated = ""
            var bestSize: Long? = null
            var bestUrl = ""
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                when (parser.eventType) {
                    XmlPullParser.START_TAG -> {
                        currentTag = parser.name
                        if (parser.name == "entry") {
                            inEntry = true
                            title = ""
                            summary = ""
                            language = ""
                            updated = ""
                            bestSize = null
                            bestUrl = ""
                        } else if (inEntry && parser.name == "link" &&
                            parser.getAttributeValue(null, "type") == "application/x-zim"
                        ) {
                            val href = parser.getAttributeValue(null, "href")?.removeSuffix(".meta4") ?: continue
                            val parsed = Uri.parse(href)
                            if (parsed.scheme == "https" && !parsed.host.isNullOrBlank()) {
                                val length = parser.getAttributeValue(null, "length")?.toLongOrNull()
                                if (bestUrl.isEmpty() || (length != null && (bestSize == null || length < bestSize!!))) {
                                    bestSize = length
                                    bestUrl = href
                                }
                            }
                        }
                    }
                    XmlPullParser.TEXT -> if (inEntry) {
                        val txt = parser.text.orEmpty()
                        when (currentTag) {
                            "title" -> title += txt
                            "summary" -> summary += txt
                            "language" -> language += txt
                            "updated" -> updated += txt
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        if (parser.name == "entry" && inEntry) {
                            val fileName = Uri.parse(bestUrl).lastPathSegment.orEmpty()
                            if (bestUrl.isNotEmpty() && fileName.endsWith(".zim", ignoreCase = true)) {
                                val cleanSummary = Jsoup.parse(summary).text().replace(Regex("\\s+"), " ").trim().take(160)
                                results += CatalogEntry(
                                    title = title.trim().ifBlank { friendlyZimDisplayName(fileName) },
                                    summary = cleanSummary,
                                    language = language.trim(),
                                    updatedDate = updated.trim().take(10),
                                    sizeBytes = bestSize,
                                    downloadUrl = bestUrl,
                                    fileName = fileName
                                )
                            }
                            inEntry = false
                        }
                        currentTag = ""
                    }
                }
            }
        }
    } finally {
        connection.disconnect()
    }
    return results
}

private fun latestUrl(name: String): String {
    require(name.matches(Regex("[a-z0-9_]+"))) { "Invalid pack catalogue name." }
    val connection = URL("https://library.kiwix.org/catalog/v2/entries?name=$name&count=20")
        .openConnection() as java.net.HttpURLConnection
    connection.connectTimeout = 10_000
    connection.readTimeout = 20_000
    val links = mutableListOf<Pair<Long, String>>()
    try {
        require(connection.responseCode in 200..299) { "Kiwix catalogue returned HTTP ${connection.responseCode}." }
        connection.inputStream.use { input ->
            val parser = Xml.newPullParser()
            parser.setInput(input, null)
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == XmlPullParser.START_TAG && parser.name == "link" &&
                    parser.getAttributeValue(null, "type") == "application/x-zim"
                ) {
                    val href = parser.getAttributeValue(null, "href") ?: continue
                    val parsed = Uri.parse(href)
                    if (parsed.scheme != "https" || parsed.host.isNullOrBlank()) continue
                    val size = parser.getAttributeValue(null, "length")?.toLongOrNull() ?: Long.MAX_VALUE
                    links += size to href.removeSuffix(".meta4")
                }
            }
        }
    } finally {
        connection.disconnect()
    }
    return links.minByOrNull { it.first }?.second ?: error("Pack not found in catalog")
}

private fun download(context: Context, url: String, wifiOnly: Boolean = true) {
    val uri = Uri.parse(url)
    require(uri.scheme == "https" && !uri.host.isNullOrBlank()) { "Pack downloads must use HTTPS." }
    val file = uri.lastPathSegment.orEmpty()
    require(file.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]*\\.zim", RegexOption.IGNORE_CASE))) {
        "The catalogue returned an invalid pack filename."
    }
    forget(context, file)
    File(context.getExternalFilesDir(null), file).delete()
    val request = DownloadManager.Request(uri)
        .setTitle(file)
        .setDescription("Downloading an offline knowledge pack")
        .setAllowedOverMetered(!wifiOnly)
        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        .setDestinationInExternalFilesDir(context, null, file)
    context.getSystemService(DownloadManager::class.java).enqueue(request)
}

private fun downloadSource(context: Context, source: SafetySource) {
    val uri = Uri.parse(source.url)
    require(uri.scheme == "https" && !uri.host.isNullOrBlank()) { "Safety references must use HTTPS." }
    forget(context, source.fileName)
    File(context.getExternalFilesDir("safety-sources"), source.fileName).delete()
    val request = DownloadManager.Request(uri)
        .setTitle(source.fileName)
        .setDescription("${source.publisher} — ${source.title}")
        .setMimeType(source.mimeType)
        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        .setDestinationInExternalFilesDir(context, "safety-sources", source.fileName)
    context.getSystemService(DownloadManager::class.java).enqueue(request)
}

private fun openDownloadedSource(context: Context, fileName: String, mimeType: String) {
    val manager = context.getSystemService(DownloadManager::class.java)
    manager.query(DownloadManager.Query()).use { cursor ->
        while (cursor.moveToNext()) {
            if (cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)) == fileName &&
                cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_SUCCESSFUL
            ) {
                val id = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_ID))
                val uri = manager.getUriForDownloadedFile(id) ?: return
                val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeType)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(Intent.createChooser(intent, "Open safety reference"))
                return
            }
        }
    }
}

private fun downloadStatus(status: Int?): String = when (status) {
    DownloadManager.STATUS_RUNNING -> "Downloading"
    DownloadManager.STATUS_PAUSED -> "Download paused"
    DownloadManager.STATUS_PENDING -> "Download queued"
    DownloadManager.STATUS_FAILED -> "Download failed"
    DownloadManager.STATUS_SUCCESSFUL -> "Downloaded"
    null -> "Available"
    else -> "Unknown"
}

private fun forget(context: Context, file: String) {
    val manager = context.getSystemService(DownloadManager::class.java)
    manager.query(DownloadManager.Query()).use { c ->
        while (c.moveToNext()) {
            if (c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)) == file) {
                manager.remove(c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)))
            }
        }
    }
}

internal fun downloads(context: Context): Map<String, Int> =
    downloadInfoSnapshot(context).mapValues { it.value.status }

private fun formatDownloadBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1_000_000_000.0)
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
    else -> "%.0f KB".format(bytes / 1_000.0)
}

@Composable
fun LibraryScreen(
    initialFileName: String? = null,
    initialArticlePath: String? = null,
    onInitialArticleOpened: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf<File?>(null) }
    var bookmarkPath by remember { mutableStateOf<String?>(null) }
    var bookmarks by remember { mutableStateOf(readBookmarks(context)) }
    var message by remember { mutableStateOf("") }
    var state by remember { mutableStateOf(emptyMap<String, Int>()) }
    var transferInfo by remember { mutableStateOf(emptyMap<String, DownloadInfo>()) }
    var transferSnapshots by remember { mutableStateOf(emptyMap<String, TransferSnapshot>()) }
    val rateTracker = remember { TransferRateTracker() }
    var pendingDeletePack by remember { mutableStateOf<File?>(null) }
    var sourceFilterQuery by rememberSaveable { mutableStateOf("") }
    var sourceCategory by rememberSaveable { mutableStateOf("All") }
    var libraryTab by rememberSaveable { mutableStateOf("my") }
    var catalogQuery by rememberSaveable { mutableStateOf("") }
    var catalogEnglishOnly by rememberSaveable { mutableStateOf(true) }
    var catalogSearching by remember { mutableStateOf(false) }
    var catalogResults by remember { mutableStateOf(emptyList<CatalogEntry>()) }
    var catalogError by remember { mutableStateOf("") }
    val libraryPrefs = remember { context.getSharedPreferences("library", Context.MODE_PRIVATE) }
    var wifiOnly by rememberSaveable { mutableStateOf(libraryPrefs.getBoolean("wifi_only", true)) }
    var savedPages by remember { mutableStateOf(loadSavedWebPages(context)) }
    var openWebPage by remember { mutableStateOf<SavedWebPage?>(null) }
    var pendingStorageWarning by remember { mutableStateOf<Pair<ResolvedPack, StorageCheck>?>(null) }
    val retryUrls = remember { mutableStateMapOf<String, String>() }

    fun refreshDownloads() = scope.launch {
        val snapshot = withContext(Dispatchers.IO) { downloadInfoSnapshot(context) }
        val now = android.os.SystemClock.elapsedRealtime()
        val updatedMetrics = buildMap {
            snapshot.forEach { (name, info) ->
                put(name, rateTracker.record(name, info.downloaded, info.total.takeIf { it > 0L }, now))
            }
        }
        transferInfo = snapshot
        transferSnapshots = updatedMetrics
        state = snapshot.mapValues { it.value.status }
    }

    LaunchedEffect(initialFileName, initialArticlePath) {
        val fileName = initialFileName ?: return@LaunchedEffect
        val target = File(context.getExternalFilesDir(null), fileName)
        if (target.isFile) {
            bookmarkPath = initialArticlePath
            open = target
        } else {
            message = "The offline pack $fileName is not on this device."
        }
        onInitialArticleOpened()
    }

    LaunchedEffect(Unit) {
        while (true) {
            refreshDownloads().join()
            val downloading = state.values.any {
                it == DownloadManager.STATUS_RUNNING || it == DownloadManager.STATUS_PENDING || it == DownloadManager.STATUS_PAUSED
            }
            delay(if (downloading) 1_000 else 10_000)
        }
    }
    openWebPage?.let { page ->
        SavedWebPageReader(page) { openWebPage = null }
        return
    }
    open?.let { file ->
        BackHandler { open = null; bookmarkPath = null }
        Reader(file, initialPath = bookmarkPath, onBookmark = { path, title ->
            saveBookmark(context, SavedBookmark(file.name, path, title))
            bookmarks = readBookmarks(context)
            message = "Bookmarked $title"
        }, isBookmarked = { path -> bookmarks.any { it.file == file.name && it.path == path } })
        return
    }
    val files = context.getExternalFilesDir(null)?.listFiles().orEmpty().filter {
        it.name.endsWith(".zim") && (state[it.name] ?: DownloadManager.STATUS_SUCCESSFUL) == DownloadManager.STATUS_SUCCESSFUL
    }
    val storageBytes = files.sumOf { it.length() }
    val fileNames = files.mapTo(mutableSetOf(), File::getName)
    val packDownloads = transferInfo.filter { (name, info) ->
        name.endsWith(".zim", ignoreCase = true) && name !in fileNames &&
            info.status != DownloadManager.STATUS_SUCCESSFUL
    }.toList()
    pendingDeletePack?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeletePack = null },
            title = { Text("Remove offline pack?") },
            text = { Text("Delete ${target.name} (${formatDownloadBytes(target.length())}) from this device? Plans referencing it will mark it as missing until re-downloaded.") },
            confirmButton = {
                TextButton(onClick = {
                    forget(context, target.name)
                    message = if (!target.exists() || target.delete()) {
                        refreshDownloads()
                        "Removed ${target.name}"
                    } else {
                        "Could not remove ${target.name}"
                    }
                    pendingDeletePack = null
                }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeletePack = null }) { Text("Cancel") }
            }
        )
    }
    pendingStorageWarning?.let { (resolved, check) ->
        AlertDialog(
            onDismissRequest = { pendingStorageWarning = null },
            title = { Text(if (check.hasEnoughSpace) "Storage will be tight" else "Insufficient free storage") },
            text = { Text("${check.message}\n\nFile: ${resolved.fileName}") },
            confirmButton = {
                TextButton(onClick = {
                    try {
                        forget(context, resolved.fileName)
                        retryUrls[resolved.fileName] = resolved.url
                        download(context, resolved.url, wifiOnly)
                        message = "Downloading ${resolved.fileName}."
                        refreshDownloads()
                    } catch (e: Exception) {
                        message = "Could not start download: ${e.message}"
                    }
                    pendingStorageWarning = null
                }) { Text(if (check.hasEnoughSpace) "Download anyway" else "Try anyway") }
            },
            dismissButton = {
                TextButton(onClick = { pendingStorageWarning = null }) { Text("Cancel") }
            }
        )
    }
    fun enqueueWithStorageCheck(resolved: ResolvedPack) {
        val check = evaluateStorageForDownload(resolved.sizeBytes, availableStorageBytes(context))
        if (check.shouldWarn) {
            pendingStorageWarning = resolved to check
        } else {
            forget(context, resolved.fileName)
            retryUrls[resolved.fileName] = resolved.url
            download(context, resolved.url, wifiOnly)
            message = "Downloading ${resolved.fileName}. Check progress above."
            refreshDownloads()
        }
    }
    val runCatalogSearch: () -> Unit = {
        if (!catalogSearching && catalogQuery.isNotBlank()) {
            catalogSearching = true
            catalogError = ""
            catalogResults = emptyList()
            scope.launch {
                try {
                    catalogResults = withContext(Dispatchers.IO) {
                        searchKiwixCatalog(catalogQuery, catalogEnglishOnly)
                    }
                    if (catalogResults.isEmpty()) catalogError = "No matching ZIM packs found."
                } catch (e: Exception) {
                    catalogError = "Catalog search failed: ${e.message ?: "check internet connection"}"
                } finally {
                    catalogSearching = false
                }
            }
        }
    }
    val breakdown = remember(files.size, savedPages.size, state.size) { storageBreakdown(context) }
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TabRow(
            selectedTabIndex = when (libraryTab) { "web" -> 1; "catalog" -> 2; else -> 0 },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Tab(selected = libraryTab == "my", onClick = { libraryTab = "my" }, text = { Text("My Library (${files.size})", maxLines = 1) })
            Tab(selected = libraryTab == "web", onClick = { libraryTab = "web" }, text = { Text("Web & Safety", maxLines = 1) })
            Tab(selected = libraryTab == "catalog", onClick = { libraryTab = "catalog" }, text = { Text("Catalog", maxLines = 1) })
        }
        LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (message.isNotBlank()) item {
                StatusBanner(message, isError = message.startsWith("Could not") || message.startsWith("The offline pack"))
            }
            if (libraryTab == "my") {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("${files.size} ZIM • ${savedPages.size} web • ${bookmarks.size} bookmarks", style = MaterialTheme.typography.titleSmall)
                                Text(formatTransferBytes(breakdown.freeBytes) + " free", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                            Text(
                                "Used: ${formatTransferBytes(breakdown.totalUsedBytes)} (ZIM ${formatTransferBytes(breakdown.zimBytes)}, web ${formatTransferBytes(breakdown.savedPagesBytes)}, safety ${formatTransferBytes(breakdown.safetySourcesBytes)}, overlays ${formatTransferBytes(breakdown.overlaysBytes)})",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("Wi-Fi only for ZIM downloads", style = MaterialTheme.typography.bodySmall)
                                Switch(checked = wifiOnly, onCheckedChange = {
                                    wifiOnly = it
                                    libraryPrefs.edit().putBoolean("wifi_only", it).apply()
                                })
                            }
                        }
                    }
                }
                item {
                    ZimPackImportControl { imported ->
                        val searchLabel = if (imported.hasFullTextIndex) "full-text search" else "title search only"
                        message = "Imported ${imported.file.name}; $searchLabel is available."
                        refreshDownloads()
                    }
                }
                if (packDownloads.isNotEmpty()) {
                    item { SectionHeader("Downloads") }
                    items(packDownloads, key = { it.second.id }) { (name, info) ->
                        val inProgress = info.status == DownloadManager.STATUS_PENDING ||
                            info.status == DownloadManager.STATUS_RUNNING || info.status == DownloadManager.STATUS_PAUSED
                        val failed = info.status == DownloadManager.STATUS_FAILED
                        val savedRetryUrl = retryUrls[name]
                        TransferProgressCard(
                            title = friendlyZimDisplayName(name),
                            statusLabel = downloadStatus(info.status),
                            reasonText = downloadManagerReasonText(info.status, info.reason),
                            snapshot = transferSnapshots[name],
                            inProgress = inProgress,
                            isFailed = failed,
                            onCancel = if (inProgress) {
                                {
                                    context.getSystemService(DownloadManager::class.java).remove(info.id)
                                    rateTracker.remove(name)
                                    message = "Canceled $name"
                                    refreshDownloads()
                                }
                            } else null,
                            onRetry = if (failed && savedRetryUrl != null) {
                                {
                                    try {
                                        forget(context, name)
                                        rateTracker.remove(name)
                                        download(context, savedRetryUrl, wifiOnly)
                                        message = "Retrying $name…"
                                        refreshDownloads()
                                    } catch (e: Exception) {
                                        message = "Could not retry $name: ${e.message}"
                                    }
                                }
                            } else null
                        )
                    }
                }
                item { SectionHeader("Installed packs") }
                if (files.isEmpty()) item {
                    EmptyStateCard("No offline packs yet", "Open the Catalog tab to download Wikipedia, WikiMed, Wikivoyage, or import a .zim file above.")
                }
                items(files, key = { it.name }) { file ->
                    val flavor = detectZimFlavor(file.name)
                    Card(Modifier.fillMaxWidth().clickable { open = file }) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(friendlyZimDisplayName(file.name), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)) {
                                        Text(flavor.label, Modifier.padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    }
                                    Text(formatTransferBytes(file.length()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(file.name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            }
                            TextButton({ pendingDeletePack = file }) { Text("Remove") }
                        }
                    }
                }
                item { SectionHeader("Bookmarks") }
                if (bookmarks.isEmpty()) item { EmptyStateCard("No bookmarks yet", "Open an offline article and tap Bookmark to save it here.") }
                items(bookmarks, key = { "${it.file}|${it.path}" }) { bookmark ->
                    Card(Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).clickable {
                                val target = File(context.getExternalFilesDir(null), bookmark.file)
                                if (target.exists()) { bookmarkPath = bookmark.path; open = target }
                                else message = "The offline pack ${bookmark.file} is not on this device."
                            }) {
                                Text(bookmark.title, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                                Text(friendlyZimDisplayName(bookmark.file), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            }
                            TextButton(onClick = { removeBookmark(context, bookmark); bookmarks = readBookmarks(context) }) { Text("Remove") }
                        }
                    }
                }
            }
            if (libraryTab == "web") {
                item {
                    SavedWebPagesSection(
                        pages = savedPages,
                        onPagesChanged = { savedPages = it },
                        onOpenPage = { openWebPage = it }
                    )
                }
                item {
                    Spacer(Modifier.height(4.dp))
                    SectionHeader("Safety sources", "Official references for offline use. HTML copies are searchable in Offline Answers.")
                }
                item {
                    OutlinedTextField(
                        value = sourceFilterQuery,
                        onValueChange = { sourceFilterQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        label = { Text("Filter safety sources") },
                        trailingIcon = {
                            if (sourceFilterQuery.isNotEmpty()) TextButton(onClick = { sourceFilterQuery = "" }) { Text("Clear") }
                        }
                    )
                }
                item {
                    val sourceCategories = listOf("All") + safetySources.map { it.category }.distinct()
                    LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(sourceCategories) { cat ->
                            FilterChip(
                                selected = sourceCategory == cat,
                                onClick = { sourceCategory = cat },
                                label = { Text(cat, maxLines = 1) }
                            )
                        }
                    }
                }
                val filteredSources = safetySources.filter { source ->
                    val matchesCat = sourceCategory == "All" || source.category == sourceCategory
                    val q = sourceFilterQuery.trim()
                    val matchesQuery = q.isBlank() ||
                        source.title.contains(q, ignoreCase = true) ||
                        source.publisher.contains(q, ignoreCase = true) ||
                        source.summary.contains(q, ignoreCase = true)
                    matchesCat && matchesQuery
                }
                items(filteredSources, key = { it.fileName }) { source ->
                    val status = state[source.fileName]
                    val info = transferInfo[source.fileName]
                    val snap = transferSnapshots[source.fileName]
                    val downloaded = status == DownloadManager.STATUS_SUCCESSFUL
                    val inProgress = status == DownloadManager.STATUS_RUNNING || status == DownloadManager.STATUS_PENDING || status == DownloadManager.STATUS_PAUSED
                    val typeLabel = if (source.mimeType == "text/html") "HTML • Searchable" else "PDF"
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(source.category, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                Text(typeLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(source.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(source.publisher, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(source.summary, style = MaterialTheme.typography.bodySmall)
                            if (info != null && info.status != DownloadManager.STATUS_SUCCESSFUL) {
                                val reasonText = downloadManagerReasonText(info.status, info.reason)
                                if (inProgress) {
                                    if (snap?.fraction != null) LinearProgressIndicator(progress = { snap.fraction }, modifier = Modifier.fillMaxWidth())
                                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                                    if (snap != null) {
                                        val sizeLabel = if (snap.total != null) {
                                            "${formatTransferBytes(snap.done)} of ${formatTransferBytes(snap.total)}"
                                        } else "${formatTransferBytes(snap.done)} transferred"
                                        val speedEta = if (snap.stalled) "Stalled" else buildString {
                                            append(formatTransferSpeed(snap.unitsPerSec))
                                            if (snap.total != null) append(" • ${formatTransferEta(snap.etaSeconds)}")
                                        }
                                        Text("$sizeLabel • $speedEta", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                if (reasonText.isNotBlank()) {
                                    Text(
                                        reasonText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (info.status == DownloadManager.STATUS_FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    message = try {
                                        if (downloaded) {
                                            openDownloadedSource(context, source.fileName, source.mimeType)
                                            "Opening ${source.fileName}"
                                        } else if (inProgress && info != null) {
                                            context.getSystemService(DownloadManager::class.java).remove(info.id)
                                            rateTracker.remove(source.fileName)
                                            "Canceled ${source.fileName}. Choose Download to start it again."
                                        } else {
                                            forget(context, source.fileName)
                                            rateTracker.remove(source.fileName)
                                            downloadSource(context, source)
                                            "Downloading ${source.fileName}."
                                        }
                                    } catch (e: Exception) {
                                        "Could not open or download source: ${e.message}"
                                    }
                                    refreshDownloads()
                                }) { Text(if (downloaded) "Open offline" else if (inProgress) "Cancel" else if (status == DownloadManager.STATUS_FAILED) "Retry" else "Download") }
                                TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(source.url))) }) {
                                    Text("View online")
                                }
                            }
                        }
                    }
                }
            }
            if (libraryTab == "catalog") {
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = catalogQuery,
                            onValueChange = { catalogQuery = it },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { runCatalogSearch() }),
                            label = { Text("Search Kiwix / Wikipedia") },
                            trailingIcon = {
                                if (catalogQuery.isNotEmpty()) TextButton(onClick = { catalogQuery = ""; catalogResults = emptyList(); catalogError = "" }) { Text("Clear") }
                            }
                        )
                        Button(enabled = !catalogSearching && catalogQuery.isNotBlank(), onClick = runCatalogSearch) {
                            Text(if (catalogSearching) "…" else "Go")
                        }
                    }
                }
                item {
                    LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(listOf("Wikipedia", "Medicine", "Survival", "Wikivoyage", "iFixit", "Appropedia")) { chip ->
                            SuggestionChip(
                                onClick = {
                                    catalogQuery = chip
                                    runCatalogSearch()
                                },
                                label = { Text(chip, maxLines = 1) }
                            )
                        }
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("English packs only", style = MaterialTheme.typography.bodySmall)
                        Switch(checked = catalogEnglishOnly, onCheckedChange = { catalogEnglishOnly = it })
                    }
                }
                if (catalogSearching) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                if (catalogError.isNotBlank()) item { StatusBanner(catalogError, isError = catalogError.startsWith("Catalog search failed")) }
                items(catalogResults, key = { "cat-${it.downloadUrl}" }) { entry ->
                    val installed = files.any { it.name == entry.fileName }
                    val currentStatus = state[entry.fileName]
                    val active = currentStatus == DownloadManager.STATUS_RUNNING ||
                        currentStatus == DownloadManager.STATUS_PENDING || currentStatus == DownloadManager.STATUS_PAUSED
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(entry.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            val meta = buildString {
                                if (entry.language.isNotBlank()) append(entry.language.uppercase())
                                val fl = detectZimFlavor(entry.fileName, entry.title)
                                if (fl != ZimFlavor.STANDARD) {
                                    if (isNotEmpty()) append(" • ")
                                    append(fl.label)
                                }
                                if (entry.sizeBytes != null) {
                                    if (isNotEmpty()) append(" • ")
                                    append(formatTransferBytes(entry.sizeBytes))
                                }
                                if (entry.updatedDate.isNotBlank()) {
                                    if (isNotEmpty()) append(" • ")
                                    append(entry.updatedDate)
                                }
                            }
                            if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            if (entry.summary.isNotBlank()) Text(entry.summary, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                            OutlinedButton(
                                enabled = !installed && !active,
                                onClick = {
                                    try {
                                        enqueueWithStorageCheck(ResolvedPack(entry.downloadUrl, entry.sizeBytes, entry.fileName))
                                    } catch (e: Exception) {
                                        message = "Could not start download: ${e.message}"
                                    }
                                }
                            ) {
                                Text(when {
                                    installed -> "Already in Library"
                                    active -> "Downloading…"
                                    else -> "Download"
                                })
                            }
                        }
                    }
                }
                curatedPacks.groupBy { it.group }.forEach { (groupName, groupPacks) ->
                    item {
                        Text(groupName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                    items(groupPacks, key = { "curated-${it.catalogName}-${it.preferredFlavor.name}" }) { pack ->
                        OutlinedButton({
                            message = "Finding ${pack.label}…"
                            scope.launch {
                                try {
                                    val resolved = withContext(Dispatchers.IO) { latestPack(pack.catalogName, pack.preferredFlavor) }
                                    val status = downloads(context)[resolved.fileName]
                                    if (status == DownloadManager.STATUS_SUCCESSFUL || files.any { it.name == resolved.fileName }) {
                                        message = "Already added: ${resolved.fileName}"
                                    } else if (status == DownloadManager.STATUS_RUNNING || status == DownloadManager.STATUS_PENDING || status == DownloadManager.STATUS_PAUSED) {
                                        message = "Already downloading: ${resolved.fileName}"
                                    } else {
                                        enqueueWithStorageCheck(resolved)
                                    }
                                } catch (e: Exception) {
                                    message = "Could not start download: ${e.message}"
                                }
                            }
                        }, Modifier.fillMaxWidth()) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(pack.label, fontWeight = FontWeight.SemiBold)
                                if (pack.hint.isNotBlank()) {
                                    Text(pack.hint, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun url(path: String) = BASE + Uri.encode(path, "/")

private fun searchZimArchive(archive: Archive, query: String, fullText: Boolean): Result<List<Pair<String, String>>> =
    runCatching {
        if (fullText && archive.hasFulltextIndex()) {
            val queryObject = Query(query)
            val searcher = Searcher(archive)
            try {
                val search = searcher.search(queryObject)
                try {
                    val found = search.getResults(0, 20)
                    try {
                        buildList {
                            while (size < 20 && found.hasNext()) {
                                val entry = found.next()
                                add(entry.title to entry.path)
                            }
                        }
                    } finally {
                        found.dispose()
                    }
                } finally {
                    search.dispose()
                }
            } finally {
                searcher.dispose()
                queryObject.dispose()
            }
        } else {
            val titleCase = query.split(' ')
                .joinToString(" ") { word -> word.replaceFirstChar { it.uppercase() } }
            val candidates = listOf(query, titleCase, query.replaceFirstChar { it.uppercase() }, query.lowercase()).distinct()
            val seen = mutableSetOf<String>()
            buildList {
                for (candidate in candidates) {
                    val found = archive.findByTitle(candidate)
                    try {
                        while (size < 20 && found.hasNext()) {
                            val entry = found.next()
                            if (seen.add(entry.path)) add(entry.title to entry.path)
                        }
                    } finally {
                        found.dispose()
                    }
                    if (size >= 20) break
                }
            }
        }
    }

@Composable
private fun Reader(
    file: File,
    initialPath: String? = null,
    onBookmark: (String, String) -> Unit = { _, _ -> },
    isBookmarked: (String) -> Boolean = { false }
) {
    val context = LocalContext.current
    var archive by remember(file) { mutableStateOf<Archive?>(null) }
    var archiveLoading by remember(file) { mutableStateOf(true) }

    LaunchedEffect(file) {
        archiveLoading = true
        val opened = withContext(Dispatchers.IO) {
            runCatching {
                JNIKiwix(context.applicationContext)
                Archive(file.path)
            }
        }
        archive = opened.getOrNull()
        archiveLoading = false
    }

    val activeArchive = archive
    if (activeArchive == null) {
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally
        ) {
            if (archiveLoading) {
                CircularProgressIndicator()
                Text("Opening ${file.name}…")
            } else {
                EmptyStateCard("Could not open this pack", "The ZIM file may be damaged or incomplete. Remove it and download it again.")
            }
        }
        return
    }

    var query by remember(activeArchive) { mutableStateOf("") }
    var fullText by remember(activeArchive) { mutableStateOf(activeArchive.hasFulltextIndex()) }
    var web by remember(activeArchive) { mutableStateOf<WebView?>(null) }
    var currentPath by remember(activeArchive) { mutableStateOf(initialPath.orEmpty()) }
    var results by remember(activeArchive) { mutableStateOf(emptyList<Pair<String, String>>()) }
    var searching by remember(activeArchive) { mutableStateOf(false) }
    var searchError by remember(activeArchive) { mutableStateOf<String?>(null) }
    var canGoBack by remember(activeArchive) { mutableStateOf(false) }
    var textZoom by remember(activeArchive) { mutableIntStateOf(90) }
    val readerPrefs = remember { context.getSharedPreferences("library", Context.MODE_PRIVATE) }
    var readerTheme by remember {
        mutableStateOf(
            runCatching { ReaderTheme.valueOf(readerPrefs.getString("reader_theme", ReaderTheme.DARK.name).orEmpty()) }
                .getOrDefault(ReaderTheme.DARK)
        )
    }

    DisposableEffect(activeArchive) {
        onDispose {
            web?.apply {
                stopLoading()
                loadUrl("about:blank")
                removeAllViews()
                destroy()
            }
            activeArchive.dispose()
        }
    }

    LaunchedEffect(activeArchive, query, fullText) {
        if (query.isBlank()) {
            results = emptyList()
            searchError = null
            searching = false
        } else {
            searching = true
            results = emptyList()
            searchError = null
            delay(250)
            val outcome = withContext(Dispatchers.IO) {
                searchZimArchive(activeArchive, query.trim(), fullText)
            }
            results = outcome.getOrDefault(emptyList())
            searchError = outcome.exceptionOrNull()?.message?.takeIf(String::isNotBlank)
                ?: outcome.exceptionOrNull()?.let { "Search failed for this pack." }
            searching = false
        }
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                query,
                { query = it },
                Modifier.weight(1f),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                label = { Text(if (fullText) "Search ${friendlyZimDisplayName(file.name).take(22)}" else "Search titles") },
                trailingIcon = {
                    if (query.isNotEmpty()) TextButton(onClick = { query = "" }) { Text("Clear") }
                }
            )
            if (activeArchive.hasFulltextIndex()) {
                TextButton(onClick = { fullText = !fullText }) {
                    Text(if (fullText) "Text" else "Title")
                }
            }
        }
        if (searching) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (searchError != null) {
            Text(
                searchError.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        if (!searching && searchError == null && query.isNotBlank() && results.isEmpty()) {
            Text(
                "No matching articles in this pack. Try another title or search phrase.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (results.isNotEmpty()) {
            Text("${results.size} matching articles${if (results.size == 20) " (first 20)" else ""}", style = MaterialTheme.typography.labelSmall)
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 148.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                items(results) { (title, path) ->
                    TextButton(
                        onClick = {
                            currentPath = path
                            web?.loadUrl(url(path))
                            query = ""
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(title, modifier = Modifier.fillMaxWidth(), maxLines = 1)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = canGoBack, onClick = { web?.goBack() }) { Text("‹ Back") }
                TextButton(onClick = {
                    val mainPath = runCatching { activeArchive.mainEntry.getItem(true).path }.getOrNull()
                    if (!mainPath.isNullOrBlank()) {
                        currentPath = mainPath
                        web?.loadUrl(url(mainPath))
                    }
                }) { Text("⌂") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    val next = readerTheme.next()
                    readerTheme = next
                    readerPrefs.edit().putString("reader_theme", next.name).apply()
                    web?.reload()
                }) { Text(readerTheme.label) }
                TextButton(onClick = {
                    textZoom = (textZoom - 10).coerceAtLeast(70)
                    web?.settings?.textZoom = textZoom
                }) { Text("A−") }
                Text("$textZoom%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = {
                    textZoom = (textZoom + 10).coerceAtMost(140)
                    web?.settings?.textZoom = textZoom
                }) { Text("A+") }
            }
            TextButton(
                onClick = {
                    if (currentPath.isNotBlank()) {
                        onBookmark(currentPath, web?.title?.takeIf { it.isNotBlank() } ?: currentPath)
                    }
                },
                enabled = currentPath.isNotBlank()
            ) {
                Text(if (isBookmarked(currentPath)) "Saved" else "Save")
            }
        }
        BackHandler(canGoBack) { web?.goBack() }
        AndroidView(
            modifier = Modifier.fillMaxWidth().weight(1f),
            factory = { viewContext ->
                WebView(viewContext).apply {
                    settings.javaScriptEnabled = false
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.domStorageEnabled = false
                    settings.mediaPlaybackRequiresUserGesture = true
                    settings.setSupportZoom(true)
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.useWideViewPort = false
                    settings.loadWithOverviewMode = false
                    settings.textZoom = textZoom
                    webViewClient = object : WebViewClient() {
                        override fun doUpdateVisitedHistory(view: WebView, u: String, isReload: Boolean) {
                            canGoBack = view.canGoBack()
                            currentPath = Uri.parse(u).path.orEmpty().removePrefix("/")
                        }

                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                            if (request.url.scheme != "https" || request.url.host != "zim.local") {
                                return WebResourceResponse(
                                    "text/plain",
                                    "utf-8",
                                    ByteArrayInputStream("Network access blocked".toByteArray())
                                )
                            }
                            val articlePath = request.url.path.orEmpty().removePrefix("/")
                            return runCatching {
                                val item = activeArchive.getEntryByPath(articlePath).getItem(true)
                                val mime = item.mimetype.substringBefore(';')
                                val bytes = if (mime.equals("text/html", ignoreCase = true) && readerTheme != ReaderTheme.LIGHT) {
                                    applyReaderThemeToHtml(String(item.data.data, Charsets.UTF_8), readerTheme)
                                        .toByteArray(Charsets.UTF_8)
                                } else {
                                    item.data.data
                                }
                                WebResourceResponse(
                                    mime,
                                    "utf-8",
                                    ByteArrayInputStream(bytes)
                                )
                            }.getOrElse {
                                WebResourceResponse(
                                    "text/plain",
                                    "utf-8",
                                    ByteArrayInputStream("Not in this pack".toByteArray())
                                )
                            }
                        }
                    }
                    web = this
                    val startPath = initialPath?.takeIf { it.isNotBlank() }
                        ?: runCatching { activeArchive.mainEntry.getItem(true).path }.getOrNull()
                    if (!startPath.isNullOrBlank()) loadUrl(url(startPath))
                }
            }
        )
    }
}
