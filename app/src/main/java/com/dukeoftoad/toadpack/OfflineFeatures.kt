package com.dukeoftoad.toadpack

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.BufferedReader
import java.io.File
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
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

@Composable
fun OfflineAIScreen() {
    val context = LocalContext.current
    val guides = remember { loadGuides(context) }
    var question by rememberSaveable { mutableStateOf("") }
    val answer = groundedAnswer(guides, question)

    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Offline answer")
        OutlinedTextField(
            value = question,
            onValueChange = { question = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Ask about a bundled guide") }
        )
        if (question.isBlank()) {
            Text("Ask a question, for example: How do I stop severe bleeding?")
        } else if (answer.guide == null) {
            Text("No source found in the bundled guides. This answer does not guess.")
        } else {
            Text(answer.guide.title)
            Text(answer.excerpt)
            Text("Source: ${answer.guide.source}")
        }
    }
}

private fun localIpv4(): String? = NetworkInterface.getNetworkInterfaces().asSequence()
    .filter { it.isUp && (it.name.startsWith("wlan") || it.name.startsWith("ap") || it.name.startsWith("swlan")) }
    .flatMap { it.inetAddresses.asSequence() }
    .filterIsInstance<Inet4Address>()
    .map { it.hostAddress }
    .firstOrNull()

private const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

@Composable
fun SharingScreen() {
    val context = LocalContext.current
    var server by remember { mutableStateOf<ServerSocket?>(null) }
    var status by remember { mutableStateOf("Server stopped") }

    fun start() {
        val ip = localIpv4()
        if (ip == null) {
            status = "Join a Wi-Fi network or turn on your hotspot first."
            return
        }
        runCatching { ServerSocket(8099) }.onSuccess { socket ->
            server = socket
            status = "Server running at http://$ip:8099"
            thread(name = "toadpack-http") {
                while (!socket.isClosed) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: continue
                    thread { runCatching { serveOne(context, client) } }
                }
            }
        }.onFailure { status = "Server error: ${it.message}" }
    }

    val permission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) start() else status = "Local network permission is needed to share." }

    // Closes the socket on Stop and when leaving the screen.
    androidx.compose.runtime.DisposableEffect(server) {
        val current = server
        onDispose { current?.close() }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Offline sharing")
        Text("Share downloaded ZIM packs while this screen is open. Anyone on the same network can download them.")
        androidx.compose.material3.Button({
            if (server != null) {
                server = null
                status = "Server stopped"
            } else if (android.os.Build.VERSION.SDK_INT >= 37 &&
                context.checkSelfPermission(LOCAL_NETWORK) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                permission.launch(LOCAL_NETWORK)
            } else start()
        }) { Text(if (server != null) "Stop sharing" else "Start sharing") }
        Text(status)
    }
}

private fun serveOne(context: Context, socket: Socket) {
    socket.use { connection ->
        val input = connection.getInputStream().bufferedReader()
        val request = input.readLine().orEmpty()
        val output = connection.getOutputStream()
        val path = request.substringAfter(" ").substringBefore(" ").removePrefix("/")
        val files = context.getExternalFilesDir(null)?.listFiles().orEmpty()
            .filter { it.name.endsWith(".zim") && (downloads(context)[it.name] ?: 8) == 8 } // 8 = successful

        if (path.isEmpty()) {
            val html = buildString {
                append("<!doctype html><title>toadPACK Library</title><h1>toadPACK Library</h1><ul>")
                files.forEach { append("<li><a href=\"/${it.name}\">${it.name}</a></li>") }
                append("</ul>")
            }
            serveText(output, html)
        } else {
            val file = files.firstOrNull { it.name == path }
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
