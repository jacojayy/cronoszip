package herz.cronos.utility.game

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.animation.ValueAnimator
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import herz.cronos.utility.R
import herz.cronos.utility.ui.theme.CronosTheme
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Floating in-game Cronos gaming panel backed by the real Game Turbo engine. */
class GamePanelService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ui = GamePanelUi()
    private var windowManager: WindowManager? = null
    private var host: OverlayComposeHost? = null
    private var prefs: SharedPreferences? = null

    private var launcherView: ComposeView? = null
    private var launcherParams: WindowManager.LayoutParams? = null
    private var panelView: ComposeView? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var hiddenRunnable: Runnable? = null
    private var snapAnimator: ValueAnimator? = null

    private var initialized = false
    private var dockedLeft = true
    private var floatX = 0f
    private var floatY = 0f

    override fun onCreate() {
        super.onCreate()
        GameTurboController.initialize(applicationContext)
        windowManager = getSystemService(WindowManager::class.java)
        prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        dockedLeft = prefs?.getBoolean(KEY_DOCK_LEFT, true) ?: true
        val overlayHost = OverlayComposeHost()
        runCatching { overlayHost.attach() }
        host = overlayHost
        scope.launch {
            runCatching { GameTurboController.refreshAccess() }
        }
        scope.launch {
            while (isActive) {
                runCatching { GameTurboController.refreshMetrics(applicationContext) }
                delay(1000L)
            }
        }
    }

    override fun onBind(intent: Intent?): android.os.IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        ensureStarted(intent)
        return START_NOT_STICKY
    }

    private fun ensureStarted(intent: Intent?) {
        if (!initialized) {
            startForegroundCompat(buildNotification())
            if (!Settings.canDrawOverlays(this)) {
                stopSelf()
                return
            }
            initialized = true
            val open = intent?.getBooleanExtra(EXTRA_OPEN_PANEL, false) == true
            if (open) showPanel() else showLauncher(docked = false)
            return
        }
        if (intent?.action == ACTION_OPEN_PANEL || intent?.getBooleanExtra(EXTRA_OPEN_PANEL, false) == true) {
            showPanel()
        } else if (launcherView == null && panelView == null) {
            showLauncher(docked = false)
        }
    }

    private fun showPanel() {
        hiddenRunnable?.let { handler.removeCallbacks(it) }
        hiddenRunnable = null
        if (panelView != null) {
            ui.panelOpen = true
            return
        }
        removeLauncher()
        val wm = windowManager ?: return
        val dm = resources.displayMetrics
        val width = minOf(dp(446f), dm.widthPixels - dp(12f)).coerceAtLeast(dp(240f))
        val maxHeightDp = ((dm.heightPixels - dp(48f)).coerceAtLeast(dp(220f))) / dm.density
        val view = createComposeView {
            PanelContent(
                ui = ui,
                maxHeightDp = maxHeightDp,
                onMinimize = { hidePanel(returnToLauncher = true) },
                onClose = { closeOverlay() },
                onMove = { dx, dy -> movePanel(dx, dy) },
                onMoveEnd = { savePanelPosition() },
            )
        }
        val params = WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = prefs?.getInt(KEY_PANEL_X, 0) ?: 0
            y = (prefs?.getInt(KEY_PANEL_Y, dp(10f)) ?: dp(10f))
                .coerceIn(dp(8f), (dm.heightPixels - dp(180f)).coerceAtLeast(dp(8f)))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching {
                    flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                    setBlurBehindRadius(dp(20f))
                }
            }
        }
        runCatching { wm.addView(view, params) }.onSuccess {
            panelView = view
            panelParams = params
            ui.panelOpen = false
            view.post { ui.panelOpen = true }
        }
    }

    private fun movePanel(dx: Float, dy: Float) {
        val wm = windowManager ?: return
        val view = panelView ?: return
        val params = panelParams ?: return
        val dm = resources.displayMetrics
        val maxX = ((dm.widthPixels - params.width) / 2).coerceAtLeast(0)
        val maxY = (dm.heightPixels - view.height - dp(24f)).coerceAtLeast(dp(8f))
        params.x = (params.x + dx).roundToInt().coerceIn(-maxX, maxX)
        params.y = (params.y - dy).roundToInt().coerceIn(dp(8f), maxY)
        runCatching { wm.updateViewLayout(view, params) }
    }

    private fun savePanelPosition() {
        val params = panelParams ?: return
        prefs?.edit()
            ?.putInt(KEY_PANEL_X, params.x)
            ?.putInt(KEY_PANEL_Y, params.y)
            ?.apply()
    }

    private fun hidePanel(returnToLauncher: Boolean) {
        ui.panelOpen = false
        hiddenRunnable?.let { handler.removeCallbacks(it) }
        val task = Runnable {
            hiddenRunnable = null
            removePanelView()
            if (returnToLauncher) showLauncher(docked = false)
        }
        hiddenRunnable = task
        handler.postDelayed(task, 320L)
    }

    private fun closeOverlay() {
        ui.panelOpen = false
        hiddenRunnable?.let { handler.removeCallbacks(it) }
        val task = Runnable {
            hiddenRunnable = null
            stopSelf()
        }
        hiddenRunnable = task
        handler.postDelayed(task, 300L)
    }

    private fun removePanelView() {
        val wm = windowManager
        panelView?.let { view -> if (wm != null) runCatching { wm.removeView(view) } }
        panelView = null
        panelParams = null
    }

    private fun showLauncher(docked: Boolean) {
        hiddenRunnable?.let { handler.removeCallbacks(it) }
        hiddenRunnable = null
        removeLauncher()
        val wm = windowManager ?: return
        val dm = resources.displayMetrics
        ui.dockedLeft = dockedLeft
        ui.docked = docked
        val width = if (docked) dp(16f) else dp(64f)
        val height = if (docked) dp(68f) else dp(64f)
        val savedX = prefs?.getInt(KEY_X, -1) ?: -1
        val savedY = prefs?.getInt(KEY_Y, -1) ?: -1
        val defaultX = dp(12f)
        val defaultY = dp(140f)
        val x = if (docked) {
            if (dockedLeft) 0 else dm.widthPixels - width
        } else {
            (if (savedX >= 0) savedX else defaultX)
                .coerceIn(dp(4f), (dm.widthPixels - width - dp(4f)).coerceAtLeast(dp(4f)))
        }
        val y = (if (savedY >= 0) savedY else defaultY)
            .coerceIn(dp(40f), (dm.heightPixels - height - dp(72f)).coerceAtLeast(dp(40f)))
        floatX = x.toFloat()
        floatY = y.toFloat()
        val view = createComposeView {
            LauncherContent(
                ui = ui,
                onOpen = { showPanel() },
                onDrag = { dx, dy -> moveLauncher(dx, dy) },
                onDragEnd = { settleLauncher() },
            )
        }
        val params = WindowManager.LayoutParams(
            width,
            height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
        }
        runCatching { wm.addView(view, params) }.onSuccess {
            launcherView = view
            launcherParams = params
        }
    }

    private fun removeLauncher() {
        snapAnimator?.cancel()
        snapAnimator = null
        val wm = windowManager
        launcherView?.let { view -> if (wm != null) runCatching { wm.removeView(view) } }
        launcherView = null
        launcherParams = null
    }

    private fun moveLauncher(dx: Float, dy: Float) {
        if (ui.docked) return
        val wm = windowManager ?: return
        val view = launcherView ?: return
        val params = launcherParams ?: return
        val dm = resources.displayMetrics
        val size = dp(64f)
        floatX = (floatX + dx).coerceIn(0f, (dm.widthPixels - size).coerceAtLeast(0).toFloat())
        floatY = (floatY + dy).coerceIn(dp(36f).toFloat(), (dm.heightPixels - size - dp(64f)).coerceAtLeast(dp(36f)).toFloat())
        params.x = floatX.roundToInt()
        params.y = floatY.roundToInt()
        runCatching { wm.updateViewLayout(view, params) }
    }

    private fun settleLauncher() {
        val wm = windowManager ?: return
        val view = launcherView ?: return
        val params = launcherParams ?: return
        val dm = resources.displayMetrics
        val size = dp(64f)
        val width = dm.widthPixels
        val leftEdge = params.x <= dp(6f)
        val rightEdge = params.x >= width - size - dp(6f)
        if (leftEdge || rightEdge) {
            dockLauncher(left = leftEdge)
            return
        }
        val targetX = if (params.x + size / 2 < width / 2) dp(12f) else width - size - dp(12f)
        val targetY = params.y
        prefs?.edit()?.putInt(KEY_X, targetX)?.putInt(KEY_Y, targetY)?.apply()
        val startX = floatX
        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofFloat(startX, targetX.toFloat()).apply {
            duration = 190L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val value = anim.animatedValue as Float
                floatX = value
                params.x = value.roundToInt()
                runCatching { wm.updateViewLayout(view, params) }
            }
            start()
        }
    }

    private fun dockLauncher(left: Boolean) {
        val wm = windowManager ?: return
        val view = launcherView ?: return
        val params = launcherParams ?: return
        val dm = resources.displayMetrics
        val startX = params.x.toFloat()
        val startY = params.y.toFloat()
        val startW = dp(64f).toFloat()
        val startH = dp(64f).toFloat()
        val targetW = dp(16f).toFloat()
        val targetH = dp(68f).toFloat()
        val targetX = if (left) 0f else (dm.widthPixels - targetW)
        val centerY = startY + startH / 2f
        val targetY = (centerY - targetH / 2f).coerceIn(
            dp(40f).toFloat(),
            (dm.heightPixels - targetH - dp(72f)).coerceAtLeast(dp(40f).toFloat()),
        )
        dockedLeft = left
        ui.dockedLeft = left
        ui.docked = true
        prefs?.edit()?.putBoolean(KEY_DOCK_LEFT, left)?.apply()
        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 230L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                params.width = (startW + (targetW - startW) * t).roundToInt()
                params.height = (startH + (targetH - startH) * t).roundToInt()
                params.x = (startX + (targetX - startX) * t).roundToInt()
                params.y = (startY + (targetY - startY) * t).roundToInt()
                runCatching { wm.updateViewLayout(view, params) }
            }
            start()
        }
    }

    private fun createComposeView(content: @Composable () -> Unit): ComposeView {
        val view = ComposeView(this)
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindowOrReleasedFromPool)
        host?.let { overlayHost ->
            view.setViewTreeLifecycleOwner(overlayHost)
            view.setViewTreeSavedStateRegistryOwner(overlayHost)
        }
        view.setContent {
            CronosTheme {
                content()
            }
        }
        return view
    }

    override fun onDestroy() {
        initialized = false
        hiddenRunnable?.let { handler.removeCallbacks(it) }
        hiddenRunnable = null
        snapAnimator?.cancel()
        snapAnimator = null
        removePanelView()
        removeLauncher()
        runCatching { host?.destroy() }
        host = null
        scope.cancel()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Cronos Gaming Panel",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Keeps the floating in-game gaming panel running."
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        ensureChannel()
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openPanelIntent = PendingIntent.getService(
            this,
            5,
            Intent(this, GamePanelService::class.java).setAction(ACTION_OPEN_PANEL),
            flags,
        )
        val stopIntent = PendingIntent.getService(
            this,
            6,
            Intent(this, GamePanelService::class.java).setAction(ACTION_STOP),
            flags,
        )
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
            PendingIntent.getActivity(this, 7, launch, flags)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_fps_notification)
            .setContentTitle("Cronos Gaming Panel")
            .setContentText("Floating in-game controls active")
            .setContentIntent(launchIntent ?: openPanelIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, "Open", openPanelIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    @SuppressLint("MissingPermission")
    private fun startForegroundCompat(notification: Notification) {
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
            else -> startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).roundToInt()

    companion object {
        private const val CHANNEL_ID = "cronos_game_panel"
        private const val NOTIFICATION_ID = 4217
        private const val PREFS_NAME = "cronos_game_panel"
        private const val KEY_X = "launcher_x"
        private const val KEY_Y = "launcher_y"
        private const val KEY_DOCK_LEFT = "dock_left"
        private const val KEY_PANEL_X = "panel_x"
        private const val KEY_PANEL_Y = "panel_y"
        private const val ACTION_START = "herz.cronos.utility.game.PANEL_START"
        private const val ACTION_OPEN_PANEL = "herz.cronos.utility.game.PANEL_OPEN"
        private const val ACTION_STOP = "herz.cronos.utility.game.PANEL_STOP"
        private const val EXTRA_OPEN_PANEL = "open_panel"

        fun start(context: Context, openPanel: Boolean = false) {
            val intent = Intent(context, GamePanelService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_OPEN_PANEL, openPanel)
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }

        fun stop(context: Context) {
            runCatching {
                context.startService(
                    Intent(context, GamePanelService::class.java).setAction(ACTION_STOP),
                )
            }
        }
    }
}

