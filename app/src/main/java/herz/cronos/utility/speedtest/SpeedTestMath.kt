package herz.cronos.utility.speedtest

import java.util.Locale
import kotlin.math.abs

/** Unit used to display and compare connection speeds. All conversions start from bits/second. */
enum class SpeedUnit(val label: String, val bitsPerUnit: Double) {
    Mbps("Mbps", 1_000_000.0),
    MBps("MB/s", 8_000_000.0),
    Kbps("kbps", 1_000.0),
    KBps("KB/s", 8_000.0),
    Gbps("Gbps", 1_000_000_000.0),
    GBps("GB/s", 8_000_000_000.0),
    ;

    fun fromBitsPerSecond(bitsPerSecond: Double): Double =
        if (!bitsPerSecond.isFinite() || bitsPerSecond < 0.0) 0.0 else bitsPerSecond / bitsPerUnit

    fun fromBytesPerSecond(bytesPerSecond: Double): Double = fromBitsPerSecond(bytesPerSecond * 8.0)

    fun toBitsPerSecond(value: Double): Double = if (value.isFinite() && value > 0.0) value * bitsPerUnit else 0.0
}

enum class SpeedTestStage {
    Idle,
    Ping,
    Download,
    Upload,
    Done,
}

data class SpeedTestProgress(
    val stage: SpeedTestStage,
    val liveBps: Double = 0.0,
    val downloadBps: Double = 0.0,
    val uploadBps: Double = 0.0,
    val pingMs: Double? = null,
    val jitterMs: Double? = null,
)

data class SpeedTestResult(
    val pingMs: Double,
    val jitterMs: Double,
    val downloadBps: Double,
    val uploadBps: Double,
    val server: String,
    val completedAt: Long,
)

/** Formatting and statistics shared by the speedtest UI and unit tests. */
object SpeedMath {
    /** Formats a throughput value in the selected unit without repeating the unit label. */
    fun formatValue(bitsPerSecond: Double, unit: SpeedUnit): String {
        if (!bitsPerSecond.isFinite() || bitsPerSecond < 0.0) return "--"
        val value = unit.fromBitsPerSecond(bitsPerSecond)
        return when {
            value >= 1000.0 -> String.format(Locale.US, "%.0f", value)
            value >= 100.0 -> String.format(Locale.US, "%.1f", value)
            else -> String.format(Locale.US, "%.2f", value)
        }
    }

    fun formatSpeed(bitsPerSecond: Double, unit: SpeedUnit): String =
        "${formatValue(bitsPerSecond, unit)} ${unit.label}"

    fun formatLatency(millis: Double?): String {
        if (millis == null || !millis.isFinite() || millis < 0.0) return "--"
        if (millis < 1.0) return "<1 ms"
        return "${Math.round(millis)} ms"
    }

    fun latencyStats(samplesMs: List<Double>): Pair<Double, Double> {
        val valid = samplesMs.filter { it.isFinite() && it >= 0.0 }
        if (valid.isEmpty()) return 0.0 to 0.0
        val average = valid.average()
        val jitter = if (valid.size < 2) {
            0.0
        } else {
            valid.zipWithNext().map { (a, b) -> abs(b - a) }.average()
        }
        return average to jitter
    }

    /** A logarithmic dial fraction so both 5 Mbps and 5 Gbps connections move the gauge. */
    fun gaugeFraction(bitsPerSecond: Double): Float {
        if (!bitsPerSecond.isFinite() || bitsPerSecond <= 0.0) return 0f
        val mbps = bitsPerSecond / 1_000_000.0
        val fraction = (kotlin.math.ln(1.0 + mbps) / kotlin.math.ln(1.0 + 2000.0)).toFloat()
        return fraction.coerceIn(0f, 1f)
    }

    /** Extracts a friendly edge location from Cloudflare's speedtest meta JSON. */
    fun parseServerLabel(metaJson: String?): String {
        if (metaJson.isNullOrBlank()) return "Cloudflare"
        val city = jsonStringField(metaJson, "city")
        val country = jsonStringField(metaJson, "country")
        val colo = jsonStringField(metaJson, "colo")
        val location = listOfNotNull(city, country).filter { it.isNotBlank() }.joinToString(", ")
        return when {
            location.isNotEmpty() && !colo.isNullOrBlank() -> "$location · $colo"
            location.isNotEmpty() -> location
            !colo.isNullOrBlank() -> "Cloudflare · $colo"
            else -> "Cloudflare"
        }
    }

    private fun jsonStringField(json: String, field: String): String? {
        val pattern = Regex("\"${Regex.escape(field)}\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
        val value = pattern.find(json)?.groupValues?.getOrNull(1) ?: return null
        return value
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")
            .replace("\\/", "/")
            .takeIf { it.isNotBlank() }
    }
}
