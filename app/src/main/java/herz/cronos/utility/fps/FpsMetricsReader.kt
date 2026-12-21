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
    private var procStatAvailable = true

    private var gpuPath: String? = null
    private var gpuPairPath: String? = null
    private var previousGpuBusy: Long = -1L
    private var previousGpuTotal: Long = -1L

    fun sample(): SensorReadings = SensorReadings(
        gpuPercent = readGpuPercent(),
        cpuPercent = readCpuPercent(),
        batteryTempC = readBatteryTemp(),
        cpuTempC = readCpuTemp(),
    )

    private fun readBatteryTemp(): Float? {
        val fromIntent = runCatching {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val tenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            if (tenths == null || tenths == Int.MIN_VALUE) return@runCatching null
            val celsius = tenths / 10f
            celsius.takeIf { it in 5f..120f }
        }.getOrNull()
        if (fromIntent != null) return fromIntent

        for (path in BATTERY_TEMP_FILES) {
            val temp = runCatching {
                val raw = File(path).readText().trim().toFloatOrNull() ?: return@runCatching null
                when {
                    raw > 1000f -> raw / 1000f
                    raw > 200f -> raw / 10f
                    else -> raw
                }.takeIf { it in 5f..120f }
            }.getOrNull()
            if (temp != null) return temp
        }
        return null
    }

    private fun readCpuPercent(): Float? = readProcStatPercent() ?: readCpuClockPercent()

    private fun readProcStatPercent(): Float? {
        if (!procStatAvailable) return null
        val line = runCatching {
            File("/proc/stat").useLines { lines ->
                lines.firstOrNull { it.startsWith("cpu ") }
            }
        }.onFailure { procStatAvailable = false }.getOrNull() ?: return null
        val parts = line.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
        if (parts.size < 4) return null
        val idle = parts[3] + (parts.getOrNull(4) ?: 0L)
        val total = parts.sum()
        val prevTotal = previousTotal
        val prevIdle = previousIdle
        previousTotal = total
        previousIdle = idle
        if (prevTotal < 0L || prevIdle < 0L) return null
        val deltaTotal = total - prevTotal
        val deltaIdle = idle - prevIdle
        if (deltaTotal <= 0L) return null
        return ((deltaTotal - deltaIdle).toFloat() / deltaTotal.toFloat() * 100f).coerceIn(0f, 100f)
    }

    /**
     * Android 11+ denies /proc/stat to normal apps, so fall back to the CPU frequency
     * ratio (current clocks vs maximum clocks), which is readable from cpufreq sysfs.
     */
    private fun readCpuClockPercent(): Float? {
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        var currentSum = 0L
        var maxSum = 0L
        var validCores = 0
        for (index in 0 until cores) {
            val current = readFirstLong(
                "/sys/devices/system/cpu/cpu$index/cpufreq/scaling_cur_freq",
                "/sys/devices/system/cpu/cpu$index/cpufreq/cpuinfo_cur_freq",
            ) ?: continue
            val max = readFirstLong(
                "/sys/devices/system/cpu/cpu$index/cpufreq/cpuinfo_max_freq",
                "/sys/devices/system/cpu/cpu$index/cpufreq/scaling_max_freq",
            ) ?: continue
            if (current <= 0L || max <= 0L) continue
            currentSum += current
            maxSum += max
            validCores++
        }
        if (validCores == 0 || maxSum <= 0L) return null
        return (currentSum.toDouble() / maxSum.toDouble() * 100.0).toFloat().coerceIn(0f, 100f)
    }

    private fun readFirstLong(vararg paths: String): Long? {
        for (path in paths) {
            val value = runCatching { File(path).readText().trim().toLongOrNull() }.getOrNull()
            if (value != null) return value
        }
        return null
    }

    private fun readCpuTemp(): Float? {
        val zones = File("/sys/class/thermal").listFiles()
            ?.filter { it.name.startsWith("thermal_zone") }
            .orEmpty()
        val preferred = listOf("cpu", "cpuss", "soc", "tsens", "ap", "exynos", "mediatek", "core", "cluster")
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
        if (bestTemp != null) return bestTemp
        if (fallback != null) return fallback
        for (path in CPU_TEMP_FILES) {
            val temp = runCatching {
                val raw = File(path).readText().trim().toFloatOrNull() ?: return@runCatching null
                when {
                    raw > 1000f -> raw / 1000f
                    raw > 200f -> raw / 10f
                    else -> raw
                }.takeIf { it in 5f..120f }
            }.getOrNull()
            if (temp != null) return temp
        }
        return null
    }

    private fun readThermalZone(zone: File): Float? = runCatching {
        val raw = File(zone, "temp").readText().trim().toFloatOrNull() ?: return@runCatching null
        val celsius = when {
            raw > 1000f -> raw / 1000f
            raw > 200f -> raw / 10f
            else -> raw
        }
        celsius.takeIf { it in 5f..120f }
    }.getOrNull()

    private fun readGpuPercent(): Float? {
        val cached = gpuPath
        if (cached != null) {
            val value = runCatching { readGpuPath(cached) }.getOrNull()
            if (value != null) return value
            gpuPath = null
            if (gpuPairPath == cached) resetGpuPair()
        }

        for (path in GPU_BUSY_FILES) {
            val value = runCatching { readGpuPath(path) }.getOrNull() ?: continue
            gpuPath = path
            return value
        }
        return null
    }

    private fun readGpuPath(path: String): Float? {
        val raw = File(path).readText()
        return if (path.contains("gpubusy")) {
            val pair = parseGpuBusyPair(raw) ?: return null
            val percent = computeGpuBusyPercent(pair, path)
            percent
        } else {
            parseGpuPercent(raw)
        }
    }

    private fun computeGpuBusyPercent(pair: Pair<Long, Long>, path: String): Float? {
        val (busy, total) = pair
        if (total <= 0L) return null
        if (gpuPairPath != path || previousGpuBusy < 0L || previousGpuTotal < 0L) {
            gpuPairPath = path
            previousGpuBusy = busy
            previousGpuTotal = total
            return (busy.toDouble() / total.toDouble() * 100.0).toFloat().coerceIn(0f, 100f)
        }
        val deltaBusy = busy - previousGpuBusy
        val deltaTotal = total - previousGpuTotal
        previousGpuBusy = busy
        previousGpuTotal = total
        if (deltaBusy < 0L || deltaTotal <= 0L) return null
        return (deltaBusy.toDouble() / deltaTotal.toDouble() * 100.0).toFloat().coerceIn(0f, 100f)
    }

    private fun resetGpuPair() {
        gpuPairPath = null
        previousGpuBusy = -1L
        previousGpuTotal = -1L
    }

    companion object {
        private val GPU_BUSY_FILES = listOf(
            "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
            "/sys/class/kgsl/kgsl-3d0/gpubusy",
            "/sys/class/kgsl/kgsl-3d0/gpu_utilization",
            "/sys/class/kgsl/kgsl-3d0/devfreq/gpu_load",
            "/sys/kernel/gpu/gpu_busy",
            "/sys/class/misc/mali0/device/utilization",
            "/sys/devices/platform/mali/utilization",
            "/sys/class/misc/pvrsrvkm/device/utilisation",
            "/sys/class/devfreq/gpu/load",
            "/sys/class/drm/card0/device/gpu_busy_percent",
            "/sys/kernel/debug/kgsl/kgsl-3d0/gpu_busy_percentage",
        )

        private val BATTERY_TEMP_FILES = listOf(
            "/sys/class/power_supply/battery/temp",
            "/sys/class/power_supply/bms/temp",
        )

        private val CPU_TEMP_FILES = listOf(
            "/sys/devices/system/cpu/cpu0/cpufreq/cpu_temp",
            "/sys/devices/virtual/thermal/thermal_zone0/temp",
            "/sys/class/hwmon/hwmon0/temp1_input",
        )

        internal fun parseGpuBusyPair(raw: String): Pair<Long, Long>? {
            val numbers = Regex("-?\\d+").findAll(raw.trim()).mapNotNull { it.value.toLongOrNull() }.toList()
            if (numbers.size < 2) return null
            val busy = numbers[0]
            val total = numbers[1]
            if (busy < 0L || total <= 0L) return null
            return busy to total
        }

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
