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
}
