package com.dukeoftoad.toadpack

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.json.JSONArray

data class Guide(val title: String, val steps: List<String>, val source: String)

internal fun filterGuides(guides: List<Guide>, query: String): List<Int> {
    val normalized = query.trim()
    if (normalized.isEmpty()) return guides.indices.toList()
    return guides.indices.filter { i ->
        guides[i].title.contains(normalized, ignoreCase = true) ||
            guides[i].steps.any { it.contains(normalized, ignoreCase = true) } ||
            guides[i].source.contains(normalized, ignoreCase = true)
    }
}

internal fun loadGuides(context: Context): List<Guide> {
    val array = JSONArray(context.assets.open("guides.json").bufferedReader().use { it.readText() })
    return List(array.length()) { i ->
        val o = array.getJSONObject(i)
        val s = o.getJSONArray("steps")
        Guide(o.getString("title"), List(s.length()) { s.getString(it) }, o.getString("source"))
    }
}

private val colors = darkColorScheme(
    primary = Color(0xFFFF6A2B), onPrimary = Color.Black,
    background = Color.Black, surface = Color(0xFF1C1B18),
    onBackground = Color(0xFFF2EBD9), onSurface = Color(0xFFF2EBD9)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = colors) {
                Surface(Modifier.fillMaxSize(), color = colors.background) { App() }
            }
        }
    }
}

@Composable
private fun App() {
    val context = LocalContext.current
    val guides = remember { loadGuides(context) }
    var open by rememberSaveable { mutableIntStateOf(-1) }
    var library by rememberSaveable { mutableStateOf(false) }
    var tools by rememberSaveable { mutableStateOf(false) }
    var offlineAi by rememberSaveable { mutableStateOf(false) }
    var share by rememberSaveable { mutableStateOf(false) }
    var maps by rememberSaveable { mutableStateOf(false) }
    var nearby by rememberSaveable { mutableStateOf(false) }
    Box(Modifier.safeDrawingPadding().padding(20.dp)) {
        if (nearby) {
            BackHandler { nearby = false }
            NearbyChatScreen()
        } else if (maps) {
            BackHandler { maps = false }
            OfflineMapScreen()
        } else if (share) {
            BackHandler { share = false }
            SharingScreen()
        } else if (offlineAi) {
            BackHandler { offlineAi = false }
            OfflineAIScreen()
        } else if (tools) {
            BackHandler { tools = false }
            ToolsScreen()
        } else if (library) {
            BackHandler { library = false }
            LibraryScreen()
        } else if (open < 0) Home(
            guides,
            onLibrary = { library = true },
            onTools = { tools = true },
            onOfflineAi = { offlineAi = true },
            onShare = { share = true },
            onMaps = { maps = true },
            onNearby = { nearby = true },
            onOpen = { open = it }
        )
        else {
            BackHandler { open = -1 }
            GuideScreen(guides[open])
        }
    }
}

@Composable
private fun Home(
    guides: List<Guide>,
    onLibrary: () -> Unit,
    onTools: () -> Unit,
    onOfflineAi: () -> Unit,
    onShare: () -> Unit,
    onMaps: () -> Unit,
    onNearby: () -> Unit,
    onOpen: (Int) -> Unit
) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var sos by remember { mutableStateOf(false) }
    Sos(sos) { sos = false }
    val shown = filterGuides(guides, query)
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("toadPACK", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Black) }
        item {
            Button({ context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:112"))) },
                Modifier.fillMaxWidth().height(72.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF6A2B))) {
                Text("HELP NOW — Call 112", style = MaterialTheme.typography.headlineSmall)
            }
        }
        item {
            OutlinedButton({ sos = !sos }, Modifier.fillMaxWidth().height(56.dp)) {
                Text(if (sos) "Stop SOS light" else "Start SOS light")
            }
        }
        item { OutlinedButton(onLibrary, Modifier.fillMaxWidth().height(56.dp)) { Text("Library") } }
        item { OutlinedButton(onTools, Modifier.fillMaxWidth().height(56.dp)) { Text("Compass and medical card") } }
        item { OutlinedButton(onMaps, Modifier.fillMaxWidth().height(56.dp)) { Text("Offline map") } }
        item { OutlinedButton(onOfflineAi, Modifier.fillMaxWidth().height(56.dp)) { Text("Offline answer") } }
        item { OutlinedButton(onShare, Modifier.fillMaxWidth().height(56.dp)) { Text("Offline sharing") } }
        item { OutlinedButton(onNearby, Modifier.fillMaxWidth().height(56.dp)) { Text("Nearby chat") } }
        item { OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Search guides") }) }
        if (shown.isEmpty()) item { Text("No guide matches. Try a shorter word.") }
        items(shown) { i ->
            Card(Modifier.fillMaxWidth().clickable { onOpen(i) }) {
                Text(guides[i].title, Modifier.padding(20.dp), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun GuideScreen(guide: Guide) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { Text(guide.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold) }
        items(guide.steps.size) { Text("${it + 1}. ${guide.steps[it]}", style = MaterialTheme.typography.bodyLarge) }
        item { Text("Source: ${guide.source}", style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun Sos(active: Boolean, onUnavailable: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        val camera = context.getSystemService(CameraManager::class.java)
        try {
            val id = camera.cameraIdList.firstOrNull {
                camera.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return@LaunchedEffect onUnavailable()
            try {
                while (true) {
                    // ... --- ...  (unit = 200 ms)
                    for (letter in listOf("...", "---", "...")) {
                        for (mark in letter) {
                            camera.setTorchMode(id, true)
                            delay(if (mark == '.') 200L else 600L)
                            camera.setTorchMode(id, false)
                            delay(200)
                        }
                        delay(400)
                    }
                    delay(800)
                }
            } finally {
                runCatching { camera.setTorchMode(id, false) }
            }
        } catch (e: android.hardware.camera2.CameraAccessException) {
            onUnavailable()
        }
    }
}
