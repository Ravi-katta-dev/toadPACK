package com.dukeoftoad.toadpack

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private val fields = listOf("Name", "Blood group", "Allergies", "Medicines", "Emergency contact")

@Composable
fun ToolsScreen() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("medical", Context.MODE_PRIVATE) }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Compass", style = MaterialTheme.typography.headlineSmall)
        Compass()
        Text("Medical card", style = MaterialTheme.typography.headlineSmall)
        fields.forEach { field ->
            var value by remember { mutableStateOf(prefs.getString(field, "").orEmpty()) }
            OutlinedTextField(value, {
                value = it
                prefs.edit().putString(field, it).apply()
            }, Modifier.fillMaxWidth(), label = { Text(field) })
        }
    }
}

@Composable
private fun Compass() {
    val context = LocalContext.current
    val manager = remember { context.getSystemService(SensorManager::class.java) }
    val sensor = remember { manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) }
    var heading by remember { mutableStateOf<Int?>(null) }
    if (sensor == null) {
        Text("This phone has no compass sensor.")
        return
    }
    DisposableEffect(sensor) {
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val matrix = FloatArray(9)
                SensorManager.getRotationMatrixFromVector(matrix, event.values)
                val angles = SensorManager.getOrientation(matrix, FloatArray(3))
                heading = (Math.toDegrees(angles[0].toDouble()).roundToInt() + 360) % 360
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onDispose { manager.unregisterListener(listener) }
    }
    val text = heading?.let { "$it° ${listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[(it + 22) / 45 % 8]}" }
    Text(text ?: "Reading…", style = MaterialTheme.typography.displayMedium)
    Text("Magnetic north. Hold the phone flat, away from metal.")
}
