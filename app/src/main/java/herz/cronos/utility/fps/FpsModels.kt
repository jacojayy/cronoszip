package herz.cronos.utility.fps

import kotlin.math.max
import kotlin.math.roundToInt

enum class FpsHudMode(val label: String, val description: String) {
    Random("Random", "Shows simulated random stats to preview the overlay."),
    Measure("Measure FPS", "Samples real frame times; tap START on the HUD then STOP to calculate the average."),
}

enum class FpsHudLayout(val label: String) {
    Vertical("Stacked"),
    Horizontal("Side by side"),
}

data class FpsHudSettings(
    val layout: FpsHudLayout = FpsHudLayout.Vertical,
    val scale: Float = 1f,
    val opacity: Float = 1f,
    val panelOpacity: Float = 0.9f,
    val showHeader: Boolean = true,
    val showFps: Boolean = true,
    val showSummary: Boolean = true,
    val showGpu: Boolean = true,
    val showCpu: Boolean = true,
    val showBatteryTemp: Boolean = true,
    val showCpuTemp: Boolean = true,
    val showLabels: Boolean = true,
    val showStartButton: Boolean = true,
    val showStatus: Boolean = true,
    val accentFollowsTheme: Boolean = true,
    val accentArgb: Int = 0xFF35D6FF.toInt(),
    val highFpsLayerSource: Boolean = true,
)

data class SensorReadings(
    val gpuPercent: Float? = null,
    val cpuPercent: Float? = null,
    val batteryTempC: Float? = null,
    val cpuTempC: Float? = null,
)

data class FpsSnapshot(
    val fps: Float?,
    val avgFps: Float?,
    val maxFps: Float?,
    val onePercentLow: Float?,
    val gpuPercent: Float?,
    val cpuPercent: Float?,
    val batteryTempC: Float?,
    val cpuTempC: Float?,
)

data class FpsResult(
    val averageFps: Float,
    val onePercentLowFps: Float,
    val maxFps: Float,
    val frames: Int,
    val durationSeconds: Float,
)

object FpsMath {
    /**
     * Summarizes frame intervals (in nanoseconds) into average FPS, 1% low FPS and peak FPS.
     * The 1% low is the average of the slowest 1% of frames, converted back to FPS.
     */
    fun summarize(frameDurationsNanos: List<Long>): FpsResult? {
        val valid = frameDurationsNanos.filter { it > 0L }
        if (valid.isEmpty()) return null
        val totalNanos = valid.sum()
        if (totalNanos <= 0L) return null
        val averageFps = valid.size * 1_000_000_000f / totalNanos
        val maxFps = 1_000_000_000f / valid.minOrNull()!!
        val slowCount = max(1, (valid.size * 0.01f).roundToInt().coerceAtMost(valid.size))
        val slowest = valid.sortedDescending().take(slowCount)
        val slowAverageNanos = slowest.sum().toDouble() / slowest.size
        val onePercentLow = (1_000_000_000.0 / slowAverageNanos).toFloat()
        return FpsResult(
            averageFps = averageFps,
            onePercentLowFps = onePercentLow,
            maxFps = maxFps,
            frames = valid.size,
            durationSeconds = totalNanos / 1_000_000_000f,
        )
    }

    fun randomSnapshot(): FpsSnapshot {
        val fps = (28..240).random().toFloat()
        val avg = (fps * (0.90f + (0..8).random() / 100f)).coerceAtMost(240f)
        val maxFps = (fps * (1.02f + (0..12).random() / 100f)).coerceAtLeast(fps)
        val onePercentLow = (fps * (0.55f + (0..28).random() / 100f)).coerceAtMost(avg)
        val gpu = 8f + (0..86).random()
        val cpu = 10f + (0..82).random()
        val battery = 29.5f + (0..120).random() / 10f
        val cpuTemp = battery + 6f + (0..180).random() / 10f
        return FpsSnapshot(
            fps = fps,
            avgFps = avg,
            maxFps = maxFps,
            onePercentLow = onePercentLow,
            gpuPercent = gpu,
            cpuPercent = cpu,
            batteryTempC = battery,
            cpuTempC = cpuTemp,
        )
    }
}

data class FpsHudState(
    val running: Boolean = false,
    val mode: FpsHudMode = FpsHudMode.Measure,
    val random: Boolean = false,
    val measuring: Boolean = false,
    val elapsedSeconds: Float = 0f,
    val liveFps: Float? = null,
    val avgFps: Float? = null,
    val maxFps: Float? = null,
    val onePercentLow: Float? = null,
    val gpuPercent: Float? = null,
    val cpuPercent: Float? = null,
    val batteryTempC: Float? = null,
    val cpuTempC: Float? = null,
    val frames: Int = 0,
    val result: FpsResult? = null,
    val frameSourceLabel: String? = null,
    val error: String? = null,
)

object FpsHudController {
    private val _state = kotlinx.coroutines.flow.MutableStateFlow(FpsHudState())
    val state: kotlinx.coroutines.flow.StateFlow<FpsHudState> = _state

    private val _settings = kotlinx.coroutines.flow.MutableStateFlow(FpsHudSettings())
    val settings: kotlinx.coroutines.flow.StateFlow<FpsHudSettings> = _settings

    fun update(transform: (FpsHudState) -> FpsHudState) {
        _state.value = transform(_state.value)
    }

    fun setSettings(value: FpsHudSettings) {
        _settings.value = value
    }

    fun setMode(mode: FpsHudMode) {
        if (_state.value.mode == mode) return
        update {
            it.copy(
                mode = mode,
                random = false,
                measuring = false,
                elapsedSeconds = 0f,
                liveFps = null,
                avgFps = null,
                maxFps = null,
                onePercentLow = null,
                gpuPercent = null,
                cpuPercent = null,
                batteryTempC = null,
                cpuTempC = null,
                frames = 0,
                result = null,
                frameSourceLabel = null,
            )
        }
    }

    fun clearError() {
        update { it.copy(error = null) }
    }

    fun setError(message: String) {
        update { it.copy(error = message) }
    }

    fun setStopped() {
        update {
            it.copy(
                running = false,
                random = false,
                measuring = false,
                elapsedSeconds = 0f,
                liveFps = null,
                avgFps = null,
                maxFps = null,
                onePercentLow = null,
                gpuPercent = null,
                cpuPercent = null,
                batteryTempC = null,
                cpuTempC = null,
                frames = 0,
                result = null,
                frameSourceLabel = null,
            )
        }
    }
}
