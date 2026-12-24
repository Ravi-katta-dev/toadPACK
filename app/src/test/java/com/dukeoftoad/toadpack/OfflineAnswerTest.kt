package com.dukeoftoad.toadpack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
