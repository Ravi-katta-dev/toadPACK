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

    @Test
    fun bundledGuidesJsonHasUniqueStableIds() {
        val file = listOf(
            java.io.File("src/main/assets/guides.json"),
            java.io.File("app/src/main/assets/guides.json")
        ).firstOrNull { it.isFile }
        org.junit.Assert.assertTrue("guides.json not found", file != null)
        val raw = file!!.readText(Charsets.UTF_8)
        val ids = Regex("\"id\"\\s*:\\s*\"([^\"]+)\"").findAll(raw).map { it.groupValues[1] }.toList()
        org.junit.Assert.assertTrue("Expected at least 16 bundled guides with ids", ids.size >= 16)
        org.junit.Assert.assertEquals("Guide ids must be unique", ids.size, ids.toSet().size)
    }

    @Test
    fun supportsPrefixStemmingExpandedSynonymsAndTypoTolerance() {
        val rich = listOf(
            Guide("Suspected hypothermia", listOf("Warm the center of the body first"), "Red Cross", category = "Cold & Heat"),
            Guide("Suspected fractures and sprains", listOf("Immobilize the limb"), "Red Cross", category = "First aid"),
            Guide("Severe bleeding", listOf("Apply firm direct pressure"), "Red Cross", category = "First aid")
        )
        // Prefix / stem
        assertEquals(listOf(2), filterGuides(rich, "bleed"))
        assertEquals(listOf(0), filterGuides(rich, "hypotherm"))
        // Expanded synonym
        assertEquals(listOf(1), filterGuides(rich, "broken"))
        // Single-edit typo tolerance
        assertEquals(listOf(0), filterGuides(rich, "hypotherma"))
        // Category filter
        assertEquals(listOf(0), searchGuides(rich, "", category = "Cold & Heat").map { it.guideIndex })
        assertEquals(listOf(1, 2), searchGuides(rich, "", category = "First aid").map { it.guideIndex })
    }

    @Test
    fun stemSearchTokenHandlesCommonEnglishSuffixes() {
        assertEquals("bleed", stemSearchToken("bleeding"))
        assertEquals("fractur", stemSearchToken("fractures"))
        assertEquals("burn", stemSearchToken("burn"))
        assertEquals("treat", stemSearchToken("treated"))
        assertEquals("water", stemSearchToken("water"))
    }
}
