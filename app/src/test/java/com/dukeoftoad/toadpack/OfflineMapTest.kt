package com.dukeoftoad.toadpack

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class OfflineMapTest {
    @Test
    fun acceptsThePmtilesArchiveHeader() {
        assertTrue(hasPmtilesMagic("PMTiles".toByteArray()))
    }

    @Test
    fun rejectsFilesWithoutThePmtilesHeader() {
        assertFalse(hasPmtilesMagic("not tiles".toByteArray()))
        assertFalse(hasPmtilesMagic(byteArrayOf(1, 2, 3)))
    }

    @Test
    fun readsThePmtilesCenterForOfflineMapStartup() {
        val header = ByteBuffer.allocate(127).order(ByteOrder.LITTLE_ENDIAN)
            .put("PMTiles".toByteArray())
            .apply {
                put(7, 3)
                put(118, 8)
                putInt(119, 12_345_678)
                putInt(123, -23_456_789)
            }
            .array()

        val center = pmtilesCenter(header)

        assertTrue(center != null)
        assertEquals(1.2345678, center!!.longitude, 0.0000001)
        assertEquals(-2.3456789, center.latitude, 0.0000001)
        assertEquals(8.0, center.zoom, 0.0)
    }

    @Test
    fun rejectsUnsupportedOrInvalidPmtilesCenterMetadata() {
        val shortHeader = "PMTiles".toByteArray()
        val wrongVersion = ByteArray(127).also { "PMTiles".toByteArray().copyInto(it) }
        val invalidCenter = ByteBuffer.allocate(127).order(ByteOrder.LITTLE_ENDIAN)
            .put("PMTiles".toByteArray())
            .apply {
                put(7, 3)
                putInt(119, 1_810_000_000)
                putInt(123, 0)
            }
            .array()

        assertNull(pmtilesCenter(shortHeader))
        assertNull(pmtilesCenter(wrongVersion))
        assertNull(pmtilesCenter(invalidCenter))
    }
}
