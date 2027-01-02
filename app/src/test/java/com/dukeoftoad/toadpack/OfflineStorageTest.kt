package com.dukeoftoad.toadpack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineStorageTest {
    @Test
    fun detectsZimFlavorFromFileNameOrTitle() {
        assertEquals(ZimFlavor.MINI, detectZimFlavor("wikipedia_en_all_mini_2026-01.zim"))
        assertEquals(ZimFlavor.NOPIC, detectZimFlavor("wikipedia_en_all_nopic_2026-01.zim"))
        assertEquals(ZimFlavor.MAXI, detectZimFlavor("wikipedia_en_medicine_maxi_2026-01.zim"))
        assertEquals(ZimFlavor.STANDARD, detectZimFlavor("wikivoyage_en_all_2026-01.zim"))
        assertEquals(ZimFlavor.NOPIC, detectZimFlavor("custom.zim", "Simple English (nopic)"))
    }

    @Test
    fun formatsFriendlyZimDisplayNames() {
        assertEquals("Wikipedia Medicine (2026-01)", friendlyZimDisplayName("wikipedia_en_medicine_maxi_2026-01.zim"))
        assertEquals("Wikipedia Simple (2025-12)", friendlyZimDisplayName("wikipedia_en_simple_all_nopic_2025-12.zim"))
        assertEquals("Wikivoyage (2026-03)", friendlyZimDisplayName("wikivoyage_en_all_2026-03.zim"))
    }

    @Test
    fun evaluatesStorageThresholdsSafely() {
        val pack = 1_000_000_000L // 1 GB
        val plenty = evaluateStorageForDownload(pack, 2_000_000_000L)
        assertTrue(plenty.hasEnoughSpace)
        assertFalse(plenty.shouldWarn)

        val tight = evaluateStorageForDownload(pack, 1_100_000_000L)
        assertTrue(tight.hasEnoughSpace)
        assertTrue(tight.shouldWarn)
        assertTrue(tight.message.contains("tight"))

        val shortage = evaluateStorageForDownload(pack, 500_000_000L)
        assertFalse(shortage.hasEnoughSpace)
        assertTrue(shortage.shouldWarn)
        assertTrue(shortage.message.contains("Low storage"))

        val unknown = evaluateStorageForDownload(null, 500_000_000L)
        assertTrue(unknown.hasEnoughSpace)
        assertFalse(unknown.shouldWarn)

        val exactFit = evaluateStorageForDownload(pack, pack)
        assertTrue(exactFit.hasEnoughSpace)
        assertTrue(exactFit.shouldWarn)

        val exactMargin = evaluateStorageForDownload(pack, 1_200_000_000L)
        assertTrue(exactMargin.hasEnoughSpace)
        assertFalse(exactMargin.shouldWarn)

        val zeroFree = evaluateStorageForDownload(null, 0L)
        assertFalse(zeroFree.hasEnoughSpace)
    }
}
