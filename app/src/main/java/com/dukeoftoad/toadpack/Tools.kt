package com.dukeoftoad.toadpack

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.view.Surface
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val fields = listOf("Name", "Blood group", "Allergies", "Medicines", "Emergency contact")

internal fun shortestAngleDelta(fromDeg: Float, toDeg: Float): Float {
    var delta = (toDeg - fromDeg) % 360f
    if (delta > 180f) delta -= 360f
    if (delta < -180f) delta += 360f
    return delta
}

@Composable
fun ToolsScreen(
    sos: Boolean = false,
    sosStatus: String = "",
    onToggleSos: () -> Unit = {}
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("medical", Context.MODE_PRIVATE) }
    val values = remember {
        mutableStateMapOf<String, String>().apply {
            fields.forEach { put(it, prefs.getString(it, "").orEmpty()) }
        }
    }
    var toolsTab by rememberSaveable { mutableStateOf("compass") }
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

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TabRow(
            selectedTabIndex = when (toolsTab) { "medical" -> 1; "notes" -> 2; else -> 0 },
            containerColor = ToadPalette.Surface
        ) {
            Tab(selected = toolsTab == "compass", onClick = { toolsTab = "compass" }, text = { Text("Compass", maxLines = 1) })
            Tab(selected = toolsTab == "medical", onClick = { toolsTab = "medical" }, text = { Text("Medical", maxLines = 1) })
            Tab(selected = toolsTab == "notes", onClick = { toolsTab = "notes" }, text = { Text("Notes", maxLines = 1) })
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (toolsTab == "compass") {
                if (sosStatus.isNotBlank()) StatusBanner(sosStatus, isError = true)
                Compass()
                ToadCard {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Quick SOS torch", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text("Flashes Morse SOS across all tabs.", style = MaterialTheme.typography.labelSmall, color = ToadPalette.TextMuted)
                        }
                        Button(
                            onClick = onToggleSos,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (sos) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                            )
                        ) { Text(if (sos) "Stop SOS" else "Start SOS") }
                    }
                }
            }
            if (toolsTab == "medical") {
                ToadCard(containerColor = ToadPalette.SurfaceElevated) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(values["Name"].orEmpty().ifBlank { "Medical card" }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        ToadPillBadge("RESPONDER VIEW")
                    }
                    val blood = values["Blood group"].orEmpty()
                    if (blood.isNotBlank()) {
                        Text("BLOOD GROUP  $blood", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = ToadPalette.Accent)
                    }
                    fields.filter { it != "Name" && it != "Blood group" }.forEach { field ->
                        val value = values[field].orEmpty()
                        if (value.isNotBlank()) {
                            HorizontalDivider()
                            Text(field.uppercase(), style = MaterialTheme.typography.labelSmall, color = ToadPalette.Accent)
                            Text(value, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    if (values.values.all { it.isBlank() }) {
                        Text("No details added yet. Fill in the fields below.", style = MaterialTheme.typography.bodySmall, color = ToadPalette.TextMuted)
                    }
                }
                fields.forEach { field ->
                    OutlinedTextField(
                        value = values[field].orEmpty(),
                        onValueChange = {
                            values[field] = it
                            prefs.edit().putString(field, it).apply()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(field) },
                        singleLine = field == "Name" || field == "Blood group" || field == "Emergency contact",
                        minLines = if (field == "Allergies" || field == "Medicines") 2 else 1
                    )
                }
                if (values.values.any { it.isNotBlank() }) {
                    TextButton(onClick = { confirmClearMedical = true }) {
                        Text("Clear medical card", color = MaterialTheme.colorScheme.error)
                    }
                }
                Text(
                    "Stored locally on this device only. Never auto-shared with emergency services or other devices.",
                    style = MaterialTheme.typography.labelSmall,
                    color = ToadPalette.TextMuted
                )
            }
            if (toolsTab == "notes") {
                FieldNotesSection()
            }
        }
    }
}

