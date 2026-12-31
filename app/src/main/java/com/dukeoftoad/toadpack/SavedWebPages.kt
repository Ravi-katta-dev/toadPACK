package com.dukeoftoad.toadpack

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Entities
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

internal const val MAX_SAVED_WEB_BYTES = 5 * 1024 * 1024
internal val WEB_PAGE_CATEGORIES = listOf("First aid", "Hazards & Shelter", "Water & Utilities", "General reference")

internal data class SavedWebPage(
    val id: String,
    val title: String,
    val sourceUrl: String,
    val host: String,
    val category: String,
    val savedDate: String,
    val sizeBytes: Long
)

internal fun validateWebSaveUrl(rawUrl: String): Result<String> = runCatching {
    val trimmed = rawUrl.trim()
    require(trimmed.isNotEmpty()) { "Enter an https:// URL." }
    val uri = URI(trimmed)
    require(uri.scheme.equals("https", ignoreCase = true)) { "Only HTTPS URLs can be saved offline." }
    require(uri.userInfo == null) { "URLs with embedded credentials are not allowed." }
    val host = uri.host?.lowercase(Locale.ROOT)?.takeIf(String::isNotBlank)
        ?: error("Enter a valid website address.")
    require(host != "localhost" && !host.endsWith(".local")) { "Local addresses cannot be saved." }
    val octets = host.split('.').mapNotNull { it.toIntOrNull() }
    if (octets.size == 4 && octets.all { it in 0..255 }) {
        val isPrivate = octets[0] == 10 ||
            octets[0] == 127 ||
            (octets[0] == 192 && octets[1] == 168) ||
            (octets[0] == 172 && octets[1] in 16..31) ||
            (octets[0] == 169 && octets[1] == 254)
        require(!isPrivate) { "Private or loopback IP addresses cannot be saved." }
    }
    require(host != "::1" && !host.startsWith("[fe80") && !host.startsWith("[fc") && !host.startsWith("[fd")) {
        "Private IPv6 addresses cannot be saved."
    }
    uri.toASCIIString()
}

internal fun buildReadableOfflineHtml(
    fallbackTitle: String,
    sourceUrl: String,
    savedDate: String,
    rawHtml: String
): Triple<String, String, String> {
    val document = Jsoup.parse(rawHtml, sourceUrl)
    val pageTitle = document.title().trim().ifBlank { fallbackTitle.ifBlank { sourceUrl } }.take(140)
    document.select(
        "script, style, template, noscript, svg, iframe, object, embed, form, nav, footer, header, aside, " +
            "#mw-navigation, #mw-panel, #mw-head, .mw-footer, .mw-jump-link, .mw-editsection, " +
            ".printfooter, .catlinks, sup.reference"
    ).remove()

    val container = document.selectFirst("#mw-content-text, .mw-parser-output, article, main, [role=main]")
        ?: document.body()

    // Strip all inline event handlers and javascript: URLs
    container.select("*").forEach { element ->
        val attrsToRemove = element.attributes().asList()
            .filter { attr ->
                val key = attr.key.lowercase(Locale.ROOT)
                key.startsWith("on") || key == "style" || key == "srcset" ||
                    ((key == "href" || key == "src") && attr.value.trim().startsWith("javascript:", ignoreCase = true))
            }
            .map { it.key }
        attrsToRemove.forEach(element::removeAttr)
        if (element.tagName().equals("img", ignoreCase = true)) {
            element.remove()
        }
    }

    val escapedTitle = Entities.escape(pageTitle)
    val escapedUrl = Entities.escape(sourceUrl)
    val escapedDate = Entities.escape(savedDate)
    val bodyHtml = container.html()
    val plainText = container.text().replace(Regex("\\s+"), " ").trim()

    val offlineHtml = """
        <!doctype html>
        <html lang="en">
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width, initial-scale=1" />
          <title>$escapedTitle</title>
          <style>
            body { background:#10100F; color:#F2EBD9; font-family:system-ui,sans-serif; font-size:14px; line-height:1.55; padding:12px; margin:0; }
            h1,h2,h3 { color:#FFB38F; line-height:1.25; }
            h1 { font-size:1.35em; margin-top:4px; }
            a { color:#FF8E5E; text-decoration:underline; }
            pre,code { background:#1C1B18; padding:2px 6px; border-radius:4px; overflow-x:auto; }
            .tp-meta { background:#1C1B18; border-left:3px solid #FF6A2B; padding:8px 10px; margin-bottom:12px; font-size:0.8rem; color:#C8C0B0; }
          </style>
        </head>
        <body>
          <div class="tp-meta"><strong>Saved offline:</strong> $escapedDate<br/><strong>Source:</strong> $escapedUrl</div>
          <h1>$escapedTitle</h1>
          $bodyHtml
        </body>
        </html>
    """.trimIndent()
    return Triple(pageTitle, offlineHtml, plainText)
}

