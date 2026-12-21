package herz.cronos.utility.fps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FpsMetricsReaderTest {
    @Test
    fun parsesPercentStrings() {
        assertEquals(42f, FpsMetricsReader.parseGpuPercent("42")!!, 0.01f)
        assertEquals(75f, FpsMetricsReader.parseGpuPercent("75 %")!!, 0.01f)
        assertEquals(45f, FpsMetricsReader.parseGpuPercent("0.45")!!, 0.01f)
    }

    @Test
    fun parsesBusyTotalPairs() {
        assertEquals(50f, FpsMetricsReader.parseGpuPercent("100 200")!!, 0.01f)
        assertNull(FpsMetricsReader.parseGpuPercent("0 0"))
    }

    @Test
    fun rejectsEmptyOrNonNumericValues() {
        assertNull(FpsMetricsReader.parseGpuPercent(""))
        assertNull(FpsMetricsReader.parseGpuPercent("n/a"))
    }

    @Test
    fun parsesKgslBusyTotalCounters() {
        val pair = FpsMetricsReader.parseGpuBusyPair("235215 1016848")
        assertEquals(235215L, pair?.first)
        assertEquals(1016848L, pair?.second)
        assertNull(FpsMetricsReader.parseGpuBusyPair("0 0"))
        assertNull(FpsMetricsReader.parseGpuBusyPair("garbage"))
    }

    @Test
    fun defaultSettingsKeepAllCoreMetricsVisible() {
        val settings = FpsHudSettings()
        assertEquals(FpsHudLayout.Vertical, settings.layout)
        assertEquals(1f, settings.scale, 0.001f)
        assertEquals(1f, settings.opacity, 0.001f)
        assertEquals(true, settings.accentFollowsTheme)
        assertEquals(true, settings.showFps)
        assertEquals(true, settings.showGpu)
        assertEquals(true, settings.showCpu)
        assertEquals(true, settings.showBatteryTemp)
        assertEquals(true, settings.showCpuTemp)
        assertEquals(true, settings.highFpsLayerSource)
    }
}
