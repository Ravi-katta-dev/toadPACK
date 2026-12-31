package com.dukeoftoad.toadpack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedWebPagesTest {
    @Test
    fun acceptsPublicHttpsUrlsOnly() {
        assertTrue(validateWebSaveUrl("https://www.cdc.gov/natural-disasters/index.html").isSuccess)
        assertTrue(validateWebSaveUrl("https://www.ready.gov/floods?ref=toadpack").isSuccess)
        assertTrue(validateWebSaveUrl("http://www.cdc.gov/").isFailure)
        assertTrue(validateWebSaveUrl("https://localhost/admin").isFailure)
        assertTrue(validateWebSaveUrl("https://127.0.0.1/test").isFailure)
        assertTrue(validateWebSaveUrl("https://192.168.1.10/page").isFailure)
        assertTrue(validateWebSaveUrl("https://10.0.0.5/page").isFailure)
        assertTrue(validateWebSaveUrl("https://169.254.1.1/meta").isFailure)
        assertTrue(validateWebSaveUrl("https://[fe80::1]/local").isFailure)
        assertTrue(validateWebSaveUrl("https://user:pass@example.com/").isFailure)
    }

    @Test
    fun buildsCleanScriptFreeOfflineHtmlSnapshot() {
        val raw = """
            <html>
              <head><title>Safe Water</title></head>
              <body>
                <nav>Skip menu</nav>
                <script>alert('xss')</script>
                <iframe src="https://evil.example"></iframe>
                <main>
                  <p onclick="evil()">Boil cloudy water after filtering.</p>
                </main>
              </body>
            </html>
        """.trimIndent()

        val (title, offlineHtml, plain) = buildReadableOfflineHtml(
            fallbackTitle = "Fallback",
            sourceUrl = "https://www.cdc.gov/water",
            savedDate = "2026-12-31",
            rawHtml = raw
        )

        assertEquals("Safe Water", title)
        assertTrue(plain.contains("Boil cloudy water after filtering."))
        assertFalse(plain.contains("Skip menu"))
        assertFalse(offlineHtml.contains("<script"))
        assertFalse(offlineHtml.contains("<iframe"))
        assertFalse(offlineHtml.contains("onclick="))
        assertTrue(offlineHtml.contains("2026-12-31"))
        assertTrue(offlineHtml.contains("https://www.cdc.gov/water"))
    }
}
