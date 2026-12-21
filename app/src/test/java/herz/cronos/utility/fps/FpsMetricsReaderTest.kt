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
}
