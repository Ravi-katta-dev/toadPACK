package com.dukeoftoad.toadpack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferMetricsTest {
    @Test
    fun calculatesSmoothedSpeedAndEtaForKnownSize() {
        val tracker = TransferRateTracker(alpha = 0.5, stallThresholdMillis = 10_000L)
        val first = tracker.record("pack", done = 0L, total = 10_000L, nowMillis = 1_000L)
        assertEquals(0.0, first.unitsPerSec, 0.01)
        assertNull(first.etaSeconds)
        assertFalse(first.stalled)

        val second = tracker.record("pack", done = 2_000L, total = 10_000L, nowMillis = 3_000L)
        assertEquals(1_000.0, second.unitsPerSec, 0.1)
        assertEquals(8L, second.etaSeconds)
        assertEquals(0.2f, second.fraction!!, 0.001f)

        val third = tracker.record("pack", done = 6_000L, total = 10_000L, nowMillis = 5_000L)
        // instant = 2000 B/s, EWMA = 0.5*2000 + 0.5*1000 = 1500 B/s, remaining = 4000 -> ~3s
        assertEquals(1_500.0, third.unitsPerSec, 0.1)
        assertEquals(3L, third.etaSeconds)
    }

    @Test
    fun detectsStalledTransferAndClearsEta() {
        val tracker = TransferRateTracker(stallThresholdMillis = 5_000L)
        tracker.record("job", done = 500L, total = 2_000L, nowMillis = 1_000L)
        tracker.record("job", done = 1_000L, total = 2_000L, nowMillis = 2_000L)
        val stalled = tracker.record("job", done = 1_000L, total = 2_000L, nowMillis = 8_000L)

        assertTrue(stalled.stalled)
        assertEquals(0.0, stalled.unitsPerSec, 0.01)
        assertNull(stalled.etaSeconds)
    }

    @Test
    fun formatsBytesSpeedAndEtaCleanly() {
        assertEquals("512 B", formatTransferBytes(512L))
        assertEquals("12 KB", formatTransferBytes(12_345L))
        assertEquals("4.5 MB", formatTransferBytes(4_500_000L))
        assertEquals("1.25 GB", formatTransferBytes(1_250_000_000L))

        assertEquals("—", formatTransferSpeed(0.0))
        assertEquals("450 KB/s", formatTransferSpeed(450_000.0))
        assertEquals("2.4 MB/s", formatTransferSpeed(2_400_000.0))
        assertEquals("14 res/s", formatResourceSpeed(14.2))
        assertEquals("2.5 res/s", formatResourceSpeed(2.5))

        assertEquals("Calculating…", formatTransferEta(null))
        assertEquals("~15s left", formatTransferEta(15L))
        assertEquals("~2m 05s left", formatTransferEta(125L))
        assertEquals("~1h 02m left", formatTransferEta(3_720L))
    }

    @Test
    fun mapsDownloadManagerPauseAndFailureReasons() {
        assertEquals("Waiting for Wi-Fi", downloadManagerReasonText(4, 3))
        assertEquals("Waiting for network", downloadManagerReasonText(4, 2))
        assertEquals("Insufficient storage space", downloadManagerReasonText(16, 1006))
        assertEquals("Server returned HTTP 404", downloadManagerReasonText(16, 404))
        assertEquals("", downloadManagerReasonText(2, 0))
    }

    @Test
    fun resetsTrackerStateWhenCounterRestartsOrRemoved() {
        val tracker = TransferRateTracker(alpha = 0.5)
        tracker.record("a", done = 5_000L, total = 10_000L, nowMillis = 1_000L)
        tracker.record("a", done = 7_000L, total = 10_000L, nowMillis = 2_000L)
        val reset = tracker.record("a", done = 100L, total = 10_000L, nowMillis = 3_000L)
        assertEquals(0.0, reset.unitsPerSec, 0.01)
        assertNull(reset.etaSeconds)

        tracker.remove("a")
        val afterRemove = tracker.record("a", done = 500L, total = null, nowMillis = 4_000L)
        assertEquals(0.0, afterRemove.unitsPerSec, 0.01)
        assertNull(afterRemove.fraction)
        assertNull(afterRemove.etaSeconds)
    }
}
