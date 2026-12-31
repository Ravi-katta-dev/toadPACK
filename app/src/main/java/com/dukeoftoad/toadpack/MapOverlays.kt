package com.dukeoftoad.toadpack

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.File
import java.io.StringReader
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

internal const val MAX_OVERLAY_BYTES = 10L * 1024L * 1024L
internal const val MAX_OVERLAY_FEATURES = 5_000
internal const val MAX_OVERLAY_POINTS_PER_GEOMETRY = 20_000
private const val OVERLAY_SOURCE_PREFIX = "toadpack-overlay-src-"
private const val OVERLAY_FILL_PREFIX = "toadpack-overlay-fill-"
private const val OVERLAY_LINE_PREFIX = "toadpack-overlay-line-"
private const val OVERLAY_POINT_PREFIX = "toadpack-overlay-pt-"

internal val OVERLAY_COLORS = listOf(
    "#FFFF6A2B", // orange
    "#FF4FC3F7", // cyan
    "#FF81C784", // green
    "#FFFFD54F", // amber
    "#FFE57373", // coral
    "#FFBA68C8"  // lavender
)

internal data class OverlayCoord(val latitude: Double, val longitude: Double)

internal sealed interface OverlayGeometry {
    data class Point(val coord: OverlayCoord) : OverlayGeometry
    data class Line(val coords: List<OverlayCoord>) : OverlayGeometry
    data class Polygon(val rings: List<List<OverlayCoord>>) : OverlayGeometry
}

internal data class OverlayFeature(
    val id: String,
    val name: String,
    val description: String = "",
    val geometry: OverlayGeometry
)

internal enum class OverlayFormat(val label: String) {
    GPX("GPX"),
    GEOJSON("GeoJSON"),
    KML("KML")
}

internal data class MapOverlay(
    val id: String,
    val name: String,
    val format: OverlayFormat,
    val sourceLabel: String,
    val updatedDate: String,
    val colorHex: String,
    val enabled: Boolean,
    val features: List<OverlayFeature>
)

internal fun isValidOverlayCoord(lat: Double, lon: Double): Boolean =
    lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0

internal fun detectOverlayFormat(fileName: String, content: String): OverlayFormat? {
    val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return when (ext) {
        "gpx" -> OverlayFormat.GPX
        "geojson", "json" -> OverlayFormat.GEOJSON
        "kml" -> OverlayFormat.KML
        else -> {
            val trimmed = content.trimStart()
            when {
                trimmed.startsWith("{") -> OverlayFormat.GEOJSON
                trimmed.contains("<gpx", ignoreCase = true) -> OverlayFormat.GPX
                trimmed.contains("<kml", ignoreCase = true) -> OverlayFormat.KML
                else -> null
            }
        }
    }
}

private fun secureXmlBuilder() = DocumentBuilderFactory.newInstance().apply {
    isNamespaceAware = true
    isXIncludeAware = false
    isExpandEntityReferences = false
    runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
    runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
    runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
    runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
}.newDocumentBuilder()

private fun Element.childText(localName: String): String {
    val children = childNodes
    for (i in 0 until children.length) {
        val node = children.item(i)
        if (node.nodeType == Node.ELEMENT_NODE && (node.localName ?: node.nodeName) == localName) {
            return node.textContent.orEmpty().trim()
        }
    }
    return ""
}

private fun Element.childElements(localName: String): List<Element> = buildList {
    val children = childNodes
    for (i in 0 until children.length) {
        val node = children.item(i)
        if (node.nodeType == Node.ELEMENT_NODE && (node.localName ?: node.nodeName) == localName) {
            add(node as Element)
        }
    }
}

