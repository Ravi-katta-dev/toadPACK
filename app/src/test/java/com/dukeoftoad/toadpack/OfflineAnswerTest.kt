package com.dukeoftoad.toadpack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineAnswerTest {
    private val guides = listOf(
        Guide("Severe bleeding", listOf("Press a clean cloth on the wound."), "American Red Cross"),
        Guide("Burn first aid", listOf("Cool the burn with water."), "NHS")
    )

    @Test
    fun returnsTheMatchingSourceExcerpt() {
        val answer = groundedAnswer(guides, "How do I stop severe bleeding?")
        assertEquals("Severe bleeding", answer.guide?.title)
        assertEquals("Press a clean cloth on the wound.", answer.excerpt)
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
    fun modelGenerationIsDisabledForMedicalSourcesAndQuestions() {
        assertTrue(isRestrictedModelTopic("How should I treat a burn?", "Guide", "Cool it with water."))
        assertTrue(isRestrictedModelTopic("Summarize this", "First aid handbook", "Other text."))
        assertFalse(isRestrictedModelTopic("What is a satellite?", "Astronomy", "A satellite orbits a planet."))
    }
}