internal fun savedWebPagesDir(context: Context): File =
    File(context.getExternalFilesDir(null), "saved-pages").apply { mkdirs() }

private fun savedWebPagesIndex(context: Context): File = File(savedWebPagesDir(context), "index.json")

internal fun loadSavedWebPages(context: Context): List<SavedWebPage> {
    val file = savedWebPagesIndex(context)
    if (!file.isFile) return emptyList()
    return runCatching {
        val arr = JSONArray(file.readText(Charsets.UTF_8))
        List(arr.length()) { i ->
            val obj = arr.getJSONObject(i)
            val id = obj.getString("id")
            val htmlFile = File(savedWebPagesDir(context), "$id.html")
            SavedWebPage(
                id = id,
                title = obj.optString("title", "Saved page"),
                sourceUrl = obj.optString("sourceUrl"),
                host = obj.optString("host"),
                category = obj.optString("category", "General reference"),
                savedDate = obj.optString("savedDate"),
                sizeBytes = if (htmlFile.isFile) htmlFile.length() else obj.optLong("sizeBytes", 0L)
            )
        }.filter { File(savedWebPagesDir(context), "${it.id}.html").isFile }
    }.getOrDefault(emptyList())
}

private fun saveSavedWebPagesIndex(context: Context, pages: List<SavedWebPage>) {
    val arr = JSONArray()
    pages.forEach { p ->
        arr.put(
            JSONObject()
                .put("id", p.id)
                .put("title", p.title)
                .put("sourceUrl", p.sourceUrl)
                .put("host", p.host)
                .put("category", p.category)
                .put("savedDate", p.savedDate)
                .put("sizeBytes", p.sizeBytes)
        )
    }
    val dir = savedWebPagesDir(context)
    val tmp = File(dir, "index.json.part")
    tmp.writeText(arr.toString(), Charsets.UTF_8)
    Files.move(tmp.toPath(), savedWebPagesIndex(context).toPath(), StandardCopyOption.REPLACE_EXISTING)
}

internal fun fetchAndSaveWebPage(context: Context, rawUrl: String, category: String): SavedWebPage {
    val validUrl = validateWebSaveUrl(rawUrl).getOrThrow()
    val host = URI(validUrl).host.orEmpty()
    val connection = URL(validUrl).openConnection() as HttpURLConnection
    connection.connectTimeout = 15_000
    connection.readTimeout = 15_000
    connection.instanceFollowRedirects = true
    connection.setRequestProperty("User-Agent", "toadPACK-Android/1.3.0 (offline web page saver)")
    connection.setRequestProperty("Accept", "text/html,application/xhtml+xml")
    val rawHtml = try {
        require(connection.responseCode in 200..299) { "Website returned HTTP ${connection.responseCode}." }
        val finalUrl = connection.url.toString()
        validateWebSaveUrl(finalUrl).getOrThrow()
        val contentType = connection.contentType.orEmpty().lowercase(Locale.ROOT)
        require(contentType.isBlank() || contentType.contains("html") || contentType.contains("text/plain")) {
            "Only HTML web pages can be saved here (received $contentType)."
        }
        val bytes = connection.inputStream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(DEFAULT_BUFFER_SIZE)
            var total = 0
            while (true) {
                val count = input.read(buf)
                if (count < 0) break
                total += count
                require(total <= MAX_SAVED_WEB_BYTES) { "Web page exceeds the 5 MB safety limit." }
                out.write(buf, 0, count)
            }
            out.toByteArray()
        }
        String(bytes, Charsets.UTF_8)
    } finally {
        connection.disconnect()
    }

    val savedDate = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    val (title, offlineHtml, plainText) = buildReadableOfflineHtml(host, validUrl, savedDate, rawHtml)
    require(plainText.length >= 20) { "The page did not contain enough readable text to save offline." }

    val id = UUID.randomUUID().toString()
    val dir = savedWebPagesDir(context)
    val tmp = File(dir, "$id.html.part")
    val target = File(dir, "$id.html")
    tmp.writeText(offlineHtml, Charsets.UTF_8)
    Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)

    val page = SavedWebPage(
        id = id,
        title = title,
        sourceUrl = validUrl,
        host = host,
        category = category,
        savedDate = savedDate,
        sizeBytes = target.length()
    )
    val updated = listOf(page) + loadSavedWebPages(context)
    saveSavedWebPagesIndex(context, updated)
    return page
}

