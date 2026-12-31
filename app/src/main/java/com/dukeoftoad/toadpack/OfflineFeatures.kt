package com.dukeoftoad.toadpack

import android.Manifest
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.net.Uri
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SuggestionChip
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import org.kiwix.libkiwix.JNIKiwix
import org.kiwix.libzim.Archive
import org.kiwix.libzim.Query
import org.kiwix.libzim.Searcher
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

internal data class GroundedAnswer(val guide: Guide?, val excerpt: String)

private fun requiredEvidenceMatches(concepts: List<Set<String>>): Int =
    if (concepts.isEmpty()) 0 else maxOf(1, (concepts.size * 2 + 2) / 3)

private fun hasRelevantCoverage(text: String, concepts: List<Set<String>>): Boolean =
    matchingQueryConceptCount(text, concepts) >= requiredEvidenceMatches(concepts)

internal fun groundedAnswer(guides: List<Guide>, question: String): GroundedAnswer {
    val concepts = searchQueryConcepts(question)
    if (concepts.isEmpty()) return GroundedAnswer(null, "")

    val match = guides.mapIndexedNotNull { index, guide ->
        val searchable = "${guide.title} ${guide.steps.joinToString(" ")} ${guide.source}"
        val score = matchingQueryConceptCount(searchable, concepts)
        if (hasRelevantCoverage(searchable, concepts)) Triple(index, guide, score) else null
    }.sortedWith(compareByDescending<Triple<Int, Guide, Int>> { it.third }.thenBy { it.first }).firstOrNull()

    val guide = match?.second ?: return GroundedAnswer(null, "")
    val excerpt = guide.steps
        .map { step -> step to matchingQueryConceptCount(step, concepts) }
        .filter { it.second >= requiredEvidenceMatches(concepts) }
        .maxByOrNull { it.second }
        ?.first
        ?: return GroundedAnswer(null, "")
    return GroundedAnswer(guide, excerpt)
}

internal fun retrieveEvidence(text: String, question: String): String? {
    val concepts = searchQueryConcepts(question)
    if (concepts.isEmpty()) return null
    val sentences = text.split(Regex("(?<=[.!?])\\s+")).map(String::trim).filter(String::isNotEmpty)
    val scored = sentences.map { sentence ->
        sentence to matchingQueryConceptCount(sentence, concepts)
    }.filter { it.second >= requiredEvidenceMatches(concepts) }.sortedByDescending { it.second }.take(4)
    return scored.takeIf { it.isNotEmpty() }?.joinToString(" ") { it.first }
}

private val disallowedModelTopics = listOf(
    "emergency", "first aid", "bleeding", "hemorrhage", "burn", "medical", "medicine",
    "medication", "diagnosis", "treatment", "injury", "wound", "cpr", "choking",
    "hypothermia", "poison", "overdose", "symptom", "disease", "pain", "health",
    "accident", "rescue", "breathing", "fracture", "stroke", "heart attack", "bleed",
    "illness", "sick", "first responder"
)

internal fun isRestrictedModelTopic(question: String, sourceTitle: String, sourceText: String): Boolean =
    disallowedModelTopics.any { term ->
        question.contains(term, ignoreCase = true) ||
            sourceTitle.contains(term, ignoreCase = true) ||
            sourceText.contains(term, ignoreCase = true)
    }

internal enum class OfflineSourceType(val label: String) {
    GUIDE("Guide"),
    ZIM("ZIM pack"),
    SAFETY_HTML("Safety web")
}

internal data class OfflineEvidence(
    val title: String,
    val source: String,
    val excerpt: String,
    val zimFileName: String? = null,
    val articlePath: String? = null,
    val sourceType: OfflineSourceType = OfflineSourceType.GUIDE
)