internal fun parseGpxOverlay(
    xml: String,
    name: String,
    sourceLabel: String = "User-imported GPX",
    updatedDate: String = todayIsoDate(),
    colorHex: String = OVERLAY_COLORS.first()
): Result<MapOverlay> = runCatching {
    require(xml.toByteArray(Charsets.UTF_8).size <= MAX_OVERLAY_BYTES) { "GPX file exceeds the 10 MB safety limit." }
    val doc = secureXmlBuilder().parse(InputSource(StringReader(xml)))
    val root = doc.documentElement ?: error("GPX document has no root element.")
    val rootName = (root.localName ?: root.nodeName).lowercase(Locale.ROOT)
    require(rootName == "gpx") { "The selected file is not a valid GPX document." }

    val features = mutableListOf<OverlayFeature>()
    var invalidCoords = 0

    // Waypoints
    root.childElements("wpt").forEachIndexed { idx, wpt ->
        val lat = wpt.getAttribute("lat").toDoubleOrNull()
        val lon = wpt.getAttribute("lon").toDoubleOrNull()
        if (lat == null || lon == null || !isValidOverlayCoord(lat, lon)) {
            invalidCoords++
            return@forEachIndexed
        }
        check(features.size < MAX_OVERLAY_FEATURES) { "GPX exceeds the maximum of $MAX_OVERLAY_FEATURES features." }
        features += OverlayFeature(
            id = "wpt-$idx",
            name = wpt.childText("name").ifBlank { "Waypoint ${idx + 1}" },
            description = wpt.childText("desc"),
            geometry = OverlayGeometry.Point(OverlayCoord(lat, lon))
        )
    }

    // Routes
    root.childElements("rte").forEachIndexed { idx, rte ->
        val coords = rte.childElements("rtept").mapNotNull { pt ->
            val lat = pt.getAttribute("lat").toDoubleOrNull()
            val lon = pt.getAttribute("lon").toDoubleOrNull()
            if (lat == null || lon == null || !isValidOverlayCoord(lat, lon)) {
                invalidCoords++
                null
            } else OverlayCoord(lat, lon)
        }
        require(coords.size <= MAX_OVERLAY_POINTS_PER_GEOMETRY) { "Route exceeds point safety limit." }
        if (coords.size >= 2) {
            check(features.size < MAX_OVERLAY_FEATURES) { "GPX exceeds the maximum of $MAX_OVERLAY_FEATURES features." }
            features += OverlayFeature(
                id = "rte-$idx",
                name = rte.childText("name").ifBlank { "Route ${idx + 1}" },
                description = rte.childText("desc"),
                geometry = OverlayGeometry.Line(coords)
            )
        }
    }

    // Tracks
    root.childElements("trk").forEachIndexed { trkIdx, trk ->
        val trkName = trk.childText("name").ifBlank { "Track ${trkIdx + 1}" }
        val trkDesc = trk.childText("desc")
        trk.childElements("trkseg").forEachIndexed { segIdx, seg ->
            val coords = seg.childElements("trkpt").mapNotNull { pt ->
                val lat = pt.getAttribute("lat").toDoubleOrNull()
                val lon = pt.getAttribute("lon").toDoubleOrNull()
                if (lat == null || lon == null || !isValidOverlayCoord(lat, lon)) {
                    invalidCoords++
                    null
                } else OverlayCoord(lat, lon)
            }
            require(coords.size <= MAX_OVERLAY_POINTS_PER_GEOMETRY) { "Track segment exceeds point safety limit." }
            if (coords.size >= 2) {
                check(features.size < MAX_OVERLAY_FEATURES) { "GPX exceeds the maximum of $MAX_OVERLAY_FEATURES features." }
                features += OverlayFeature(
                    id = "trk-$trkIdx-$segIdx",
                    name = trkName,
                    description = trkDesc,
                    geometry = OverlayGeometry.Line(coords)
                )
            }
        }
    }

    require(features.isNotEmpty()) {
        if (invalidCoords > 0) "GPX contained only invalid coordinates."
        else "GPX file contains no waypoints, routes, or tracks."
    }
    MapOverlay(
        id = UUID.randomUUID().toString(),
        name = name.ifBlank { "GPX overlay" },
        format = OverlayFormat.GPX,
        sourceLabel = sourceLabel,
        updatedDate = updatedDate,
        colorHex = colorHex,
        enabled = true,
        features = features
    )
}

