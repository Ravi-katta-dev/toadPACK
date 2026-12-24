package com.dukeoftoad.toadpack

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
