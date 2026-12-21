package herz.cronos.utility.fps

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import java.io.File

/** Reads best-effort device stats without root. Missing sensors simply return null. */
class FpsMetricsReader(private val context: Context) {
    private var previousTotal: Long = -1L
    private var previousIdle: Long = -1L

    fun sample(): SensorReadings = SensorReadings(
        gpuPercent = readGpuPercent(),
        cpuPercent = readCpuPercent(),
        batteryTempC = readBatteryTemp(),
        cpuTempC = readCpuTemp(),
    )

    private fun readBatteryTemp(): Float? = runCatching {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val tenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        if (tenths == null || tenths == Int.MIN_VALUE) return@runCatching null
        val celsius = tenths / 10f
        celsius.takeIf { it in 5f..120f }
    }.getOrNull()

    private fun readCpuPercent(): Float? = runCatching {
        val line = File("/proc/stat").useLines { lines ->
            lines.firstOrNull { it.startsWith("cpu ") }
        } ?: return@runCatching null
        val parts = line.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
        if (parts.size < 4) return@runCatching null
        val idle = parts[3] + (parts.getOrNull(4) ?: 0L)
        val total = parts.sum()
        val prevTotal = previousTotal
        val prevIdle = previousIdle
        previousTotal = total
        previousIdle = idle
        if (prevTotal < 0L || prevIdle < 0L) return@runCatching null
        val deltaTotal = total - prevTotal
        val deltaIdle = idle - prevIdle
        if (deltaTotal <= 0L) return@runCatching null
        ((deltaTotal - deltaIdle).toFloat() / deltaTotal.toFloat() * 100f).coerceIn(0f, 100f)
    }.getOrNull()

    private fun readCpuTemp(): Float? {
        val zones = File("/sys/class/thermal").listFiles()
            ?.filter { it.name.startsWith("thermal_zone") }
            ?: return null
        val preferred = listOf("cpu", "soc", "tsens", "ap", "exynos", "mediatek", "core", "cluster")
        var bestScore = -1
        var bestTemp: Float? = null
        var fallback: Float? = null
        for (zone in zones) {
            val temp = readThermalZone(zone) ?: continue
            if (fallback == null) fallback = temp
            val type = runCatching { File(zone, "type").readText().trim().lowercase() }.getOrDefault("")
            val score = preferred.indexOfFirst { type.contains(it) }.let { idx ->
                if (idx < 0) 0 else preferred.size - idx
            }
            if (score > bestScore) {
                bestScore = score
                bestTemp = temp
            }
        }
        return bestTemp ?: fallback
    }

    private fun readThermalZone(zone: File): Float? = runCatching {
        val raw = File(zone, "temp").readText().trim().toFloatOrNull() ?: return@runCatching null
        val celsius = if (raw > 1000f) raw / 1000f else if (raw > 200f) raw / 10f else raw
        celsius.takeIf { it in 5f..120f }
    }.getOrNull()

    private fun readGpuPercent(): Float? {
        for (path in GPU_BUSY_FILES) {
            val parsed = runCatching { parseGpuPercent(File(path).readText()) }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    companion object {
        private val GPU_BUSY_FILES = listOf(
            "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
            "/sys/class/kgsl/kgsl-3d0/gpubusy",
            "/sys/class/kgsl/kgsl-3d0/gpu_utilization",
            "/sys/kernel/gpu/gpu_busy",
            "/sys/class/misc/mali0/device/utilization",
            "/sys/devices/platform/mali.0/utilization",
            "/sys/class/drm/card0/device/gpu_busy_percent",
            "/sys/kernel/debug/kgsl/kgsl-3d0/gpu_busy_percentage",
        )

        internal fun parseGpuPercent(raw: String): Float? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val numbers = Regex("-?\\d+(?:\\.\\d+)?").findAll(trimmed).mapNotNull { it.value.toFloatOrNull() }.toList()
            if (numbers.isEmpty()) return null
            val value = when {
                trimmed.contains("%") -> numbers.first()
                numbers.size >= 2 -> {
                    val busy = numbers[0]
                    val total = numbers[1]
                    if (total > 0f) busy / total * 100f else null
                }
                numbers.first() > 1f -> numbers.first()
                else -> numbers.first() * 100f
            } ?: return null
            return value.coerceIn(0f, 100f)
        }
    }
}