internal fun parseKmlOverlay(
    xml: String,
    name: String,
    sourceLabel: String = "User-imported KML",
    updatedDate: String = todayIsoDate(),
    colorHex: String = OVERLAY_COLORS.first()
): Result<MapOverlay> = runCatching {
    require(xml.toByteArray(Charsets.UTF_8).size <= MAX_OVERLAY_BYTES) { "KML file exceeds the 10 MB safety limit." }
    val doc = secureXmlBuilder().parse(InputSource(StringReader(xml)))
    val root = doc.documentElement ?: error("KML document has no root element.")
    require((root.localName ?: root.nodeName).lowercase(Locale.ROOT) == "kml") {
        "The selected file is not a valid KML document."
    }

    val features = mutableListOf<OverlayFeature>()
    val placemarks = doc.getElementsByTagNameNS("*", "Placemark")
    val fallbackPlacemarks = if (placemarks.length == 0) doc.getElementsByTagName("Placemark") else placemarks
    for (i in 0 until fallbackPlacemarks.length) {
        val el = fallbackPlacemarks.item(i) as? Element ?: continue
        val featureName = el.childText("name").ifBlank { "Feature ${i + 1}" }
        val desc = el.childText("description")

        el.getElementsByTagNameNS("*", "Point").let { list ->
            val nodes = if (list.length == 0) el.getElementsByTagName("Point") else list
            for (j in 0 until nodes.length) {
                val pt = nodes.item(j) as? Element ?: continue
                val coord = parseKmlCoordTuple(pt.childText("coordinates")).firstOrNull() ?: continue
                check(features.size < MAX_OVERLAY_FEATURES) { "KML exceeds the maximum of $MAX_OVERLAY_FEATURES features." }
                features += OverlayFeature("kml-pt-$i-$j", featureName, desc, OverlayGeometry.Point(coord))
            }
        }
        el.getElementsByTagNameNS("*", "LineString").let { list ->
            val nodes = if (list.length == 0) el.getElementsByTagName("LineString") else list
            for (j in 0 until nodes.length) {
                val ls = nodes.item(j) as? Element ?: continue
                val coords = parseKmlCoordTuple(ls.childText("coordinates"))
                require(coords.size <= MAX_OVERLAY_POINTS_PER_GEOMETRY) { "KML line exceeds point safety limit." }
                if (coords.size >= 2) {
                    check(features.size < MAX_OVERLAY_FEATURES) { "KML exceeds the maximum of $MAX_OVERLAY_FEATURES features." }
                    features += OverlayFeature("kml-ls-$i-$j", featureName, desc, OverlayGeometry.Line(coords))
                }
            }
        }
        el.getElementsByTagNameNS("*", "Polygon").let { list ->
            val nodes = if (list.length == 0) el.getElementsByTagName("Polygon") else list
            for (j in 0 until nodes.length) {
                val poly = nodes.item(j) as? Element ?: continue
                val coordNodes = poly.getElementsByTagNameNS("*", "coordinates").let { cn ->
                    if (cn.length == 0) poly.getElementsByTagName("coordinates") else cn
                }
                val rings = buildList {
                    for (r in 0 until coordNodes.length) {
                        val ring = parseKmlCoordTuple(coordNodes.item(r).textContent.orEmpty())
                        require(ring.size <= MAX_OVERLAY_POINTS_PER_GEOMETRY) { "KML polygon exceeds point safety limit." }
                        if (ring.size >= 3) add(ensureClosedRing(ring))
                    }
                }
                if (rings.isNotEmpty()) {
                    check(features.size < MAX_OVERLAY_FEATURES) { "KML exceeds the maximum of $MAX_OVERLAY_FEATURES features." }
                    features += OverlayFeature("kml-pg-$i-$j", featureName, desc, OverlayGeometry.Polygon(rings))
                }
            }
        }
    }

    require(features.isNotEmpty()) { "KML file contains no valid Point, LineString, or Polygon features." }
    MapOverlay(
        id = UUID.randomUUID().toString(),
        name = name.ifBlank { "KML overlay" },
        format = OverlayFormat.KML,
        sourceLabel = sourceLabel,
        updatedDate = updatedDate,
        colorHex = colorHex,
        enabled = true,
        features = features
    )
}

