package com.dukeoftoad.toadpack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineAnswerTest {
    private val guides = listOf(
        Guide("Severe bleeding", listOf("Press a clean cloth over the bleeding wound."), "American Red Cross"),
        Guide("Burn first aid", listOf("Cool the burn with water."), "NHS")
    )

    @Test
    fun returnsTheMatchingSourceExcerpt() {
        val answer = groundedAnswer(guides, "How do I stop bleeding?")
        assertEquals("Severe bleeding", answer.guide?.title)
        assertEquals("Press a clean cloth over the bleeding wound.", answer.excerpt)
    }

    @Test
    fun refusesToGuessWithoutASource() {
        val answer = groundedAnswer(guides, "What does a satellite orbit around?")
        assertNull(answer.guide)
        assertEquals("", answer.excerpt)
    }

    @Test
    fun evidenceRetrievalReturnsOnlyMatchingSentences() {
        val evidence = retrieveEvidence(
            "Boil water for one minute. Store it in a clean covered container. Satellite imagery needs a map.",
            "How long should water boil?"
        )
        assertEquals("Boil water for one minute.", evidence)
    }

    @Test
    fun evidenceRetrievalRefusesUnmatchedQuestions() {
        assertNull(retrieveEvidence("Boil water for one minute.", "Where is the nearest satellite?"))
    }

    @Test
    fun articleExtractionRemovesMediaWikiScriptsAndPageChrome() {
        val text = extractReadableArticleText(
            """
            <html><body>
              <nav>Navigation menu</nav>
              <script>document.documentElement.classList.replace('client-nojs', 'client-js');</script>
              <style>.article { display: none; }</style>
              <div id="mw-content-text"><div class="mw-parser-output">
                <h1>Trench fever</h1><p>Trench fever is transmitted by body lice.</p>
              </div></div>
            </body></html>
            """.trimIndent()
        )

        assertTrue(text.contains("Trench fever is transmitted by body lice."))
        assertFalse(text.contains("document.documentElement"))
        assertFalse(text.contains("client-nojs"))
        assertFalse(text.contains("Navigation menu"))
        assertFalse(text.contains("display: none"))
    }

    @Test
    fun articleExtractionCannotMatchTermsFoundOnlyInsideScripts() {
        val text = extractReadableArticleText(
            "<main><script>satellite rescue signal</script><p>Boil water before use.</p></main>"
        )

        assertNull(retrieveEvidence(text, "satellite rescue"))
        assertEquals("Boil water before use.", retrieveEvidence(text, "boil water"))
    }

    @Test
    fun evidenceRetrievalUsesCuratedEmergencySynonyms() {
        assertEquals(
            "Apply direct pressure to the hemorrhage.",
            retrieveEvidence("Apply direct pressure to the hemorrhage.", "How to stop bleeding")
        )
    }

    @Test
    fun groundedAnswerDoesNotReturnAnUnrelatedFirstStep() {
        val titleOnly = listOf(Guide("Bleeding guide", listOf("Call for help."), "Field manual"))
        val answer = groundedAnswer(titleOnly, "bleeding")
        assertNull(answer.guide)
        assertEquals("", answer.excerpt)
    }

    @Test
    fun modelGenerationIsDisabledForMedicalSourcesAndQuestions() {
        assertTrue(isRestrictedModelTopic("How should I treat a burn?", "Guide", "Cool it with water."))
        assertTrue(isRestrictedModelTopic("Summarize this", "First aid handbook", "Other text."))
        assertFalse(isRestrictedModelTopic("What is a satellite?", "Astronomy", "A satellite orbits a planet."))
    }

    @Test
    fun retrievesEvidenceFromSafetyHtmlContentAfterCleanup() {
        val cleaned = extractReadableArticleText(
            """
            <html><body>
              <nav>Menu</nav><script>var secret = "ignore";</script>
              <main><p>Never walk or drive through moving floodwater.</p></main>
            </body></html>
            """.trimIndent()
        )
        assertEquals("Never walk or drive through moving floodwater.", retrieveEvidence(cleaned, "moving floodwater"))
        assertNull(retrieveEvidence(cleaned, "secret ignore"))
    }
}
