package com.dukeoftoad.toadpack

import android.app.DownloadManager
import android.content.Context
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
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URL

private const val BASE = "https://zim.local/"

private val packs = listOf(
    "Wikipedia: top 100 (small, good for testing)" to "wikipedia_en_100",
    "Simple English Wikipedia" to "wikipedia_en_simple_all",
    "Wikipedia: medicine" to "wikipedia_en_medicine"
)

// Asks the Kiwix catalog for the current file, taking the smallest variant.
private fun latestUrl(name: String): String {
    val links = mutableListOf<Pair<Long, String>>()
    URL("https://library.kiwix.org/catalog/v2/entries?name=$name&count=20").openStream().use { input ->
        val p = Xml.newPullParser()
        p.setInput(input, null)
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            if (p.eventType == XmlPullParser.START_TAG && p.name == "link" &&
                p.getAttributeValue(null, "type") == "application/x-zim"
            ) {
                val size = p.getAttributeValue(null, "length")?.toLongOrNull() ?: Long.MAX_VALUE
                links += size to p.getAttributeValue(null, "href").removeSuffix(".meta4")
            }
        }
    }
    return links.minByOrNull { it.first }?.second ?: error("Pack not found in catalog")
}

// DownloadManager handles retries, resuming and the progress notification.
private fun download(context: Context, url: String) {
    val file = url.substringAfterLast('/')
    val request = DownloadManager.Request(Uri.parse(url))
        .setTitle(file)
        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        .setDestinationInExternalFilesDir(context, null, file)
    context.getSystemService(DownloadManager::class.java).enqueue(request)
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
internal fun downloads(context: Context): Map<String, Int> = buildMap {
    context.getSystemService(DownloadManager::class.java).query(DownloadManager.Query()).use { c ->
        while (c.moveToNext()) {
            put(
                c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)),
                c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            )
        }
    }
}

@Composable
fun LibraryScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf<File?>(null) }
    var message by remember { mutableStateOf("") }
    var state by remember { mutableStateOf(downloads(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            state = downloads(context)
            delay(2000)
        }
    }
    open?.let { file ->
        BackHandler { open = null }
        Reader(file)
        return
    }
    val files = context.getExternalFilesDir(null)?.listFiles().orEmpty().filter {
        it.name.endsWith(".zim") && (state[it.name] ?: DownloadManager.STATUS_SUCCESSFUL) == DownloadManager.STATUS_SUCCESSFUL
    }
    val storageBytes = files.sumOf { it.length() }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("Library", style = MaterialTheme.typography.headlineMedium) }
        item { Text("Offline packs: ${files.size}  •  ${storageBytes / 1_000_000} MB stored") }
        items(files) { file ->
            Card(Modifier.fillMaxWidth().clickable { open = file }) {
                Row(Modifier.fillMaxWidth().padding(20.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("${file.name}\n${file.length() / 1_000_000} MB", modifier = Modifier.weight(1f))
                    TextButton({
                        forget(context, file.name)
                        if (!file.exists() || file.delete()) {
                            message = "Removed ${file.name}"
                            state = downloads(context)
                        } else {
                            message = "Could not remove ${file.name}"
                        }
                    }) { Text("Remove") }
                }
            }
        }
        state.filterKeys { it.endsWith(".zim") && it !in files.map(File::getName) }.forEach { (name, status) ->
            item { Text("$name — ${downloadStatus(status)}") }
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
        item { Text(message) }
    }
}

private fun url(path: String) = BASE + Uri.encode(path, "/")

@Composable
private fun Reader(file: File) {
    val context = LocalContext.current
    val archive = remember(file) {
        runCatching {
            JNIKiwix(context.applicationContext) // loads the native libraries
            Archive(file.path)
        }.getOrNull()
    }
    if (archive == null) {
        Text("Cannot open ${file.name}. The file may be damaged.")
        return
    }
    var query by remember { mutableStateOf("") }
    var web by remember { mutableStateOf<WebView?>(null) }
    // Title prefix match; case-sensitive after the first letter.
    val results = remember(query) {
        if (query.isBlank()) emptyList() else buildList {
            val found = archive.findByTitle(query.replaceFirstChar { it.uppercase() })
            while (size < 8 && found.hasNext()) found.next().let { add(it.title to it.path) }
        }
    }
    Column {
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Search titles") })
        results.forEach { (title, path) ->
            Text(title, Modifier.fillMaxWidth().clickable { web?.loadUrl(url(path)); query = "" }.padding(12.dp))
        }
        var canGoBack by remember { mutableStateOf(false) }
        BackHandler(canGoBack) { web?.goBack() }
        AndroidView(modifier = Modifier.fillMaxWidth().weight(1f), factory = {
            WebView(it).apply {
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.domStorageEnabled = false
                settings.mediaPlaybackRequiresUserGesture = true
                webViewClient = object : WebViewClient() {
                    override fun doUpdateVisitedHistory(view: WebView, u: String, isReload: Boolean) {
                        canGoBack = view.canGoBack()
                    }

                    // Serve everything from the ZIM file; nothing goes to the network.
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                        if (request.url.scheme != "https" || request.url.host != "zim.local") {
                            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream("Network access blocked".toByteArray()))
                        }
                        val path = request.url.path.orEmpty().removePrefix("/")
                        return runCatching {
                            val item = archive.getEntryByPath(path).getItem(true)
                            WebResourceResponse(item.mimetype.substringBefore(';'), "utf-8", ByteArrayInputStream(item.data.data))
                        }.getOrElse {
                            WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream("Not in this pack".toByteArray()))
                        }
                    }
                }
                runCatching { loadUrl(url(archive.mainEntry.getItem(true).path)) }
                web = this
            }
        })
    }
}
