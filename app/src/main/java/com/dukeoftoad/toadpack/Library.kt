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
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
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
private data class DownloadInfo(val id: Long, val status: Int, val downloaded: Long, val total: Long)
private data class ZimSearchOutcome(val results: List<Pair<String, String>>, val error: String? = null)

private fun readBookmarks(context: Context): List<SavedBookmark> = context.getSharedPreferences("library", Context.MODE_PRIVATE)
    .getStringSet("bookmarks", emptySet()).orEmpty().mapNotNull { value ->
        val parts = value.split("|", limit = 3)
        if (parts.size == 3) SavedBookmark(parts[0], parts[1], parts[2]) else null
    }

private fun saveBookmark(context: Context, bookmark: SavedBookmark) {
    val prefs = context.getSharedPreferences("library", Context.MODE_PRIVATE)
    val values = prefs.getStringSet("bookmarks", emptySet()).orEmpty().toMutableSet()
    values.removeAll { it.substringBefore("|") == bookmark.file && it.substringAfter("|").substringBefore("|") == bookmark.path }
    values += listOf(bookmark.file, bookmark.path, bookmark.title).joinToString("|")
    prefs.edit().putStringSet("bookmarks", values).apply()
}

private fun removeBookmark(context: Context, bookmark: SavedBookmark) {
    val prefs = context.getSharedPreferences("library", Context.MODE_PRIVATE)
    val values = prefs.getStringSet("bookmarks", emptySet()).orEmpty().toMutableSet()
    values.remove(listOf(bookmark.file, bookmark.path, bookmark.title).joinToString("|"))
    prefs.edit().putStringSet("bookmarks", values).apply()
}

private fun downloadInfoSnapshot(context: Context): Map<String, DownloadInfo> = buildMap {
    val manager = context.getSystemService(DownloadManager::class.java)
    manager.query(DownloadManager.Query()).use { c ->
        while (c.moveToNext()) {
            val title = c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)) ?: continue
            put(title, DownloadInfo(
                c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)),
                c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            ))
        }
    }
}

private data class SafetySource(val title: String, val publisher: String, val url: String, val fileName: String, val mimeType: String)

// Official reference material is fetched on demand and stored for offline use.
private val safetySources = listOf(
    SafetySource("Campfire safety", "National Fire Protection Association", "https://www.nfpa.org/-/media/project/storefront/catalog/files/safety-tip-sheets/campingfiresafetytips.pdf?rev=336561416e104186a41a40b07cdc7b8d", "nfpa-campfire-safety.pdf", "application/pdf"),
    SafetySource("Emergency preparedness and severe weather", "Ready.gov / FEMA", "https://www.ready.gov/sites/default/files/2021-11/are-you-ready-guide.pdf", "readygov-emergency-preparedness.pdf", "application/pdf"),
    SafetySource("Power outage and carbon monoxide safety", "US Centers for Disease Control and Prevention", "https://www.cdc.gov/natural-disasters/response/what-to-do-protect-yourself-during-a-power-outage.html", "cdc-power-outage-safety.html", "text/html")
)

private val packs = listOf(
    "Wikipedia: top 100 (small, good for testing)" to "wikipedia_en_100",
    "Simple English Wikipedia" to "wikipedia_en_simple_all",
    "Wikipedia: medicine" to "wikipedia_en_medicine"
)

// Asks the Kiwix catalog for the current file, taking the smallest variant.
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