internal fun parseKmlCoordTuple(raw: String): List<OverlayCoord> = raw
    .trim()
    .split(Regex("\\s+"))
    .filter(String::isNotBlank)
    .mapNotNull { token ->
        val parts = token.split(',')
        if (parts.size < 2) return@mapNotNull null
        val lon = parts[0].toDoubleOrNull() ?: return@mapNotNull null
        val lat = parts[1].toDoubleOrNull() ?: return@mapNotNull null
        if (isValidOverlayCoord(lat, lon)) OverlayCoord(lat, lon) else null
    }

internal fun ensureClosedRing(coords: List<OverlayCoord>): List<OverlayCoord> =
    if (coords.size >= 3 && coords.first() != coords.last()) coords + coords.first() else coords

internal fun parseGeoJsonOverlay(
    json: String,
    name: String,
    sourceLabel: String = "User-imported GeoJSON",
    updatedDate: String = todayIsoDate(),
    colorHex: String = OVERLAY_COLORS.first()
): Result<MapOverlay> = runCatching {
    require(json.toByteArray(Charsets.UTF_8).size <= MAX_OVERLAY_BYTES) { "GeoJSON file exceeds the 10 MB safety limit." }
    val root = JSONObject(json)
    val features = mutableListOf<OverlayFeature>()

    fun parseCoord(arr: JSONArray?): OverlayCoord? {
        if (arr == null || arr.length() < 2) return null
        val lon = arr.optDouble(0, Double.NaN)
        val lat = arr.optDouble(1, Double.NaN)
        return if (isValidOverlayCoord(lat, lon)) OverlayCoord(lat, lon) else null
    }

    fun parseGeometry(obj: JSONObject?): OverlayGeometry? {
        if (obj == null) return null
        return when (obj.optString("type")) {
            "Point" -> parseCoord(obj.optJSONArray("coordinates"))?.let(OverlayGeometry::Point)
            "LineString" -> {
                val arr = obj.optJSONArray("coordinates") ?: return null
                require(arr.length() <= MAX_OVERLAY_POINTS_PER_GEOMETRY) { "LineString exceeds point safety limit." }
                val coords = (0 until arr.length()).mapNotNull { parseCoord(arr.optJSONArray(it)) }
                if (coords.size >= 2) OverlayGeometry.Line(coords) else null
            }
            "Polygon" -> {
                val ringArr = obj.optJSONArray("coordinates") ?: return null
                val rings = buildList {
                    for (r in 0 until ringArr.length()) {
                        val pts = ringArr.optJSONArray(r) ?: continue
                        require(pts.length() <= MAX_OVERLAY_POINTS_PER_GEOMETRY) { "Polygon ring exceeds point safety limit." }
                        val ring = (0 until pts.length()).mapNotNull { parseCoord(pts.optJSONArray(it)) }
                        if (ring.size >= 3) add(ensureClosedRing(ring))
                    }
                }
                if (rings.isNotEmpty()) OverlayGeometry.Polygon(rings) else null
            }
            else -> null
        }
    }

    fun consumeFeature(obj: JSONObject, index: Int) {
        val geometry = parseGeometry(obj.optJSONObject("geometry")) ?: return
        check(features.size < MAX_OVERLAY_FEATURES) { "GeoJSON exceeds the maximum of $MAX_OVERLAY_FEATURES features." }
        val props = obj.optJSONObject("properties")
        val featureName = props?.optString("name")?.takeIf(String::isNotBlank)
            ?: props?.optString("title")?.takeIf(String::isNotBlank)
            ?: "Feature ${index + 1}"
        val desc = props?.optString("description").orEmpty()
        features += OverlayFeature("gj-$index", featureName, desc, geometry)
    }

    when (root.optString("type")) {
        "FeatureCollection" -> {
            val array = root.optJSONArray("features") ?: error("GeoJSON FeatureCollection is missing 'features'.")
            for (i in 0 until array.length()) {
                array.optJSONObject(i)?.let { consumeFeature(it, i) }
            }
        }
        "Feature" -> consumeFeature(root, 0)
        "Point", "LineString", "Polygon" -> {
            val geometry = parseGeometry(root) ?: error("Invalid GeoJSON geometry.")
            features += OverlayFeature("gj-0", name.ifBlank { "Geometry" }, "", geometry)
        }
        else -> error("Unsupported GeoJSON type: ${root.optString("type")}.")
    }

    require(features.isNotEmpty()) { "GeoJSON file contains no valid Point, LineString, or Polygon features." }
    MapOverlay(
        id = UUID.randomUUID().toString(),
        name = name.ifBlank { "GeoJSON overlay" },
        format = OverlayFormat.GEOJSON,
        sourceLabel = sourceLabel,
        updatedDate = updatedDate,
        colorHex = colorHex,
        enabled = true,
        features = features
    )
}