private class GamePanelUi {
    var docked by mutableStateOf(false)
    var dockedLeft by mutableStateOf(true)
    var panelOpen by mutableStateOf(false)
}

private class OverlayComposeHost : LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    fun attach() {
        savedState.performAttach()
        savedState.performRestore(null)
        registry.currentState = Lifecycle.State.RESUMED
    }

    fun destroy() {
        registry.currentState = Lifecycle.State.DESTROYED
    }
}

@Composable
private fun LauncherContent(
    ui: GamePanelUi,
    onOpen: () -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    Crossfade(
        targetState = ui.docked,
        modifier = Modifier.fillMaxSize(),
        animationSpec = tween(220),
    ) { docked ->
        if (docked) {
            DockedHandle(dockedLeft = ui.dockedLeft, onOpen = onOpen)
        } else {
            FloatingLauncher(onOpen = onOpen, onDrag = onDrag, onDragEnd = onDragEnd)
        }
    }
}

@Composable
private fun FloatingLauncher(
    onOpen: () -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    val pulse = rememberInfiniteTransition(label = "launcherPulse")
    val pulseAlpha by pulse.animateFloat(
        initialValue = 0.3f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulseAlpha",
    )
    var pressed by remember { mutableStateOf(false) }
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.93f else 1f,
        animationSpec = tween(120),
        label = "launcherPress",
    )
    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { appeared = true }
    val appearScale by animateFloatAsState(
        targetValue = if (appeared) 1f else 0.6f,
        animationSpec = tween(240),
        label = "launcherAppear",
    )
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val scale = pressScale * appearScale
                scaleX = scale
                scaleY = scale
                alpha = appearScale.coerceIn(0f, 1f)
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(58.dp)
                .border(
                    width = 1.5.dp,
                    color = Color(0xFF34D3EE).copy(alpha = pulseAlpha),
                    shape = RoundedCornerShape(20.dp),
                ),
        )
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xCC123247), Color(0xCC14284A)),
                    ),
                )
                .border(1.dp, Color(0x997DE7FF), RoundedCornerShape(18.dp))
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        pressed = true
                        var total = Offset.Zero
                        var dragged = false
                        val slop = viewConfiguration.touchSlop
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null || !change.pressed) break
                            val delta = change.positionChange()
                            total += delta
                            if (!dragged && total.getDistance() > slop) dragged = true
                            if (dragged) {
                                change.consume()
                                onDrag(delta.x, delta.y)
                            }
                        }
                        pressed = false
                        if (dragged) onDragEnd() else onOpen()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_cronos_logo),
                contentDescription = "Cronos",
                modifier = Modifier.size(34.dp),
                contentScale = ContentScale.Fit,
            )
        }
    }
}

