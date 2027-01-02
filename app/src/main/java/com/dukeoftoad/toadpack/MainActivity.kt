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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

private val toadTypography = Typography(
    displayMedium = TextStyle(fontSize = 32.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold),
    displaySmall = TextStyle(fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.Black),
    headlineMedium = TextStyle(fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold),
    headlineSmall = TextStyle(fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 14.5.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 13.5.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodyMedium = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
    bodySmall = TextStyle(fontSize = 11.5.sp, lineHeight = 15.5.sp),
    labelLarge = TextStyle(fontSize = 12.5.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 10.5.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ToadNotifications.createChannels(this)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = colors, typography = toadTypography) {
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
    var sos by rememberSaveable { mutableStateOf(false) }
    var sosStatus by rememberSaveable { mutableStateOf("") }
    var previousSos by remember { mutableStateOf(false) }
    val stateHolder = rememberSaveableStateHolder()
    BackHandler(screen != "home") { screen = "home" }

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

    val topBarTitle = when (screen) {
        "library" -> "Library"
        "tools" -> "Tools"
        "plans" -> "Preparedness plans"
        "maps" -> "Offline maps"
        "ai" -> "Offline answers"
        "share" -> "Pack sharing"
        "nearby" -> "Nearby chat"
        "notifications" -> "Notifications"
        else -> screen.substringBefore('@').toIntOrNull()?.let(guides::getOrNull)?.title ?: "toadPACK"
    }

    val primaryTabs = remember {
        listOf(
            "home" to "Home",
            "library" to "Library",
            "maps" to "Maps",
            "ai" to "Search",
            "tools" to "Tools"
        )
    }
    val isPrimaryTab = primaryTabs.any { it.first == screen }

    Scaffold(
        containerColor = colors.background,
        topBar = {
            if (screen != "home") {
                Surface(color = colors.surface, tonalElevation = 2.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 46.dp)
                            .padding(horizontal = if (isPrimaryTab) 14.dp else 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!isPrimaryTab) {
                            TextButton(onClick = { screen = "home" }) {
                                Text("← Home", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                        Text(
                            topBarTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            modifier = Modifier.weight(1f).padding(end = 12.dp).semantics { heading() }
                        )
                    }
                }
            }
        },
        bottomBar = {
            Column {
                if (sos) {
                    Surface(color = Color(0xFF5A1D16)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "● SOS torch pattern active",
                                style = MaterialTheme.typography.labelLarge,
                                color = Color(0xFFFFD8D0),
                                fontWeight = FontWeight.Bold
                            )
                            TextButton(onClick = { sos = false }) {
                                Text("Stop SOS", color = Color(0xFFFFB38F), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                NavigationBar(
                    containerColor = colors.surface,
                    tonalElevation = 0.dp,
                    modifier = Modifier.heightIn(max = 68.dp)
                ) {
                    primaryTabs.forEach { (route, label) ->
                        val selected = screen == route || (!isPrimaryTab && route == "home")
                        val tint = if (selected) colors.primary else colors.onSurfaceVariant
                        NavigationBarItem(
                            selected = selected,
                            onClick = { screen = route },
                            icon = {
                                when (route) {
                                    "home" -> NavHomeIcon(tint)
                                    "library" -> NavLibraryIcon(tint)
                                    "maps" -> NavMapIcon(tint)
                                    "ai" -> NavSearchIcon(tint)
                                    else -> NavToolsIcon(tint)
                                }
                            },
                            label = { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = colors.primary,
                                selectedTextColor = colors.primary,
                                indicatorColor = colors.primary.copy(alpha = 0.16f),
                                unselectedIconColor = colors.onSurfaceVariant,
                                unselectedTextColor = colors.onSurfaceVariant
                            )
                        )
                    }
                }
            }
        }
    ) { insets ->
        AnimatedContent(
            targetState = screen,
            modifier = Modifier.fillMaxSize().padding(insets).imePadding().padding(horizontal = 12.dp, vertical = 8.dp),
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
                    "home" -> Home(
                        guides = guides,
                        sos = sos,
                        sosStatus = sosStatus,
                        onToggleSos = {
                            sosStatus = ""
                            sos = !sos
                        },
                        onOpen = { screen = it }
                    )
                    "library" -> LibraryScreen(
                        initialFileName = pendingReaderFile,
                        initialArticlePath = pendingReaderPath,
                        onInitialArticleOpened = {
                            pendingReaderFile = null
                            pendingReaderPath = null
                        }
                    )
                    "tools" -> ToolsScreen(
                        sos = sos,
                        sosStatus = sosStatus,
                        onToggleSos = {
                            sosStatus = ""
                            sos = !sos
                        }
                    )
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
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(if (isError) "!" else "•", color = accent, fontWeight = FontWeight.Black)
            Text(message, style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
        }
    }
}

@Composable
internal fun ScreenHeader(title: String, subtitle: String) {
    if (subtitle.isNotBlank()) {
        Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() }
        )
    }
}

@Composable
internal fun SectionHeader(title: String, subtitle: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, Color(0xFF333029)),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent)
    ) {
        Column(
            Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(top, Color(0xFF181714))))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(hint, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 2)
        }
    }
}

private data class HomeTileItem(val key: String, val title: String, val hint: String, val accent: Color)

