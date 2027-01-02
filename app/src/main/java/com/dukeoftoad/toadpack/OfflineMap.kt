package com.dukeoftoad.toadpack

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.offline.*
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.*

private const val STYLE = "https://tiles.openfreemap.org/styles/liberty"
private const val MAX_REGION_TILES = 6000L
private const val ESTIMATED_BYTES_PER_TILE = 20_000L

private data class PlaceResult(val name: String, val latitude: Double, val longitude: Double)

private fun hasLocation(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

@SuppressLint("MissingPermission")
private fun showPosition(context: Context, map: MapLibreMap, recenter: Boolean) {
    if (!hasLocation(context)) return
    runCatching {
        val style = map.style ?: return
        if (!map.locationComponent.isLocationComponentActivated) {
            map.locationComponent.activateLocationComponent(LocationComponentActivationOptions.builder(context, style).build())
        }
        map.locationComponent.isLocationComponentEnabled = true
        map.locationComponent.cameraMode = CameraMode.NONE
        if (recenter) {
            val manager = context.getSystemService(LocationManager::class.java)
            val latest = manager.getProviders(true)
                .mapNotNull { provider -> manager.getLastKnownLocation(provider) }
                .maxByOrNull { it.time }
            latest?.let {
                map.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(it.latitude, it.longitude), 12.0))
            }
        }
    }
}

private fun findPlaces(query: String): List<PlaceResult> {
    val encoded = URLEncoder.encode(query, "UTF-8")
    val connection = URL("https://nominatim.openstreetmap.org/search?q=$encoded&format=jsonv2&limit=6").openConnection() as HttpURLConnection
    return try {
        connection.connectTimeout = 10_000
        connection.readTimeout = 12_000
        connection.setRequestProperty("User-Agent", "toadPACK-Android/1.4.0 (offline emergency map place search)")
        connection.setRequestProperty("Accept", "application/json")
        if (connection.responseCode !in 200..299) error("Place search returned HTTP ${connection.responseCode}")
        val body = connection.inputStream.bufferedReader().use { it.readText() }
        val array = JSONArray(body)
        buildList {
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                val lat = item.optString("lat").toDoubleOrNull() ?: continue
                val lon = item.optString("lon").toDoubleOrNull() ?: continue
                add(PlaceResult(item.optString("display_name", "Place"), lat, lon))
            }
        }
    } finally {
        connection.disconnect()
    }
}

private fun tileX(longitude: Double, zoom: Int): Int =
    floor((longitude + 180.0) / 360.0 * (1 shl zoom)).toInt()

private fun tileY(latitude: Double, zoom: Int): Int {
    val lat = latitude.coerceIn(-85.0511, 85.0511) * Math.PI / 180.0
    return floor((1.0 - ln(tan(lat) + 1.0 / cos(lat)) / Math.PI) / 2.0 * (1 shl zoom)).toInt()
}

private fun estimateTiles(bounds: org.maplibre.android.geometry.LatLngBounds, minZoom: Int, maxZoom: Int): Long {
    var total = 0L
    for (zoom in minZoom..maxZoom) {
        val x1 = tileX(bounds.longitudeWest, zoom)
        val x2 = tileX(bounds.longitudeEast, zoom)
        val y1 = tileY(bounds.latitudeNorth, zoom)
        val y2 = tileY(bounds.latitudeSouth, zoom)
        val width = if (x2 >= x1) x2 - x1 + 1 else (1 shl zoom) - x1 + x2 + 1
        total += width.toLong() * (abs(y2 - y1) + 1L)
        if (total > MAX_REGION_TILES) return total
    }
    return total
}

private fun prettyBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1_000_000_000.0)
    bytes >= 1_000_000 -> "%.0f MB".format(bytes / 1_000_000.0)
    else -> "%.0f KB".format(bytes / 1_000.0)
}

