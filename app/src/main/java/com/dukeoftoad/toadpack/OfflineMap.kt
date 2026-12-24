package com.dukeoftoad.toadpack

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapView

@SuppressLint("MissingPermission")
@Composable
fun OfflineMapScreen() {
    val context = LocalContext.current
    val hasLocation = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED
    var position by remember { mutableStateOf<Location?>(null) }

    DisposableEffect(hasLocation) {
        val manager = context.getSystemService(LocationManager::class.java)
        val listener = LocationListener { position = it }
        if (hasLocation) {
            manager.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER)?.let { position = it }
            runCatching {
                manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2_000L, 5f, listener)
            }
        }
        onDispose { manager.removeUpdates(listener) }
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Offline map")
        Text(if (hasLocation) "GPS is available. Open your downloaded PMTiles region with a compatible regional style." else "GPS permission is not granted.")
        AndroidView(
            modifier = Modifier.fillMaxWidth().height(420.dp),
            factory = { viewContext ->
                MapLibre.getInstance(viewContext)
                MapView(viewContext).apply {
                    onCreate(null)
                    getMapAsync { map ->
                        map.setStyle("asset://map-style.json")
                        position?.let {
                            map.cameraPosition = CameraPosition.Builder()
                                .target(LatLng(it.latitude, it.longitude))
                                .zoom(12.0)
                                .build()
                        }
                    }
                }
            },
            update = { mapView ->
                position?.let { location ->
                    mapView.getMapAsync { map ->
                        map.cameraPosition = CameraPosition.Builder()
                            .target(LatLng(location.latitude, location.longitude))
                            .zoom(12.0)
                            .build()
                    }
                }
            },
            onRelease = { it.onDestroy() }
        )
        Text("Downloaded PMTiles regions are stored outside the APK and remain unrendered until a regional style is selected.")
    }
}
