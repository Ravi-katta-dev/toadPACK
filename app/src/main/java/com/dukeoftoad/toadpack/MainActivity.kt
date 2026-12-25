package com.dukeoftoad.toadpack

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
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

data class Guide(val title: String, val steps: List<String>, val source: String, val sourceUrl: String = "", val sourceDate: String = "")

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
        Guide(o.getString("title"), List(s.length()) { s.getString(it) }, o.getString("source"), o.optString("sourceUrl"), o.optString("sourceDate"))
    }
}

private val colors = darkColorScheme(
    primary = Color(0xFFFF6A2B), onPrimary = Color.Black,
    background = Color.Black, surface = Color(0xFF1C1B18),
    onBackground = Color(0xFFF2EBD9), onSurface = Color(0xFFF2EBD9)
)

class MainActivity : ComponentActivity() {
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createAlertsChannel()
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = colors) {
                Surface(Modifier.fillMaxSize(), color = colors.background) { App() }
            }
        }
    }
    private fun createAlertsChannel() {
        val channel = NotificationChannel("toadpack_alerts", "toadPACK alerts", NotificationManager.IMPORTANCE_DEFAULT)
        channel.description = "Emergency and app status alerts"
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }
}

internal fun notifySosState(context: Context, active: Boolean) {
    if (android.os.Build.VERSION.SDK_INT >= 33 &&
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) return
    val notification = Notification.Builder(context, "toadpack_alerts")
        .setSmallIcon(android.R.drawable.ic_dialog_alert)
        .setContentTitle(if (active) "toadPACK SOS light active" else "toadPACK SOS light stopped")
        .setContentText(if (active) "The SOS torch pattern is running. Open toadPACK to stop it." else "The SOS torch pattern has stopped.")
        .setAutoCancel(true)
        .build()
    context.getSystemService(NotificationManager::class.java).notify(1001, notification)
}

@Composable
private fun App() {
    val context = LocalContext.current
    val guides = remember { loadGuides(context) }
    var screen by rememberSaveable { mutableStateOf("home") }
    val saved = rememberSaveableStateHolder()
    BackHandler(screen != "home") { screen = "home" }
    AnimatedContent(
        targetState = screen,
        modifier = Modifier.safeDrawingPadding().padding(20.dp),
        transitionSpec = {
            if (targetState != "home") {
                (slideInHorizontally(tween(300)) { it / 4 } + fadeIn(tween(300))) togetherWith fadeOut(tween(150))
            } else {
                (fadeIn(tween(300)) + scaleIn(tween(300), initialScale = 0.95f)) togetherWith
                    (slideOutHorizontally(tween(250)) { it / 4 } + fadeOut(tween(200)))
            }
        },
        label = "screen"
    ) { target ->
        saved.SaveableStateProvider(target) {
            Box(Modifier.fillMaxSize()) {
                when (target) {
                    "home" -> Home(guides) { screen = it }
                    "library" -> LibraryScreen()
                    "tools" -> ToolsScreen()
                    "maps" -> OfflineMapScreen()
                    "ai" -> OfflineAIScreen()
                    "share" -> SharingScreen()
                    "nearby" -> NearbyChatScreen()
                    else -> GuideScreen(guides[target.toInt()])
                }
            }
        }
    }
}

// Gradient card that shrinks slightly while pressed.
@Composable
private fun Tile(title: String, hint: String, modifier: Modifier, accent: Color = Color(0xFF2A2721), onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.95f else 1f, spring(stiffness = 600f), label = "press")
    val top by animateColorAsState(accent, tween(300), label = "accent")
    Column(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(top, Color(0xFF151411))))
            .clickable(interaction, LocalIndication.current, onClick = onClick)
            .padding(18.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(hint, style = MaterialTheme.typography.bodySmall)
    }
}

private val tiles = listOf(
    Triple("library", "Library", "Wikipedia packs"),
    Triple("maps", "Map", "Saved areas"),
    Triple("tools", "Tools", "Compass, medical card"),
    Triple("ai", "Answers", "From your sources"),
    Triple("nearby", "Nearby chat", "No internet needed"),
    Triple("share", "Sharing", "Send packs over Wi-Fi")
)

