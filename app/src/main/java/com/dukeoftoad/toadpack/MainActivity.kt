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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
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
    val sourceDate: String = "",
    val id: String = "",
    val category: String = ""
)

internal fun filterGuides(guides: List<Guide>, query: String): List<Int> {
    return searchGuides(guides, query).map(GuideSearchHit::guideIndex)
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
            item.optString("sourceDate"),
            item.optString("id"),
            item.optString("category")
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
        ToadNotifications.createChannels(this)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = colors) {
                Surface(Modifier.fillMaxSize(), color = colors.background) { App() }
            }
        }
    }

}

internal fun notifySosState(context: Context, active: Boolean): Boolean =
    ToadNotifications.notifySosState(context, active)

@Composable
private fun App() {
    val context = LocalContext.current
    val guides = remember { loadGuides(context) }
    var screen by rememberSaveable { mutableStateOf("home") }
    var pendingReaderFile by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingReaderPath by rememberSaveable { mutableStateOf<String?>(null) }
    val stateHolder = rememberSaveableStateHolder()
    BackHandler(screen != "home") { screen = "home" }

    Scaffold(
        containerColor = colors.background,
        topBar = {
            if (screen != "home") {
                Surface(color = colors.surface, tonalElevation = 2.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { screen = "home" }) { Text("←  Home") }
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
                    "library" -> LibraryScreen(
                        initialFileName = pendingReaderFile,
                        initialArticlePath = pendingReaderPath,
                        onInitialArticleOpened = {
                            pendingReaderFile = null
                            pendingReaderPath = null
                        }
                    )
                    "tools" -> ToolsScreen()
                    "plans" -> PreparednessPlansScreen(guides) { guideId ->
                        val idx = guides.indexOfFirst { it.id == guideId }
                        if (idx >= 0) screen = idx.toString()
                    }
                    "maps" -> OfflineMapScreen()
                    "ai" -> OfflineAIScreen { fileName, path ->
                        pendingReaderFile = fileName
                        pendingReaderPath = path
                        screen = "library"
                    }
                    "share" -> SharingScreen()
                    "nearby" -> NearbyChatScreen()
                    "notifications" -> NotificationSettingsScreen()
                    else -> target.substringBefore('@').toIntOrNull()?.let(guides::getOrNull)?.let { guide ->
                        GuideScreen(guide, target.substringAfter('@', "").toIntOrNull())
                    }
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
        Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun SectionHeader(title: String, subtitle: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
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
    Triple("plans", "Preparedness plans", "Checklists, linked items and readiness"),
    Triple("tools", "Tools", "Compass, notes and medical card"),
    Triple("ai", "Offline answers", "Search your downloaded sources"),
    Triple("nearby", "Nearby chat", "Connect directly to another device"),
    Triple("share", "Pack sharing", "Transfer ZIM packs over Wi-Fi"),
    Triple("notifications", "Notifications", "Permission, alert preferences and Android channels")
)

@Composable
private fun Home(guides: List<Guide>, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var searchScope by rememberSaveable { mutableStateOf(GuideSearchScope.ALL) }
    var selectedCategory by rememberSaveable { mutableStateOf("All") }
    val categories = remember(guides) {
        listOf("All") + guides.mapNotNull { it.category.takeIf(String::isNotBlank) }.distinct()
    }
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
        if (sos || previousSos) {
            if (!notifySosState(context, sos)) {
                sosStatus = "SOS is working, but its notification was not posted. Check Notifications in toadPACK settings."
            }
        }
        previousSos = sos
    }

    val shown = searchGuides(guides, query, searchScope, selectedCategory)
    LazyColumn(
        modifier = Modifier.fillMaxSize().imePadding(),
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
                placeholder = { Text("e.g. choking, burns, bleeding") },
                trailingIcon = {
                    if (query.isNotEmpty()) TextButton(onClick = { query = "" }) { Text("Clear") }
                }
            )
        }
        item {
            LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(GuideSearchScope.values()) { scope ->
                    FilterChip(
                        selected = searchScope == scope,
                        onClick = { searchScope = scope },
                        label = { Text(scope.name.lowercase().replaceFirstChar(Char::uppercase), maxLines = 1) }
                    )
                }
            }
        }
        item {
            LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(categories) { category ->
                    FilterChip(
                        selected = selectedCategory == category,
                        onClick = { selectedCategory = category },
                        label = { Text(category, maxLines = 1) }
                    )
                }
            }
        }
        if (query.isBlank()) {
            item {
                LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf("Choking", "Bleeding", "CPR", "Burns", "Heat", "Flood", "Water")) { suggestion ->
                        SuggestionChip(
                            onClick = { query = suggestion },
                            label = { Text(suggestion, maxLines = 1) }
                        )
                    }
                }
            }
        }
        item {
            Text(
                if (query.isBlank()) "${shown.size} guides" else "${shown.size} results",
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant
            )
        }
        if (guides.isEmpty()) {
            item { StatusBanner("Guides could not be loaded. Restart the app or reinstall the bundled guide data.", isError = true) }
        } else if (shown.isEmpty()) {
            item { Text("No guides match that search. Try a shorter or different word.", color = colors.onSurfaceVariant) }
        } else {
            items(shown, key = { it.guideIndex }) { hit ->
                val guide = guides[hit.guideIndex]
                Card(
                    modifier = Modifier.fillMaxWidth().clickable {
                        val route = hit.matchingStepIndex?.let { "${hit.guideIndex}@$it" } ?: hit.guideIndex.toString()
                        onOpen(route)
                    },
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                highlightedText(guide.title, hit.highlightTerms),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (query.isNotBlank()) {
                                Text(
                                    highlightedText(
                                        hit.snippet,
                                        hit.highlightTerms,
                                        "${hit.matchedField.name.lowercase().replaceFirstChar(Char::uppercase)}: "
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                    maxLines = 2
                                )
                            } else {
                                Text(
                                    buildString {
                                        if (guide.category.isNotBlank()) append("${guide.category} • ")
                                        append("${guide.steps.size} steps • Source included")
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant
                                )
                            }
                        }
                        Text(
                            if (hit.matchingStepIndex != null) "Step ${hit.matchingStepIndex + 1}  →" else "Open  →",
                            color = colors.primary,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }
}

private fun highlightedText(text: String, terms: Set<String>, prefix: String = ""): AnnotatedString = buildAnnotatedString {
    append(prefix)
    append(text)
    val matches = terms.flatMap { term ->
        Regex("(?i)(?<![\\p{L}\\p{N}])${Regex.escape(term)}(?![\\p{L}\\p{N}])").findAll(text).toList()
    }.distinctBy { it.range }.sortedBy { it.range.first }
    matches.forEach { match ->
        addStyle(
            SpanStyle(background = colors.primary.copy(alpha = 0.24f)),
            prefix.length + match.range.first,
            prefix.length + match.range.last + 1
        )
    }
}

@Composable
private fun GuideScreen(guide: Guide, focusStep: Int? = null) {
    val context = LocalContext.current
    var sourceStatus by rememberSaveable { mutableStateOf("") }
    var checkedSteps by remember(guide.title) { mutableStateOf(emptySet<Int>()) }
    val listState = rememberLazyListState()
    LaunchedEffect(focusStep) {
        if (focusStep != null && focusStep in guide.steps.indices) listState.animateScrollToItem(focusStep + 1)
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(guide.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
            Text("Follow the steps in order. Tap any step to mark it done for this session. If the situation is immediately life-threatening, contact local emergency services.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            if (checkedSteps.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("${checkedSteps.size} of ${guide.steps.size} steps checked", style = MaterialTheme.typography.labelMedium, color = colors.primary)
                    TextButton(onClick = { checkedSteps = emptySet() }) { Text("Reset steps") }
                }
            }
        }
        items(guide.steps.size) { index ->
            val isDone = index in checkedSteps
            Card(
                modifier = Modifier.fillMaxWidth().clickable {
                    checkedSteps = if (isDone) checkedSteps - index else checkedSteps + index
                },
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = when {
                        isDone -> Color(0xFF212B22)
                        index == focusStep -> colors.primary.copy(alpha = 0.12f)
                        else -> colors.surfaceVariant
                    }
                )
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isDone) Color(0xFF355E3B) else colors.primary.copy(alpha = 0.16f)
                    ) {
                        Text(
                            if (isDone) "✓" else (index + 1).toString(),
                            Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                            color = if (isDone) Color(0xFFC8E6C9) else colors.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (index == focusStep && !isDone) {
                            Text("MATCHING STEP", style = MaterialTheme.typography.labelSmall, color = colors.primary, fontWeight = FontWeight.Bold)
                        }
                        Text(
                            guide.steps[index],
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (isDone) colors.onSurfaceVariant else colors.onSurface
                        )
                    }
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
