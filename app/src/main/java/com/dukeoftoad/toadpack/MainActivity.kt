package com.dukeoftoad.toadpack

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONArray

data class Guide(
    val title: String,
    val steps: List<String>,
    val source: String,
    val sourceUrl: String = "",
    val sourceDate: String = ""
)

internal fun filterGuides(guides: List<Guide>, query: String): List<Int> {
    val normalized = query.trim()
    if (normalized.isEmpty()) return guides.indices.toList()
    return guides.indices.filter { i ->
        guides[i].title.contains(normalized, ignoreCase = true) ||
            guides[i].steps.any { it.contains(normalized, ignoreCase = true) } ||
            guides[i].source.contains(normalized, ignoreCase = true)
    }
}

internal fun normalizedEmergencyNumber(input: String): String? {
    if (input.any { it !in '0'..'9' && it !in " +()-." }) return null
    val candidate = input.trim().filter { it in '0'..'9' || it == '+' }
    val digits = candidate.count { it in '0'..'9' }
    if (digits !in 3..15 || candidate.count { it == '+' } > 1 || ('+' in candidate && !candidate.startsWith("+"))) return null
    return candidate
}

internal fun loadGuides(context: Context): List<Guide> = runCatching {
    val array = JSONArray(context.assets.open("guides.json").bufferedReader().use { it.readText() })
    List(array.length()) { i ->
        val item = array.getJSONObject(i)
        val steps = item.getJSONArray("steps")
        Guide(
            item.getString("title"),
            List(steps.length()) { steps.getString(it) },
            item.getString("source"),
            item.optString("sourceUrl"),
            item.optString("sourceDate")
        )
    }
}.getOrDefault(emptyList())

private val colors = darkColorScheme(
    primary = Color(0xFFFF6A2B),
    onPrimary = Color.Black,
    secondary = Color(0xFFFFB38F),
    background = Color(0xFF10100F),
    surface = Color(0xFF1C1B18),
    surfaceVariant = Color(0xFF292720),
    onBackground = Color(0xFFF2EBD9),
    onSurface = Color(0xFFF2EBD9),
    onSurfaceVariant = Color(0xFFC8C0B0)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createAlertsChannel()
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = colors) {
                Surface(Modifier.fillMaxSize(), color = colors.background) { App() }
            }
        }
    }

    private fun createAlertsChannel() {
        val channel = NotificationChannel(
            "toadpack_alerts",
            "toadPACK alerts",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply { description = "Emergency and app status alerts" }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }
}

