package herz.cronos.utility.fps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FpsMathTest {
    @Test
    fun summarizesSteadySixtyFps() {
        val intervals = List(120) { 16_666_667L }
        val result = FpsMath.summarize(intervals)
        assertNotNull(result)
        result ?: return
        assertEquals(60f, result.averageFps, 0.05f)
        assertEquals(60f, result.onePercentLowFps, 0.05f)
        assertEquals(60f, result.maxFps, 0.05f)
        assertEquals(120, result.frames)
        assertEquals(2f, result.durationSeconds, 0.05f)
    }

    @Test
    fun onePercentLowUsesSlowestFrames() {
        val fast = List(99) { 10_000_000L }
        val slow = listOf(50_000_000L)
        val result = FpsMath.summarize(fast + slow)
        assertNotNull(result)
        result ?: return
        assertEquals(20f, result.onePercentLowFps, 0.5f)
        assertTrue(result.averageFps > 20f)
    }

    @Test
    fun emptyInputReturnsNull() {
        assertNull(FpsMath.summarize(emptyList()))
        assertNull(FpsMath.summarize(listOf(0L, -1L)))
    }

    @Test
    fun randomSnapshotStaysInPlausibleRange() {
        val snapshot = FpsMath.randomSnapshot()
        assertTrue(snapshot.fps != null && snapshot.fps in 1f..200f)
        assertTrue(snapshot.gpuPercent != null && snapshot.gpuPercent in 0f..100f)
        assertTrue(snapshot.cpuPercent != null && snapshot.cpuPercent in 0f..100f)
        val battery = snapshot.batteryTempC
        val cpu = snapshot.cpuTempC
        assertTrue(battery != null && cpu != null && cpu > battery)
    }
}