internal fun searchOfflineKnowledge(
    context: Context,
    guides: List<Guide>,
    question: String,
    sourceFilter: OfflineSourceType? = null
): List<OfflineEvidence> {
    val concepts = searchQueryConcepts(question)
    if (concepts.isEmpty()) return emptyList()
    val results = mutableListOf<Pair<Int, OfflineEvidence>>()

    if (sourceFilter == null || sourceFilter == OfflineSourceType.GUIDE) {
        guides.forEach { guide ->
            val text = guide.steps.joinToString(" ")
            val excerpt = retrieveEvidence(text, question)
            val searchable = "${guide.title} ${guide.source} $text"
            val score = matchingQueryConceptCount(searchable, concepts)
            if (excerpt != null && hasRelevantCoverage(searchable, concepts)) {
                results += (score * 100 + matchingQueryConceptCount(guide.title, concepts) * 15) to
                    OfflineEvidence(guide.title, guide.source, excerpt.take(1800), sourceType = OfflineSourceType.GUIDE)
            }
        }
    }

    if (sourceFilter == null || sourceFilter == OfflineSourceType.SAFETY_HTML) {
        val htmlFiles = buildList {
            addAll(context.getExternalFilesDir("safety-sources")?.listFiles().orEmpty())
            addAll(File(context.getExternalFilesDir(null), "saved-pages").listFiles().orEmpty())
        }.filter { it.isFile && (it.extension.equals("html", true) || it.extension.equals("htm", true)) }
        htmlFiles.forEach { htmlFile ->
            runCatching {
                val plain = extractReadableArticleText(htmlFile.readText(Charsets.UTF_8))
                val excerpt = retrieveEvidence(plain, question)
                val title = htmlFile.nameWithoutExtension.replace('-', ' ').replaceFirstChar { it.uppercase() }
                if (excerpt != null && hasRelevantCoverage("$title $excerpt", concepts)) {
                    val score = matchingQueryConceptCount("$title $excerpt", concepts)
                    results += (score * 90 + matchingQueryConceptCount(title, concepts) * 12) to
                        OfflineEvidence(title, htmlFile.name, excerpt.take(1800), sourceType = OfflineSourceType.SAFETY_HTML)
                }
            }
        }
    }

    if (sourceFilter == null || sourceFilter == OfflineSourceType.ZIM) {
        JNIKiwix(context.applicationContext)
        val packs = context.getExternalFilesDir(null)?.listFiles()
            .orEmpty().filter { it.isFile && it.extension.equals("zim", ignoreCase = true) }
        packs.forEach { file ->
            runCatching {
                val archive = Archive(file.absolutePath)
                try {
                    if (archive.hasFulltextIndex()) {
                        val queryObject = Query(question)
                        val searcher = Searcher(archive)
                        try {
                            val search = searcher.search(queryObject)
                            try {
                                val found = search.getResults(0, 6)
                                try {
                                    while (found.hasNext()) {
                                        val entry = found.next()
                                        val item = archive.getEntryByPath(entry.path).getItem(true)
                                        val html = String(item.data.data, Charsets.UTF_8)
                                        val plain = extractReadableArticleText(html)
                                        val excerpt = retrieveEvidence(plain, question)
                                        if (excerpt != null && hasRelevantCoverage("${entry.title} $excerpt", concepts)) {
                                            val score = matchingQueryConceptCount("${entry.title} $excerpt", concepts)
                                            results += score * 100 + matchingQueryConceptCount(entry.title, concepts) * 15 to
                                                OfflineEvidence(entry.title, file.name, excerpt.take(1800), file.name, entry.path, OfflineSourceType.ZIM)
                                        }
                                    }
                                } finally { found.dispose() }
                            } finally { search.dispose() }
                        } finally {
                            searcher.dispose()
                            queryObject.dispose()
                        }
                    } else {
                        concepts.take(4).forEach { concept ->
                            concept.sorted().take(2).forEach { term ->
                                val variants = listOf(term.replaceFirstChar { it.uppercase() }, term).distinct()
                                for (variant in variants) {
                                    val found = archive.findByTitle(variant)
                                    try {
                                        var count = 0
                                        while (found.hasNext() && count++ < 2) {
                                            val entry = found.next()
                                            val item = archive.getEntryByPath(entry.path).getItem(true)
                                            val html = String(item.data.data, Charsets.UTF_8)
                                            val plain = extractReadableArticleText(html)
                                            val excerpt = retrieveEvidence(plain, question)
                                            if (excerpt != null && hasRelevantCoverage("${entry.title} $excerpt", concepts)) {
                                                val score = matchingQueryConceptCount("${entry.title} $excerpt", concepts)
                                                results += score * 100 + matchingQueryConceptCount(entry.title, concepts) * 15 to
                                                    OfflineEvidence(entry.title, file.name, excerpt.take(1800), file.name, entry.path, OfflineSourceType.ZIM)
                                            }
                                        }
                                    } finally {
                                        found.dispose()
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    archive.dispose()
                }
            }
        }
    }
    return results.sortedByDescending { it.first }.map { it.second }.distinctBy { it.source + "|" + it.title }.take(10)
}

@Composable
fun OfflineAIScreen(onOpenArticle: (fileName: String, path: String) -> Unit = { _, _ -> }) {
    val context = LocalContext.current
    val guides = remember { loadGuides(context) }
    val scope = rememberCoroutineScope()
    val modelPrefs = remember { context.getSharedPreferences("offline_ai", Context.MODE_PRIVATE) }
    var question by rememberSaveable { mutableStateOf("") }
    var sourceFilter by rememberSaveable { mutableStateOf<OfflineSourceType?>(null) }
    var manageExpanded by rememberSaveable { mutableStateOf(false) }
    val zimCount = remember {
        context.getExternalFilesDir(null)?.listFiles().orEmpty()
            .count { it.isFile && it.extension.equals("zim", ignoreCase = true) }
    }
    val htmlSourceCount = remember {
        val safety = context.getExternalFilesDir("safety-sources")?.listFiles().orEmpty()
            .count { it.isFile && (it.extension.equals("html", true) || it.extension.equals("htm", true)) }
        val saved = File(context.getExternalFilesDir(null), "saved-pages").listFiles().orEmpty()
            .count { it.isFile && it.extension.equals("html", true) }
        safety + saved
    }
    var modelPath by rememberSaveable { mutableStateOf(modelPrefs.getString("model_path", "").orEmpty()) }
    var modelVersion by rememberSaveable { mutableIntStateOf(0) }
    var engine by remember { mutableStateOf<Engine?>(null) }
    var answer by rememberSaveable { mutableStateOf("") }
    var evidence by remember { mutableStateOf<List<OfflineEvidence>>(emptyList()) }
    var status by rememberSaveable { mutableStateOf("Ask a question to search bundled guides and imported ZIM packs on this device.") }
    var busy by remember { mutableStateOf(false) }
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            status = "Importing model…"
            try {
                val imported = withContext(Dispatchers.IO) {
                    val directory = File(context.filesDir, "models").apply { mkdirs() }
                    val temporary = File(directory, "toadpack-model.litertlm.part")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        temporary.outputStream().buffered().use(input::copyTo)
                    } ?: error("Unable to read the selected model")
                    val destination = File(directory, "toadpack-model-${UUID.randomUUID()}.litertlm")
                    if (!temporary.renameTo(destination)) {
                        temporary.delete()
                        error("Unable to store the selected model")
                    }
                    destination
                }
                modelPath = imported.absolutePath
                modelPrefs.edit().putString("model_path", modelPath).apply()
                modelVersion++
                status = "Model imported. Initializing on device…"
            } catch (error: Exception) { status = "Model import failed: ${error.message}" }
        }
    }

    androidx.compose.runtime.LaunchedEffect(modelPath, modelVersion) {
        engine = null
        val path = modelPath.takeIf { it.isNotBlank() }?.let(::File) ?: return@LaunchedEffect
        if (!path.isFile) {
            modelPrefs.edit().remove("model_path").apply()
            modelPath = ""
            status = "The imported model file is no longer available. Import it again."
            return@LaunchedEffect
        }
        try {
            engine = withContext(Dispatchers.IO) {
                val candidate = Engine(
                    EngineConfig(modelPath = path.absolutePath, backend = Backend.CPU(), cacheDir = context.cacheDir.path)
                )
                try {
                    candidate.initialize()
                    candidate
                } catch (error: Exception) {
                    candidate.close()
                    throw error
                }
            }
            status = "Local model ready. Search and retrieval remain on this device."
        } catch (error: Exception) { status = "Model initialization failed: ${error.message}" }
    }
    DisposableEffect(engine) {
        val activeEngine = engine
        onDispose { activeEngine?.close() }
    }

    val runOfflineSearch: () -> Unit = {
        if (!busy && question.isNotBlank()) {
            busy = true
            answer = ""
            evidence = emptyList()
            status = "Searching offline guides, safety HTML sources, and packs…"
            scope.launch {
                try {
                    val found = withContext(Dispatchers.IO) {
                        searchOfflineKnowledge(context, guides, question, sourceFilter)
                    }
                    evidence = found
                    if (found.isEmpty()) {
                        status = "No matching source found in the guides or downloaded packs. No answer generated."
                    } else if (isRestrictedModelTopic(question, found.joinToString(" ") { it.title }, found.joinToString(" ") { it.excerpt })) {
                        status = "Relevant source passages found. For medical and emergency topics, use the cited source directly; generated advice is disabled."
                    } else {
                        val activeEngine = engine
                        if (activeEngine == null) {
                            status = "Found ${found.size} source passage(s). Add a local model under Manage sources to generate a summary."
                        } else {
                            val promptEvidence = found.joinToString("\n\n") { "[${it.title} — ${it.source}]\n${it.excerpt}" }
                            answer = withContext(Dispatchers.IO) {
                                activeEngine.createConversation().use { conversation ->
                                    conversation.sendMessage(
                                        "Answer using only the supplied offline evidence. Cite each factual point with the exact source title and pack or guide name in square brackets. If the evidence does not answer the question, say: The offline sources do not contain this answer. Do not add outside facts. Do not provide medical, first-aid, emergency or urgent safety instructions.\n\nEvidence:\n$promptEvidence\n\nQuestion: $question"
                                    ).toString()
                                }
                            }
                            status = "Answer generated on this device from ${found.size} retrieved passage(s)."
                        }
                    }
                } catch (error: Exception) {
                    status = "Offline search failed: ${error.message}"
                } finally { busy = false }
            }
        }
    }

    LazyColumn(
        modifier = androidx.compose.ui.Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Text(
                "Searchable: ${guides.size} guides • $zimCount ZIM • $htmlSourceCount web",
                style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                OutlinedTextField(
                    value = question,
                    onValueChange = { question = it },
                    modifier = androidx.compose.ui.Modifier.weight(1f),
                    label = { Text("Search offline knowledge") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { runOfflineSearch() }),
                    trailingIcon = {
                        if (question.isNotEmpty()) TextButton(onClick = {
                            question = ""
                            answer = ""
                            evidence = emptyList()
                            status = "Ask a question to search bundled guides and imported ZIM packs on this device."
                        }) { Text("Clear") }
                    }
                )
                Button(
                    enabled = !busy && question.isNotBlank(),
                    onClick = runOfflineSearch
                ) { Text(if (busy) "…" else "Go") }
            }
        }
        item {
            LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    FilterChip(
                        selected = sourceFilter == null,
                        onClick = { sourceFilter = null },
                        label = { Text("All", maxLines = 1) }
                    )
                }
                items(OfflineSourceType.values()) { type ->
                    FilterChip(
                        selected = sourceFilter == type,
                        onClick = { sourceFilter = type },
                        label = { Text(type.label, maxLines = 1) }
                    )
                }
            }
        }
        if (question.isBlank()) {
            item {
                LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(listOf("Boil water", "Shock", "Flood safety", "Heat stroke", "Frostbite")) { prompt ->
                        SuggestionChip(
                            onClick = { question = prompt },
                            label = { Text(prompt, maxLines = 1) }
                        )
                    }
                }
            }
        }
        if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (!busy && evidence.isEmpty() && answer.isBlank()) {
            item {
                EmptyStateCard(
                    if (question.isBlank()) "Ready to search" else "No matching sources",
                    status
                )
            }
        }
        item {
            TextButton(onClick = { manageExpanded = !manageExpanded }) {
                Text(if (manageExpanded) "Hide sources & model ▴" else "Manage sources & model ▾")
            }
            AnimatedVisibility(visible = manageExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ZimPackImportControl { imported ->
                        evidence = emptyList()
                        answer = ""
                        status = "Imported ${imported.file.name}; ${if (imported.hasFullTextIndex) "full-text" else "title-only"} search is available."
                    }
                    OutlinedButton(
                        enabled = !busy,
                        onClick = { modelPicker.launch(arrayOf("application/octet-stream", "*/*")) },
                        modifier = androidx.compose.ui.Modifier.fillMaxWidth()
                    ) {
                        Text(if (modelPath.isBlank()) "Add optional local answer model" else "Replace local answer model")
                    }
                }
            }
        }
        if (evidence.isNotEmpty() || status.contains("failed", true) || status.contains("could not", true) ||
            status.contains("missing", true)
        ) {
            item {
                StatusBanner(
                    status,
                    isError = status.contains("failed", true) || status.contains("could not", true) ||
                        status.contains("missing", true)
                )
            }
        }
        if (answer.isNotBlank()) {
            item { Text("Answer", style = androidx.compose.material3.MaterialTheme.typography.titleLarge) }
            item { Text(answer) }
        }
        if (evidence.isNotEmpty()) {
            item { SectionHeader("Sources found", "${evidence.size} relevant passage(s)") }
            items(evidence, key = { "${it.source}|${it.title}" }) { item ->
                Card(androidx.compose.ui.Modifier.fillMaxWidth()) {
                    Column(androidx.compose.ui.Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(item.sourceType.label.uppercase(), style = androidx.compose.material3.MaterialTheme.typography.labelSmall, color = androidx.compose.material3.MaterialTheme.colorScheme.primary)
                        Text(item.title, style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                        Text(item.source, style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
                        Text(item.excerpt, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
                        if (item.zimFileName != null && item.articlePath != null) {
                            TextButton(onClick = { onOpenArticle(item.zimFileName, item.articlePath) }) {
                                Text("Open article")
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun localIpv4(): String? = runCatching {
    val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching null
    interfaces.asSequence()
        .filter {
            it.isUp && !it.isLoopback &&
                (it.name.startsWith("wlan", ignoreCase = true) || it.name.startsWith("ap") || it.name.startsWith("swlan") || it.name.contains("wifi", ignoreCase = true))
        }
        .flatMap { it.inetAddresses.asSequence() }
        .filterIsInstance<Inet4Address>()
        .firstOrNull { it.isSiteLocalAddress && !it.isLoopbackAddress }
        ?.hostAddress
}.getOrNull()

@Composable
fun SharingScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val running = remember { AtomicBoolean(false) }
    val serverSocket = remember { AtomicReference<java.net.ServerSocket?>(null) }
    var ip by remember { mutableStateOf(localIpv4()) }
    var accessToken by rememberSaveable { mutableStateOf("") }
    var shareAddress by rememberSaveable { mutableStateOf("") }
    var receiveAddress by rememberSaveable { mutableStateOf("") }
    var receivedPacks by remember { mutableStateOf<List<String>>(emptyList()) }
    var receiveProgress by remember { mutableStateOf<ZimImportProgress?>(null) }
    var receivingPackName by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf(if (ip == null) "Not on a Wi-Fi network" else "Server stopped") }
    var receiveStatus by remember { mutableStateOf("Scan a sender's QR code or enter its private Wi-Fi address.") }
    val currentClient = remember { AtomicReference<Socket?>(null) }
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val scanned = result.contents
        if (scanned.isNullOrBlank()) {
            receiveStatus = "QR scanning cancelled."
        } else {
            receiveAddress = scanned
            receiveStatus = "QR scanned. Tap Find packs."
        }
    }
    val localNetworkPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startLibraryServer(context, ip, running, serverSocket, currentClient, { address, token ->
            accessToken = token
            shareAddress = address
            status = "Ready to share over the same Wi-Fi network."
        }, { error ->
            status = "Server failed: ${error.message}"
        }) else {
            status = "Local network permission denied."
        }
    }

    DisposableEffect(Unit) {
        onDispose { stopLibraryServer(running, serverSocket, currentClient) {} }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = androidx.compose.ui.Modifier.verticalScroll(rememberScrollState())) {
        ScreenHeader("Pack sharing", "Transfer downloaded ZIM packs between devices on the same private Wi-Fi network.")
        Text("The QR code contains a temporary private address. Stop sharing when the transfer is complete to revoke access.", style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = {
            if (running.get()) {
                stopLibraryServer(running, serverSocket, currentClient) { status = it }
                accessToken = ""
                shareAddress = ""
            } else if (ip == null) {
                status = "Connect to a Wi-Fi network before sharing."
            } else if (Build.VERSION.SDK_INT >= 37) {
                localNetworkPermission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
            } else {
                startLibraryServer(context, ip, running, serverSocket, currentClient, { address, token ->
                    accessToken = token
                    shareAddress = address
                    status = "Ready to share over the same Wi-Fi network."
                }, { error -> status = "Server failed: ${error.message}" })
            }
        }) { Text(if (running.get()) "Stop sharing" else "Start sharing") }
        StatusBanner(status, isError = status.contains("failed", true) || status.contains("denied", true) || status.contains("not on", true))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Wi-Fi address: ${ip ?: "not connected"}", modifier = Modifier.weight(1f), style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
            androidx.compose.material3.TextButton(onClick = { ip = localIpv4(); status = if (ip == null) "Connect to Wi-Fi and try again." else "Network address refreshed." }) { Text("Refresh") }
        }
        if (shareAddress.isNotBlank()) {
            val qr = remember(shareAddress) {
                val matrix = QRCodeWriter().encode(shareAddress, BarcodeFormat.QR_CODE, 512, 512)
                Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).also { bitmap ->
                    for (x in 0 until 512) for (y in 0 until 512) {
                        bitmap.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
                    }
                }
            }
            Image(qr.asImageBitmap(), contentDescription = "QR code for receiving toadPACK files",
                modifier = androidx.compose.ui.Modifier.fillMaxWidth().height(220.dp))
            Text("Ask the receiving device to scan this QR code while connected to the same Wi-Fi.")
        }

        HorizontalDivider()
        Text("Receive packs in toadPACK", style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
        Button(onClick = {
            val options = ScanOptions().apply {
                setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                setPrompt("Scan the toadPACK sender QR code")
                setBeepEnabled(false)
                setOrientationLocked(false)
            }
            scanner.launch(options)
        }) { Text("Scan sender QR code") }
        OutlinedTextField(receiveAddress, { receiveAddress = it }, Modifier.fillMaxWidth(),
            label = { Text("Sender address") }, singleLine = true)
        Button(enabled = receiveAddress.isNotBlank(), onClick = {
            receiveStatus = "Looking for available packs…"
            scope.launch {
                try {
                    receivedPacks = withContext(Dispatchers.IO) { listRemotePacks(receiveAddress) }
                    receiveStatus = if (receivedPacks.isEmpty()) "No downloadable ZIM packs were found at that address."
                        else "Found ${receivedPacks.size} pack(s). Select one to save it in your Library."
                } catch (error: Exception) {
                    receiveStatus = "Could not connect: ${error.message}"
                }
            }
        }) { Text("Find packs") }
        StatusBanner(receiveStatus, isError = receiveStatus.contains("failed", true) || receiveStatus.contains("could not", true))
        if (receivedPacks.isEmpty() && receiveStatus.startsWith("No downloadable")) {
            EmptyStateCard("No packs found", "Check that the sender is sharing and both devices are on the same Wi-Fi network.")
        }
        receiveProgress?.let { progress ->
            val fraction = progress.fraction
            if (fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
            val progressText = buildString {
                append("Receiving ${receivingPackName.orEmpty()}: ${formatTransferBytes(progress.copiedBytes)}")
                if (progress.totalBytes != null) append(" of ${formatTransferBytes(progress.totalBytes)}")
                if (progress.bytesPerSec > 0.0) append(" • ${formatTransferSpeed(progress.bytesPerSec)}")
                if (progress.totalBytes != null && progress.etaSeconds != null) append(" • ${formatTransferEta(progress.etaSeconds)}")
            }
            Text(progressText, style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
        }
        receivedPacks.forEach { fileName ->
            OutlinedButton(enabled = receivingPackName == null, onClick = {
                scope.launch {
                    receivingPackName = fileName
                    receiveProgress = ZimImportProgress(0L, null)
                    receiveStatus = "Receiving $fileName…"
                    try {
                        withContext(Dispatchers.IO) {
                            receiveRemotePack(receiveAddress, fileName, context) { progress ->
                                receiveProgress = progress
                            }
                        }
                        receiveStatus = "Received and verified $fileName. It is now available in Library."
                    } catch (error: Exception) {
                        receiveStatus = "Receive failed: ${error.message}"
                    } finally {
                        receivingPackName = null
                        receiveProgress = null
                    }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("Receive $fileName") }
        }
    }
}

private fun validatedShareRoot(address: String): String {
    val uri = Uri.parse(address.trim())
    require(uri.scheme == "http" && uri.host != null && uri.port in 1..65535 &&
        uri.userInfo == null && uri.query == null && uri.fragment == null
    ) { "Use the sender's private http:// Wi-Fi address." }
    val octets = uri.host!!.split(".").mapNotNull { it.toIntOrNull() }
    require(octets.size == 4 && uri.host!!.split(".").size == 4 && octets.all { it in 0..255 }) {
        "The sender address must be a numeric private IPv4 address."
    }
    val privateAddress = octets[0] == 10 ||
        (octets[0] == 192 && octets[1] == 168) ||
        (octets[0] == 172 && octets[1] in 16..31)
    require(privateAddress) { "The sender address must be on a private local network." }
    require(uri.path.orEmpty().matches(Regex("/share/[A-Za-z0-9-]+/"))) { "The share link is invalid or missing its temporary token." }
    return address.trim().trimEnd('/') + "/"
}

private fun listRemotePacks(address: String): List<String> {
    val root = validatedShareRoot(address)
    val connection = java.net.URL(root).openConnection() as java.net.HttpURLConnection
    connection.connectTimeout = 8000
    connection.readTimeout = 12000
    try {
        require(connection.responseCode == 200) { "Sender returned HTTP ${connection.responseCode}." }
        val html = connection.inputStream.bufferedReader().use { it.readText() }
        return Regex("href=\"([^\"]+\\.zim)\"", RegexOption.IGNORE_CASE).findAll(html)
            .mapNotNull { match -> runCatching { java.net.URLDecoder.decode(match.groupValues[1], Charsets.UTF_8.name()) }.getOrNull() }
            .filter { it.endsWith(".zim", ignoreCase = true) && !it.contains('/') && !it.contains('\\') }
            .distinct().toList()
    } finally { connection.disconnect() }
}

private fun receiveRemotePack(
    address: String,
    fileName: String,
    context: Context,
    onProgress: (ZimImportProgress) -> Unit = {}
) {
    require(fileName.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]*\\.zim", RegexOption.IGNORE_CASE))) {
        "Invalid pack filename."
    }
    val root = validatedShareRoot(address)
    val encoded = java.net.URLEncoder.encode(fileName, Charsets.UTF_8.name()).replace("+", "%20")
    val connection = java.net.URL(root + encoded).openConnection() as java.net.HttpURLConnection
    connection.connectTimeout = 10000
    connection.readTimeout = 30000
    val directory = context.getExternalFilesDir(null) ?: error("App storage is unavailable.")
    val temporary = File(directory, "$fileName.part")
    val destination = File(directory, fileName)
    try {
        require(connection.responseCode == 200) { "Sender returned HTTP ${connection.responseCode}." }
        val expectedBytes = connection.getHeaderFieldLong("Content-Length", -1L).takeIf { it > 0L }
        val mainHandler = Handler(Looper.getMainLooper())
        val tracker = TransferRateTracker()
        var copied = 0L
        var lastReported = 0L
        connection.inputStream.use { input ->
            temporary.outputStream().buffered().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    copied += count
                    if (copied - lastReported >= 256 * 1024) {
                        val snap = tracker.record(fileName, copied, expectedBytes, android.os.SystemClock.elapsedRealtime())
                        val snapshot = ZimImportProgress(copied, expectedBytes, snap.unitsPerSec, snap.etaSeconds)
                        mainHandler.post { onProgress(snapshot) }
                        lastReported = copied
                    }
                }
            }
        }
        val finalSnap = tracker.record(fileName, copied, expectedBytes, android.os.SystemClock.elapsedRealtime())
        mainHandler.post { onProgress(ZimImportProgress(copied, expectedBytes, finalSnap.unitsPerSec, finalSnap.etaSeconds)) }
        val receivedBytes = temporary.length()
        require(receivedBytes > 0L) { "The received pack is empty." }
        require(expectedBytes == null || receivedBytes == expectedBytes) {
            "The transfer was incomplete. Retry while both devices remain on Wi-Fi."
        }

        JNIKiwix(context.applicationContext)
        val archive = Archive(temporary.absolutePath)
        try {
            archive.hasFulltextIndex()
        } finally {
            archive.dispose()
        }

        val backup = File(directory, "$fileName.previous")
        backup.delete()
        val hadPreviousFile = destination.exists()
        if (hadPreviousFile) check(destination.renameTo(backup)) { "Could not protect the existing pack before replacement." }
        if (!temporary.renameTo(destination)) {
            if (hadPreviousFile) backup.renameTo(destination)
            error("Could not move the received pack into Library.")
        }
        backup.delete()
    } catch (error: Exception) {
        temporary.delete()
        throw error
    } finally { connection.disconnect() }
}

private fun startLibraryServer(
    context: Context,
    ip: String?,
    running: AtomicBoolean,
    serverSocket: AtomicReference<ServerSocket?>,
    currentClient: AtomicReference<Socket?>,
    onStarted: (String, String) -> Unit,
    onError: (Exception) -> Unit
) {
    if (ip == null || !running.compareAndSet(false, true)) return
    val token = UUID.randomUUID().toString()
    thread(name = "toadpack-http") {
        try {
            val server = ServerSocket(8099, 16, java.net.InetAddress.getByName(ip))
            server.soTimeout = 1000
            serverSocket.set(server)
            Handler(Looper.getMainLooper()).post {
                if (running.get()) onStarted("http://$ip:8099/share/$token/", token)
            }
            while (running.get()) {
                try {
                    val client = server.accept()
                    currentClient.set(client)
                    runCatching { serveOne(context, client, token) }
                    currentClient.compareAndSet(client, null)
                } catch (_: java.net.SocketTimeoutException) {
                    continue
                }
            }
            server.close()
        } catch (error: Exception) {
            if (running.get()) {
                running.set(false)
                serverSocket.getAndSet(null)?.close()
                Handler(Looper.getMainLooper()).post { onError(error) }
            }
        }
    }
}

private fun stopLibraryServer(
    running: AtomicBoolean,
    serverSocket: AtomicReference<ServerSocket?>,
    currentClient: AtomicReference<Socket?>,
    onStatus: (String) -> Unit
) {
    running.set(false)
    val client = currentClient.getAndSet(null)
    val server = serverSocket.getAndSet(null)
    var failure: java.io.IOException? = null
    try {
        client?.close()
    } catch (error: java.io.IOException) {
        failure = error
    }
    try {
        server?.close()
    } catch (error: java.io.IOException) {
        if (failure == null) failure = error
    }
    onStatus(failure?.let { "Server stopped with a socket error: ${it.message}" } ?: "Server stopped")
}

private fun serveOne(context: Context, socket: Socket, token: String) {
    socket.use { connection ->
        connection.soTimeout = 10_000
        val input = connection.getInputStream().bufferedReader()
        val request = input.readLine().orEmpty()
        while (input.readLine()?.isNotEmpty() == true) Unit
        val output = connection.getOutputStream()
        val requestPath = request.substringAfter(" ").substringBefore(" ")
        val path = requestPath.removePrefix("/share/$token/").substringBefore('?')
        val files = context.getExternalFilesDir(null)?.listFiles().orEmpty()
            .filter { it.name.endsWith(".zim") && (downloads(context)[it.name] ?: 8) == 8 }

        if (requestPath != "/share/$token/" && !requestPath.startsWith("/share/$token/")) {
            serveText(output, "Not found", "404 Not Found")
        } else if (path.isEmpty()) {
            val html = buildString {
                append("<!doctype html><title>toadPACK Library</title><h1>toadPACK Library</h1><ul>")
                files.forEach {
                    val safeName = java.net.URLEncoder.encode(it.name, Charsets.UTF_8.name())
                    val label = it.name.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
                    append("<li><a href=\"/share/$token/$safeName\">$label</a></li>")
                }
                append("</ul>")
            }
            serveText(output, html)
        } else {
            val decodedName = runCatching { java.net.URLDecoder.decode(path, Charsets.UTF_8.name()) }.getOrNull()
            val file = files.firstOrNull { it.name == decodedName && it.canonicalFile.parentFile == it.parentFile?.canonicalFile }
            if (file == null) {
                serveText(output, "Not found", "404 Not Found")
            } else {
                val headers = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: ${file.length()}\r\nConnection: close\r\n\r\n"
                output.write(headers.toByteArray())
                file.inputStream().use { it.copyTo(output) }
            }
        }
    }
}

private fun serveText(output: OutputStream, body: String, status: String = "200 OK") {
    val bytes = body.toByteArray(Charsets.UTF_8)
    output.write("HTTP/1.1 $status\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
    output.write(bytes)
}
