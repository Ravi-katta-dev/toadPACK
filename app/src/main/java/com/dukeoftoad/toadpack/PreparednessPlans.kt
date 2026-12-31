package com.dukeoftoad.toadpack

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

internal data class PlanContact(
    val name: String,
    val phone: String,
    val note: String = ""
)

internal data class PlanChecklistItem(
    val id: String,
    val label: String,
    val checked: Boolean = false
)

internal data class PreparednessPlan(
    val id: String,
    val name: String,
    val description: String = "",
    val guideIds: List<String> = emptyList(),
    val zimPackNames: List<String> = emptyList(),
    val mapRegionNames: List<String> = emptyList(),
    val overlayIds: List<String> = emptyList(),
    val contacts: List<PlanContact> = emptyList(),
    val checklist: List<PlanChecklistItem> = emptyList(),
    val updatedAtMillis: Long = System.currentTimeMillis()
)

internal data class PlanReadinessReport(
    val totalReferenced: Int,
    val readyCount: Int,
    val missingGuides: List<String>,
    val missingPacks: List<String>,
    val missingMaps: List<String>,
    val missingOverlays: List<String>,
    val completedChecklist: Int,
    val totalChecklist: Int,
    val storageBytes: Long
) {
    val fraction: Float
        get() = if (totalReferenced == 0) 1f else (readyCount.toFloat() / totalReferenced).coerceIn(0f, 1f)
    val hasMissingItems: Boolean
        get() = missingGuides.isNotEmpty() || missingPacks.isNotEmpty() ||
            missingMaps.isNotEmpty() || missingOverlays.isNotEmpty()
}

internal fun evaluatePlanReadiness(
    plan: PreparednessPlan,
    availableGuideIds: Set<String>,
    packSizesByName: Map<String, Long>,
    availableMapNames: Set<String>,
    overlaySizesById: Map<String, Long>
): PlanReadinessReport {
    val missingGuides = plan.guideIds.filterNot { it in availableGuideIds }
    val missingPacks = plan.zimPackNames.filterNot { it in packSizesByName }
    val missingMaps = plan.mapRegionNames.filterNot { it in availableMapNames }
    val missingOverlays = plan.overlayIds.filterNot { it in overlaySizesById }
    val totalReferenced = plan.guideIds.size + plan.zimPackNames.size + plan.mapRegionNames.size + plan.overlayIds.size
    val missingTotal = missingGuides.size + missingPacks.size + missingMaps.size + missingOverlays.size
    val packBytes = plan.zimPackNames.sumOf { packSizesByName[it] ?: 0L }
    val overlayBytes = plan.overlayIds.sumOf { overlaySizesById[it] ?: 0L }
    return PlanReadinessReport(
        totalReferenced = totalReferenced,
        readyCount = (totalReferenced - missingTotal).coerceAtLeast(0),
        missingGuides = missingGuides,
        missingPacks = missingPacks,
        missingMaps = missingMaps,
        missingOverlays = missingOverlays,
        completedChecklist = plan.checklist.count { it.checked },
        totalChecklist = plan.checklist.size,
        storageBytes = packBytes + overlayBytes
    )
}

internal fun togglePlanChecklistItem(plan: PreparednessPlan, itemId: String): PreparednessPlan =
    plan.copy(
        checklist = plan.checklist.map { if (it.id == itemId) it.copy(checked = !it.checked) else it },
        updatedAtMillis = System.currentTimeMillis()
    )

private fun plansFile(context: Context): File = File(context.filesDir, "preparedness_plans.json")

private fun loadPlans(context: Context): List<PreparednessPlan> {
    val file = plansFile(context)
    if (!file.isFile) return emptyList()
    return runCatching {
        val arr = JSONArray(file.readText(Charsets.UTF_8))
        List(arr.length()) { i ->
            val obj = arr.getJSONObject(i)
            val contactsArr = obj.optJSONArray("contacts") ?: JSONArray()
            val checklistArr = obj.optJSONArray("checklist") ?: JSONArray()
            PreparednessPlan(
                id = obj.getString("id"),
                name = obj.optString("name", "Untitled plan"),
                description = obj.optString("description"),
                guideIds = obj.optJSONArray("guideIds").toStringList(),
                zimPackNames = obj.optJSONArray("zimPackNames").toStringList(),
                mapRegionNames = obj.optJSONArray("mapRegionNames").toStringList(),
                overlayIds = obj.optJSONArray("overlayIds").toStringList(),
                contacts = List(contactsArr.length()) { c ->
                    val co = contactsArr.getJSONObject(c)
                    PlanContact(co.optString("name"), co.optString("phone"), co.optString("note"))
                },
                checklist = List(checklistArr.length()) { c ->
                    val ch = checklistArr.getJSONObject(c)
                    PlanChecklistItem(
                        id = ch.optString("id", UUID.randomUUID().toString()),
                        label = ch.optString("label"),
                        checked = ch.optBoolean("checked", false)
                    )
                },
                updatedAtMillis = obj.optLong("updatedAtMillis", 0L)
            )
        }
    }.getOrDefault(emptyList())
}