@Composable
fun OfflineMapScreen() {
    var importing by rememberSaveable { mutableStateOf(false) }
    if (importing) {
        BackHandler { importing = false }
        PmtilesMapScreen()
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var regions by remember { mutableStateOf(emptyList<OfflineRegion>()) }
    var message by remember { mutableStateOf("Search for a place or move the map, name the area, then save it.") }
    var areaName by rememberSaveable { mutableStateOf("My offline area") }
    var placeQuery by rememberSaveable { mutableStateOf("") }
    var placeResults by remember { mutableStateOf(emptyList<PlaceResult>()) }
    var searching by remember { mutableStateOf(false) }
    var estimatedTiles by remember { mutableLongStateOf(0L) }
    var estimatedSize by remember { mutableLongStateOf(0L) }
    var overlays by remember { mutableStateOf(loadOverlays(context)) }
    var pendingDeleteRegion by remember { mutableStateOf<OfflineRegion?>(null) }
    var controlsExpanded by rememberSaveable { mutableStateOf(true) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        map?.let { showPosition(context, it, recenter = true) }
        if (!hasLocation(context)) message = "Location permission was not granted."
    }
    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context).apply {
            onCreate(null)
            getMapAsync { m ->
                m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(22.0, 79.0), 4.0))
                m.setStyle(STYLE) { style ->
                    map = m
                    applyOverlaysToStyle(style, overlays)
                    m.addOnCameraIdleListener {
                        val bounds = m.projection.visibleRegion.latLngBounds
                        val minZoom = m.cameraPosition.zoom.toInt().coerceIn(10, 15)
                        val count = estimateTiles(bounds, minZoom, 15)
                        estimatedTiles = count
                        estimatedSize = count * ESTIMATED_BYTES_PER_TILE
                    }
                    showPosition(context, m, recenter = false)
                }
            }
        }
    }
    LaunchedEffect(map, overlays) {
        map?.style?.let { applyOverlaysToStyle(it, overlays) }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(mapView, lifecycleOwner) {
        var started = false
        var resumed = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    if (!started) {
                        mapView.onStart()
                        started = true
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (!started) {
                        mapView.onStart()
                        started = true
                    }
                    if (!resumed) {
                        mapView.onResume()
                        resumed = true
                    }
                }
                Lifecycle.Event.ON_PAUSE -> {
                    if (resumed) {
                        mapView.onPause()
                        resumed = false
                    }
                }
                Lifecycle.Event.ON_STOP -> {
                    if (resumed) {
                        mapView.onPause()
                        resumed = false
                    }
                    if (started) {
                        mapView.onStop()
                        started = false
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (resumed) mapView.onPause()
            if (started) mapView.onStop()
            mapView.onDestroy()
        }
    }
    val manager = remember { MapLibre.getInstance(context); OfflineManager.getInstance(context) }
    val rateTracker = remember { TransferRateTracker() }

    fun refresh() = manager.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
        override fun onList(offlineRegions: Array<OfflineRegion>?) { regions = offlineRegions?.toList().orEmpty() }
        override fun onError(error: String) { message = "Could not list saved areas: $error" }
    })

    fun displayName(region: OfflineRegion): String = runCatching {
        JSONObject(String(region.metadata)).optString("name").takeIf(String::isNotBlank)
    }.getOrNull() ?: String(region.metadata).ifBlank { "Unnamed area" }

    fun start(region: OfflineRegion) {
        MapDownloadService.start(context)
        region.setObserver(object : OfflineRegion.OfflineRegionObserver {
            override fun onStatusChanged(status: OfflineRegionStatus) {
                val done = status.completedResourceCount
                val required = status.requiredResourceCount
                val size = prettyBytes(status.completedResourceSize)
                val name = displayName(region)
                message = if (status.isComplete) {
                    rateTracker.remove(name)
                    MapDownloadService.notifyCompleted(context, name, size)
                    region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                    refresh()
                    MapDownloadService.reconcile(context)
                    "Saved offline: $size."
                } else {
                    val now = android.os.SystemClock.elapsedRealtime()
                    val snap = rateTracker.record(
                        name,
                        done,
                        if (status.isRequiredResourceCountPrecise && required > 0L) required else null,
                        now
                    )
                    val rateText = if (snap.unitsPerSec > 0.0) formatResourceSpeed(snap.unitsPerSec) else ""
                    val etaText = if (status.isRequiredResourceCountPrecise && snap.etaSeconds != null) {
                        formatTransferEta(snap.etaSeconds)
                    } else ""
                    MapDownloadService.updateProgress(
                        context, name, done, required, size, status.isRequiredResourceCountPrecise, rateText, etaText
                    )
                    if (status.isRequiredResourceCountPrecise) {
                        buildString {
                            append("Downloading: $done of $required resources")
                            if (rateText.isNotBlank()) append(" • $rateText")
                            if (etaText.isNotBlank()) append(" • $etaText")
                            append(" • $size saved.")
                        }
                    } else {
                        buildString {
                            append("Downloading: $done resources so far (calculating total)")
                            if (rateText.isNotBlank()) append(" • $rateText")
                            append(" • $size saved.")
                        }
                    }
                }
            }
            override fun onError(error: OfflineRegionError) {
                region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                MapDownloadService.notifyFailed(context, displayName(region), error.message ?: "Check connection and retry.")
                message = "Download error: ${error.message}. Check connection and tap Resume / retry."
                refresh()
                MapDownloadService.reconcile(context)
            }
            override fun mapboxTileCountLimitExceeded(limit: Long) {
                region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                MapDownloadService.notifyFailed(context, displayName(region), "Area exceeds the tile limit ($limit). Save a smaller area.")
                message = "This area exceeds the map tile limit ($limit). Zoom in or save a smaller area."
                MapDownloadService.reconcile(context)
            }
        })
        region.setDownloadState(OfflineRegion.STATE_ACTIVE)
        message = "Download queued. It can continue while you use other apps; keep network access available."
    }

    fun save() {
        val m = map ?: return
        val cameraZoom = m.cameraPosition.zoom
        if (cameraZoom < 10.0) {
            message = "Zoom in to at least city level before saving."
            return
        }
        val zoom = cameraZoom.toInt().coerceIn(10, 15)
        val bounds = m.projection.visibleRegion.latLngBounds
        val count = estimateTiles(bounds, zoom, 15)
        estimatedTiles = count
        estimatedSize = count * ESTIMATED_BYTES_PER_TILE
        if (count > MAX_REGION_TILES) {
            message = "Estimated $count tiles. This exceeds the safe limit; zoom in or reduce the visible area."
            return
        }
        val cleanName = areaName.trim()
        if (cleanName.isBlank()) {
            message = "Enter a name for this offline area."
            return
        }
        val existing = regions.firstOrNull { runCatching { JSONObject(String(it.metadata)).optString("name") == cleanName }.getOrDefault(false) }
        if (existing != null) {
            message = "An area named '$cleanName' already exists. Rename it or delete the old copy first."
            return
        }
        val definition = OfflineTilePyramidRegionDefinition(STYLE, bounds, zoom.toDouble(), 15.0, context.resources.displayMetrics.density)
        val target = m.cameraPosition.target ?: return
        val metadata = JSONObject()
            .put("name", cleanName)
            .put("latitude", target.latitude)
            .put("longitude", target.longitude)
            .put("minZoom", zoom)
            .put("maxZoom", 15)
            .toString()
            .toByteArray(Charsets.UTF_8)
        message = "Creating '$cleanName'…"
        manager.createOfflineRegion(definition, metadata, object : OfflineManager.CreateOfflineRegionCallback {
            override fun onCreate(offlineRegion: OfflineRegion) {
                refresh()
                start(offlineRegion)
            }
            override fun onError(error: String) {
                message = "Could not create area: $error"
                MapDownloadService.reconcile(context)
            }
        })
    }

    LaunchedEffect(Unit) { refresh() }


    pendingDeleteRegion?.let { region ->
        val regionName = displayName(region)
        AlertDialog(
            onDismissRequest = { pendingDeleteRegion = null },
            title = { Text("Delete offline map area?") },
            text = { Text("Remove \"$regionName\" from this device? Plans referencing it will keep the reference marked as missing.") },
            confirmButton = {
                TextButton(onClick = {
                    region.setObserver(null)
                    region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                    MapDownloadService.reconcile(context)
                    region.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
                        override fun onDelete() {
                            refresh()
                            message = "Deleted $regionName."
                        }
                        override fun onError(error: String) {
                            message = "Could not delete area: $error"
                        }
                    })
                    pendingDeleteRegion = null
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteRegion = null }) { Text("Cancel") }
            }
        )
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = placeQuery,
            onValueChange = { placeQuery = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Find a place") },
            trailingIcon = {
                TextButton(enabled = !searching && placeQuery.isNotBlank(), onClick = {
                    searching = true
                    placeResults = emptyList()
                    scope.launch {
                        try {
                            placeResults = withContext(Dispatchers.IO) { findPlaces(placeQuery.trim()) }
                            message = if (placeResults.isEmpty()) "No places found. Try a nearby town or landmark."
                                else "Choose a result to move the map."
                        } catch (error: Exception) {
                            message = "Place search failed: ${error.message ?: "check your connection"}"
                        } finally {
                            searching = false
                        }
                    }
                }) { Text(if (searching) "…" else "Search") }
            }
        )
        if (searching) LinearProgressIndicator(Modifier.fillMaxWidth())
        placeResults.take(3).forEach { place ->
            TextButton(
                onClick = {
                    map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(place.latitude, place.longitude), 13.0))
                    areaName = place.name.substringBefore(",").take(60)
                    placeResults = emptyList()
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text(place.name, maxLines = 1) }
        }
        AndroidView(
            modifier = Modifier.fillMaxWidth().weight(1f).heightIn(min = 180.dp),
            factory = { mapView }
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (map == null) "Loading map…"
                else "~$estimatedTiles tiles • ${prettyBytes(estimatedSize)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    if (hasLocation(context)) {
                        map?.let { showPosition(context, it, recenter = true) }
                    } else {
                        permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    }
                }) { Text("Recenter") }
                TextButton(onClick = { controlsExpanded = !controlsExpanded }) {
                    Text(if (controlsExpanded) "Hide ▾" else "Controls ▴")
                }
            }
        }
        AnimatedVisibility(visible = controlsExpanded) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = areaName,
                    onValueChange = { areaName = it.take(60) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Offline area name") }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { save() }, enabled = map != null && !searching) {
                        Text("Download area")
                    }
                    TextButton(onClick = { importing = true }) { Text("PMTiles") }
                }
                StatusBanner(
                    message,
                    isError = message.startsWith("Could not") || message.startsWith("Download error") ||
                        message.startsWith("Place search failed") || message.startsWith("This area exceeds") ||
                        message.startsWith("Estimated")
                )
                SectionHeader("Saved areas")
                if (regions.isEmpty()) {
                    Text("No saved areas yet. Search for a place, frame the map, name it, then download it.", style = MaterialTheme.typography.bodySmall)
                } else {
                    regions.forEach { region ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(displayName(region), style = MaterialTheme.typography.titleSmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    TextButton(onClick = {
                                        region.definition.bounds?.let { bounds ->
                                            map?.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, 24))
                                        }
                                    }) { Text("Show") }
                                    TextButton(onClick = { start(region) }) { Text("Resume / retry") }
                                    TextButton(onClick = { pendingDeleteRegion = region }) { Text("Delete") }
                                }
                            }
                        }
                    }
                }
                OverlayManagerSection(overlays = overlays, onOverlaysChanged = { overlays = it })
                Text(
                    "Place search uses OpenStreetMap Nominatim while online. Map tiles © OpenStreetMap contributors; tiles by OpenFreeMap.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
