package com.dukeoftoad.toadpack

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.Point
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption

private const val LOCATION_SOURCE_ID = "toadpack-location"
private const val LOCATION_LAYER_ID = "toadpack-location-dot"
private const val PMTILES_HEADER_SIZE = 127

internal fun rasterPmtilesStyle(tileFile: File): String {
    val source = JSONObject()
        .put("type", "raster")
        .put("tiles", JSONArray().put("pmtiles://${Uri.fromFile(tileFile)}"))
        .put("tileSize", 256)
    val sources = JSONObject().put("region", source)
    val background = JSONObject()
        .put("id", "background")
        .put("type", "background")
        .put("paint", JSONObject().put("background-color", "#1C1B18"))
    val raster = JSONObject()
        .put("id", "region")
        .put("type", "raster")
        .put("source", "region")
    return JSONObject()
        .put("version", 8)
        .put("name", "toadPACK Offline Region")
        .put("sources", sources)
        .put("layers", JSONArray().put(background).put(raster))
        .toString()
}

internal fun hasPmtilesMagic(header: ByteArray): Boolean =
    header.size >= 7 && header.copyOfRange(0, 7).contentEquals("PMTiles".toByteArray())

internal data class PmtilesCenter(val longitude: Double, val latitude: Double, val zoom: Double)

internal fun pmtilesCenter(header: ByteArray): PmtilesCenter? {
    if (!hasPmtilesMagic(header) || header.size < PMTILES_HEADER_SIZE || header[7].toInt() != 3) return null
    val buffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
    val zoom = (header[118].toInt() and 0xff).toDouble()
    val longitude = buffer.getInt(119) / 10_000_000.0
    val latitude = buffer.getInt(123) / 10_000_000.0
    if (longitude !in -180.0..180.0 || latitude !in -90.0..90.0 || zoom > 30.0) return null
    return PmtilesCenter(longitude, latitude, zoom)
}

private fun readPmtilesHeader(file: File): ByteArray? {
    val header = ByteArray(PMTILES_HEADER_SIZE)
    file.inputStream().use { input ->
        var offset = 0
        while (offset < header.size) {
            val count = input.read(header, offset, header.size - offset)
            if (count < 0) return null
            offset += count
        }
    }
    return header
}