private fun savePlans(context: Context, plans: List<PreparednessPlan>) {
    val arr = JSONArray()
    plans.forEach { plan ->
        val obj = JSONObject()
            .put("id", plan.id)
            .put("name", plan.name)
            .put("description", plan.description)
            .put("guideIds", JSONArray(plan.guideIds))
            .put("zimPackNames", JSONArray(plan.zimPackNames))
            .put("mapRegionNames", JSONArray(plan.mapRegionNames))
            .put("overlayIds", JSONArray(plan.overlayIds))
            .put("contacts", JSONArray().apply {
                plan.contacts.forEach { c ->
                    put(JSONObject().put("name", c.name).put("phone", c.phone).put("note", c.note))
                }
            })
            .put("checklist", JSONArray().apply {
                plan.checklist.forEach { item ->
                    put(JSONObject().put("id", item.id).put("label", item.label).put("checked", item.checked))
                }
            })
            .put("updatedAtMillis", plan.updatedAtMillis)
        arr.put(obj)
    }
    val target = plansFile(context)
    val tmp = File(context.filesDir, "preparedness_plans.json.part")
    tmp.writeText(arr.toString(), Charsets.UTF_8)
    Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
}

private fun JSONArray?.toStringList(): List<String> {
    if (this == null) return emptyList()
    return List(length()) { optString(it) }.filter(String::isNotBlank)
}

private fun formatPlanBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1_000_000_000.0)
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
    bytes > 0 -> "%.0f KB".format(bytes / 1_000.0)
    else -> "0 KB"
}

