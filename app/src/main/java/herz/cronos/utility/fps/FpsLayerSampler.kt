package herz.cronos.utility.fps

import herz.cronos.utility.data.PrivilegedFileAccess
import java.util.Locale

data class LayerFrameSample(
    val fps: Float,
    val timestampsNanos: List<Long>,
    val intervalsNanos: List<Long>,
)

/**
 * Samples real compositor frame submissions for the foreground layer through Root/Shizuku.
 * Unlike Choreographer this can report frames faster than the display refresh rate and also
 * exposes frame-to-frame intervals for 1% low calculations.
 */
class FpsLayerSampler {
    @Volatile
    var lastError: String? = null
        private set

    @Volatile
    private var available = false
    @Volatile
    private var lastAvailabilityCheck = 0L

    /** Cheap cached check safe to call from the UI thread. */
    fun isAvailable(): Boolean = available

    private fun refreshAvailability() {
        val now = System.currentTimeMillis()
        if (now - lastAvailabilityCheck < 15_000L) return
        lastAvailabilityCheck = now
        available = runCatching {
            if (!PrivilegedFileAccess.canUseElevatedAccess()) {
                kotlinx.coroutines.runBlocking { PrivilegedFileAccess.detect() }
            }
            PrivilegedFileAccess.canUseElevatedAccess()
        }.getOrDefault(false)
    }

    fun sample(): LayerFrameSample? {
        refreshAvailability()
        if (!available) {
            lastError = null
            return null
        }
        val output = PrivilegedFileAccess.runElevatedShellBlocking(SCRIPT, 5_000L)
            .onFailure { lastError = it.message }
            .getOrNull() ?: return null
        val parsed = parseLayerLatency(output)
        if (parsed == null) {
            lastError = "No foreground layer frame data"
        } else {
            lastError = null
        }
        return parsed
    }

    companion object {
        private const val SCRIPT = """
pkg=$(dumpsys activity activities 2>/dev/null | grep -m1 'mResumedActivity' | sed -n 's/.* \([a-zA-Z0-9_.]*\)\/[^ ]*.*/\1/p')
[ -z "${'$'}pkg" ] && pkg=$(dumpsys window 2>/dev/null | grep -m1 'mCurrentFocus' | sed -n 's/.* \([a-zA-Z0-9_.]*\)\/[^ ]*.*/\1/p')
layers=$(dumpsys SurfaceFlinger --list 2>/dev/null)
layer=""
if [ -n "${'$'}pkg" ]; then
  layer=$(printf '%s\n' "${'$'}layers" | grep -F "${'$'}pkg" | grep -E 'SurfaceView' | grep -vE 'StatusBar|NavigationBar|InputMethod|Wallpaper|Magnification|Pointer|Overlay' | head -n 1)
  [ -z "${'$'}layer" ] && layer=$(printf '%s\n' "${'$'}layers" | grep -F "${'$'}pkg" | grep -vE 'StatusBar|NavigationBar|InputMethod|Wallpaper|Magnification|Pointer|Overlay' | head -n 1)
fi
if [ -z "${'$'}layer" ]; then
  layer=$(printf '%s\n' "${'$'}layers" | grep -E 'SurfaceView|BLAST' | grep -v 'herz.cronos.utility' | grep -vE 'StatusBar|NavigationBar|InputMethod|Wallpaper' | head -n 1)
fi
[ -n "${'$'}layer" ] && dumpsys SurfaceFlinger --latency "${'$'}layer" 2>/dev/null
"""
            .trimIndent()

        internal fun parseLayerLatency(
            output: String,
            windowNanos: Long = 1_000_000_000L,
        ): LayerFrameSample? {
            val readyTimes = ArrayList<Long>()
            val presentTimes = ArrayList<Long>()
            output.lineSequence().forEach { rawLine ->
                val tokens = rawLine.trim().split(Regex("\\s+"))
                if (tokens.size < 3) return@forEach
                val values = tokens.take(3).map { it.toLongOrNull() }
                if (values.any { it == null }) return@forEach
                val desired = values[0] ?: 0L
                val actual = values[1] ?: 0L
                val ready = values[2] ?: 0L
                if (ready > 0L) readyTimes.add(ready)
                val present = if (desired > 0L) desired else actual
                if (present > 0L) presentTimes.add(present)
            }
            // Frame-ready times track renderer submissions (can exceed display refresh).
            // Present times are VSync-snapped, so only use them when ready times are absent.
            val timestamps = if (readyTimes.size >= 2) readyTimes else presentTimes
            if (timestamps.size < 2) return null
            timestamps.sort()
            val latest = timestamps.last()
            val cutoff = latest - windowNanos.coerceAtLeast(1L)
            val recent = timestamps.filter { it >= cutoff }.ifEmpty { timestamps }
            if (recent.size < 2) return null
            val span = recent.last() - recent.first()
            if (span <= 0L) return null
            val intervals = recent.zipWithNext { first, second -> second - first }
                .filter { it > 0L }
            if (intervals.isEmpty()) return null
            val fps = ((recent.size - 1) * 1_000_000_000.0 / span).toFloat()
            if (!fps.isFinite() || fps <= 0f || fps > 2_000f) return null
            return LayerFrameSample(
                fps = fps,
                timestampsNanos = recent,
                intervalsNanos = intervals,
            )
        }

        fun formatFps(fps: Float): String = String.format(Locale.US, "%.0f", fps)
    }
}