@Composable
private fun CompassDial(headingDeg: Float, modifier: Modifier = Modifier) {
    var continuousHeading by remember { mutableFloatStateOf(headingDeg) }
    LaunchedEffect(headingDeg) {
        continuousHeading += shortestAngleDelta(continuousHeading, headingDeg)
    }
    val smoothHeading by animateFloatAsState(
        targetValue = continuousHeading,
        animationSpec = tween(durationMillis = 120),
        label = "compassDial"
    )
    Canvas(modifier.size(210.dp)) {
        val radius = size.minDimension / 2f - 8.dp.toPx()
        val center = Offset(size.width / 2f, size.height / 2f)

        drawCircle(color = ToadPalette.SurfaceElevated, radius = radius, center = center)
        drawCircle(color = ToadPalette.Border, radius = radius, center = center, style = Stroke(width = 2.dp.toPx()))

        // Fixed top lubber line
        drawLine(
            color = ToadPalette.Accent,
            start = Offset(center.x, center.y - radius - 6.dp.toPx()),
            end = Offset(center.x, center.y - radius + 12.dp.toPx()),
            strokeWidth = 3.dp.toPx(),
            cap = StrokeCap.Round
        )

        rotate(degrees = -smoothHeading, pivot = center) {
            for (deg in 0 until 360 step 10) {
                val isMajor = deg % 90 == 0
                val isMid = deg % 30 == 0
                val rad = (deg - 90) * PI / 180.0
                val inner = radius - when {
                    isMajor -> 16.dp.toPx()
                    isMid -> 11.dp.toPx()
                    else -> 6.dp.toPx()
                }
                val start = Offset(center.x + (cos(rad) * inner).toFloat(), center.y + (sin(rad) * inner).toFloat())
                val end = Offset(center.x + (cos(rad) * (radius - 2.dp.toPx())).toFloat(), center.y + (sin(rad) * (radius - 2.dp.toPx())).toFloat())
                drawLine(
                    color = if (deg == 0) ToadPalette.Accent else if (isMajor) ToadPalette.TextPrimary else ToadPalette.TextMuted.copy(alpha = 0.5f),
                    start = start,
                    end = end,
                    strokeWidth = if (isMajor) 2.6.dp.toPx() else 1.2.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }

            // North needle (orange)
            val northNeedle = Path().apply {
                moveTo(center.x, center.y - radius * 0.62f)
                lineTo(center.x - 8.dp.toPx(), center.y)
                lineTo(center.x + 8.dp.toPx(), center.y)
                close()
            }
            drawPath(northNeedle, color = ToadPalette.Accent)

            // South needle (muted)
            val southNeedle = Path().apply {
                moveTo(center.x, center.y + radius * 0.52f)
                lineTo(center.x - 7.dp.toPx(), center.y)
                lineTo(center.x + 7.dp.toPx(), center.y)
                close()
            }
            drawPath(southNeedle, color = Color(0xFF6B6558))
        }

        drawCircle(color = ToadPalette.TextPrimary, radius = 5.dp.toPx(), center = center)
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
            declination = GeomagneticField(
                location.latitude.toFloat(), location.longitude.toFloat(),
                location.altitude.toFloat(), System.currentTimeMillis()
            ).declination
            locationStatus = "True-north correction uses the device's last known location."
        } catch (_: SecurityException) {
            locationStatus = "Location unavailable. Showing magnetic north."
            declination = null
        }
    }

    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { updateDeclination() }
    LaunchedEffect(Unit) { updateDeclination() }
    if (sensor == null) {
        ToadCard { Text("This phone has no compass sensor.") }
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

    ToadCard {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CompassDial(headingDeg = (heading ?: 0).toFloat())
            Text(
                heading?.let { "$it° ${direction.orEmpty()}" } ?: "Reading…",
                style = MaterialTheme.typography.displayMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics {
                    contentDescription = heading?.let {
                        "Compass heading $it degrees $direction, ${if (trueHeading != null) "true north" else "magnetic north"}"
                    } ?: "Reading compass heading"
                }
            )
            ToadPillBadge(if (trueHeading != null) "TRUE NORTH" else "MAGNETIC NORTH")
            Text(
                "Hold phone flat and away from metal.",
                style = MaterialTheme.typography.labelSmall,
                color = ToadPalette.TextMuted
            )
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