private val tiles = listOf(
    HomeTileItem("plans", "Preparedness plans", "Checklists & readiness", Color(0xFF243025)),
    HomeTileItem("nearby", "Nearby chat", "Direct peer messaging", Color(0xFF242B36)),
    HomeTileItem("share", "Pack sharing", "QR Wi-Fi ZIM transfer", Color(0xFF36281F)),
    HomeTileItem("notifications", "Notifications", "Alerts & Android channels", Color(0xFF302B20))
)

@Composable
private fun Home(
    guides: List<Guide>,
    sos: Boolean,
    sosStatus: String,
    onToggleSos: () -> Unit,
    onOpen: (String) -> Unit
) {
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
    var dialStatus by rememberSaveable { mutableStateOf("") }
    var editingEmergencyNumber by rememberSaveable { mutableStateOf(false) }
    var setupDismissed by rememberSaveable {
        mutableStateOf(emergencyPrefs.getBoolean("setup_dismissed", false))
    }

    if (editingEmergencyNumber) {
        AlertDialog(
            onDismissRequest = { editingEmergencyNumber = false },
            title = { Text("Emergency number") },
            text = {
                OutlinedTextField(
                    value = emergencyNumber,
                    onValueChange = { value ->
                        emergencyNumber = value
                        emergencyPrefs.edit().putString("number", value).apply()
                        dialStatus = ""
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Number (default 112)") },
                    supportingText = { Text("3–15 digits; optional leading +.") }
                )
            },
            confirmButton = {
                TextButton(onClick = { editingEmergencyNumber = false }) { Text("Done") }
            }
        )
    }

    val zimCount = remember {
        context.getExternalFilesDir(null)?.listFiles().orEmpty()
            .count { it.isFile && it.name.endsWith(".zim", ignoreCase = true) }
    }
    val webPageCount = remember { loadSavedWebPages(context).size }
    val hasMedicalCard = remember {
        context.getSharedPreferences("medical", Context.MODE_PRIVATE).all.values.any { it.toString().isNotBlank() }
    }
    val setupDoneCount = (if (hasMedicalCard) 1 else 0) + (if (zimCount > 0 || webPageCount > 0) 1 else 0) +
        (if (normalizedEmergencyNumber(emergencyNumber) != null) 1 else 0)

    val shown = searchGuides(guides, query, searchScope, selectedCategory)
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("toadPACK", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Black)
                Surface(
                    shape = RoundedCornerShape(99.dp),
                    color = colors.surfaceVariant,
                    modifier = Modifier.clickable { onOpen("library") }
                ) {
                    Text(
                        "${guides.size} guides • $zimCount ZIM • $webPageCount web",
                        Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant
                    )
                }
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF452218))
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("EMERGENCY CALL", style = MaterialTheme.typography.labelSmall, color = Color(0xFFFFC3A8), fontWeight = FontWeight.Bold)
                        Text("Opens dialer to confirm", style = MaterialTheme.typography.bodySmall, color = Color(0xFFFFE3D7))
                        TextButton(
                            onClick = { editingEmergencyNumber = true },
                            contentPadding = PaddingValues(0.dp),
                            modifier = Modifier.heightIn(min = 28.dp)
                        ) {
                            Text("Edit # (${normalizedEmergencyNumber(emergencyNumber) ?: "112"})", style = MaterialTheme.typography.labelSmall, color = Color(0xFFFFC3A8))
                        }
                    }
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
                    ) { Text("Call ${normalizedEmergencyNumber(emergencyNumber) ?: "112"}") }
                }
            }
        }
        if (dialStatus.isNotBlank()) item { StatusBanner(dialStatus, isError = dialStatus.startsWith("Could not") || dialStatus.startsWith("Enter")) }
        item {
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(if (sos) "SOS signal is active" else "Torch SOS signal", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text("Morse-code light pattern", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    }
                    Button(
                        onClick = onToggleSos,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (sos) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                        )
                    ) { Text(if (sos) "Stop" else "Start") }
                }
            }
        }
        if (sosStatus.isNotBlank()) item { StatusBanner(sosStatus, isError = true) }
        if (!setupDismissed && setupDoneCount < 3) {
            item {
                ToadCard(containerColor = ToadPalette.SurfaceElevated) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Kit setup ($setupDoneCount/3 ready)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        TextButton(onClick = {
                            setupDismissed = true
                            emergencyPrefs.edit().putBoolean("setup_dismissed", true).apply()
                        }) { Text("Dismiss") }
                    }
                    LinearProgressIndicator(progress = { setupDoneCount / 3f }, modifier = Modifier.fillMaxWidth())
                    if (!hasMedicalCard) {
                        TextButton(onClick = { onOpen("tools") }, contentPadding = PaddingValues(0.dp)) {
                            Text("○ Add medical card for responders  →", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (zimCount == 0 && webPageCount == 0) {
                        TextButton(onClick = { onOpen("library") }, contentPadding = PaddingValues(0.dp)) {
                            Text("○ Download a ZIM pack or save a web page  →", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
        item {
            SectionHeader("Essentials")
        }
        items(tiles.chunked(2)) { row ->
            Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { item ->
                    Tile(item.title, item.hint, Modifier.weight(1f).fillMaxHeight(), accent = item.accent) { onOpen(item.key) }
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
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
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
