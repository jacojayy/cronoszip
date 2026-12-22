package herz.cronos.utility.speedtest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedMathTest {

    @Test
    fun convertsBitsPerSecondIntoEverySelectableUnit() {
        val bps = 100_000_000.0
        assertEquals(100.0, SpeedUnit.Mbps.fromBitsPerSecond(bps), 0.000001)
        assertEquals(12.5, SpeedUnit.MBps.fromBitsPerSecond(bps), 0.000001)
        assertEquals(100_000.0, SpeedUnit.Kbps.fromBitsPerSecond(bps), 0.000001)
        assertEquals(12_500.0, SpeedUnit.KBps.fromBitsPerSecond(bps), 0.000001)
        assertEquals(0.1, SpeedUnit.Gbps.fromBitsPerSecond(bps), 0.000001)
        assertEquals(0.0125, SpeedUnit.GBps.fromBitsPerSecond(bps), 0.000001)
    }

    @Test
    fun convertsBytesPerSecondAndRoundTrips() {
        assertEquals(1.0, SpeedUnit.MBps.fromBytesPerSecond(1_000_000.0), 0.000001)
        assertEquals(8.0, SpeedUnit.Mbps.fromBytesPerSecond(1_000_000.0), 0.000001)
        assertEquals(100.0, SpeedUnit.KBps.fromBytesPerSecond(100_000.0), 0.000001)
        for (unit in SpeedUnit.entries) {
            val bits = unit.toBitsPerSecond(42.5)
            assertEquals(42.5, unit.fromBitsPerSecond(bits), 0.000001)
        }
        assertEquals(0.0, SpeedUnit.Mbps.fromBitsPerSecond(Double.NaN), 0.0)
        assertEquals(0.0, SpeedUnit.Mbps.fromBitsPerSecond(-10.0), 0.0)
        assertEquals(0.0, SpeedUnit.Mbps.toBitsPerSecond(-5.0), 0.0)
    }

    @Test
    fun formatsSpeedValuesWithReadablePrecision() {
        assertEquals("100.0", SpeedMath.formatValue(100_000_000.0, SpeedUnit.Mbps))
        assertEquals("1500", SpeedMath.formatValue(1_500_000_000.0, SpeedUnit.Mbps))
        assertEquals("94.37", SpeedMath.formatValue(94_370_000.0, SpeedUnit.Mbps))
        assertEquals("11.80", SpeedMath.formatValue(94_370_000.0, SpeedUnit.MBps))
        assertEquals("94.37 Mbps", SpeedMath.formatSpeed(94_370_000.0, SpeedUnit.Mbps))
        assertEquals("11.80 MB/s", SpeedMath.formatSpeed(94_370_000.0, SpeedUnit.MBps))
        assertEquals("0.00", SpeedMath.formatValue(0.0, SpeedUnit.Mbps))
        assertEquals("--", SpeedMath.formatValue(Double.NaN, SpeedUnit.Mbps))
        assertEquals("--", SpeedMath.formatValue(-1.0, SpeedUnit.Kbps))
    }

    @Test
    fun formatsLatencyAndComputesJitter() {
        assertEquals("--", SpeedMath.formatLatency(null))
        assertEquals("--", SpeedMath.formatLatency(Double.NaN))
        assertEquals("<1 ms", SpeedMath.formatLatency(0.4))
        assertEquals("24 ms", SpeedMath.formatLatency(23.6))
        assertEquals("10 ms", SpeedMath.formatLatency(10.0))

        val (ping, jitter) = SpeedMath.latencyStats(listOf(10.0, 20.0, 30.0))
        assertEquals(20.0, ping, 0.0001)
        assertEquals(10.0, jitter, 0.0001)
        val (singlePing, singleJitter) = SpeedMath.latencyStats(listOf(7.0))
        assertEquals(7.0, singlePing, 0.0001)
        assertEquals(0.0, singleJitter, 0.0001)
        assertEquals(0.0, SpeedMath.latencyStats(emptyList()).first, 0.0)
        assertEquals(0.0, SpeedMath.latencyStats(listOf(-1.0, Double.NaN)).first, 0.0)
    }

    @Test
    fun gaugeFractionIsBoundedAndMonotonic() {
        assertEquals(0f, SpeedMath.gaugeFraction(0.0), 0f)
        assertEquals(0f, SpeedMath.gaugeFraction(-5.0), 0f)
        val slow = SpeedMath.gaugeFraction(5_000_000.0)
        val fast = SpeedMath.gaugeFraction(500_000_000.0)
        val huge = SpeedMath.gaugeFraction(100_000_000_000.0)
        assertTrue(slow > 0f && slow < fast)
        assertTrue(fast > slow && fast <= 1f)
        assertTrue(huge <= 1f)
    }

    @Test
    fun parsesServerLabelFromMetaJson() {
        val json = """{"city":"Frankfurt","country":"DE","colo":"FRA","asn":123}"""
        assertEquals("Frankfurt, DE · FRA", SpeedMath.parseServerLabel(json))
        assertEquals("Cloudflare · FRA", SpeedMath.parseServerLabel("""{"colo":"FRA"}"""))
        assertEquals("Tokyo, JP", SpeedMath.parseServerLabel("""{"city":"Tokyo","country":"JP"}"""))
        assertEquals("Cloudflare", SpeedMath.parseServerLabel("not json"))
        assertEquals("Cloudflare", SpeedMath.parseServerLabel(null))
        assertEquals("A\"B, DE · X", SpeedMath.parseServerLabel("""{"city":"A\"B","country":"DE","colo":"X"}"""))
    }
}
