package com.dukeoftoad.toadpack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreparednessPlansTest {
    @Test
    fun evaluatesReadyAndMissingReferencesWithoutDroppingThem() {
        val plan = PreparednessPlan(
            id = "p1",
            name = "Home kit",
            guideIds = listOf("water-boiling", "deleted-guide"),
            zimPackNames = listOf("med.zim", "removed.zim"),
            mapRegionNames = listOf("Home town", "Old region"),
            overlayIds = listOf("ov-1", "ov-missing"),
            checklist = listOf(
                PlanChecklistItem("c1", "Water", checked = true),
                PlanChecklistItem("c2", "Radio", checked = false)
            )
        )

        val report = evaluatePlanReadiness(
            plan = plan,
            availableGuideIds = setOf("water-boiling"),
            packSizesByName = mapOf("med.zim" to 1_500_000L),
            availableMapNames = setOf("Home town"),
            overlaySizesById = mapOf("ov-1" to 250_000L)
        )

        assertEquals(8, report.totalReferenced)
        assertEquals(4, report.readyCount)
        assertEquals(0.5f, report.fraction, 0.0001f)
        assertTrue(report.hasMissingItems)
        assertEquals(listOf("deleted-guide"), report.missingGuides)
        assertEquals(listOf("removed.zim"), report.missingPacks)
        assertEquals(listOf("Old region"), report.missingMaps)
        assertEquals(listOf("ov-missing"), report.missingOverlays)
        assertEquals(1, report.completedChecklist)
        assertEquals(2, report.totalChecklist)
        assertEquals(1_750_000L, report.storageBytes)
    }

    @Test
    fun emptyPlanReportsCompleteAndZeroStorage() {
        val report = evaluatePlanReadiness(
            plan = PreparednessPlan(id = "empty", name = "Empty"),
            availableGuideIds = emptySet(),
            packSizesByName = emptyMap(),
            availableMapNames = emptySet(),
            overlaySizesById = emptyMap()
        )
        assertEquals(0, report.totalReferenced)
        assertEquals(1f, report.fraction, 0.0001f)
        assertFalse(report.hasMissingItems)
        assertEquals(0L, report.storageBytes)
    }

    @Test
    fun togglingChecklistItemOnlyChangesTargetItem() {
        val plan = PreparednessPlan(
            id = "p2",
            name = "Trip",
            checklist = listOf(
                PlanChecklistItem("a", "Torch", checked = false),
                PlanChecklistItem("b", "Whistle", checked = true)
            )
        )
        val updated = togglePlanChecklistItem(plan, "a")
        assertTrue(updated.checklist[0].checked)
        assertTrue(updated.checklist[1].checked)
        val reverted = togglePlanChecklistItem(updated, "b")
        assertTrue(reverted.checklist[0].checked)
        assertFalse(reverted.checklist[1].checked)
    }
}
