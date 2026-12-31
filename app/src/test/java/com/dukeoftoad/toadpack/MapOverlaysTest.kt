package com.dukeoftoad.toadpack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapOverlaysTest {
    @Test
    fun validatesCoordinateBounds() {
        assertTrue(isValidOverlayCoord(0.0, 0.0))
        assertTrue(isValidOverlayCoord(90.0, -180.0))
        assertFalse(isValidOverlayCoord(91.0, 0.0))
        assertFalse(isValidOverlayCoord(0.0, 181.0))
        assertFalse(isValidOverlayCoord(Double.NaN, 10.0))
    }

    @Test
    fun parsesGpxWaypointRouteAndTrack() {
        val gpx = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1">
              <wpt lat="28.6139" lon="77.2090"><name>Water point</name></wpt>
              <wpt lat="999" lon="0"><name>Invalid</name></wpt>
              <rte>
                <name>Ridge route</name>
                <rtept lat="28.61" lon="77.20"/>
                <rtept lat="28.62" lon="77.21"/>
              </rte>
              <trk>
                <name>Footpath</name>
                <trkseg>
                  <trkpt lat="28.60" lon="77.19"/>
                  <trkpt lat="28.61" lon="77.20"/>
                </trkseg>
              </trk>
            </gpx>
        """.trimIndent()

        val result = parseGpxOverlay(gpx, "Sample")
        assertTrue(result.isSuccess)
        val overlay = result.getOrThrow()
        assertEquals(OverlayFormat.GPX, overlay.format)
        assertEquals(3, overlay.features.size)
        assertEquals("Water point", overlay.features[0].name)
        assertTrue(overlay.features[0].geometry is OverlayGeometry.Point)
        assertTrue(overlay.features[1].geometry is OverlayGeometry.Line)
        assertTrue(overlay.features[2].geometry is OverlayGeometry.Line)
    }

    @Test
    fun rejectsMalformedOrEmptyGpx() {
        assertTrue(parseGpxOverlay("<not-xml", "Bad").isFailure)
        assertTrue(parseGpxOverlay("<gpx></gpx>", "Empty").isFailure)
        assertTrue(parseGpxOverlay("<kml></kml>", "WrongRoot").isFailure)
    }

    @Test
    fun parsesKmlPlacemarksAndClosesPolygonRings() {
        val kml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <kml xmlns="http://www.opengis.net/kml/2.2">
              <Document>
                <Placemark>
                  <name>Shelter</name>
                  <Point><coordinates>77.2090,28.6139,0</coordinates></Point>
                </Placemark>
                <Placemark>
                  <name>Flood zone</name>
                  <Polygon>
                    <outerBoundaryIs><LinearRing>
                      <coordinates>77.1,28.5 77.2,28.5 77.2,28.6</coordinates>
                    </LinearRing></outerBoundaryIs>
                  </Polygon>
                </Placemark>
              </Document>
            </kml>
        """.trimIndent()

        val result = parseKmlOverlay(kml, "Hazard")
        assertTrue(result.isSuccess)
        val overlay = result.getOrThrow()
        assertEquals(2, overlay.features.size)
        val poly = overlay.features[1].geometry as OverlayGeometry.Polygon
        assertEquals(poly.rings.first().first(), poly.rings.first().last())
    }

    @Test
    fun detectsOverlayFormatsFromExtensionOrContent() {
        assertEquals(OverlayFormat.GPX, detectOverlayFormat("trail.GPX", ""))
        assertEquals(OverlayFormat.GEOJSON, detectOverlayFormat("zones.geojson", ""))
        assertEquals(OverlayFormat.KML, detectOverlayFormat("map.kml", ""))
        assertEquals(OverlayFormat.GEOJSON, detectOverlayFormat("unknown", "{\"type\":\"FeatureCollection\"}"))
    }
}