internal fun notifySosState(context: Context, active: Boolean) {
    if (android.os.Build.VERSION.SDK_INT >= 33 &&
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) return
    val openApp = PendingIntent.getActivity(
        context,
        1001,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    val notification = Notification.Builder(context, "toadpack_alerts")
        .setContentIntent(openApp)
        .setSmallIcon(android.R.drawable.ic_dialog_alert)
        .setContentTitle(if (active) "toadPACK SOS light active" else "toadPACK SOS light stopped")
        .setContentText(
            if (active) "The SOS torch pattern is running. Open toadPACK to stop it."
            else "The SOS torch pattern has stopped."
        )
        .setAutoCancel(true)
        .build()
    context.getSystemService(NotificationManager::class.java).notify(1001, notification)
}

@Composable
private fun App() {
    val context = LocalContext.current
    val guides = remember { loadGuides(context) }
    var screen by rememberSaveable { mutableStateOf("home") }
    val stateHolder = rememberSaveableStateHolder()
    val screenTitle = when (screen) {
        "library" -> "Library"
        "tools" -> "Tools"
        "maps" -> "Offline maps"
        "ai" -> "Offline answers"
        "share" -> "Pack sharing"
        "nearby" -> "Nearby chat"
        else -> screen.toIntOrNull()?.let { guides.getOrNull(it)?.title } ?: "toadPACK"
    }
    BackHandler(screen != "home") { screen = "home" }

    Scaffold(
        containerColor = colors.background,
        topBar = {
            if (screen != "home") {
                Surface(color = colors.surface, tonalElevation = 2.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { screen = "home" }) { Text("←  Home") }
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(screenTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text("toadPACK  •  Offline emergency field kit", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    ) { insets ->
        AnimatedContent(
            targetState = screen,
            modifier = Modifier.fillMaxSize().padding(insets).padding(horizontal = 16.dp, vertical = 12.dp),
            transitionSpec = {
                if (targetState != "home") {
                    (slideInHorizontally(tween(240)) { it / 5 } + fadeIn(tween(240))) togetherWith fadeOut(tween(140))
                } else {
                    (fadeIn(tween(220)) + scaleIn(tween(220), initialScale = 0.98f)) togetherWith
                        (slideOutHorizontally(tween(200)) { it / 5 } + fadeOut(tween(160)))
                }
            },
            label = "screen"
        ) { target ->
            stateHolder.SaveableStateProvider(target) {
                when (target) {
                    "home" -> Home(guides) { screen = it }
                    "library" -> LibraryScreen()
                    "tools" -> ToolsScreen()
                    "maps" -> OfflineMapScreen()
                    "ai" -> OfflineAIScreen()
                    "share" -> SharingScreen()
                    "nearby" -> NearbyChatScreen()
                    else -> target.toIntOrNull()?.let(guides::getOrNull)?.let { GuideScreen(it) }
                        ?: StatusBanner("This screen is unavailable. Return home and try again.", isError = true)
                }
            }
        }
    }
}

@Composable
internal fun StatusBanner(message: String, isError: Boolean = false, modifier: Modifier = Modifier) {
    if (message.isBlank()) return
    val container = if (isError) Color(0xFF3B211D) else Color(0xFF242923)
    val accent = if (isError) Color(0xFFFF8A75) else Color(0xFF9BCB9E)
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = container)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(if (isError) "!" else "•", color = accent, fontWeight = FontWeight.Black)
            Text(message, style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
        }
    }
}

@Composable
internal fun ScreenHeader(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            "TOADPACK  /  FIELD KIT",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold
        )
        Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun SectionHeader(title: String, subtitle: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        if (!subtitle.isNullOrBlank()) {
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun EmptyStateCard(title: String, message: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Tile(
    title: String,
    hint: String,
    modifier: Modifier,
    accent: Color = Color(0xFF292720),
    onClick: () -> Unit
) {
    val top by animateColorAsState(accent, tween(220), label = "tileAccent")
    Card(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent)
    ) {
        Column(
            Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(top, Color(0xFF191815))))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

private val tiles = listOf(
    Triple("library", "Library", "Wikipedia packs and safety references"),
    Triple("maps", "Offline maps", "Save areas before you travel"),
    Triple("tools", "Tools", "Compass and medical card"),
    Triple("ai", "Offline answers", "Search your downloaded sources"),
    Triple("nearby", "Nearby chat", "Connect directly to another device"),
    Triple("share", "Pack sharing", "Transfer ZIM packs over Wi-Fi")
)

@Composable
private fun Home(guides: List<Guide>, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    val emergencyPrefs = remember { context.getSharedPreferences("emergency", Context.MODE_PRIVATE) }
    var emergencyNumber by rememberSaveable {
        mutableStateOf(emergencyPrefs.getString("number", "112").orEmpty())
    }
    var sos by rememberSaveable { mutableStateOf(false) }
    var sosStatus by rememberSaveable { mutableStateOf("") }
    var dialStatus by rememberSaveable { mutableStateOf("") }
    var previousSos by remember { mutableStateOf(false) }

    Sos(sos) {
        sos = false
        sosStatus = "The torch is unavailable. Check that your device has a working flash."
    }
    LaunchedEffect(sos) {
        if (sos || previousSos) notifySosState(context, sos)
        previousSos = sos
    }

    val shown = filterGuides(guides, query)
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("toadPACK", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Black)
                Text("Your offline emergency field kit", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF452218))
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("NEED HELP NOW?", style = MaterialTheme.typography.labelLarge, color = Color(0xFFFFC3A8), fontWeight = FontWeight.Bold)
                    Text("Call emergency services", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(
                        "Your phone's dialer opens so you can confirm the call.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFFE3D7)
                    )
                    Button(
                        onClick = {
                            val number = normalizedEmergencyNumber(emergencyNumber)
                            if (number == null) {
                                dialStatus = "Enter a valid emergency number (3–15 digits; optional leading +)."
                            } else {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")))
                                }.onSuccess { dialStatus = "Dialer opened for $number." }
                                    .onFailure { dialStatus = "Could not open the dialer: ${it.message ?: "unknown error"}" }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFB38F), contentColor = Color(0xFF29140E))
                    ) { Text("Call ${normalizedEmergencyNumber(emergencyNumber) ?: "number"}") }
                }
            }
        }
        if (dialStatus.isNotBlank()) item { StatusBanner(dialStatus, isError = dialStatus.startsWith("Could not") || dialStatus.startsWith("Enter")) }
        item {
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(if (sos) "SOS signal is active" else "Torch SOS signal", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("Morse-code light pattern. Keep toadPACK open.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    Button(
                        onClick = { sosStatus = ""; sos = !sos },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (sos) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                        )
                    ) { Text(if (sos) "Stop" else "Start") }
                }
            }
        }
        if (sosStatus.isNotBlank()) item { StatusBanner(sosStatus, isError = true) }
        item {
            OutlinedTextField(
                value = emergencyNumber,
                onValueChange = { value ->
                    emergencyNumber = value
                    emergencyPrefs.edit().putString("number", value).apply()
                    dialStatus = ""
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Emergency number") },
                supportingText = { Text("Default: 112. Change only if your local emergency service uses another number.") }
            )
        }
        item {
            SectionHeader("Your essentials", "Maps, knowledge, communication, and practical tools.")
        }
        items(tiles.chunked(2)) { row ->
            Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { (key, title, hint) ->
                    Tile(title, hint, Modifier.weight(1f).fillMaxHeight()) { onOpen(key) }
                }
            }
        }
        item {
            SectionHeader("First-aid guides", "Practical steps with links to trusted source material.")
        }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Search guides") },
                placeholder = { Text("e.g. choking, burns, bleeding") }
            )
        }
        if (guides.isEmpty()) {
            item { StatusBanner("Guides could not be loaded. Restart the app or reinstall the bundled guide data.", isError = true) }
        } else if (shown.isEmpty()) {
            item { Text("No guides match that search. Try a shorter or different word.", color = colors.onSurfaceVariant) }
        } else {
            items(shown) { index ->
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { onOpen(index.toString()) },
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(guides[index].title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text("Step-by-step guidance • Source included", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                        Text("Open  →", color = colors.primary, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Composable
private fun GuideScreen(guide: Guide) {
    val context = LocalContext.current
    var sourceStatus by rememberSaveable { mutableStateOf("") }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(guide.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("Follow the steps in order. If the situation is immediately life-threatening, contact local emergency services.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        items(guide.steps.size) { index ->
            Card(shape = RoundedCornerShape(16.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(shape = RoundedCornerShape(10.dp), color = colors.primary.copy(alpha = 0.16f)) {
                        Text(
                            (index + 1).toString(),
                            Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                            color = colors.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(guide.steps[index], modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        item {
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Source and review", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(guide.source, style = MaterialTheme.typography.bodyMedium)
                    if (guide.sourceDate.isNotBlank()) Text(guide.sourceDate, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    if (guide.sourceUrl.isNotBlank()) {
                        OutlinedButton(onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(guide.sourceUrl)))
                            }.onFailure { sourceStatus = "Could not open source: ${it.message ?: "no browser available"}" }
                        }) { Text("Open official source  ↗") }
                    }
                }
            }
        }
        if (sourceStatus.isNotBlank()) item { StatusBanner(sourceStatus, isError = true) }
    }
}

@Composable
internal fun Sos(active: Boolean, onUnavailable: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(active) {
        val torchPrefs = context.getSharedPreferences("torch_control", Context.MODE_PRIVATE)
        if (!active) {
            torchPrefs.edit().putBoolean("sos_active", false).apply()
            android.service.quicksettings.TileService.requestListeningState(
                context,
                android.content.ComponentName(context, TorchTileService::class.java)
            )
            return@LaunchedEffect
        }

        torchPrefs.edit().putBoolean("sos_active", true).apply()
        android.service.quicksettings.TileService.requestListeningState(
            context,
            android.content.ComponentName(context, TorchTileService::class.java)
        )
        val camera = context.getSystemService(CameraManager::class.java)
        var cameraId: String? = null
        try {
            cameraId = camera.cameraIdList.firstOrNull { id ->
                camera.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            val flashId = cameraId
            if (flashId == null) {
                onUnavailable()
                return@LaunchedEffect
            }
            while (true) {
                for (letter in listOf("...", "---", "...")) {
                    for (mark in letter) {
                        camera.setTorchMode(flashId, true)
                        delay(if (mark == '.') 200L else 600L)
                        camera.setTorchMode(flashId, false)
                        delay(200L)
                    }
                    delay(400L)
                }
                delay(800L)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            onUnavailable()
        } finally {
            cameraId?.let { runCatching { camera.setTorchMode(it, false) } }
            torchPrefs.edit().putBoolean("sos_active", false).putBoolean("actual_on", false).apply()
            android.service.quicksettings.TileService.requestListeningState(
                context,
                android.content.ComponentName(context, TorchTileService::class.java)
            )
        }
    }
}
