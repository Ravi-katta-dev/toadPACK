package com.dukeoftoad.toadpack

import org.junit.Assert.assertEquals
import org.junit.Test

class CompassMathTest {
    @Test
    fun rotatesAcrossNorthUsingShortestPath() {
        assertEquals(20f, shortestAngleDelta(350f, 10f), 0.001f)
        assertEquals(-20f, shortestAngleDelta(10f, 350f), 0.001f)
        assertEquals(0f, shortestAngleDelta(180f, 180f), 0.001f)
        assertEquals(90f, shortestAngleDelta(270f, 0f), 0.001f)
    }
}
