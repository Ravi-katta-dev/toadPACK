package com.dukeoftoad.toadpack

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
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

internal fun groundedAnswer(guides: List<Guide>, question: String): GroundedAnswer {
    val terms = question.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }.toSet()
    if (terms.isEmpty()) return GroundedAnswer(null, "")

    val match = guides.map { guide ->
        val searchable = (guide.title + " " + guide.steps.joinToString(" ")).lowercase()
        guide to terms.count { searchable.contains(it) }
    }.filter { it.second > 0 }.maxWithOrNull(compareBy<Pair<Guide, Int>> { it.second }.thenByDescending { it.first.steps.size })

    val (guide, _) = match ?: return GroundedAnswer(null, "")
    val excerpt = guide.steps.firstOrNull { step ->
        val searchable = step.lowercase()
        terms.any { searchable.contains(it) }
    } ?: guide.steps.firstOrNull().orEmpty()
    return GroundedAnswer(guide, excerpt)
}

internal fun retrieveEvidence(text: String, question: String): String? {
    val terms = question.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }.toSet()
    if (terms.isEmpty()) return null
    val sentences = text.split(Regex("(?<=[.!?])\\s+")).map(String::trim).filter(String::isNotEmpty)
    val scored = sentences.map { sentence ->
        sentence to terms.count { sentence.contains(it, ignoreCase = true) }
    }.filter { it.second > 0 }.sortedByDescending { it.second }.take(4)
    return scored.takeIf { it.isNotEmpty() }?.joinToString(" ") { it.first }
}

private val disallowedModelTopics = listOf(
    "emergency", "first aid", "bleeding", "hemorrhage", "burn", "medical", "medicine",
    "medication", "diagnosis", "treatment", "injury", "wound", "cpr", "choking",
    "hypothermia", "poison", "overdose", "symptom", "disease", "pain", "health",
    "accident", "rescue", "breathing", "fracture", "stroke", "heart attack", "bleed",
    "illness", "sick", "wound", "first responder"
)

internal fun isRestrictedModelTopic(question: String, sourceTitle: String, sourceText: String): Boolean =
    disallowedModelTopics.any { term ->
        question.contains(term, ignoreCase = true) ||
            sourceTitle.contains(term, ignoreCase = true) ||
            sourceText.contains(term, ignoreCase = true)
    }