@Composable
private fun Home(guides: List<Guide>, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    val emergencyPrefs = remember { context.getSharedPreferences("emergency", Context.MODE_PRIVATE) }
    var emergencyNumber by rememberSaveable { mutableStateOf(emergencyPrefs.getString("number", "112").orEmpty()) }
    var sos by remember { mutableStateOf(false) }
    Sos(sos) { sos = false }
    var previousSos by remember { mutableStateOf(false) }
    LaunchedEffect(sos) {
        if (sos || previousSos) notifySosState(context, sos)
        previousSos = sos
    }
    val shown = filterGuides(guides, query)
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("toadPACK", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Black) }
        item {
            Tile("Help now", "Call $emergencyNumber", Modifier.fillMaxWidth(), Color(0xFFD9480F)) {
                val dialNumber = emergencyNumber.filter { it.isDigit() || it == '+' }
                if (dialNumber.isNotBlank()) context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$dialNumber")))
            }
        }
        item {
            Tile(
                if (sos) "Stop SOS light" else "Start SOS light", "Flashes the torch",
                Modifier.fillMaxWidth(), if (sos) Color(0xFFB8860B) else Color(0xFF2A2721)
            ) { sos = !sos }
        }
        items(tiles.chunked(2)) { row ->
            Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { (key, title, hint) ->
                    Tile(title, hint, Modifier.weight(1f).fillMaxHeight()) { onOpen(key) }
                }
            }
        }
        item {
            OutlinedTextField(
                value = emergencyNumber,
                onValueChange = { value ->
                    emergencyNumber = value
                    emergencyPrefs.edit().putString("number", value).apply()
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Emergency number") },
                supportingText = { Text("Change the number used by Help now. The dialer opens for confirmation.") }
            )
        }
        item { OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Search guides") }) }
        if (shown.isEmpty()) item { Text("No guide matches. Try a shorter word.") }
        items(shown) { i ->
            Tile(guides[i].title, "Guide", Modifier.fillMaxWidth().animateItem()) { onOpen(i.toString()) }
        }
    }
}

@Composable
private fun GuideScreen(guide: Guide) {
    val context = LocalContext.current
    LazyColumn(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { Text(guide.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold) }
        items(guide.steps.size) { Text("${it + 1}. ${guide.steps[it]}", style = MaterialTheme.typography.bodyLarge) }
        item {
            Text("Source: ${guide.source}", style = MaterialTheme.typography.bodySmall)
            if (guide.sourceDate.isNotBlank()) Text("Source date: ${guide.sourceDate}", style = MaterialTheme.typography.bodySmall)
            if (guide.sourceUrl.isNotBlank()) {
                TextButton(onClick = {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(guide.sourceUrl))) }
                }) { Text("Open source") }
            }
        }
    }
}

@Composable
internal fun Sos(active: Boolean, onUnavailable: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(active) {
        val torchPrefs = context.getSharedPreferences("torch_control", Context.MODE_PRIVATE)
        if (!active) {
            torchPrefs.edit().putBoolean("sos_active", false).apply()
            return@LaunchedEffect
        }
        torchPrefs.edit().putBoolean("sos_active", true).apply()
        val camera = context.getSystemService(CameraManager::class.java)
        var id: String? = null
        try {
            id = camera.cameraIdList.firstOrNull {
                camera.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            if (id == null) { onUnavailable(); return@LaunchedEffect }
            while (true) {
                for (letter in listOf("...", "---", "...")) {
                    for (mark in letter) {
                        camera.setTorchMode(id!!, true)
                        delay(if (mark == '.') 200L else 600L)
                        camera.setTorchMode(id!!, false)
                        delay(200)
                    }
                    delay(400)
                }
                delay(800)
            }
        } catch (e: android.hardware.camera2.CameraAccessException) {
            onUnavailable()
        } finally {
            id?.let { runCatching { camera.setTorchMode(it, false) } }
            torchPrefs.edit().putBoolean("sos_active", false).putBoolean("actual_on", false).apply()
        }
    }
}
