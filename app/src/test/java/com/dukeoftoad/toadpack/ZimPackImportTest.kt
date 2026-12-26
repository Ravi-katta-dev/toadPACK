package com.dukeoftoad.toadpack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ZimPackImportTest {
    @Test
    fun importedFileNameIsSafeAndKeepsTheZimExtension() {
        assertEquals("My_unsafe_pack.zim", sanitizeZimFileName("../../My unsafe pack.ZIM"))
        assertEquals("imported-pack.zim", sanitizeZimFileName("..."))
    }

    @Test
    fun progressIsIndeterminateWhenSourceSizeIsUnknown() {
        assertNull(ZimImportProgress(512 * 1024, null).fraction)
        assertNull(ZimImportProgress(10, 0).fraction)
    }

    @Test
    fun progressFractionUsesActualCopiedBytesAndClampsToComplete() {
        assertEquals(0.5f, ZimImportProgress(50, 100).fraction)
        assertEquals(1f, ZimImportProgress(125, 100).fraction)
    }
}
