package com.dukeoftoad.toadpack

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.offline.*

private const val STYLE = "https://tiles.openfreemap.org/styles/liberty"

private fun hasLocation(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

@SuppressLint("MissingPermission")
private fun showPosition(context: Context, map: MapLibreMap) {
    val style = map.style ?: return
    if (!hasLocation(context)) return
    map.locationComponent.activateLocationComponent(
        LocationComponentActivationOptions.builder(context, style).build()
    )
    map.locationComponent.isLocationComponentEnabled = true
    map.locationComponent.cameraMode = CameraMode.TRACKING
    val manager = context.getSystemService(LocationManager::class.java)
    manager.getProviders(true).firstNotNullOfOrNull { manager.getLastKnownLocation(it) }?.let {
        map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(it.latitude, it.longitude), 12.0))
    }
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
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var regions by remember { mutableStateOf(emptyList<OfflineRegion>()) }
    var message by remember { mutableStateOf("Zoom in to your area, then save it.") }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        map?.let { showPosition(context, it) }
        if (!hasLocation(context)) message = "Location permission was not granted."
    }
    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context).apply {
            onCreate(null)
            getMapAsync { m ->
                m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(22.0, 79.0), 4.0))
                m.setStyle(STYLE) {
                    map = m
                    showPosition(context, m)
                }
            }
        }
    }
    DisposableEffect(mapView) {
        mapView.onStart()
        mapView.onResume()
        onDispose {
            mapView.onPause()
            mapView.onStop()
            mapView.onDestroy()
        }
    }
    val manager = remember { MapLibre.getInstance(context); OfflineManager.getInstance(context) }

    fun refresh() = manager.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
        override fun onList(offlineRegions: Array<OfflineRegion>?) {
            regions = offlineRegions?.toList().orEmpty()
        }

        override fun onError(error: String) {
            message = error
        }
    })

    fun start(region: OfflineRegion) {
        region.setObserver(object : OfflineRegion.OfflineRegionObserver {
            override fun onStatusChanged(status: OfflineRegionStatus) {
                val mb = status.completedResourceSize / 1_000_000
                if (status.isComplete) {
                    message = "Saved for offline use ($mb MB)."
                    region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                } else {
                    message = "Saving… ${status.completedResourceCount} of ${status.requiredResourceCount} files, $mb MB. Keep the app open."
                }
            }

            override fun onError(error: OfflineRegionError) {
                message = "Download problem: ${error.message}"
            }

            override fun mapboxTileCountLimitExceeded(limit: Long) {
                message = "Area too large. Delete a region or zoom in."
            }
        })
        region.setDownloadState(OfflineRegion.STATE_ACTIVE)
    }

    fun save() {
        val m = map ?: return
        val zoom = m.cameraPosition.zoom
        if (zoom < 10) {
            message = "Zoom in further first (to about city level)."
            return
        }
        val definition = OfflineTilePyramidRegionDefinition(
            STYLE, m.projection.visibleRegion.latLngBounds, zoom, 15.0,
            context.resources.displayMetrics.density
        )
        val target = m.cameraPosition.target ?: return
        val name = "Area %.3f, %.3f".format(target.latitude, target.longitude)
        message = "Starting download…"
        manager.createOfflineRegion(definition, name.toByteArray(), object : OfflineManager.CreateOfflineRegionCallback {
            override fun onCreate(offlineRegion: OfflineRegion) {
                start(offlineRegion)
                refresh()
            }

            override fun onError(error: String) {
                message = error
            }
        })
    }

    LaunchedEffect(Unit) { refresh() }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AndroidView(modifier = Modifier.fillMaxWidth().weight(1f), factory = { mapView })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ save() }, enabled = map != null) { Text("Save this area") }
            OutlinedButton({
                permission.launch(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                )
            }) { Text("My location") }
        }
        Text(message)
        TextButton({ importing = true }) { Text("Use an imported PMTiles file") }
        Column(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState())) {
            regions.forEach { region ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(String(region.metadata), Modifier.weight(1f))
                    TextButton({
                        region.definition.bounds?.let { map?.moveCamera(CameraUpdateFactory.newLatLngBounds(it, 0)) }
                    }) { Text("Show") }
                    TextButton({ start(region) }) { Text("Resume") }
                    TextButton({
                        region.setObserver(null)
                        region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                        region.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
                            override fun onDelete() { refresh() }
                            override fun onError(error: String) { message = error }
                        })
                    }) { Text("Delete") }
                }
            }
        }
        Text("Map data © OpenStreetMap contributors, tiles by OpenFreeMap")
    }
}