internal fun deleteSavedWebPage(context: Context, id: String): List<SavedWebPage> {
    File(savedWebPagesDir(context), "$id.html").delete()
    val updated = loadSavedWebPages(context).filterNot { it.id == id }
    saveSavedWebPagesIndex(context, updated)
    return updated
}

@Composable
internal fun SavedWebPageReader(page: SavedWebPage, onClose: () -> Unit) {
    val context = LocalContext.current
    val htmlFile = remember(page.id) { File(savedWebPagesDir(context), "${page.id}.html") }
    val html = remember(page.id) { runCatching { htmlFile.readText(Charsets.UTF_8) }.getOrDefault("") }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var textZoom by remember { mutableIntStateOf(90) }
    BackHandler { onClose() }

    DisposableEffect(Unit) {
        onDispose {
            webView?.apply {
                stopLoading()
                loadUrl("about:blank")
                removeAllViews()
                destroy()
            }
        }
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClose) { Text("← Library") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    textZoom = (textZoom - 10).coerceAtLeast(70)
                    webView?.settings?.textZoom = textZoom
                }) { Text("A−") }
                Text("$textZoom%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = {
                    textZoom = (textZoom + 10).coerceAtMost(140)
                    webView?.settings?.textZoom = textZoom
                }) { Text("A+") }
            }
            TextButton(onClick = {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page.sourceUrl)))
                }
            }) { Text("Online ↗") }
        }
        AndroidView(
            modifier = Modifier.fillMaxWidth().weight(1f),
            factory = { viewContext ->
                WebView(viewContext).apply {
                    settings.javaScriptEnabled = false
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.domStorageEnabled = false
                    settings.setSupportZoom(true)
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.textZoom = textZoom
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse =
                            WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream("Offline snapshot — network blocked".toByteArray()))
                    }
                    loadDataWithBaseURL("https://saved.local/", html, "text/html", "utf-8", null)
                    webView = this
                }
            }
        )
    }
}

@Composable
internal fun SavedWebPagesSection(
    pages: List<SavedWebPage>,
    onPagesChanged: (List<SavedWebPage>) -> Unit,
    onOpenPage: (SavedWebPage) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var urlInput by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(WEB_PAGE_CATEGORIES.first()) }
    var saving by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<SavedWebPage?>(null) }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete saved web page?") },
            text = { Text("Remove \"${target.title}\" from offline storage?") },
            confirmButton = {
                TextButton(onClick = {
                    onPagesChanged(deleteSavedWebPage(context, target.id))
                    status = "Deleted ${target.title}."
                    deleteTarget = null
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
            }
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(
            "Save any web page offline",
            "Save a clean, script-free HTTPS snapshot for offline reading and Offline Answers search."
        )
        OutlinedTextField(
            value = urlInput,
            onValueChange = { urlInput = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("HTTPS web page URL") },
            placeholder = { Text("https://www.cdc.gov/...") },
            trailingIcon = {
                if (urlInput.isNotEmpty()) TextButton(onClick = { urlInput = "" }) { Text("Clear") }
            }
        )
        LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(WEB_PAGE_CATEGORIES) { cat ->
                FilterChip(
                    selected = category == cat,
                    onClick = { category = cat },
                    label = { Text(cat, maxLines = 1) }
                )
            }
        }
        Button(
            enabled = !saving && urlInput.isNotBlank(),
            onClick = {
                saving = true
                status = "Fetching and sanitizing page…"
                scope.launch {
                    try {
                        val saved = withContext(Dispatchers.IO) {
                            fetchAndSaveWebPage(context, urlInput, category)
                        }
                        onPagesChanged(loadSavedWebPages(context))
                        urlInput = ""
                        status = "Saved \"${saved.title}\" (${formatTransferBytes(saved.sizeBytes)}) for offline reading."
                    } catch (e: Exception) {
                        status = "Could not save page: ${e.message ?: "check URL and connection"}"
                    } finally {
                        saving = false
                    }
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (saving) "Saving…" else "Save web page offline") }
        if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (status.isNotBlank()) StatusBanner(status, isError = status.startsWith("Could not"))
        if (pages.isEmpty()) {
            Text(
                "No custom web pages saved yet. Paste any official HTTPS article above to keep it offline.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            pages.forEach { page ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(page.category, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text(formatTransferBytes(page.sizeBytes), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(page.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("${page.host} • Saved ${page.savedDate}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { onOpenPage(page) }) { Text("Read offline") }
                            TextButton(onClick = { deleteTarget = page }) { Text("Delete") }
                        }
                    }
                }
            }
        }
    }
}
