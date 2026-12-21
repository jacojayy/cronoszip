package herz.cronos.utility.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import herz.cronos.utility.R
import herz.cronos.utility.fps.FpsHudController
import herz.cronos.utility.fps.FpsHudLayout
import herz.cronos.utility.fps.FpsHudMode
import herz.cronos.utility.fps.FpsHudPalette
import herz.cronos.utility.fps.FpsHudSettings
import herz.cronos.utility.fps.FpsHudState
import herz.cronos.utility.fps.FpsHudTheme
import herz.cronos.utility.fps.FpsLayerSampler
import herz.cronos.utility.fps.FpsMath
import herz.cronos.utility.fps.FpsMetricsReader
import herz.cronos.utility.fps.FpsResult
import herz.cronos.utility.fps.FpsSettingsStore
import herz.cronos.utility.fps.LayerFrameSample
import herz.cronos.utility.fps.SensorReadings
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Floating FPS/stat overlay with theme colors, movable presets and real frame timing. */
class FpsHudService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var choreographer: Choreographer
    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var windowParams: WindowManager.LayoutParams? = null

    private lateinit var metricsReader: FpsMetricsReader
    private val layerSampler = FpsLayerSampler()
    private var sensorExecutor: ScheduledExecutorService? = null
    private var layerExecutor: ScheduledExecutorService? = null
    @Volatile
    private var latestSensors = SensorReadings()
    private var settings = FpsHudSettings()
    private var palette = FpsHudPalette(
        key = 0L,
        accent = Color.CYAN,
        accentStrong = Color.BLUE,
        onAccent = Color.WHITE,
        textPrimary = Color.WHITE,
        textSecondary = Color.LTGRAY,
        panel = Color.BLACK,
        danger = 0xFFFF6B6B.toInt(),
        warning = 0xFFFFC857.toInt(),
        success = 0xFF4ADE80.toInt(),
    )
    private var builtSettings: FpsHudSettings? = null
    private var builtPaletteKey: Long? = null

    private var modeButton: TextView? = null
    private var fpsText: TextView? = null
    private var subText: TextView? = null
    private var gpuText: TextView? = null
    private var cpuText: TextView? = null
    private var batteryText: TextView? = null
    private var cpuTempText: TextView? = null
    private var startButton: TextView? = null
    private var statusText: TextView? = null

    private var initialized = false
    private var meterRunning = false
    @Volatile
    private var measuring = false
    private var lastFrameNanos = 0L
    private var secondStartNanos = 0L
    private var frameCount = 0
    private var vsyncLiveFps: Float? = null
    private var liveFps: Float? = null

    private var measureStartNanos = 0L
    private val measuredIntervals = ArrayList<Long>()
    private val measuredLayerIntervals = ArrayList<Long>()
    private var layerMeasureCutoffNanos = 0L
    private var lastLayerTimestampNanos = 0L
    private var lastResult: FpsResult? = null
    private var lastMode: FpsHudMode? = null
    private var lastResultFromLayer = false

    private var latestLayerSample: LayerFrameSample? = null
    private var latestLayerSampleAtNanos = 0L
    private var layerSourceActive = false

    private val uiTick = object : Runnable {
        override fun run() {
            refreshUi()
            handler.postDelayed(this, 250L)
        }
    }

    private val frameCallback: Choreographer.FrameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!meterRunning) return
            val last = lastFrameNanos
            if (last != 0L && measuring) {
                val interval = frameTimeNanos - last
                if (interval > 0L) measuredIntervals.add(interval)
            }
            lastFrameNanos = frameTimeNanos
            if (secondStartNanos == 0L) {
                secondStartNanos = frameTimeNanos
                frameCount = 0
            }
            frameCount++
            val elapsed = frameTimeNanos - secondStartNanos
            if (elapsed >= 1_000_000_000L) {
                vsyncLiveFps = frameCount * 1_000_000_000f / elapsed
                frameCount = 0
                secondStartNanos = frameTimeNanos
            }
            choreographer.postFrameCallback(frameCallback)
        }
    }

    override fun onBind(intent: Intent?): android.os.IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_RESET_POSITION) {
            FpsSettingsStore.resetPosition(this)
            if (initialized) resetOverlayPosition()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_TOGGLE_MEASURE) {
            if (initialized) {
                if (measuring) stopMeasurement() else startMeasurement()
            }
            return START_NOT_STICKY
        }
        val requestedMode = intent?.getStringExtra(EXTRA_MODE)?.let { raw ->
            runCatching { FpsHudMode.valueOf(raw) }.getOrNull()
        }
        if (requestedMode != null) {
            FpsHudController.setMode(requestedMode)
        }
        if (!initialized) {
            initialized = true
            FpsHudController.clearError()
            startForegroundCompat(buildNotification())
            if (!Settings.canDrawOverlays(this)) {
                failOverlay("Overlay permission is required to show the FPS HUD.")
                return START_NOT_STICKY
            }
            windowManager = getSystemService(WindowManager::class.java)
            settings = FpsSettingsStore.load(this).also { FpsHudController.setSettings(it) }
            palette = FpsHudTheme.palette(this, settings)
            if (!attachOverlay()) return START_NOT_STICKY
            metricsReader = FpsMetricsReader(applicationContext)
            choreographer = Choreographer.getInstance()
            startMeter()
            startSensorLoop()
            startLayerLoop()
            FpsHudController.update { it.copy(running = true, error = null) }
            handler.post(uiTick)
        } else {
            refreshUi()
        }
        return START_NOT_STICKY
    }

    private fun attachOverlay(): Boolean {
        return try {
            val view = buildOverlayView()
            val saved = FpsSettingsStore.loadPosition(this)
            val params = WindowManager.LayoutParams(
                contentWidth(),
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = saved?.first ?: dp(16f)
                y = saved?.second ?: dp(96f)
            }
            windowManager?.addView(view, params)
            overlayView = view
            windowParams = params
            builtSettings = settings
            builtPaletteKey = palette.key
            view.post { clampOverlayPosition(refresh = false) }
            true
        } catch (error: Throwable) {
            failOverlay(error.message ?: "Could not show the FPS HUD.")
            false
        }
    }

    private fun rebuildOverlay() {
        val manager = windowManager ?: return
        val oldParams = windowParams
        val x = oldParams?.x ?: dp(16f)
        val y = oldParams?.y ?: dp(96f)
        overlayView?.let { view -> runCatching { manager.removeView(view) } }
        val view = buildOverlayView()
        val params = WindowManager.LayoutParams(
            contentWidth(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
        }
        runCatching { manager.addView(view, params) }.onSuccess {
            overlayView = view
            windowParams = params
            builtSettings = settings
            builtPaletteKey = palette.key
            view.post { clampOverlayPosition(refresh = false) }
        }
    }

    private fun contentWidth(): Int =
        if (settings.layout == FpsHudLayout.Horizontal) {
            WindowManager.LayoutParams.WRAP_CONTENT
        } else {
            dpF(248f * settings.scale).toInt()
        }

    private fun buildOverlayView(): View {
        val s = settings
        val p = palette
        val scale = s.scale

        val root = LinearLayout(this).apply {
            orientation = if (s.layout == FpsHudLayout.Horizontal) {
                LinearLayout.HORIZONTAL
            } else {
                LinearLayout.VERTICAL
            }
            setPadding(dp(14f * scale), dp(10f * scale), dp(14f * scale), dp(12f * scale))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(18f * scale)
                setColor(withAlpha(p.panel, s.panelOpacity))
                setStroke(dp(1f), withAlpha(p.accent, 0.42f))
            }
            elevation = dpF(8f)
            alpha = s.opacity
            isClickable = true
            attachDrag(this)
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        if (s.layout == FpsHudLayout.Horizontal) {
            root.addView(content, LinearLayout.LayoutParams(
                dpF(176f * scale).toInt(),
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ))
        } else {
            root.addView(content, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ))
        }

        if (s.showHeader) content.addView(buildHeader(p, scale))

        if (s.showFps) {
            fpsText = TextView(this).apply {
                text = "-- FPS"
                setTextColor(p.accent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, (if (s.layout == FpsHudLayout.Horizontal) 24f else 28f) * scale)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(4f * scale), 0, 0)
                attachDrag(this)
            }
            content.addView(fpsText)
        } else {
            fpsText = null
        }

        if (s.showSummary) {
            subText = TextView(this).apply {
                text = "AVG -- · 1% LOW -- · MAX --"
                setTextColor(p.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f * scale)
                setPadding(0, dp(2f * scale), 0, dp(8f * scale))
                attachDrag(this)
            }
            content.addView(subText)
        } else {
            subText = null
        }

        val metrics = ArrayList<Pair<String, TextView>>()
        if (s.showGpu) {
            gpuText = statTextView(p, scale)
            metrics.add("GPU" to gpuText!!)
        } else {
            gpuText = null
        }
        if (s.showCpu) {
            cpuText = statTextView(p, scale)
            metrics.add("CPU" to cpuText!!)
        } else {
            cpuText = null
        }
        if (s.showBatteryTemp) {
            batteryText = statTextView(p, scale)
            metrics.add("BATTERY" to batteryText!!)
        } else {
            batteryText = null
        }
        if (s.showCpuTemp) {
            cpuTempText = statTextView(p, scale)
            metrics.add("CPU TEMP" to cpuTempText!!)
        } else {
            cpuTempText = null
        }

        if (metrics.isNotEmpty()) {
            if (s.layout == FpsHudLayout.Horizontal) {
                val statsColumn = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(10f * scale), 0, 0, 0)
                }
                metrics.forEach { (_, view) ->
                    statsColumn.addView(view, LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = dp(1f * scale); bottomMargin = dp(1f * scale) })
                }
                root.addView(statsColumn, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ))
            } else {
                var index = 0
                while (index < metrics.size) {
                    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    val first = metrics[index].second
                    row.addView(first, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    val second = metrics.getOrNull(index + 1)?.second
                    if (second != null) {
                        row.addView(second, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    }
                    if (index == metrics.size - 1 || index + 1 >= metrics.size) {
                        row.setPadding(0, dp(2f * scale), 0, dp(6f * scale))
                    } else {
                        row.setPadding(0, 0, 0, dp(2f * scale))
                    }
                    content.addView(row, LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ))
                    index += 2
                }
            }
        }

        if (s.showStartButton) {
            startButton = TextView(this).apply {
                text = "START"
                gravity = Gravity.CENTER
                setTextColor(p.onAccent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f * scale)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(10f * scale), dp(8f * scale), dp(10f * scale), dp(8f * scale))
                background = GradientDrawable().apply {
                    cornerRadius = dpF(12f * scale)
                    setColor(p.accentStrong)
                }
                setOnClickListener {
                    if (measuring) stopMeasurement() else startMeasurement()
                }
            }
            content.addView(startButton, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4f * scale) })
        } else {
            startButton = null
        }

        if (s.showStatus) {
            statusText = TextView(this).apply {
                text = "Tap START to measure FPS"
                setTextColor(p.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f * scale)
                setPadding(0, dp(6f * scale), 0, 0)
                maxWidth = dp(230f * scale)
                attachDrag(this)
            }
            content.addView(statusText)
        } else {
            statusText = null
        }

        if (s.layout == FpsHudLayout.Horizontal && !s.showHeader) {
            // Keep the compact layout draggable even when the header is hidden.
            attachDrag(root)
        }
        return root
    }

    private fun buildHeader(p: FpsHudPalette, scale: Float): View {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            attachDrag(this)
        }
        val handle = TextView(this).apply {
            text = "⋮⋮"
            setTextColor(p.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f * scale)
            setPadding(0, 0, dp(4f * scale), 0)
            attachDrag(this)
        }
        header.addView(handle, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ))

        val title = TextView(this).apply {
            text = "CRONOS FPS"
            setTextColor(p.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f * scale)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
            attachDrag(this)
        }
        header.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        modeButton = TextView(this).apply {
            text = "MEASURE"
            setTextColor(p.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f * scale)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8f * scale), dp(4f * scale), dp(8f * scale), dp(4f * scale))
            background = GradientDrawable().apply {
                cornerRadius = dpF(50f)
                setColor(withAlpha(p.accent, 0.18f))
                setStroke(dp(1f), withAlpha(p.accent, 0.62f))
            }
            setOnClickListener {
                val current = FpsHudController.state.value.mode
                FpsHudController.setMode(
                    if (current == FpsHudMode.Random) FpsHudMode.Measure else FpsHudMode.Random,
                )
                refreshUi()
            }
        }
        header.addView(modeButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { marginEnd = dp(6f * scale) })

        val close = TextView(this).apply {
            text = "✕"
            setTextColor(p.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f * scale)
            setPadding(dp(4f * scale), dp(2f * scale), dp(2f * scale), dp(2f * scale))
            setOnClickListener { stopSelf() }
        }
        header.addView(close)
        return header
    }

    private fun statTextView(p: FpsHudPalette, scale: Float): TextView = TextView(this).apply {
        setTextColor(p.textPrimary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f * scale)
        typeface = Typeface.DEFAULT_BOLD
        text = "--"
        attachDrag(this)
    }

    private fun attachDrag(view: View) {
        view.setOnTouchListener(DragTouchListener())
    }

    private fun withAlpha(color: Int, alpha: Float): Int =
        Color.argb(
            (alpha.coerceIn(0f, 1f) * 255f).toInt(),
            Color.red(color),
            Color.green(color),
            Color.blue(color),
        )

    private fun startMeter() {
        lastFrameNanos = 0L
        secondStartNanos = 0L
        frameCount = 0
        vsyncLiveFps = null
        liveFps = null
        meterRunning = true
        choreographer.postFrameCallback(frameCallback)
    }

    private fun stopMeter() {
        meterRunning = false
        runCatching { choreographer.removeFrameCallback(frameCallback) }
    }

    private fun startSensorLoop() {
        sensorExecutor?.shutdownNow()
        sensorExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "cronos-fps-sensors").apply { isDaemon = true }
        }.also { executor ->
            executor.scheduleAtFixedRate({
                if (FpsHudController.state.value.mode == FpsHudMode.Measure) {
                    latestSensors = runCatching { metricsReader.sample() }.getOrDefault(SensorReadings())
                }
            }, 0L, 500L, TimeUnit.MILLISECONDS)
        }
    }

    private fun startLayerLoop() {
        layerExecutor?.shutdownNow()
        layerExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "cronos-fps-layer").apply { isDaemon = true }
        }.also { executor ->
            executor.scheduleAtFixedRate({
                val currentSettings = FpsHudController.settings.value
                val mode = FpsHudController.state.value.mode
                val sample = if (mode == FpsHudMode.Measure &&
                    currentSettings.highFpsLayerSource &&
                    layerSampler.isAvailable()
                ) {
                    runCatching { layerSampler.sample() }.getOrNull()
                } else {
                    null
                }
                handler.post { handleLayerSample(sample) }
            }, 0L, 900L, TimeUnit.MILLISECONDS)
        }
    }

    private fun handleLayerSample(sample: LayerFrameSample?) {
        if (sample == null) {
            latestLayerSample = null
            latestLayerSampleAtNanos = 0L
            layerSourceActive = false
            return
        }
        latestLayerSample = sample
        latestLayerSampleAtNanos = System.nanoTime()
        layerSourceActive = true
        if (!measuring) return
        val cutoff = layerMeasureCutoffNanos
        for (timestamp in sample.timestampsNanos) {
            if (timestamp <= cutoff) continue
            if (lastLayerTimestampNanos > 0L && timestamp > lastLayerTimestampNanos) {
                val interval = timestamp - lastLayerTimestampNanos
                if (interval in 1_000L..2_000_000_000L) {
                    measuredLayerIntervals.add(interval)
                }
            }
            if (timestamp > lastLayerTimestampNanos) {
                lastLayerTimestampNanos = timestamp
            }
        }
    }

    private fun startMeasurement() {
        measuredIntervals.clear()
        measuredLayerIntervals.clear()
        lastLayerTimestampNanos = 0L
        layerMeasureCutoffNanos = System.nanoTime()
        lastResult = null
        lastResultFromLayer = false
        measureStartNanos = System.nanoTime()
        measuring = true
        refreshUi()
    }

    private fun stopMeasurement() {
        measuring = false
        val layerIntervals = measuredLayerIntervals.filter { it > 0L }
        val vsyncIntervals = measuredIntervals.filter { it > 0L }
        val useLayer = layerIntervals.size >= 2 && layerSourceActive
        val intervals = if (useLayer) layerIntervals else vsyncIntervals
        lastResult = FpsMath.summarize(intervals)
        lastResultFromLayer = useLayer
        refreshUi()
    }

    private fun resetMeasurement() {
        measuring = false
        measuredIntervals.clear()
        measuredLayerIntervals.clear()
        lastResult = null
        lastResultFromLayer = false
        measureStartNanos = 0L
        layerMeasureCutoffNanos = 0L
        lastLayerTimestampNanos = 0L
    }

    private fun refreshUi() {
        if (!initialized || !meterRunning) return
        val state = FpsHudController.state.value
        val mode = state.mode
        if (mode != lastMode) {
            if (lastMode != null) resetMeasurement()
            lastMode = mode
        }

        val nextSettings = FpsHudController.settings.value
        val nextPalette = FpsHudTheme.palette(this, nextSettings)
        if (nextSettings != settings || nextSettings != builtSettings || nextPalette.key != builtPaletteKey) {
            settings = nextSettings
            palette = nextPalette
            rebuildOverlay()
        }

        val now = System.nanoTime()
        if (mode == FpsHudMode.Random) {
            val random = FpsMath.randomSnapshot()
            FpsHudController.update {
                it.copy(
                    running = true,
                    random = true,
                    measuring = false,
                    elapsedSeconds = 0f,
                    liveFps = random.fps,
                    avgFps = random.avgFps,
                    maxFps = random.maxFps,
                    onePercentLow = random.onePercentLow,
                    gpuPercent = random.gpuPercent,
                    cpuPercent = random.cpuPercent,
                    batteryTempC = random.batteryTempC,
                    cpuTempC = random.cpuTempC,
                    frames = 0,
                    result = null,
                    frameSourceLabel = "Random",
                )
            }
        } else {
            val sensors = latestSensors
            val elapsedSeconds = if (measuring) {
                ((now - measureStartNanos).coerceAtLeast(0L) / 1_000_000_000.0).toFloat()
            } else {
                0f
            }
            val result = if (measuring) null else lastResult
            val layerFresh = settings.highFpsLayerSource &&
                latestLayerSample != null &&
                now - latestLayerSampleAtNanos < 2_000_000_000L
            val layerFps = latestLayerSample?.fps
            val useLayerLive = layerFresh && layerFps != null && layerFps > 0f
            liveFps = if (useLayerLive) layerFps else vsyncLiveFps
            val sourceLabel = when {
                useLayerLive -> "Foreground layer frames"
                else -> "Display frame clock"
            }
            val frameTotal = if (measuring) {
                if (layerSourceActive) measuredLayerIntervals.size else measuredIntervals.size
            } else {
                result?.frames ?: 0
            }
            FpsHudController.update {
                it.copy(
                    running = true,
                    random = false,
                    measuring = measuring,
                    elapsedSeconds = elapsedSeconds,
                    liveFps = liveFps,
                    avgFps = result?.averageFps,
                    maxFps = result?.maxFps,
                    onePercentLow = result?.onePercentLowFps,
                    gpuPercent = sensors.gpuPercent,
                    cpuPercent = sensors.cpuPercent,
                    batteryTempC = sensors.batteryTempC,
                    cpuTempC = sensors.cpuTempC,
                    frames = frameTotal,
                    result = result,
                    frameSourceLabel = if (result != null && lastResultFromLayer) {
                        "Foreground layer frames"
                    } else {
                        sourceLabel
                    },
                )
            }
        }
        render(FpsHudController.state.value)
    }

    private fun render(state: FpsHudState) {
        val p = palette
        val s = settings
        modeButton?.text = if (state.mode == FpsHudMode.Random) "RANDOM" else "MEASURE"
        modeButton?.setTextColor(p.accent)
        fpsText?.setTextColor(p.accent)
        fpsText?.text = "${fmt0(state.liveFps)} FPS"
        subText?.setTextColor(p.textSecondary)
        subText?.text = "AVG ${fmt0(state.avgFps)} · 1% LOW ${fmt0(state.onePercentLow)} · MAX ${fmt0(state.maxFps)}"
        gpuText?.setTextColor(p.textPrimary)
        gpuText?.text = if (s.showLabels) "GPU ${fmt0(state.gpuPercent)}%" else "${fmt0(state.gpuPercent)}%"
        cpuText?.setTextColor(p.textPrimary)
        cpuText?.text = if (s.showLabels) "CPU ${fmt0(state.cpuPercent)}%" else "${fmt0(state.cpuPercent)}%"
        batteryText?.setTextColor(p.textPrimary)
        batteryText?.text = if (s.showLabels) {
            "BATT ${fmt1(state.batteryTempC)}°C"
        } else {
            "${fmt1(state.batteryTempC)}°C"
        }
        cpuTempText?.setTextColor(p.textPrimary)
        cpuTempText?.text = if (s.showLabels) {
            "CPU TEMP ${fmt1(state.cpuTempC)}°C"
        } else {
            "${fmt1(state.cpuTempC)}°C"
        }

        val measureMode = state.mode == FpsHudMode.Measure
        startButton?.visibility = if (measureMode) View.VISIBLE else View.GONE
        startButton?.text = if (state.measuring) "STOP" else "START"
        startButton?.setTextColor(p.onAccent)
        (startButton?.background as? GradientDrawable)?.setColor(
            if (state.measuring) p.danger else p.accentStrong,
        )
        statusText?.text = when {
            !measureMode -> "Random demo values"
            state.measuring -> "Measuring… ${fmt1(state.elapsedSeconds)}s · ${measuredLayerIntervals.size.takeIf { layerSourceActive } ?: measuredIntervals.size} frames"
            state.result != null -> {
                val r = state.result
                val source = if (lastResultFromLayer) "layer frames" else "display frames"
                "Average ${fmt1(r.averageFps)} FPS · 1% low ${fmt1(r.onePercentLowFps)} FPS\n" +
                    "${r.frames} $source in ${fmt1(r.durationSeconds)}s · max ${fmt1(r.maxFps)} FPS"
            }
            else -> if (s.highFpsLayerSource && layerSampler.isAvailable()) {
                "Tap START to measure FPS · layer high-FPS ready"
            } else {
                "Tap START to measure FPS"
            }
        }
        statusText?.setTextColor(
            when {
                !measureMode -> p.warning
                state.measuring -> p.warning
                state.result != null -> p.success
                else -> p.textSecondary
            },
        )
    }

    private fun failOverlay(message: String) {
        FpsHudController.setError(message)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun resetOverlayPosition() {
        val params = windowParams ?: return
        params.x = dp(16f)
        params.y = dp(96f)
        runCatching { windowManager?.updateViewLayout(overlayView, params) }
        overlayView?.post { clampOverlayPosition(refresh = false) }
    }

    private fun clampOverlayPosition(refresh: Boolean) {
        val view = overlayView ?: return
        val params = windowParams ?: return
        val metrics = resources.displayMetrics
        val maxX = (metrics.widthPixels - view.width).coerceAtLeast(0)
        val maxY = (metrics.heightPixels - view.height).coerceAtLeast(0)
        val clampedX = params.x.coerceIn(0, maxX)
        val clampedY = params.y.coerceIn(0, maxY)
        if (clampedX != params.x || clampedY != params.y || refresh) {
            params.x = clampedX
            params.y = clampedY
            runCatching { windowManager?.updateViewLayout(view, params) }
        }
    }

    private inner class DragTouchListener : View.OnTouchListener {
        private var initialX = 0
        private var initialY = 0
        private var downRawX = 0f
        private var downRawY = 0f
        private var dragging = false

        override fun onTouch(v: View?, event: MotionEvent): Boolean {
            val params = windowParams ?: return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    downRawX = event.rawX
                    downRawY = event.rawY
                    dragging = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    val slop = ViewConfiguration.get(this@FpsHudService).scaledTouchSlop
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                    }
                    if (dragging) {
                        val metrics = resources.displayMetrics
                        val viewWidth = overlayView?.width ?: 0
                        val viewHeight = overlayView?.height ?: 0
                        val maxX = (metrics.widthPixels - viewWidth).coerceAtLeast(0)
                        val maxY = (metrics.heightPixels - viewHeight).coerceAtLeast(0)
                        params.x = (initialX + dx.toInt()).coerceIn(0, maxX)
                        params.y = (initialY + dy.toInt()).coerceIn(0, maxY)
                        runCatching { windowManager?.updateViewLayout(overlayView, params) }
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        FpsSettingsStore.savePosition(this@FpsHudService, params.x, params.y)
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        v?.performClick()
                    }
                    return true
                }
            }
            return false
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(uiTick)
        if (::choreographer.isInitialized) stopMeter()
        sensorExecutor?.shutdownNow()
        sensorExecutor = null
        layerExecutor?.shutdownNow()
        layerExecutor = null
        overlayView?.let { view -> runCatching { windowManager?.removeView(view) } }
        overlayView = null
        FpsHudController.setStopped()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "FPS HUD",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Keeps the floating FPS HUD running."
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        ensureChannel()
        val stopIntent = PendingIntent.getService(
            this,
            3,
            Intent(this, FpsHudService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val openIntent = packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
            PendingIntent.getActivity(
                this,
                4,
                launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_fps_notification)
            .setContentTitle("Cronos FPS HUD")
            .setContentText("Floating performance overlay active")
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    @SuppressLint("MissingPermission")
    private fun startForegroundCompat(notification: Notification) {
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            }
            else -> startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).toInt()
    private fun dpF(value: Float): Float = value * resources.displayMetrics.density

    private fun fmt0(value: Float?): String =
        if (value == null || value.isNaN()) "--" else String.format(Locale.US, "%.0f", value)

    private fun fmt1(value: Float?): String =
        if (value == null || value.isNaN()) "--" else String.format(Locale.US, "%.1f", value)

    companion object {
        private const val CHANNEL_ID = "fps_hud"
        private const val NOTIFICATION_ID = 4202
        const val ACTION_START = "herz.cronos.utility.fps.START"
        const val ACTION_STOP = "herz.cronos.utility.fps.STOP"
        const val ACTION_RESET_POSITION = "herz.cronos.utility.fps.RESET_POSITION"
        const val ACTION_TOGGLE_MEASURE = "herz.cronos.utility.fps.TOGGLE_MEASURE"
        const val EXTRA_MODE = "mode"

        fun start(context: Context, mode: FpsHudMode = FpsHudController.state.value.mode) {
            val intent = Intent(context, FpsHudService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_MODE, mode.name)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            runCatching {
                context.startService(
                    Intent(context, FpsHudService::class.java).setAction(ACTION_STOP),
                )
            }
        }

        fun resetPosition(context: Context) {
            FpsSettingsStore.resetPosition(context)
            if (!FpsHudController.state.value.running) return
            runCatching {
                context.startService(
                    Intent(context, FpsHudService::class.java).setAction(ACTION_RESET_POSITION),
                )
            }
        }

        fun toggleMeasure(context: Context) {
            if (!FpsHudController.state.value.running) return
            runCatching {
                context.startService(
                    Intent(context, FpsHudService::class.java).setAction(ACTION_TOGGLE_MEASURE),
                )
            }
        }
    }
}
