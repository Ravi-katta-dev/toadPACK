package com.dukeoftoad.toadpack

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

internal data class FieldNote(
    val id: String,
    val text: String,
    val createdAtMillis: Long,
    val latitude: Double? = null,
    val longitude: Double? = null
)

internal fun createFieldNote(
    text: String,
    includeLocation: Boolean,
    latitude: Double?,
    longitude: Double?,
    nowMillis: Long = System.currentTimeMillis(),
    id: String = UUID.randomUUID().toString()
): FieldNote? {
    val clean = text.trim()
    if (clean.isEmpty()) return null
    val validCoords = includeLocation && latitude != null && longitude != null &&
        isValidOverlayCoord(latitude, longitude)
    return FieldNote(
        id = id,
        text = clean.take(2_000),
        createdAtMillis = nowMillis,
        latitude = if (validCoords) latitude else null,
        longitude = if (validCoords) longitude else null
    )
}

internal fun formatNoteTimestamp(millis: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(millis))

private fun fieldNotesFile(context: Context): File = File(context.filesDir, "field_notes.json")

private fun loadFieldNotes(context: Context): List<FieldNote> {
    val file = fieldNotesFile(context)
    if (!file.isFile) return emptyList()
    return runCatching {
        val arr = JSONArray(file.readText(Charsets.UTF_8))
        List(arr.length()) { i ->
            val obj = arr.getJSONObject(i)
            val lat = if (obj.has("latitude") && !obj.isNull("latitude")) obj.optDouble("latitude") else null
            val lon = if (obj.has("longitude") && !obj.isNull("longitude")) obj.optDouble("longitude") else null
            FieldNote(
                id = obj.getString("id"),
                text = obj.optString("text"),
                createdAtMillis = obj.optLong("createdAtMillis", 0L),
                latitude = lat?.takeIf { it.isFinite() },
                longitude = lon?.takeIf { it.isFinite() }
            )
        }
    }.getOrDefault(emptyList())
}

private fun saveFieldNotes(context: Context, notes: List<FieldNote>) {
    val arr = JSONArray()
    notes.forEach { n ->
        val obj = JSONObject()
            .put("id", n.id)
            .put("text", n.text)
            .put("createdAtMillis", n.createdAtMillis)
        if (n.latitude != null && n.longitude != null) {
            obj.put("latitude", n.latitude).put("longitude", n.longitude)
        }
        arr.put(obj)
    }
    val tmp = File(context.filesDir, "field_notes.json.part")
    tmp.writeText(arr.toString(), Charsets.UTF_8)
    Files.move(tmp.toPath(), fieldNotesFile(context).toPath(), StandardCopyOption.REPLACE_EXISTING)
}

@SuppressLint("MissingPermission")
private fun lastKnownCoordinates(context: Context): Pair<Double, Double>? {
    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    if (!granted) return null
    return runCatching {
        val manager = context.getSystemService(LocationManager::class.java)
        manager.getProviders(true)
            .mapNotNull { manager.getLastKnownLocation(it) }
            .maxByOrNull { it.time }
            ?.let { it.latitude to it.longitude }
    }.getOrNull()
}

@Composable
internal fun FieldNotesSection() {
    val context = LocalContext.current
    var notes by remember { mutableStateOf(loadFieldNotes(context)) }
    var draft by remember { mutableStateOf("") }
    var attachLocation by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var confirmClearAll by remember { mutableStateOf(false) }

    fun persist(updated: List<FieldNote>) {
        notes = updated
        saveFieldNotes(context, updated)
    }

    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            title = { Text("Delete all field notes?") },
            text = { Text("This permanently removes all ${notes.size} saved field notes from this device.") },
            confirmButton = {
                TextButton(onClick = {
                    persist(emptyList())
                    status = "All field notes deleted."
                    confirmClearAll = false
                }) { Text("Delete all", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearAll = false }) { Text("Cancel") }
            }
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(
            "Field notes",
            "Optional timestamped notes stored strictly on this device. Location is attached only when enabled."
        )
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it.take(2_000) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("New field note") },
            minLines = 2
        )
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text("Attach last known coordinates", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Off by default. Uses your device's last known fix if permission is granted.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = attachLocation,
                onCheckedChange = { attachLocation = it },
                modifier = Modifier.semantics {
                    contentDescription = "Attach last known coordinates to new field note"
                }
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = draft.isNotBlank(),
                onClick = {
                    val coords = if (attachLocation) lastKnownCoordinates(context) else null
                    val note = createFieldNote(draft, attachLocation, coords?.first, coords?.second)
                    if (note != null) {
                        persist(listOf(note) + notes)
                        draft = ""
                        status = if (attachLocation && coords == null) {
                            "Note saved without coordinates (no location fix or permission)."
                        } else {
                            "Note saved locally."
                        }
                    }
                }
            ) { Text("Save note") }
            if (notes.isNotEmpty()) {
                TextButton(onClick = { confirmClearAll = true }) { Text("Clear all") }
            }
        }
        if (status.isNotBlank()) StatusBanner(status)
        if (notes.isEmpty()) {
            Text(
                "No field notes yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            notes.forEach { note ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            formatNoteTimestamp(note.createdAtMillis),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(note.text, style = MaterialTheme.typography.bodyMedium)
                        if (note.latitude != null && note.longitude != null) {
                            Text(
                                "Coordinates: ${"%.5f".format(note.latitude)}, ${"%.5f".format(note.longitude)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { persist(notes.filterNot { it.id == note.id }) }) {
                                Text("Delete")
                            }
                        }
                    }
                }
            }
        }
    }
}