@Composable
internal fun PreparednessPlansScreen(
    guides: List<Guide>,
    onOpenGuide: (String) -> Unit = {}
) {
    val context = LocalContext.current
    var plans by remember { mutableStateOf(loadPlans(context)) }
    var editingPlan by remember { mutableStateOf<PreparednessPlan?>(null) }
    var deleteTarget by remember { mutableStateOf<PreparednessPlan?>(null) }
    var availableMaps by remember { mutableStateOf<Set<String>>(emptySet()) }
    val overlays = remember { loadOverlays(context) }
    val overlaySizes = remember(overlays) {
        overlays.associate { overlay ->
            val file = File(File(context.filesDir, "overlays"), "${overlay.id}.geojson")
            overlay.id to if (file.isFile) file.length() else 0L
        }
    }
    val packSizes = remember {
        context.getExternalFilesDir(null)?.listFiles().orEmpty()
            .filter { it.isFile && it.name.endsWith(".zim", ignoreCase = true) }
            .associate { it.name to it.length() }
    }
    val guideIds = remember(guides) { guides.mapNotNull { it.id.takeIf(String::isNotBlank) }.toSet() }
    val guideTitles = remember(guides) { guides.associate { it.id to it.title } }
    val overlayNames = remember(overlays) { overlays.associate { it.id to it.name } }

    LaunchedEffect(Unit) {
        runCatching {
            MapLibre.getInstance(context)
            OfflineManager.getInstance(context).listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
                override fun onList(offlineRegions: Array<OfflineRegion>?) {
                    availableMaps = offlineRegions.orEmpty().mapNotNull { region ->
                        runCatching { JSONObject(String(region.metadata)).optString("name").takeIf(String::isNotBlank) }
                            .getOrNull()
                    }.toSet()
                }
                override fun onError(error: String) = Unit
            })
        }
    }

    fun persist(updated: List<PreparednessPlan>) {
        plans = updated
        savePlans(context, updated)
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete plan?") },
            text = { Text("Remove \"${target.name}\" and its checklist from this device? Referenced guides, packs, maps, and overlays will not be deleted.") },
            confirmButton = {
                TextButton(onClick = {
                    persist(plans.filterNot { it.id == target.id })
                    deleteTarget = null
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
            }
        )
    }

    editingPlan?.let { current ->
        PlanEditorDialog(
            initial = current,
            guides = guides,
            availablePacks = packSizes.keys.sorted(),
            availableMaps = availableMaps.sorted(),
            availableOverlays = overlays,
            onDismiss = { editingPlan = null },
            onSave = { saved ->
                val exists = plans.any { it.id == saved.id }
                persist(if (exists) plans.map { if (it.id == saved.id) saved else it } else plans + saved)
                editingPlan = null
            }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            ScreenHeader(
                "Preparedness plans",
                "Build local household or trip checklists linked to your offline guides, packs, maps, and routes."
            )
        }
        item {
            Button(
                onClick = {
                    editingPlan = PreparednessPlan(
                        id = UUID.randomUUID().toString(),
                        name = "",
                        checklist = listOf(
                            PlanChecklistItem(UUID.randomUUID().toString(), "Charge phone and power bank"),
                            PlanChecklistItem(UUID.randomUUID().toString(), "Pack drinking water and first-aid kit")
                        )
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Create preparedness plan") }
        }
        item {
            Text(
                "Plans stay strictly on this device. Referenced packs or maps that are later removed remain listed as missing until you update the plan.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (plans.isEmpty()) {
            item {
                EmptyStateCard(
                    "No preparedness plans yet",
                    "Create a household or trip plan to track offline readiness, missing downloads, storage use, and emergency contacts."
                )
            }
        } else {
            items(plans, key = { it.id }) { plan ->
                val report = evaluatePlanReadiness(plan, guideIds, packSizes, availableMaps, overlaySizes)
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(plan.name.ifBlank { "Untitled plan" }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                if (plan.description.isNotBlank()) {
                                    Text(plan.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(99.dp),
                                color = if (report.hasMissingItems) MaterialTheme.colorScheme.error.copy(alpha = 0.16f)
                                else MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    if (report.totalReferenced == 0) "NO LINKS"
                                    else if (report.hasMissingItems) "${report.readyCount}/${report.totalReferenced} MISSING"
                                    else "${report.readyCount}/${report.totalReferenced} READY",
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (report.hasMissingItems) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        if (report.totalReferenced > 0) {
                            LinearProgressIndicator(
                                progress = { report.fraction },
                                modifier = Modifier.fillMaxWidth().semantics {
                                    contentDescription = "${report.readyCount} of ${report.totalReferenced} referenced items ready on device"
                                }
                            )
                        }
                        Text(
                            "Storage used: ${formatPlanBytes(report.storageBytes)} • Checklist: ${report.completedChecklist}/${report.totalChecklist}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (report.hasMissingItems) {
                            val missingLines = buildList {
                                report.missingGuides.forEach { add("Missing guide: $it") }
                                report.missingPacks.forEach { add("Missing pack: $it") }
                                report.missingMaps.forEach { add("Missing offline map: $it") }
                                report.missingOverlays.forEach { add("Missing overlay: ${overlayNames[it] ?: it}") }
                            }
                            StatusBanner(missingLines.joinToString("\n"), isError = true)
                            TextButton(onClick = {
                                val cleaned = plan.copy(
                                    guideIds = plan.guideIds.filter { it in guideIds },
                                    zimPackNames = plan.zimPackNames.filter { it in packSizes },
                                    mapRegionNames = plan.mapRegionNames.filter { it in availableMaps },
                                    overlayIds = plan.overlayIds.filter { it in overlaySizes },
                                    updatedAtMillis = System.currentTimeMillis()
                                )
                                persist(plans.map { if (it.id == plan.id) cleaned else it })
                            }) { Text("Clean up missing references") }
                        }
                        if (plan.guideIds.isNotEmpty()) {
                            Text("Linked guides", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            plan.guideIds.forEach { gid ->
                                val title = guideTitles[gid]
                                if (title != null) {
                                    TextButton(onClick = { onOpenGuide(gid) }) {
                                        Text("$title  →")
                                    }
                                } else {
                                    Text("Missing guide: $gid", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                        if (plan.contacts.isNotEmpty()) {
                            HorizontalDivider()
                            Text("Emergency contacts", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            plan.contacts.forEach { contact ->
                                Text(
                                    "${contact.name}: ${contact.phone}${if (contact.note.isNotBlank()) " — ${contact.note}" else ""}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                        if (plan.checklist.isNotEmpty()) {
                            HorizontalDivider()
                            plan.checklist.forEach { item ->
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = item.checked,
                                        onCheckedChange = {
                                            val updated = togglePlanChecklistItem(plan, item.id)
                                            persist(plans.map { if (it.id == plan.id) updated else it })
                                        }
                                    )
                                    Text(item.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { editingPlan = plan }) { Text("Edit") }
                            TextButton(onClick = { deleteTarget = plan }) { Text("Delete") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlanEditorDialog(
    initial: PreparednessPlan,
    guides: List<Guide>,
    availablePacks: List<String>,
    availableMaps: List<String>,
    availableOverlays: List<MapOverlay>,
    onDismiss: () -> Unit,
    onSave: (PreparednessPlan) -> Unit
) {
    var name by remember { mutableStateOf(initial.name) }
    var description by remember { mutableStateOf(initial.description) }
    var selectedGuides by remember { mutableStateOf(initial.guideIds.toSet()) }
    var selectedPacks by remember { mutableStateOf(initial.zimPackNames.toSet()) }
    var selectedMaps by remember { mutableStateOf(initial.mapRegionNames.toSet()) }
    var selectedOverlays by remember { mutableStateOf(initial.overlayIds.toSet()) }
    var contacts by remember { mutableStateOf(initial.contacts) }
    var contactName by remember { mutableStateOf("") }
    var contactPhone by remember { mutableStateOf("") }
    var checklist by remember { mutableStateOf(initial.checklist) }
    var newChecklistItem by remember { mutableStateOf("") }

    val allPacks = (availablePacks + initial.zimPackNames).distinct()
    val allMaps = (availableMaps + initial.mapRegionNames).distinct()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.name.isBlank()) "New plan" else "Edit plan") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    OutlinedTextField(name, { name = it.take(60) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Plan name") })
                }
                item {
                    OutlinedTextField(description, { description = it.take(200) }, Modifier.fillMaxWidth(), label = { Text("Notes / description") })
                }
                item { Text("Guides", style = MaterialTheme.typography.labelLarge) }
                items(guides.filter { it.id.isNotBlank() }, key = { it.id }) { guide ->
                    FilterChip(
                        selected = guide.id in selectedGuides,
                        onClick = {
                            selectedGuides = if (guide.id in selectedGuides) selectedGuides - guide.id else selectedGuides + guide.id
                        },
                        label = { Text(guide.title, maxLines = 1) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (allPacks.isNotEmpty()) {
                    item { Text("ZIM packs", style = MaterialTheme.typography.labelLarge) }
                    items(allPacks, key = { "pack-$it" }) { pack ->
                        FilterChip(
                            selected = pack in selectedPacks,
                            onClick = { selectedPacks = if (pack in selectedPacks) selectedPacks - pack else selectedPacks + pack },
                            label = { Text(pack, maxLines = 1) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                if (allMaps.isNotEmpty()) {
                    item { Text("Offline maps", style = MaterialTheme.typography.labelLarge) }
                    items(allMaps, key = { "map-$it" }) { mapName ->
                        FilterChip(
                            selected = mapName in selectedMaps,
                            onClick = { selectedMaps = if (mapName in selectedMaps) selectedMaps - mapName else selectedMaps + mapName },
                            label = { Text(mapName, maxLines = 1) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                if (availableOverlays.isNotEmpty()) {
                    item { Text("Routes & overlays", style = MaterialTheme.typography.labelLarge) }
                    items(availableOverlays, key = { "ov-${it.id}" }) { ov ->
                        FilterChip(
                            selected = ov.id in selectedOverlays,
                            onClick = { selectedOverlays = if (ov.id in selectedOverlays) selectedOverlays - ov.id else selectedOverlays + ov.id },
                            label = { Text(ov.name, maxLines = 1) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                item { Text("Emergency contacts", style = MaterialTheme.typography.labelLarge) }
                items(contacts.indices.toList(), key = { "ct-$it" }) { idx ->
                    val c = contacts[idx]
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("${c.name}: ${c.phone}", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { contacts = contacts.filterIndexed { i, _ -> i != idx } }) { Text("Remove") }
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(contactName, { contactName = it.take(40) }, Modifier.weight(1f), singleLine = true, label = { Text("Name") })
                        OutlinedTextField(contactPhone, { contactPhone = it.take(24) }, Modifier.weight(1f), singleLine = true, label = { Text("Phone") })
                    }
                    TextButton(
                        enabled = contactName.isNotBlank() && contactPhone.isNotBlank(),
                        onClick = {
                            contacts = contacts + PlanContact(contactName.trim(), contactPhone.trim())
                            contactName = ""
                            contactPhone = ""
                        }
                    ) { Text("Add contact") }
                }
                item { Text("Checklist", style = MaterialTheme.typography.labelLarge) }
                items(checklist, key = { it.id }) { item ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(item.label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { checklist = checklist.filterNot { it.id == item.id } }) { Text("Remove") }
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(newChecklistItem, { newChecklistItem = it.take(80) }, Modifier.weight(1f), singleLine = true, label = { Text("New item") })
                        OutlinedButton(
                            enabled = newChecklistItem.isNotBlank(),
                            onClick = {
                                checklist = checklist + PlanChecklistItem(UUID.randomUUID().toString(), newChecklistItem.trim())
                                newChecklistItem = ""
                            }
                        ) { Text("Add") }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank(),
                onClick = {
                    onSave(
                        initial.copy(
                            name = name.trim(),
                            description = description.trim(),
                            guideIds = selectedGuides.toList(),
                            zimPackNames = selectedPacks.toList(),
                            mapRegionNames = selectedMaps.toList(),
                            overlayIds = selectedOverlays.toList(),
                            contacts = contacts,
                            checklist = checklist,
                            updatedAtMillis = System.currentTimeMillis()
                        )
                    )
                }
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