internal fun MapOverlay.toFeatureCollectionJson(): String {
    val featuresJson = JSONArray()
    features.forEach { feature ->
        val geometry = when (val g = feature.geometry) {
            is OverlayGeometry.Point -> JSONObject()
                .put("type", "Point")
                .put("coordinates", JSONArray().put(g.coord.longitude).put(g.coord.latitude))
            is OverlayGeometry.Line -> JSONObject()
                .put("type", "LineString")
                .put("coordinates", JSONArray().apply {
                    g.coords.forEach { put(JSONArray().put(it.longitude).put(it.latitude)) }
                })
            is OverlayGeometry.Polygon -> JSONObject()
                .put("type", "Polygon")
                .put("coordinates", JSONArray().apply {
                    g.rings.forEach { ring ->
                        put(JSONArray().apply {
                            ring.forEach { put(JSONArray().put(it.longitude).put(it.latitude)) }
                        })
                    }
                })
        }
        featuresJson.put(
            JSONObject()
                .put("type", "Feature")
                .put("properties", JSONObject().put("name", feature.name).put("description", feature.description))
                .put("geometry", geometry)
        )
    }
    return JSONObject()
        .put("type", "FeatureCollection")
        .put("features", featuresJson)
        .toString()
}

private fun todayIsoDate(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

private fun overlaysDir(context: Context): File = File(context.filesDir, "overlays").apply { mkdirs() }
private fun overlaysIndexFile(context: Context): File = File(overlaysDir(context), "index.json")

internal fun loadOverlays(context: Context): List<MapOverlay> {
    val index = overlaysIndexFile(context)
    if (!index.isFile) return emptyList()
    return runCatching {
        val arr = JSONArray(index.readText(Charsets.UTF_8))
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").takeIf(String::isNotBlank) ?: continue
                val geoFile = File(overlaysDir(context), "$id.geojson")
                if (!geoFile.isFile) continue
                val format = runCatching { OverlayFormat.valueOf(obj.optString("format", "GEOJSON")) }
                    .getOrDefault(OverlayFormat.GEOJSON)
                val parsed = parseGeoJsonOverlay(
                    json = geoFile.readText(Charsets.UTF_8),
                    name = obj.optString("name", "Overlay"),
                    sourceLabel = obj.optString("sourceLabel", "User-imported"),
                    updatedDate = obj.optString("updatedDate", ""),
                    colorHex = obj.optString("colorHex", OVERLAY_COLORS[i % OVERLAY_COLORS.size])
                ).getOrNull() ?: continue
                add(parsed.copy(id = id, format = format, enabled = obj.optBoolean("enabled", true)))
            }
        }
    }.getOrDefault(emptyList())
}

private fun saveOverlayIndex(context: Context, overlays: List<MapOverlay>) {
    val arr = JSONArray()
    overlays.forEach { o ->
        arr.put(
            JSONObject()
                .put("id", o.id)
                .put("name", o.name)
                .put("format", o.format.name)
                .put("sourceLabel", o.sourceLabel)
                .put("updatedDate", o.updatedDate)
                .put("colorHex", o.colorHex)
                .put("enabled", o.enabled)
                .put("featureCount", o.features.size)
        )
    }
    val dir = overlaysDir(context)
    val tmp = File(dir, "index.json.part")
    tmp.writeText(arr.toString(), Charsets.UTF_8)
    Files.move(tmp.toPath(), overlaysIndexFile(context).toPath(), StandardCopyOption.REPLACE_EXISTING)
}

