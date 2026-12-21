package herz.cronos.utility.fps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FpsLayerSamplerTest {
    @Test
    fun countsFrameReadyTimesAboveDisplayRefreshRate() {
        val start = 2_000_000_000L
        val lines = buildString {
            appendLine("16666666")
            repeat(200) { index ->
                val ready = start + index * 5_000_000L
                appendLine("0 0 $ready")
            }
        }
        val sample = FpsLayerSampler.parseLayerLatency(lines)
        assertNotNull(sample)
        sample ?: return
        assertEquals(200f, sample.fps, 0.5f)
        assertEquals(199, sample.intervalsNanos.size)
        assertEquals(5_000_000L, sample.intervalsNanos.first())
    }

    @Test
    fun prefersFrameReadyOverPresentTimestamps() {
        val start = 5_000_000_000L
        val lines = buildString {
            repeat(50) { index ->
                val desired = start + index * 16_666_667L
                val actual = desired + 1_000_000L
                val ready = start + index * 4_000_000L
                appendLine("$desired $actual $ready")
            }
        }
        val sample = FpsLayerSampler.parseLayerLatency(lines)
        assertNotNull(sample)
        assertEquals(250f, sample!!.fps, 1f)
    }

    @Test
    fun returnsNullWhenOnlyZeroOrMalformedRows() {
        assertNull(FpsLayerSampler.parseLayerLatency("16666666\n0 0 0\n0 0 0\n"))
        assertNull(FpsLayerSampler.parseLayerLatency("not a latency dump"))
        assertNull(FpsLayerSampler.parseLayerLatency(""))
    }

    @Test
    fun keepsOnlyRecentOneSecondWindow() {
        val start = 1_000_000_000L
        val lines = buildString {
            // Old frames far in the past.
            repeat(5) { index -> appendLine("0 0 ${start + index * 100L}") }
            // Recent frames at 100 FPS.
            repeat(101) { index -> appendLine("0 0 ${start + 10_000_000_000L + index * 10_000_000L}") }
        }
        val sample = FpsLayerSampler.parseLayerLatency(lines)
        assertNotNull(sample)
        assertEquals(100f, sample!!.fps, 0.5f)
        assertEquals(101, sample.timestampsNanos.size)
    }
}
