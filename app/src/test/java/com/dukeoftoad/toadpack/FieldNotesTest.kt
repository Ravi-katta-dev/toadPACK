package com.dukeoftoad.toadpack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FieldNotesTest {
    @Test
    fun omitsCoordinatesWhenLocationOptionIsDisabled() {
        val note = createFieldNote(
            text = "Checked water supply",
            includeLocation = false,
            latitude = 28.6139,
            longitude = 77.2090,
            nowMillis = 1_700_000_000_000L,
            id = "n1"
        )
        assertNotNull(note)
        assertEquals("Checked water supply", note!!.text)
        assertNull(note.latitude)
        assertNull(note.longitude)
    }

    @Test
    fun includesValidCoordinatesOnlyWhenExplicitlyEnabled() {
        val note = createFieldNote(
            text = "Road blocked",
            includeLocation = true,
            latitude = 28.6139,
            longitude = 77.2090,
            nowMillis = 1_700_000_000_000L,
            id = "n2"
        )
        assertNotNull(note)
        assertEquals(28.6139, note!!.latitude!!, 0.0001)
        assertEquals(77.2090, note.longitude!!, 0.0001)
    }

    @Test
    fun rejectsBlankNotesAndInvalidCoordinates() {
        assertNull(createFieldNote("   ", false, null, null))
        val invalid = createFieldNote("Test", true, 999.0, 0.0)
        assertNotNull(invalid)
        assertNull(invalid!!.latitude)
        assertNull(invalid.longitude)
    }
}