internal fun saveOverlay(context: Context, overlay: MapOverlay): List<MapOverlay> {
    val dir = overlaysDir(context)
    val tmp = File(dir, "${overlay.id}.geojson.part")
    tmp.writeText(overlay.toFeatureCollectionJson(), Charsets.UTF_8)
    Files.move(tmp.toPath(), File(dir, "${overlay.id}.geojson").toPath(), StandardCopyOption.REPLACE_EXISTING)
    val updated = loadOverlays(context).filterNot { it.id == overlay.id } + overlay
    saveOverlayIndex(context, updated)
    return updated
}

internal fun setOverlayEnabled(context: Context, id: String, enabled: Boolean): List<MapOverlay> {
    val updated = loadOverlays(context).map { if (it.id == id) it.copy(enabled = enabled) else it }
    saveOverlayIndex(context, updated)
    return updated
}

internal fun deleteOverlay(context: Context, id: String): List<MapOverlay> {
    File(overlaysDir(context), "$id.geojson").delete()
    val updated = loadOverlays(context).filterNot { it.id == id }
    saveOverlayIndex(context, updated)
    return updated
}

internal fun overlayStorageBytes(context: Context): Long =
    overlaysDir(context).listFiles().orEmpty().filter { it.extension == "geojson" }.sumOf { it.length() }

internal fun applyOverlaysToStyle(style: Style, overlays: List<MapOverlay>) {
    // Remove previous toadPACK overlay layers/sources that are no longer active
    style.layers.map { it.id }.filter {
        it.startsWith(OVERLAY_FILL_PREFIX) || it.startsWith(OVERLAY_LINE_PREFIX) || it.startsWith(OVERLAY_POINT_PREFIX)
    }.forEach { style.removeLayer(it) }
    style.sources.map { it.id }.filter { it.startsWith(OVERLAY_SOURCE_PREFIX) }
        .forEach { style.removeSource(it) }

    overlays.filter { it.enabled }.forEach { overlay ->
        val srcId = "$OVERLAY_SOURCE_PREFIX${overlay.id}"
        val color = runCatching { android.graphics.Color.parseColor(overlay.colorHex) }
            .getOrDefault(android.graphics.Color.parseColor("#FFFF6A2B"))
        style.addSource(GeoJsonSource(srcId, overlay.toFeatureCollectionJson()))
        style.addLayer(
            FillLayer("$OVERLAY_FILL_PREFIX${overlay.id}", srcId).withProperties(
                PropertyFactory.fillColor(color),
                PropertyFactory.fillOpacity(0.20f)
            )
        )
        style.addLayer(
            LineLayer("$OVERLAY_LINE_PREFIX${overlay.id}", srcId).withProperties(
                PropertyFactory.lineColor(color),
                PropertyFactory.lineWidth(3.2f)
            )
        )
        style.addLayer(
            CircleLayer("$OVERLAY_POINT_PREFIX${overlay.id}", srcId).withProperties(
                PropertyFactory.circleColor(color),
                PropertyFactory.circleRadius(6f),
                PropertyFactory.circleStrokeColor(android.graphics.Color.WHITE),
                PropertyFactory.circleStrokeWidth(1.8f)
            )
        )
    }
}

private fun queryDisplayNameAndSize(context: Context, uri: Uri): Pair<String, Long?> =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
        ?.use { c ->
            if (c.moveToFirst()) {
                val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let(c::getString)
                val s = c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 }?.let(c::getLong)?.takeIf { it > 0 }
                (n ?: uri.lastPathSegment.orEmpty()) to s
            } else uri.lastPathSegment.orEmpty() to null
        } ?: (uri.lastPathSegment.orEmpty() to null)

