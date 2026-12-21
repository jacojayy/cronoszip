package herz.cronos.utility.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import herz.cronos.utility.R
import herz.cronos.utility.engine.NativeBridge
import herz.cronos.utility.vpn.WarpCredentialStore
import herz.cronos.utility.vpn.WarpVpnManager
import herz.cronos.utility.vpn.WarpVpnStatus
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

class WarpVpnService : VpnService() {
    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "cronos-warp-connect").apply { isDaemon = true }
    }
    private val monitor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "cronos-warp-monitor").apply { isDaemon = true }
    }
    private val connecting = AtomicBoolean(false)

    @Volatile
    private var running = false

    @Volatile
    private var notifiedConnected: Boolean? = null

    @Volatile
    private var endpoint: String? = null

    private var monitorFuture: ScheduledFuture<*>? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CONNECT -> {
                if (!connecting.compareAndSet(false, true)) return START_NOT_STICKY
                if (running) {
                    connecting.set(false)
                    return START_NOT_STICKY
                }
                notifiedConnected = null
                WarpVpnManager.setConnecting("Preparing VPN interface…")
                startForegroundCompat(buildNotification("Cronos WARP", "Connecting…"))
                worker.execute { doConnect() }
            }
            ACTION_DISCONNECT -> {
                worker.execute { doDisconnect() }
            }
            else -> {
                if (!running) stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun doConnect() {
        val profile = WarpCredentialStore.load(applicationContext)
        if (profile == null) {
            fail("No WARP registration found. Open WARP VPN and connect again.")
            return
        }
        if (!NativeBridge.loaded) {
            fail("Native WireGuard library did not load.")
            return
        }
        var tunFdLocal = -1
        var socketFdLocal = -1
        try {
            socketFdLocal = NativeBridge.nativeVpnOpenSocket(profile.endpoint)
            if (socketFdLocal < 0) throw IOException("Could not create WARP UDP socket.")
            if (!protect(socketFdLocal)) {
                throw IOException("Android refused to protect the WARP UDP socket.")
            }

            val builder = Builder()
                .setSession("Cronos WARP")
                .setMtu(1280)
                .addAddress(profile.addressV4, 32)
                .addRoute("0.0.0.0", 0)
                .addDnsServer("1.1.1.1")
                .addDnsServer("1.0.0.1")
            profile.addressV6?.let { v6 ->
                builder.addAddress(v6, 128)
                builder.addRoute("::", 0)
                builder.addDnsServer("2606:4700:4700::1111")
                builder.addDnsServer("2606:4700:4700::1001")
            }

            val pfd = builder.establish() ?: throw IOException("Android refused the VPN interface.")
            tunFdLocal = pfd.detachFd()

            val config = JSONObject().apply {
                put("privateKey", profile.privateKey)
                put("peerPublicKey", profile.peerPublicKey)
                put("presharedKey", profile.presharedKey ?: JSONObject.NULL)
            }.toString()

            val started = NativeBridge.nativeVpnStart(tunFdLocal, socketFdLocal, config)
            if (!started) throw IOException("WireGuard tunnel could not start.")

            endpoint = profile.endpoint
            running = true
            tunFdLocal = -1
            socketFdLocal = -1
            connecting.set(false)
            WarpVpnManager.setConnecting("Negotiating WireGuard handshake…", profile.endpoint)
            startMonitor()
        } catch (error: Throwable) {
            if (tunFdLocal >= 0) runCatching { ParcelFileDescriptor.adoptFd(tunFdLocal).close() }
            if (socketFdLocal >= 0) runCatching { ParcelFileDescriptor.adoptFd(socketFdLocal).close() }
            fail(error.message ?: "Could not start WARP VPN.")
        }
    }

    private fun startMonitor() {
        monitorFuture?.cancel(false)
        monitorFuture = monitor.scheduleAtFixedRate(
            {
                if (!running) return@scheduleAtFixedRate
                val statusText = runCatching { NativeBridge.nativeVpnStatus() }.getOrNull()
                    ?: return@scheduleAtFixedRate
                val status = runCatching { JSONObject(statusText) }.getOrNull()
                    ?: return@scheduleAtFixedRate
                val error = if (status.has("lastError") && !status.isNull("lastError")) {
                    status.optString("lastError").takeIf { it.isNotBlank() }
                } else {
                    null
                }
                if (error != null) {
                    worker.execute { if (running) fail(error) }
                    return@scheduleAtFixedRate
                }
                val connected = status.optBoolean("connected", false)
                val rx = status.optLong("rxBytes", 0L)
                val tx = status.optLong("txBytes", 0L)
                if (connected) {
                    WarpVpnManager.setConnected(endpoint, rx, tx)
                    if (notifiedConnected != true) {
                        notifiedConnected = true
                        updateNotification("Cronos WARP", "Connected · WireGuard tunnel active")
                    }
                } else {
                    WarpVpnManager.setConnecting("Negotiating WireGuard handshake…", endpoint)
                    if (notifiedConnected != false) {
                        notifiedConnected = false
                        updateNotification("Cronos WARP", "Connecting…")
                    }
                }
            },
            1L,
            1L,
            TimeUnit.SECONDS,
        )
    }

    private fun fail(message: String) {
        stopTunnel()
        connecting.set(false)
        WarpVpnManager.setError(message)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun doDisconnect() {
        stopTunnel()
        connecting.set(false)
        WarpVpnManager.setDisconnected()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun stopTunnel() {
        monitorFuture?.cancel(false)
        monitorFuture = null
        val wasRunning = running
        running = false
        if (wasRunning) runCatching { NativeBridge.nativeVpnStop() }
    }

    override fun onRevoke() {
        worker.execute { doDisconnect() }
        super.onRevoke()
    }

    override fun onDestroy() {
        monitorFuture?.cancel(false)
        monitor.shutdownNow()
        val wasRunning = running
        running = false
        if (wasRunning) runCatching { NativeBridge.nativeVpnStop() }
        worker.shutdownNow()
        if (WarpVpnManager.state.value.status != WarpVpnStatus.Error) {
            WarpVpnManager.setDisconnected()
        }
        super.onDestroy()
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "WARP VPN",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Shows the Cloudflare WARP VPN connection status."
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(title: String, text: String): Notification {
        ensureChannel()
        val disconnectIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, WarpVpnService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val openIntent = packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
            PendingIntent.getActivity(
                this,
                2,
                launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_vpn_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, "Disconnect", disconnectIntent)
            .build()
    }

    @SuppressLint("MissingPermission")
    private fun updateNotification(title: String, text: String) {
        runCatching {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, buildNotification(title, text))
        }
    }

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

    companion object {
        private const val CHANNEL_ID = "warp_vpn"
        private const val NOTIFICATION_ID = 4201
        const val ACTION_CONNECT = "herz.cronos.utility.vpn.CONNECT"
        const val ACTION_DISCONNECT = "herz.cronos.utility.vpn.DISCONNECT"

        fun connect(context: Context) {
            val intent = Intent(context, WarpVpnService::class.java).setAction(ACTION_CONNECT)
            ContextCompat.startForegroundService(context, intent)
        }

        fun disconnect(context: Context) {
            runCatching {
                context.startService(
                    Intent(context, WarpVpnService::class.java).setAction(ACTION_DISCONNECT),
                )
            }
        }
    }
}