@SuppressLint("MissingPermission")
@Composable
internal fun PmtilesMapScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mapDirectory = remember { File(context.filesDir, "maps").apply { mkdirs() } }
    var tilePath by rememberSaveable { mutableStateOf(File(mapDirectory, "region.pmtiles").takeIf(File::exists)?.absolutePath) }
    var tileCenter by remember {
        mutableStateOf(tilePath?.let { path -> readPmtilesHeader(File(path))?.let(::pmtilesCenter) })
    }
    var position by remember { mutableStateOf<Location?>(null) }
    var mapStyleReady by remember { mutableStateOf(false) }
    var activeMap by remember { mutableStateOf<MapLibreMap?>(null) }
    var status by remember { mutableStateOf("") }
    var overlays by remember { mutableStateOf(loadOverlays(context)) }
    var controlsExpanded by rememberSaveable { mutableStateOf(true) }
    var hasLocationPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val scope = rememberCoroutineScope()
    val locationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasLocationPermission = granted
        status = if (granted) "" else "Location permission denied; choose a map location manually."
    }
    val pmtilesPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                status = "Importing offline raster region…"
                try {
                    val (imported, center) = withContext(Dispatchers.IO) {
                        val temporary = File(mapDirectory, "region.pmtiles.part")
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            temporary.outputStream().buffered().use(input::copyTo)
                        } ?: error("Unable to read the selected file")
                        val header = temporary.inputStream().use { input ->
                            DataInputStream(input).use { data ->
                                ByteArray(PMTILES_HEADER_SIZE).also(data::readFully)
                            }
                        }
                        val center = pmtilesCenter(header)
                        require(center != null) {
                            "The selected file is not a supported PMTiles v3 archive"
                        }
                        Files.move(
                            temporary.toPath(),
                            File(mapDirectory, "region.pmtiles").toPath(),
                            StandardCopyOption.REPLACE_EXISTING
                        )
                        File(mapDirectory, "region.pmtiles") to center
                    }
                    tileCenter = center
                    tilePath = imported.absolutePath
                    status = "Offline region imported (${imported.length() / 1_000_000} MB)."
                } catch (error: Exception) {
                    val temporary = File(mapDirectory, "region.pmtiles.part")
                    val cleanupFailed = temporary.exists() && !temporary.delete()
                    status = "Could not import region: ${error.message}" +
                        if (cleanupFailed) " Temporary file cleanup failed." else ""
                }
            }
        }
    }

    DisposableEffect(hasLocationPermission) {
        val manager = context.getSystemService(LocationManager::class.java)
        val listener = LocationListener { location -> position = location }
        if (hasLocationPermission) {
            try {
                manager.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER)?.let { position = it }
                manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2_000L, 5f, listener)
            } catch (error: SecurityException) {
                status = "Location permission is needed for GPS."
            } catch (error: IllegalArgumentException) {
                status = "GPS is unavailable on this device."
            }
        }
        onDispose { manager.removeUpdates(listener) }
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        androidx.compose.foundation.layout.Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            androidx.compose.material3.TextButton(onClick = { controlsExpanded = !controlsExpanded }) {
                Text(if (controlsExpanded) "Hide controls ▴" else "Show controls ▾")
            }
            OutlinedButton(
                enabled = position != null && mapStyleReady,
                onClick = {
                    position?.let { location ->
                        activeMap?.animateCamera(
                            org.maplibre.android.camera.CameraUpdateFactory.newLatLngZoom(
                                LatLng(location.latitude, location.longitude), 11.0
                            )
                        )
                    }
                }
            ) { Text("Center") }
        }
        AnimatedVisibility(visible = controlsExpanded) {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Button(onClick = { pmtilesPicker.launch(arrayOf("application/octet-stream", "*/*")) }) {
                    Text(if (tilePath == null) "Import raster PMTiles region" else "Replace offline region")
                }
                if (!hasLocationPermission) {
                    OutlinedButton(onClick = { locationPermission.launch(Manifest.permission.ACCESS_FINE_LOCATION) }) {
                        Text("Enable GPS location")
                    }
                } else {
                    Text(position?.let { "GPS ${"%.5f".format(it.latitude)}, ${"%.5f".format(it.longitude)}" } ?: "Waiting for GPS…")
                }
                if (tilePath == null) Text("Import an offline raster .pmtiles file to render an area.")
                status.takeIf(String::isNotBlank)?.let { Text(it) }
                OverlayManagerSection(overlays = overlays, onOverlaysChanged = { overlays = it })
            }
        }

        val mapView = remember {
            MapLibre.getInstance(context)
            MapView(context).apply { onCreate(null) }
        }
        DisposableEffect(mapView, lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> mapView.onStart()
                    Lifecycle.Event.ON_RESUME -> mapView.onResume()
                    Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                    Lifecycle.Event.ON_STOP -> mapView.onStop()
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStart()
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onResume()
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                mapView.onPause()
                mapView.onStop()
                mapView.onDestroy()
            }
        }
        LaunchedEffect(mapView, tilePath, tileCenter) {
            mapStyleReady = false
            val file = tilePath?.let(::File)
            mapView.getMapAsync { map ->
                activeMap = map
                if (file != null && file.isFile) {
                    map.setStyle(Style.Builder().fromJson(rasterPmtilesStyle(file))) { style ->
                        val initial = position
                        val initialPoint = initial?.let { Point.fromLngLat(it.longitude, it.latitude) }
                            ?: tileCenter?.let { Point.fromLngLat(it.longitude, it.latitude) }
                            ?: Point.fromLngLat(0.0, 0.0)
                        style.addSource(GeoJsonSource(LOCATION_SOURCE_ID, Feature.fromGeometry(initialPoint)))
                        val locationLayer = CircleLayer(LOCATION_LAYER_ID, LOCATION_SOURCE_ID)
                        locationLayer.setProperties(
                            PropertyFactory.circleColor(android.graphics.Color.parseColor("#FFFF6A2B")),
                            PropertyFactory.circleRadius(7f),
                            PropertyFactory.circleStrokeColor(android.graphics.Color.WHITE),
                            PropertyFactory.circleStrokeWidth(2f)
                        )
                        style.addLayer(locationLayer)
                        applyOverlaysToStyle(style, overlays)
                        mapStyleReady = true
                        val initialTarget = initial?.let { LatLng(it.latitude, it.longitude) }
                            ?: tileCenter?.let { LatLng(it.latitude, it.longitude) }
                            ?: LatLng(0.0, 0.0)
                        map.cameraPosition = CameraPosition.Builder()
                            .target(initialTarget)
                            .zoom(if (initial != null) 11.0 else tileCenter?.zoom ?: 1.0)
                            .build()
                    }
                } else {
                    map.setStyle("asset://map-style.json") { style ->
                        applyOverlaysToStyle(style, overlays)
                        mapStyleReady = true
                    }
                }
            }
        }
        LaunchedEffect(activeMap, overlays, mapStyleReady) {
            if (mapStyleReady) {
                activeMap?.style?.let { applyOverlaysToStyle(it, overlays) }
            }
        }
        LaunchedEffect(mapView, position, mapStyleReady) {
            position?.takeIf { mapStyleReady }?.let { location ->
                mapView.getMapAsync { map ->
                    map.style?.getSourceAs<GeoJsonSource>(LOCATION_SOURCE_ID)?.setGeoJson(
                        Feature.fromGeometry(Point.fromLngLat(location.longitude, location.latitude))
                    )
                }
            }
        }
        AndroidView(
            modifier = Modifier.fillMaxWidth().weight(1f).heightIn(min = 170.dp),
            factory = { mapView },
            update = {},
            onRelease = {}
        )
    }
}
