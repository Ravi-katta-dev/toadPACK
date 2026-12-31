package com.dukeoftoad.toadpack

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.location.Location
import android.location.LocationManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.view.Surface
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private val fields = listOf("Name", "Blood group", "Allergies", "Medicines", "Emergency contact")

@Composable
fun ToolsScreen() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("medical", Context.MODE_PRIVATE) }
    val values = remember {
        mutableStateMapOf<String, String>().apply {
            fields.forEach { put(it, prefs.getString(it, "").orEmpty()) }
        }
    }
    var sos by remember { mutableStateOf(false) }
    var sosStatus by remember { mutableStateOf("") }
    var previousSos by remember { mutableStateOf(false) }
    var confirmClearMedical by remember { mutableStateOf(false) }
    if (confirmClearMedical) {
        AlertDialog(
            onDismissRequest = { confirmClearMedical = false },
            title = { Text("Clear medical card?") },
            text = { Text("This permanently deletes all saved medical card details from this device.") },
            confirmButton = {
                TextButton(onClick = {
                    prefs.edit().clear().apply()
                    fields.forEach { values[it] = "" }
                    confirmClearMedical = false
                }) { Text("Clear", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearMedical = false }) { Text("Cancel") }
            }
        )
    }
    Sos(sos) { sos = false; sosStatus = "The torch is unavailable. Check that your device has a working flash." }
    LaunchedEffect(sos) {
        if (sos || previousSos) notifySosState(context, sos)
        previousSos = sos
    }
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenHeader("Tools", "Quick field tools for orientation, signaling, and responder information.")
        if (sosStatus.isNotBlank()) StatusBanner(sosStatus, isError = true)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Quick SOS", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("Flash an SOS pattern using the phone torch. Keep the app open while it runs.")
                Button(onClick = { sos = !sos }, modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = if (sos) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                ) { Text(if (sos) "Stop SOS signal" else "Start SOS signal") }
            }
        }
        SectionHeader("Compass", "Use the heading as a guide; nearby metal and calibration affect accuracy.")
        Compass()
        SectionHeader("Medical card", "A quick-read summary for responders, stored only on this device.")
        Text("A quick-read summary for responders. Add only information you want visible on this device.")
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(values["Name"].orEmpty().ifBlank { "Medical information" }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                val blood = values["Blood group"].orEmpty()
                if (blood.isNotBlank()) Text("BLOOD GROUP  $blood", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                fields.filter { it != "Name" && it != "Blood group" }.forEach { field ->
                    val value = values[field].orEmpty()
                    if (value.isNotBlank()) {
                        HorizontalDivider()
                        Text(field.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Text(value, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                if (values.values.all { it.isBlank() }) Text("No details added yet. Fill in the fields below.")
            }
        }
        fields.forEach { field ->
            OutlinedTextField(value = values[field].orEmpty(), onValueChange = {
                values[field] = it
                prefs.edit().putString(field, it).apply()
            }, modifier = Modifier.fillMaxWidth(), label = { Text(field) },
                singleLine = field == "Name" || field == "Blood group" || field == "Emergency contact",
                minLines = if (field == "Allergies" || field == "Medicines") 2 else 1)
        }
        if (values.values.any { it.isNotBlank() }) {
            TextButton(onClick = { confirmClearMedical = true }) {
                Text("Clear medical card", color = MaterialTheme.colorScheme.error)
            }
        }
        Text("Stored locally on this device. The medical card is not automatically shared or sent to emergency services.", style = MaterialTheme.typography.bodySmall)
        HorizontalDivider()
        FieldNotesSection()
    }
}

@Composable
private fun Compass() {
    val context = LocalContext.current
    val sensorManager = remember { context.getSystemService(SensorManager::class.java) }
    val locationManager = remember { context.getSystemService(LocationManager::class.java) }
    val sensor = remember { sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) }
    var magneticHeading by remember { mutableStateOf<Int?>(null) }
    var declination by remember { mutableStateOf<Float?>(null) }
    var locationStatus by remember { mutableStateOf("Allow location to correct magnetic north to true north.") }

    fun updateDeclination() {
        val granted = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            locationStatus = "Location permission is needed for true-north correction."
            return
        }
        try {
            val location: Location? = locationManager.getProviders(true).asSequence()
                .mapNotNull { provider -> locationManager.getLastKnownLocation(provider) }
                .maxByOrNull { it.time }
            if (location == null) {
                locationStatus = "No recent location fix. Showing magnetic north until a fix is available."
                declination = null
                return
            }
            declination = GeomagneticField(location.latitude.toFloat(), location.longitude.toFloat(),
                location.altitude.toFloat(), System.currentTimeMillis()).declination
            locationStatus = "True-north correction uses the device's last known location."
        } catch (_: SecurityException) {
            locationStatus = "Location unavailable. Showing magnetic north."
            declination = null
        }
    }

    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { updateDeclination() }
    LaunchedEffect(Unit) { updateDeclination() }
    if (sensor == null) {
        Text("This phone has no compass sensor.")
        return
    }
    DisposableEffect(sensor) {
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val matrix = FloatArray(9)
                val remapped = FloatArray(9)
                SensorManager.getRotationMatrixFromVector(matrix, event.values)
                val rotation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    context.display?.rotation ?: Surface.ROTATION_0
                } else {
                    @Suppress("DEPRECATION")
                    (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation
                }
                val axes = when (rotation) {
                    Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                    Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                    Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
                    else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
                }
                SensorManager.remapCoordinateSystem(matrix, axes.first, axes.second, remapped)
                val angles = SensorManager.getOrientation(remapped, FloatArray(3))
                magneticHeading = (Math.toDegrees(angles[0].toDouble()).roundToInt() + 360) % 360
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        sensorManager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onDispose { sensorManager.unregisterListener(listener) }
    }
    val trueHeading = magneticHeading?.let { heading -> declination?.let { ((heading + it.roundToInt()) % 360 + 360) % 360 } }
    val heading = trueHeading ?: magneticHeading
    val direction = heading?.let { listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[(it + 22) / 45 % 8] }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                heading?.let { "$it° ${direction.orEmpty()}" } ?: "Reading…",
                style = MaterialTheme.typography.displayMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics {
                    contentDescription = heading?.let { "Compass heading $it degrees $direction, ${if (trueHeading != null) "true north" else "magnetic north"}" } ?: "Reading compass heading"
                }
            )
            Text(if (trueHeading != null) "TRUE NORTH" else "MAGNETIC NORTH", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text("Hold the phone flat and away from metal. Calibration and nearby magnetic objects can affect accuracy.")
            StatusBanner(locationStatus, isError = locationStatus.contains("permission", true) || locationStatus.contains("unavailable", true))
            if (declination == null) {
                OutlinedButton(onClick = { locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }) {
                    Text("Enable true-north correction")
                }
            } else {
                TextButton(onClick = { updateDeclination() }) { Text("Refresh location correction") }
            }
        }
    }
}
