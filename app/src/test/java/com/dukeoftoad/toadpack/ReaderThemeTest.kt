package com.dukeoftoad.toadpack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderThemeTest {
    @Test
    fun lightThemeLeavesHtmlUnchanged() {
        val html = "<html><head><title>Test</title></head><body><p>Hello</p></body></html>"
        assertEquals(html, applyReaderThemeToHtml(html, ReaderTheme.LIGHT))
    }

    @Test
    fun darkAndSepiaInjectStyleBeforeHeadCloseWithoutScripts() {
        val html = "<html><head><title>Wiki</title></head><body><p>Article body</p></body></html>"
        val dark = applyReaderThemeToHtml(html, ReaderTheme.DARK)
        val sepia = applyReaderThemeToHtml(html, ReaderTheme.SEPIA)

        assertTrue(dark.contains("id=\"toadpack-reader-theme\""))
        assertTrue(dark.contains("#10100F"))
        assertTrue(dark.indexOf("toadpack-reader-theme") < dark.indexOf("</head>"))
        assertTrue(dark.contains("Article body"))
        assertFalse(dark.contains("<script"))

        assertTrue(sepia.contains("#F4ECD8"))
        assertTrue(sepia.indexOf("toadpack-reader-theme") < sepia.indexOf("</head>"))
        assertFalse(sepia.contains("<script"))
    }

    @Test
    fun prependsStyleWhenHtmlHasNoHeadTag() {
        val fragment = "<article><p>Offline text</p></article>"
        val themed = applyReaderThemeToHtml(fragment, ReaderTheme.DARK)
        assertTrue(themed.startsWith("<style id=\"toadpack-reader-theme\">"))
        assertTrue(themed.contains("Offline text"))
    }

    @Test
    fun cyclesThemesPredictably() {
        assertEquals(ReaderTheme.SEPIA, ReaderTheme.DARK.next())
        assertEquals(ReaderTheme.LIGHT, ReaderTheme.SEPIA.next())
        assertEquals(ReaderTheme.DARK, ReaderTheme.LIGHT.next())
    }
}
