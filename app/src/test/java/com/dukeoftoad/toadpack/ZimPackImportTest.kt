package com.dukeoftoad.toadpack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files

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

    @Test
    fun validPackPromotesWithoutOverwritingExistingPack() {
        val dir = Files.createTempDirectory("toadpack-zim-test").toFile()
        try {
            val existing = File(dir, "sample.zim").apply { writeText("existing-valid-pack") }
            val staged = File(dir, ".import-temp.part").apply { writeText("new-valid-pack") }

            val (promoted, hasFullText) = validateAndPromoteZim(staged, dir, "sample.zim") { true }

            assertTrue(hasFullText)
            assertTrue(promoted.exists())
            assertNotEquals(existing.name, promoted.name)
            assertTrue(promoted.name.startsWith("sample-") && promoted.name.endsWith(".zim"))
            assertEquals("existing-valid-pack", existing.readText())
            assertEquals("new-valid-pack", promoted.readText())
            assertFalse(staged.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun failedValidationCleansUpTemporaryFileAndPreservesExistingPack() {
        val dir = Files.createTempDirectory("toadpack-zim-fail-test").toFile()
        try {
            val existing = File(dir, "sample.zim").apply { writeText("existing-valid-pack") }
            val staged = File(dir, ".import-bad.part").apply { writeText("corrupt-data") }

            try {
                validateAndPromoteZim(staged, dir, "sample.zim") {
                    error("Corrupt archive")
                }
                fail("Expected validation failure to be thrown")
            } catch (expected: IllegalStateException) {
                assertEquals("Corrupt archive", expected.message)
            }

            assertFalse(staged.exists())
            assertEquals("existing-valid-pack", existing.readText())
            assertEquals(listOf("sample.zim"), dir.list()?.toList())
        } finally {
            dir.deleteRecursively()
        }
    }
}