@Composable
internal fun OverlayManagerSection(
    overlays: List<MapOverlay>,
    onOverlaysChanged: (List<MapOverlay>) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<MapOverlay?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            status = "Importing overlay…"
            try {
                val (fileName, size) = withContext(Dispatchers.IO) { queryDisplayNameAndSize(context, uri) }
                if (size != null && size > MAX_OVERLAY_BYTES) {
                    error("Overlay file exceeds the 10 MB safety limit.")
                }
                val content = withContext(Dispatchers.IO) {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(DEFAULT_BUFFER_SIZE)
                        var total = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            require(total <= MAX_OVERLAY_BYTES) { "Overlay file exceeds the 10 MB safety limit." }
                            out.write(buf, 0, n)
                        }
                        out.toByteArray()
                    } ?: error("Could not read the selected file.")
                    String(bytes, Charsets.UTF_8)
                }
                val format = detectOverlayFormat(fileName, content)
                    ?: error("Unsupported overlay format. Choose a .gpx, .geojson, or .kml file.")
                val baseName = fileName.substringBeforeLast('.').ifBlank { format.label }
                val color = OVERLAY_COLORS[overlays.size % OVERLAY_COLORS.size]
                val parsed = withContext(Dispatchers.IO) {
                    when (format) {
                        OverlayFormat.GPX -> parseGpxOverlay(content, baseName, "User-imported GPX ($fileName)", colorHex = color)
                        OverlayFormat.GEOJSON -> parseGeoJsonOverlay(content, baseName, "User-imported GeoJSON ($fileName)", colorHex = color)
                        OverlayFormat.KML -> parseKmlOverlay(content, baseName, "User-imported KML ($fileName)", colorHex = color)
                    }
                }.getOrThrow()
                val updated = withContext(Dispatchers.IO) { saveOverlay(context, parsed) }
                onOverlaysChanged(updated)
                status = "Imported ${parsed.name} (${parsed.features.size} feature(s))."
            } catch (e: Exception) {
                status = "Overlay import failed: ${e.message ?: "invalid file"}"
            }
        }
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete overlay?") },
            text = { Text("Remove \"${target.name}\" from this device? Plans referencing it will keep the reference marked as missing.") },
            confirmButton = {
                TextButton(onClick = {
                    val updated = deleteOverlay(context, target.id)
                    onOverlaysChanged(updated)
                    status = "Deleted overlay ${target.name}."
                    pendingDelete = null
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            }
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(
            "Routes & overlays",
            "User-provided GPX, GeoJSON, and KML references — never verified evacuation guidance."
        )
        OutlinedButton(
            onClick = { picker.launch(arrayOf("*/*")) },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Import GPX / GeoJSON / KML overlay") }
        if (status.isNotBlank()) StatusBanner(status, isError = status.startsWith("Overlay import failed"))
        if (overlays.isEmpty()) {
            Text(
                "No overlays imported yet. Import a GPX track, waypoint, or GeoJSON/KML layer to display it on both offline maps.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            overlays.forEach { overlay ->
                val swatch = runCatching { Color(android.graphics.Color.parseColor(overlay.colorHex)) }
                    .getOrDefault(MaterialTheme.colorScheme.primary)
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                Modifier
                                    .size(14.dp)
                                    .clip(CircleShape)
                                    .background(swatch)
                                    .semantics { contentDescription = "${overlay.name} legend color" }
                            )
                            Column(Modifier.weight(1f)) {
                                Text(overlay.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${overlay.format.label} • ${overlay.features.size} feature(s) • User-provided",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    "${overlay.sourceLabel}${if (overlay.updatedDate.isNotBlank()) " • ${overlay.updatedDate}" else ""}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = overlay.enabled,
                                onCheckedChange = { checked ->
                                    val updated = setOverlayEnabled(context, overlay.id, checked)
                                    onOverlaysChanged(updated)
                                },
                                modifier = Modifier.semantics {
                                    contentDescription = "Toggle ${overlay.name} overlay visibility"
                                }
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { pendingDelete = overlay }) { Text("Delete") }
                        }
                    }
                }
            }
        }
    }
}
