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
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import herz.cronos.utility.R
import herz.cronos.utility.fps.FpsHudController
import herz.cronos.utility.fps.FpsHudMode
import herz.cronos.utility.fps.FpsMath
import herz.cronos.utility.fps.FpsMetricsReader
import herz.cronos.utility.fps.FpsResult
import herz.cronos.utility.fps.SensorReadings
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/** Floating FPS/stat overlay. Supports a random demo mode and a real frame-time measurement mode. */
class FpsHudService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var choreographer: Choreographer
    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var windowParams: WindowManager.LayoutParams? = null

    private lateinit var metricsReader: FpsMetricsReader
    private var sensorExecutor: ScheduledExecutorService? = null
    @Volatile
    private var latestSensors = SensorReadings()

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
    private var lastFrameNanos = 0L
    private var secondStartNanos = 0L
    private var frameCount = 0
    private var liveFps: Float? = null

    private var measuring = false
    private var measureStartNanos = 0L
    private val measuredIntervals = ArrayList<Long>()
    private var lastResult: FpsResult? = null
    private var lastMode: FpsHudMode? = null

    private val uiTick = object : Runnable {
        override fun run() {
            refreshUi()
            handler.postDelayed(this, 500L)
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
                liveFps = frameCount * 1_000_000_000f / elapsed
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
            if (!attachOverlay()) return START_NOT_STICKY
            metricsReader = FpsMetricsReader(applicationContext)
            choreographer = Choreographer.getInstance()
            startMeter()
            startSensorLoop()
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
            val params = WindowManager.LayoutParams(
                dp(248f),
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = dp(16f)
                y = dp(96f)
            }
            windowManager?.addView(view, params)
            overlayView = view
            windowParams = params
            true
        } catch (error: Throwable) {
            failOverlay(error.message ?: "Could not show the FPS HUD.")
            false
        }
    }

    private fun buildOverlayView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(10f), dp(14f), dp(12f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(18f)
                setColor(Color.parseColor("#E60A1018"))
                setStroke(dp(1f), Color.parseColor("#6635D6FF"))
            }
            elevation = dpF(8f)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "CRONOS FPS"
            setTextColor(Color.parseColor("#35D6FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
            setOnTouchListener(DragTouchListener())
        }
        header.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        modeButton = TextView(this).apply {
            text = "MEASURE"
            setTextColor(Color.parseColor("#F2F7FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            background = GradientDrawable().apply {
                cornerRadius = dpF(50f)
                setColor(Color.parseColor("#3035D6FF"))
                setStroke(dp(1f), Color.parseColor("#8035D6FF"))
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
        ).apply { marginEnd = dp(6f) })

        val close = TextView(this).apply {
            text = "✕"
            setTextColor(Color.parseColor("#A9BEDB"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(4f), dp(2f), dp(2f), dp(2f))
            setOnClickListener { stopSelf() }
        }
        header.addView(close)
        root.addView(header)

        fpsText = TextView(this).apply {
            text = "-- FPS"
            setTextColor(Color.parseColor("#35D6FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(0, dp(4f), 0, 0)
        }
        root.addView(fpsText)

        subText = TextView(this).apply {
            text = "AVG -- · 1% LOW -- · MAX --"
            setTextColor(Color.parseColor("#A9BEDB"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            setPadding(0, dp(2f), 0, dp(8f))
        }
        root.addView(subText)

        val statsRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        gpuText = statTextView()
        cpuText = statTextView()
        statsRow1.addView(gpuText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        statsRow1.addView(cpuText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(statsRow1)

        val statsRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(3f), 0, dp(6f))
        }
        batteryText = statTextView()
        cpuTempText = statTextView()
        statsRow2.addView(batteryText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        statsRow2.addView(cpuTempText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(statsRow2)

        startButton = TextView(this).apply {
            text = "START"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            background = GradientDrawable().apply {
                cornerRadius = dpF(12f)
                setColor(Color.parseColor("#1E7BFF"))
            }
            setOnClickListener {
                if (measuring) stopMeasurement() else startMeasurement()
            }
        }
        root.addView(startButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ))

        statusText = TextView(this).apply {
            text = "Tap START to measure FPS"
            setTextColor(Color.parseColor("#A9BEDB"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            setPadding(0, dp(6f), 0, 0)
            maxWidth = dp(230f)
        }
        root.addView(statusText)
        return root
    }

    private fun statTextView(): TextView = TextView(this).apply {
        setTextColor(Color.parseColor("#F2F7FF"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        text = "--"
    }

    private fun startMeter() {
        lastFrameNanos = 0L
        secondStartNanos = 0L
        frameCount = 0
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

    private fun startMeasurement() {
        measuredIntervals.clear()
        lastResult = null
        measureStartNanos = System.nanoTime()
        measuring = true
        refreshUi()
    }

    private fun stopMeasurement() {
        measuring = false
        lastResult = FpsMath.summarize(measuredIntervals.toList())
        refreshUi()
    }

    private fun resetMeasurement() {
        measuring = false
        measuredIntervals.clear()
        lastResult = null
        measureStartNanos = 0L
    }

    private fun refreshUi() {
        if (!initialized || !meterRunning) return
        val state = FpsHudController.state.value
        val mode = state.mode
        if (mode != lastMode) {
            if (lastMode != null) resetMeasurement()
            lastMode = mode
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
            val fps = liveFps
            FpsHudController.update {
                it.copy(
                    running = true,
                    random = false,
                    measuring = measuring,
                    elapsedSeconds = elapsedSeconds,
                    liveFps = fps,
                    avgFps = result?.averageFps,
                    maxFps = result?.maxFps,
                    onePercentLow = result?.onePercentLowFps,
                    gpuPercent = sensors.gpuPercent,
                    cpuPercent = sensors.cpuPercent,
                    batteryTempC = sensors.batteryTempC,
                    cpuTempC = sensors.cpuTempC,
                    frames = if (measuring) measuredIntervals.size else result?.frames ?: 0,
                    result = result,
                )
            }
        }
        render(FpsHudController.state.value)
    }

    private fun render(state: herz.cronos.utility.fps.FpsHudState) {
        modeButton?.text = if (state.mode == FpsHudMode.Random) "RANDOM" else "MEASURE"
        fpsText?.text = "${fmt0(state.liveFps)} FPS"
        subText?.text = "AVG ${fmt0(state.avgFps)} · 1% LOW ${fmt0(state.onePercentLow)} · MAX ${fmt0(state.maxFps)}"
        gpuText?.text = "GPU ${fmt0(state.gpuPercent)}%"
        cpuText?.text = "CPU ${fmt0(state.cpuPercent)}%"
        batteryText?.text = "BATT ${fmt1(state.batteryTempC)}°C"
        cpuTempText?.text = "CPU TEMP ${fmt1(state.cpuTempC)}°C"

        val measureMode = state.mode == FpsHudMode.Measure
        startButton?.visibility = if (measureMode) View.VISIBLE else View.GONE
        startButton?.text = if (state.measuring) "STOP" else "START"
        (startButton?.background as? GradientDrawable)?.setColor(
            Color.parseColor(if (state.measuring) "#D94A4A" else "#1E7BFF"),
        )
        statusText?.text = when {
            !measureMode -> "Random demo values"
            state.measuring -> "Measuring… ${fmt1(state.elapsedSeconds)}s · ${measuredIntervals.size} frames"
            state.result != null -> {
                val r = state.result
                "Average ${fmt1(r.averageFps)} FPS · 1% low ${fmt1(r.onePercentLowFps)} FPS\n" +
                    "${r.frames} frames in ${fmt1(r.durationSeconds)}s · max ${fmt1(r.maxFps)} FPS"
            }
            else -> "Tap START to measure FPS"
        }
    }

    private fun failOverlay(message: String) {
        FpsHudController.setError(message)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private inner class DragTouchListener : View.OnTouchListener {
        private var initialX = 0
        private var initialY = 0
        private var touchX = 0f
        private var touchY = 0f

        override fun onTouch(v: View?, event: MotionEvent): Boolean {
            val params = windowParams ?: return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - touchX).toInt()
                    params.y = initialY + (event.rawY - touchY).toInt()
                    runCatching { windowManager?.updateViewLayout(overlayView, params) }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    v?.performClick()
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
    }
}