// DownloadManager owns the transfer and its system notification.
private fun download(context: Context, url: String) {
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

// Drops DownloadManager's record too, so the pack can be downloaded again.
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

// File name to DownloadManager status.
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

    fun refreshDownloads() = scope.launch {
        val snapshot = withContext(Dispatchers.IO) { downloadInfoSnapshot(context) }
        transferInfo = snapshot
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
                it == DownloadManager.STATUS_RUNNING || it == DownloadManager.STATUS_PENDING
            }
            delay(if (downloading) 2_000 else 10_000)
        }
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
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { ScreenHeader("Library", "Your saved knowledge packs, reading list, and trusted safety references.") }
        item {
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        Text("${files.size} offline packs", style = MaterialTheme.typography.titleMedium)
                        Text("${storageBytes / 1_000_000} MB stored", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("ON DEVICE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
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
        if (files.isEmpty()) item {
            EmptyStateCard("No offline packs yet", "Download a knowledge pack below while you have internet. It will appear here for offline reading.")
        }
        item { SectionHeader("Bookmarks", "Pick up where you left off in an offline article.") }
        if (bookmarks.isEmpty()) item { EmptyStateCard("No bookmarks yet", "Open an offline article and tap Bookmark to save it here.") }
        items(bookmarks, key = { "${it.file}|${it.path}" }) { bookmark ->
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f).clickable {
                        val target = File(context.getExternalFilesDir(null), bookmark.file)
                        if (target.exists()) { bookmarkPath = bookmark.path; open = target }
                        else message = "The offline pack ${bookmark.file} is not on this device."
                    }) {
                        Text(bookmark.title, style = MaterialTheme.typography.titleSmall)
                        Text(bookmark.file, style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { removeBookmark(context, bookmark); bookmarks = readBookmarks(context) }) { Text("Remove") }
                }
            }
        }
        items(files, key = { it.name }) { file ->
            Card(Modifier.fillMaxWidth().clickable { open = file }) {
                Row(Modifier.fillMaxWidth().padding(20.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("${file.name}\n${file.length() / 1_000_000} MB", modifier = Modifier.weight(1f))
                    TextButton({
                        forget(context, file.name)
                        if (!file.exists() || file.delete()) {
                            message = "Removed ${file.name}"
                            refreshDownloads()
                        } else {
                            message = "Could not remove ${file.name}"
                        }
                    }) { Text("Remove") }
                }
            }
        }
        items(packDownloads, key = { it.second.id }) { (name, info) ->
            val inProgress = info.status == DownloadManager.STATUS_PENDING ||
                info.status == DownloadManager.STATUS_RUNNING || info.status == DownloadManager.STATUS_PAUSED
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(name, style = MaterialTheme.typography.titleSmall)
                    Text(downloadStatus(info.status), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (info.total > 0) {
                        LinearProgressIndicator(
                            progress = { (info.downloaded.toFloat() / info.total).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text("${formatDownloadBytes(info.downloaded)} of ${formatDownloadBytes(info.total)}",
                            style = MaterialTheme.typography.labelSmall)
                    } else {
                        if (inProgress) LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text("${formatDownloadBytes(info.downloaded)} transferred; total size unavailable",
                            style = MaterialTheme.typography.labelSmall)
                    }
                    if (inProgress) {
                        TextButton(onClick = {
                            context.getSystemService(DownloadManager::class.java).remove(info.id)
                            message = "Canceled $name"
                            refreshDownloads()
                        }) { Text("Cancel") }
                    }
                }
            }
        }
        item {
            Spacer(Modifier.height(12.dp))
            SectionHeader("Safety sources", "Official references you can download once and keep offline.")
        }
        items(safetySources) { source ->
            val status = state[source.fileName]
            val info = transferInfo[source.fileName]
            val downloaded = status == DownloadManager.STATUS_SUCCESSFUL
            val inProgress = status == DownloadManager.STATUS_RUNNING || status == DownloadManager.STATUS_PENDING || status == DownloadManager.STATUS_PAUSED
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(source.title, style = MaterialTheme.typography.titleMedium)
                    Text(source.publisher, style = MaterialTheme.typography.bodySmall)
                    Text(downloadStatus(status), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (info != null && info.status != DownloadManager.STATUS_SUCCESSFUL) {
                        if (info.total > 0) {
                            LinearProgressIndicator(progress = { (info.downloaded.toFloat() / info.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                            Text("${formatDownloadBytes(info.downloaded)} of ${formatDownloadBytes(info.total)}", style = MaterialTheme.typography.labelSmall)
                        } else {
                            if (inProgress) LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text("${formatDownloadBytes(info.downloaded)} transferred; total size unavailable", style = MaterialTheme.typography.labelSmall)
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
                                    "Canceled ${source.fileName}. Choose Download to start it again."
                                } else {
                                    forget(context, source.fileName)
                                    downloadSource(context, source)
                                    "Downloading ${source.fileName}. Check the notification for progress."
                                }
                            } catch (e: Exception) {
                                "Could not open or download source: ${e.message}"
                            }
                            refreshDownloads()
                        }) { Text(if (downloaded) "Open offline copy" else if (inProgress) "Cancel" else if (status == DownloadManager.STATUS_FAILED) "Retry" else "Download") }
                        TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(source.url))) }) {
                            Text("View online")
                        }
                    }
                }
            }
        }
        item { Text("Download a pack (use Wi-Fi for large ones)") }
        items(packs) { (label, name) ->
            OutlinedButton({
                message = "Finding $label…"
                scope.launch {
                    message = try {
                        val url = withContext(Dispatchers.IO) { latestUrl(name) }
                        val file = url.substringAfterLast('/')
                        val status = downloads(context)[file]
                        if (status == DownloadManager.STATUS_SUCCESSFUL || files.any { it.name == file }) "Already added: $file"
                        else if (status == DownloadManager.STATUS_RUNNING || status == DownloadManager.STATUS_PENDING || status == DownloadManager.STATUS_PAUSED) "Already downloading: $file"
                        else {
                            forget(context, file)
                            download(context, url)
                            "Downloading $file. See the notification for progress."
                        }
                    } catch (e: Exception) {
                        "Could not start download: ${e.message}"
                    }
                }
            }, Modifier.fillMaxWidth()) { Text(label) }
        }
        if (message.isNotBlank()) item { StatusBanner(message, isError = message.startsWith("Could not") || message.startsWith("The offline pack")) }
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
            val found = archive.findByTitle(query.replaceFirstChar { it.uppercase() })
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

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ScreenHeader("Offline reader", file.name)
        OutlinedTextField(
            query,
            { query = it },
            Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(if (fullText) "Search article text" else "Search titles") },
            trailingIcon = {
                if (query.isNotEmpty()) TextButton(onClick = { query = "" }) { Text("Clear") }
            }
        )
        if (activeArchive.hasFulltextIndex()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Full-text index available", style = MaterialTheme.typography.labelSmall)
                TextButton(onClick = { fullText = !fullText }) {
                    Text(if (fullText) "Use title search" else "Use full-text search")
                }
            }
        } else {
            Text(
                "This pack has no full-text index; title search is available.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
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
            Text("${results.size} matching articles${if (results.size == 20) " (showing first 20)" else ""}", style = MaterialTheme.typography.labelSmall)
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 176.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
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
                        Text(title, modifier = Modifier.fillMaxWidth(), maxLines = 2)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(
                onClick = {
                    if (currentPath.isNotBlank()) {
                        onBookmark(currentPath, web?.title?.takeIf { it.isNotBlank() } ?: currentPath)
                    }
                },
                enabled = currentPath.isNotBlank()
            ) {
                Text(if (isBookmarked(currentPath)) "Bookmarked" else "Bookmark")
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
                    webViewClient = object : WebViewClient() {
                        override fun doUpdateVisitedHistory(view: WebView, u: String, isReload: Boolean) {
                            canGoBack = view.canGoBack()
                            currentPath = Uri.parse(u).path.orEmpty().removePrefix("/")
                        }

                        // Serve article resources only from this local ZIM archive.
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
                                WebResourceResponse(
                                    item.mimetype.substringBefore(';'),
                                    "utf-8",
                                    ByteArrayInputStream(item.data.data)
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