@Composable
private fun DockedHandle(dockedLeft: Boolean, onOpen: () -> Unit) {
    val shape = if (dockedLeft) {
        RoundedCornerShape(topEnd = 12.dp, bottomEnd = 12.dp)
    } else {
        RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp)
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Color(0xCC34D3EE), Color(0xAA3B82F6))))
            .border(1.dp, Color(0x807DE7FF), shape)
            .pointerInput(Unit) { detectTapGestures { onOpen() } },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(22.dp)
                .clip(RoundedCornerShape(99.dp))
                .background(Color(0xDDE6F7FF)),
        )
    }
}

@Composable
private fun PanelContent(
    ui: GamePanelUi,
    maxHeightDp: Float,
    onMinimize: () -> Unit,
    onClose: () -> Unit,
    onMove: (Float, Float) -> Unit,
    onMoveEnd: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by GameTurboController.state.collectAsState()
    val store = remember { GameStore(context) }
    val density = LocalDensity.current
    val openProgress by animateFloatAsState(
        targetValue = if (ui.panelOpen) 1f else 0f,
        animationSpec = tween(280),
        label = "panelOpen",
    )
    val dragFadeDistance = with(density) { 300.dp.toPx() }
    val openSlideDistance = with(density) { 42.dp.toPx() }

    var clockMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val sessionActive = state.session.active
    LaunchedEffect(sessionActive) {
        while (sessionActive) {
            clockMillis = System.currentTimeMillis()
            delay(1000L)
        }
    }

    var fps by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var frames = 0
        var lastFrame = withFrameNanos { it }
        while (true) {
            val frameTime = withFrameNanos { it }
            frames++
            val elapsed = frameTime - lastFrame
            if (elapsed >= 1_000_000_000L) {
                fps = frames * 1_000_000_000f / elapsed
                frames = 0
                lastFrame = frameTime
            }
        }
    }

    var batteryPercent by remember { mutableIntStateOf(-1) }
    LaunchedEffect(Unit) {
        val manager = context.getSystemService(BatteryManager::class.java)
        while (true) {
            val value = runCatching {
                manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            }.getOrDefault(-1)
            batteryPercent = if (value in 0..100) value else -1
            delay(4000L)
        }
    }

    var cleanFlash by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state.deepCleanResult) {
        val result = state.deepCleanResult ?: return@LaunchedEffect
        cleanFlash = result.summary()
        delay(4500L)
        cleanFlash = null
    }

    val packageName = state.session.packageName ?: store.lastGamePackage()
    val resolvedLabel = remember(packageName) {
        packageName?.let { panelAppLabel(context, it) }
    }
    val gameLabel = state.session.gameLabel?.takeIf { it.isNotBlank() } ?: resolvedLabel
    val elapsed = PerfLogic.sessionDurationSeconds(
        state.session.startedAtMillis,
        if (sessionActive) clockMillis else state.session.startedAtMillis,
    )
    val elapsedText = String.format(Locale.US, "%02d:%02d", elapsed / 60, elapsed % 60)
    val temp = state.currentTempC ?: listOfNotNull(
        state.metrics.cpuTempC,
        state.metrics.batteryTempC,
    ).maxOrNull()
    val tempValue = temp?.let { "${it.roundToInt()}°" } ?: "--"
    val tempHot = temp != null && temp >= state.thermalCeilingC
    val cpuValue = state.metrics.cpuPercent?.takeIf { !it.isNaN() }?.let { "${it.roundToInt()}%" } ?: "--"
    val busy = state.applying || state.reverting
    val features = listOf(
        TurboFeature.CpuGovernor,
        TurboFeature.GpuMaxClock,
        TurboFeature.CpuLockMax,
        TurboFeature.ThermalDisable,
    )
    val statusText = cleanFlash
        ?: state.message
        ?: when {
            !state.access.elevated -> "Tweaks need Shizuku or root access (${state.access.label})."
            else -> "Ready · drag the header down to minimize."
        }
    val statusColor = when {
        cleanFlash != null -> Color(0xFF8FE8FF)
        !state.access.elevated -> Color(0xFFFBBF24)
        else -> PanelMuted
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = maxHeightDp.dp)
            .padding(horizontal = 6.dp, vertical = 8.dp)
            .graphicsLayer {
                alpha = openProgress * (1f - dragY.value / dragFadeDistance).coerceIn(0.35f, 1f)
                scaleX = 0.92f + 0.08f * openProgress
                scaleY = 0.92f + 0.08f * openProgress
                translationY = (1f - openProgress) * openSlideDistance + dragY.value
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(18.dp, RoundedCornerShape(26.dp))
                .clip(RoundedCornerShape(26.dp))
                .background(
                    Brush.verticalGradient(listOf(Color(0xF0101828), Color(0xEC070C18))),
                )
                .border(
                    width = 1.dp,
                    brush = Brush.linearGradient(
                        listOf(Color(0x557DE7FF), Color(0x227DE7FF), Color(0x44818CF8)),
                    ),
                    shape = RoundedCornerShape(26.dp),
                )
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragEnd = onMoveEnd,
                                onDragCancel = onMoveEnd,
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    onMove(dragAmount.x, dragAmount.y)
                                },
                            )
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(
                                Brush.radialGradient(
                                    listOf(Color(0x6634D3EE), Color(0x1F3B82F6)),
                                ),
                            )
                            .border(1.dp, Color(0x667DE7FF), RoundedCornerShape(13.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_cronos_logo),
                            contentDescription = "Cronos",
                            modifier = Modifier.size(26.dp),
                            contentScale = ContentScale.Fit,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "CRONOS GAME TURBO",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = PanelText,
                            letterSpacing = 0.8.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "Game Turbo · ${gameLabel ?: "Quick boost"}",
                            fontSize = 10.sp,
                            color = PanelMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PanelLiveChip(active = sessionActive, time = elapsedText)
                    PanelIconButton(
                        icon = Icons.Rounded.Remove,
                        description = "Minimize panel",
                        onClick = onMinimize,
                    )
                    PanelIconButton(
                        icon = Icons.Rounded.Close,
                        description = "Close panel",
                        onClick = onClose,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PanelStat(
                    label = "FPS",
                    value = if (fps > 0f) fps.roundToInt().toString() else "--",
                    color = Color(0xFF67E8F9),
                    modifier = Modifier.weight(1f),
                )
                PanelStat(
                    label = "TEMP",
                    value = tempValue,
                    color = if (tempHot) Color(0xFFFBBF24) else PanelText,
                    modifier = Modifier.weight(1f),
                )
                PanelStat(
                    label = "CPU",
                    value = cpuValue,
                    color = PanelText,
                    modifier = Modifier.weight(1f),
                )
                PanelStat(
                    label = "BATT",
                    value = if (batteryPercent >= 0) "$batteryPercent%" else "--",
                    color = PanelText,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(12.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                features.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        pair.forEach { feature ->
                            val checked = feature in state.appliedFeatures
                            PanelFeatureTile(
                                feature = feature,
                                checked = checked,
                                ceiling = state.thermalCeilingC,
                                enabled = !busy,
                                modifier = Modifier.weight(1f),
                                onToggle = {
                                    val next = if (checked) {
                                        state.appliedFeatures - feature
                                    } else {
                                        state.appliedFeatures + feature
                                    }
                                    store.saveFeatureSelection(packageName, next)
                                    scope.launch { GameTurboController.applyTweaks(context, next) }
                                },
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))

            val cpuLoad = state.metrics.cpuPercent?.takeIf { !it.isNaN() }?.coerceIn(0f, 100f)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "CPU load",
                    fontSize = 10.sp,
                    color = PanelMuted,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = cpuLoad?.let { "${it.roundToInt()}%" } ?: "--",
                    fontSize = 10.sp,
                    color = PanelText,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.height(5.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(Color(0x1F94C4FF)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(fraction = ((cpuLoad ?: 0f) / 100f).coerceIn(0f, 1f))
                        .clip(RoundedCornerShape(99.dp))
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color(0xFF34D3EE), Color(0xFF3B82F6), Color(0xFF8B5CF6)),
                            ),
                        ),
                )
            }
            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PanelActionButton(
                    text = if (state.deepCleaning) "Cleaning…" else "Deep clean",
                    icon = Icons.Rounded.CleaningServices,
                    primary = false,
                    danger = false,
                    enabled = !busy && !state.deepCleaning,
                    modifier = Modifier.weight(0.85f),
                    onClick = { scope.launch { GameTurboController.deepClean(context) } },
                )
                PanelActionButton(
                    text = when {
                        busy -> "Please wait…"
                        sessionActive -> "End session"
                        else -> "Boost now"
                    },
                    icon = if (sessionActive) Icons.Rounded.Restore else Icons.Rounded.Bolt,
                    primary = !sessionActive,
                    danger = sessionActive,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        if (sessionActive) {
                            scope.launch { GameTurboController.stopSession(context) }
                        } else {
                            val pkg = store.lastGamePackage()
                            val selected = state.appliedFeatures.ifEmpty { store.featureSelection(pkg) }
                            val options = store.sessionOptions(pkg)
                            val label = pkg?.let { panelAppLabel(context, it) }
                            scope.launch {
                                GameTurboController.startSession(
                                    context = context,
                                    packageName = pkg,
                                    gameLabel = label,
                                    features = selected,
                                    options = options,
                                    launchGame = false,
                                )
                            }
                        }
                    },
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = statusText,
                fontSize = 9.5.sp,
                color = statusColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private val PanelText = Color(0xFFE8F2FF)
private val PanelMuted = Color(0xFF8FA3C0)

@Composable
private fun PanelLiveChip(active: Boolean, time: String) {
    val dotColor = if (active) Color(0xFF34D399) else PanelMuted
    val shape = RoundedCornerShape(99.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(Color(0x66101828))
            .border(1.dp, Color(0x2E94C4FF), shape)
            .padding(horizontal = 7.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = if (active) time else "READY",
            fontSize = 8.5.sp,
            fontWeight = FontWeight.Bold,
            color = if (active) Color(0xFF34D399) else PanelMuted,
            letterSpacing = 0.4.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun PanelIconButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(11.dp)
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(shape)
            .background(Color(0x1F84B4FF))
            .border(1.dp, Color(0x2694C4FF), shape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = Color(0xFFBCD4F6),
            modifier = Modifier.size(14.dp),
        )
    }
}

@Composable
private fun PanelStat(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(Color(0x147DB4FF))
            .border(1.dp, Color(0x1C7DB4FF), shape)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = value,
            fontSize = 15.sp,
            fontWeight = FontWeight.ExtraBold,
            color = color,
            maxLines = 1,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            fontSize = 8.5.sp,
            fontWeight = FontWeight.Bold,
            color = PanelMuted,
            letterSpacing = 0.6.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun PanelFeatureTile(
    feature: TurboFeature,
    checked: Boolean,
    ceiling: Int,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onToggle: () -> Unit,
) {
    val shape = RoundedCornerShape(15.dp)
    val trackColor by animateColorAsState(
        targetValue = if (checked) Color(0xCC34D3EE) else Color(0x3394C4FF),
        label = "toggleTrack",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 14.dp else 2.dp,
        label = "toggleThumb",
    )
    val background = if (checked) {
        Brush.linearGradient(listOf(Color(0x3334D3EE), Color(0x143B82F6)))
    } else {
        Brush.linearGradient(listOf(Color(0x127DB4FF), Color(0x127DB4FF)))
    }
    Row(
        modifier = modifier
            .clip(shape)
            .background(background, shape)
            .border(1.dp, if (checked) Color(0x7334D3EE) else Color(0x1C7DB4FF), shape)
            .clickable(enabled = enabled) { onToggle() }
            .padding(horizontal = 8.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(27.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(if (checked) Color(0x3834D3EE) else Color(0x1F94C4FF)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = panelFeatureIcon(feature),
                contentDescription = null,
                tint = if (checked) Color(0xFF7DE7FF) else Color(0xFFB9CEEE),
                modifier = Modifier.size(14.dp),
            )
        }
        Spacer(Modifier.width(7.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = panelFeatureLabel(feature),
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                color = PanelText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = panelFeatureHint(feature, ceiling),
                fontSize = 8.5.sp,
                color = PanelMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(4.dp))
        Box(
            modifier = Modifier
                .width(30.dp)
                .height(17.dp)
                .clip(RoundedCornerShape(99.dp))
                .background(trackColor),
        ) {
            Box(
                modifier = Modifier
                    .offset(x = thumbOffset, y = 2.dp)
                    .size(13.dp)
                    .clip(CircleShape)
                    .background(Color.White),
            )
        }
    }
}

@Composable
private fun PanelActionButton(
    text: String,
    icon: ImageVector,
    primary: Boolean,
    danger: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(15.dp)
    val brush = when {
        danger -> Brush.linearGradient(listOf(Color(0xFFFB7185), Color(0xFFF43F5E)))
        primary -> Brush.linearGradient(
            listOf(Color(0xFF67E8F9), Color(0xFF38BDF8), Color(0xFF60A5FA)),
        )
        else -> Brush.linearGradient(listOf(Color(0x1F84B4FF), Color(0x1F84B4FF)))
    }
    val contentColor = when {
        danger -> Color.White
        primary -> Color(0xFF04111A)
        else -> Color(0xFFC9DCFF)
    }
    Row(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.55f)
            .clip(shape)
            .background(brush, shape)
            .then(
                if (!primary && !danger) {
                    Modifier.border(1.dp, Color(0x2E94C4FF), shape)
                } else {
                    Modifier
                },
            )
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 10.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = text,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun panelFeatureIcon(feature: TurboFeature): ImageVector = when (feature) {
    TurboFeature.CpuGovernor -> Icons.Rounded.Bolt
    TurboFeature.CpuLockMax -> Icons.Rounded.Speed
    TurboFeature.AllCoresOnline -> Icons.Rounded.Memory
    TurboFeature.GpuMaxClock -> Icons.Rounded.Memory
    TurboFeature.ThermalDisable -> Icons.Rounded.Thermostat
    TurboFeature.FanMax -> Icons.Rounded.Bolt
}

private fun panelFeatureLabel(feature: TurboFeature): String = when (feature) {
    TurboFeature.CpuGovernor -> "Performance gov"
    TurboFeature.CpuLockMax -> "Lock CPU max"
    TurboFeature.AllCoresOnline -> "Keep cores online"
    TurboFeature.GpuMaxClock -> "GPU max clock"
    TurboFeature.ThermalDisable -> "Thermal bypass"
    TurboFeature.FanMax -> "Max fan"
}

private fun panelFeatureHint(feature: TurboFeature, ceiling: Int): String = when (feature) {
    TurboFeature.CpuGovernor -> "All CPU clusters"
    TurboFeature.CpuLockMax -> "Pin min = max freq"
    TurboFeature.AllCoresOnline -> "Hotplug cores on"
    TurboFeature.GpuMaxClock -> "Lock to top clock"
    TurboFeature.ThermalDisable -> "Watchdog $ceiling °C"
    TurboFeature.FanMax -> "Full cooling"
}

private fun panelAppLabel(context: Context, packageName: String): String? = runCatching {
    val pm = context.packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
}.getOrNull()