@Composable
fun OfflineAIScreen() {
    val context = LocalContext.current
    val guides = remember { loadGuides(context) }
    val scope = rememberCoroutineScope()
    var question by rememberSaveable { mutableStateOf("") }
    var sourceTitle by rememberSaveable { mutableStateOf("") }
    var sourceText by remember { mutableStateOf("") }
    var modelPath by rememberSaveable { mutableStateOf<File?>(null) }
    var modelVersion by rememberSaveable { mutableIntStateOf(0) }
    var engine by remember { mutableStateOf<Engine?>(null) }
    var answer by rememberSaveable { mutableStateOf("") }
    var status by rememberSaveable { mutableStateOf("Import a compatible .litertlm model to enable local generation.") }
    var busy by remember { mutableStateOf(false) }
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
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
                    modelPath = imported
                    modelVersion++
                    status = "Model imported. Initializing on device…"
                } catch (error: Exception) {
                    status = "Model import failed: ${error.message}"
                }
            }
        }
    }

    androidx.compose.runtime.LaunchedEffect(modelPath, modelVersion) {
        engine = null
        val path = modelPath ?: return@LaunchedEffect
        try {
            engine = withContext(Dispatchers.IO) {
                Engine(EngineConfig(modelPath = path.absolutePath, backend = Backend.CPU(), cacheDir = context.cacheDir.path))
                    .also { it.initialize() }
            }
            status = "Model ready. Inference runs locally on this device."
        } catch (error: Exception) {
            status = "Model initialization failed: ${error.message}"
        }
    }
    DisposableEffect(engine) {
        val activeEngine = engine
        onDispose { activeEngine?.close() }
    }
    val bundledAnswer = groundedAnswer(guides, question)

    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Offline answer")
        Text("Use only for non-emergency topics. Do not use generated text for first aid, medical decisions, or urgent safety actions.")
        Button(enabled = !busy, onClick = { modelPicker.launch(arrayOf("application/octet-stream", "*/*")) }) {
            Text(if (modelPath == null) "Import local .litertlm model" else "Replace local model")
        }
        Text("Gemma 3 1B IT LiteRT-LM builds are a supported model option; models are downloaded separately and retain their own licence terms.")
        OutlinedTextField(
            value = sourceTitle,
            onValueChange = { sourceTitle = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Source title / citation") }
        )
        OutlinedTextField(
            value = sourceText,
            onValueChange = { sourceText = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Paste offline source text") },
            minLines = 4
        )
        OutlinedTextField(
            value = question,
            onValueChange = { question = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Ask a question about that source") }
        )
        Button(
            enabled = !busy && engine != null && question.isNotBlank() && sourceTitle.isNotBlank() && sourceText.isNotBlank(),
            onClick = {
                val evidence = retrieveEvidence(sourceText, question)
                if (evidence == null) {
                    answer = "No source found. The model was not called."
                    return@Button
                }
                if (isRestrictedModelTopic(question, sourceTitle, sourceText)) {
                    answer = "Generated answers are disabled for emergency and medical topics. Use a curated guide or contact emergency services."
                    return@Button
                }
                val activeEngine = engine ?: return@Button
                busy = true
                answer = ""
                scope.launch {
                    try {
                        answer = withContext(Dispatchers.IO) {
                            activeEngine.createConversation().use { conversation ->
                                conversation.sendMessage(
                                    "Answer the question using only the evidence below. If the evidence does not directly contain the answer, respond exactly: No source found. Do not use outside knowledge. Do not provide emergency, medical, first aid, or other safety instructions.\n\nEvidence:\n$evidence\n\nQuestion: $question"
                                ).toString()
                            }
                        }
                        status = "Answer generated on-device. Source: $sourceTitle"
                    } catch (error: Exception) {
                        status = "Local inference failed: ${error.message}"
                    } finally {
                        busy = false
                    }
                }
            }
        ) { Text(if (busy) "Generating…" else "Ask offline model") }
        Text(status)
        if (answer.isNotBlank()) {
            Text(answer)
            if (!answer.startsWith("No source found")) Text("Source: $sourceTitle")
        }
        if (question.isNotBlank() && bundledAnswer.guide != null) {
            Text("Curated emergency guide: ${bundledAnswer.guide.title}")
            Text(bundledAnswer.excerpt)
            Text("Source: ${bundledAnswer.guide.source}")
        }
    }
}

private fun localIpv4(): String? {
    val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
    return interfaces.asSequence()
        .filter {
            it.isUp && !it.isLoopback &&
                (it.name.startsWith("wlan", ignoreCase = true) || it.name.startsWith("ap") || it.name.startsWith("swlan") || it.name.contains("wifi", ignoreCase = true))
        }
        .flatMap { it.inetAddresses.asSequence() }
        .filterIsInstance<Inet4Address>()
        .firstOrNull { it.isSiteLocalAddress && !it.isLoopbackAddress }
        ?.hostAddress
}

@Composable
fun SharingScreen() {
    val context = LocalContext.current
    val running = remember { AtomicBoolean(false) }
    val serverSocket = remember { AtomicReference<java.net.ServerSocket?>(null) }
    val ip = remember { localIpv4() }
    var accessToken by rememberSaveable { mutableStateOf("") }
    var status by remember { mutableStateOf(if (ip == null) "Not on a Wi-Fi network" else "Server stopped") }
    val currentClient = remember { AtomicReference<Socket?>(null) }
    val localNetworkPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startLibraryServer(context, ip, running, serverSocket, currentClient, { address, token ->
            accessToken = token
            status = "Share this address on your Wi-Fi: $address"
        }, { error ->
            status = "Server failed: ${error.message}"
        }) else {
            status = "Local network permission denied."
        }
    }

    DisposableEffect(Unit) {
        onDispose { stopLibraryServer(running, serverSocket, currentClient) {} }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Offline sharing")
        Text("Share downloaded ZIM packs with another device over the local Wi-Fi network.")
        androidx.compose.material3.Button({
            if (running.get()) {
                stopLibraryServer(running, serverSocket, currentClient) { status = it }
                accessToken = ""
            } else if (ip == null) {
                status = "Connect to a Wi-Fi network before sharing."
            } else if (Build.VERSION.SDK_INT >= 37) {
                localNetworkPermission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
            } else {
                startLibraryServer(context, ip, running, serverSocket, currentClient, { address, token ->
                    accessToken = token
                    status = "Share this address on your Wi-Fi: $address"
                }, { error ->
                    status = "Server failed: ${error.message}"
                })
            }
        }) { Text(if (running.get()) "Stop sharing" else "Start sharing") }
        Text(status)
        if (accessToken.isNotEmpty()) Text("The private address contains a temporary access token. Stop sharing to revoke it.")
    }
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
            onStarted("http://$ip:8099/share/$token/", token)
            while (running.get()) {
                try {
                    val client = server.accept()
                    currentClient.set(client)
                    runCatching { serveOne(context, client, token) } // one bad client must not stop the server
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
                onError(error)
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
            .filter { it.name.endsWith(".zim") && (downloads(context)[it.name] ?: 8) == 8 } // 8 = successful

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
