package com.dukeoftoad.toadpack

import org.junit.Assert.assertEquals
import org.junit.Test

class GuideSearchTest {
    private val guides = listOf(
        Guide("Make water safe", listOf("Boil for one minute"), "US CDC"),
        Guide("Severe bleeding", listOf("Press a clean cloth"), "American Red Cross"),
        Guide("Burn first aid", listOf("Cool with water"), "NHS")
    )

    @Test
    fun emergencyNumberValidationKeepsOnlySafeDialCharacters() {
        assertEquals("112", normalizedEmergencyNumber("112"))
        assertEquals("+919876543210", normalizedEmergencyNumber(" +91 98765-43210 "))
        assertEquals(null, normalizedEmergencyNumber("12"))
        assertEquals(null, normalizedEmergencyNumber("911+"))
        assertEquals(null, normalizedEmergencyNumber("++112"))
        assertEquals(null, normalizedEmergencyNumber("call 112"))
        assertEquals(null, normalizedEmergencyNumber("1234567890123456"))
    }

    @Test
    fun emptyQueryReturnsEveryGuide() {
        assertEquals(listOf(0, 1, 2), filterGuides(guides, ""))
        assertEquals(listOf(0, 1, 2), filterGuides(guides, "   "))
        assertEquals(emptyList<Int>(), filterGuides(guides, "the and of"))
    }

    @Test
    fun titleAndStepSearchIsCaseInsensitive() {
        assertEquals(listOf(1), filterGuides(guides, "BLEEDING"))
        assertEquals(listOf(0), filterGuides(guides, "boil"))
    }

    @Test
    fun sourceSearchIsSupported() {
        assertEquals(listOf(2), filterGuides(guides, "nhs"))
    }

    @Test
    fun unknownTextReturnsNoMatches() {
        assertEquals(emptyList<Int>(), filterGuides(guides, "satellite"))
    }

    @Test
    fun everyQueryTermMustMatchSomewhereInTheGuide() {
        assertEquals(listOf(0), filterGuides(guides, "safe one"))
        assertEquals(emptyList<Int>(), filterGuides(guides, "safe satellite"))
    }

    @Test
    fun punctuationAndAccentsAreNormalized() {
        val accented = listOf(Guide("Café-water safety", listOf("Boil it."), "Field Guide"))
        assertEquals(listOf(0), filterGuides(accented, "cafe water!"))
    }

    @Test
    fun guideResultsAreRankedByTitleThenStepsThenSourceAndStayStableOnTies() {
        val ranked = listOf(
            Guide("General safety", listOf("Respond to bleeding"), "Source"),
            Guide("Bleeding control", listOf("Apply pressure"), "Source"),
            Guide("Other topic", listOf("Other step"), "Bleeding source")
        )
        assertEquals(listOf(1, 0, 2), searchGuides(ranked, "bleeding").map { it.guideIndex })
        val tied = listOf(
            Guide("Topic one", listOf("Control bleeding"), "Source"),
            Guide("Topic two", listOf("Treat bleeding"), "Source")
        )
        assertEquals(listOf(0, 1), searchGuides(tied, "bleeding").map { it.guideIndex })
    }

    @Test
    fun curatedSynonymsMatchAndFieldScopeIsApplied() {
        val safetyGuides = listOf(
            Guide("Hemorrhage response", listOf("Apply pressure"), "Field manual"),
            Guide("First aid", listOf("Treat a scald"), "Field manual")
        )
        assertEquals(listOf(0), filterGuides(safetyGuides, "bleeding"))
        assertEquals(listOf(1), filterGuides(safetyGuides, "burn"))
        assertEquals(listOf(0), searchGuides(safetyGuides, "hemorrhage", GuideSearchScope.TITLE).map { it.guideIndex })
        assertEquals(emptyList<Int>(), searchGuides(safetyGuides, "hemorrhage", GuideSearchScope.STEPS).map { it.guideIndex })
        assertEquals(listOf(2), searchGuides(guides, "nhs", GuideSearchScope.SOURCE).map { it.guideIndex })
    }

    @Test
    fun guideHitIncludesMatchingStepAndSnippet() {
        val hit = searchGuides(guides, "boil").single()
        assertEquals(0, hit.guideIndex)
        assertEquals(0, hit.matchingStepIndex)
        assertEquals("Boil for one minute", hit.snippet)
        assertEquals(setOf("boil"), hit.highlightTerms)
    }

    @Test
    fun sourceMatchesRemainVisibleWhenOtherTermsMatchTheTitle() {
        val hit = searchGuides(guides, "safe cdc").single()
        assertEquals(0, hit.guideIndex)
        assertEquals(GuideSearchScope.SOURCE, hit.matchedField)
        assertEquals("US CDC", hit.snippet)
    }
}
