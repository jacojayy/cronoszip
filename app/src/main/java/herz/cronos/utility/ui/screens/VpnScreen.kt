package herz.cronos.utility.ui.screens

import android.app.Activity
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import herz.cronos.utility.engine.NativeBridge
import herz.cronos.utility.service.WarpVpnService
import herz.cronos.utility.ui.components.GlassCard
import herz.cronos.utility.ui.components.PrimaryButton
import herz.cronos.utility.ui.components.ScreenHeader
import herz.cronos.utility.ui.components.SecondaryButton
import herz.cronos.utility.ui.components.SectionLabel
import herz.cronos.utility.ui.components.StatusPill
import herz.cronos.utility.ui.theme.CronosCyan
import herz.cronos.utility.ui.theme.Danger
import herz.cronos.utility.ui.theme.Success
import herz.cronos.utility.ui.theme.TextPrimary
import herz.cronos.utility.ui.theme.TextSecondary
import herz.cronos.utility.ui.theme.Warning
import herz.cronos.utility.util.formatBytes
import herz.cronos.utility.vpn.WarpClient
import herz.cronos.utility.vpn.WarpCredentialStore
import herz.cronos.utility.vpn.WarpKeyPair
import herz.cronos.utility.vpn.WarpVpnManager
import herz.cronos.utility.vpn.WarpVpnStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
fun VpnScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by WarpVpnManager.state.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }

    val consentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            WarpVpnService.connect(context)
        } else {
            WarpVpnManager.setError("VPN permission was denied.")
        }
    }

    fun connect() {
        if (busy) return
        busy = true
        note = null
        scope.launch {
            try {
                val profile = withContext(Dispatchers.IO) {
                    WarpCredentialStore.load(context) ?: run {
                        if (!NativeBridge.loaded) {
                            throw IllegalStateException("Native WireGuard library did not load.")
                        }
                        WarpVpnManager.setPreparing("Registering device with Cloudflare WARP…")
                        val keysJson = JSONObject(NativeBridge.nativeVpnGenerateKey())
                        val keys = WarpKeyPair(
                            privateKey = keysJson.getString("privateKey"),
                            publicKey = keysJson.getString("publicKey"),
                        )
                        val registered = WarpClient.register(keys)
                        WarpCredentialStore.save(context, registered)
                        registered
                    }
                }
                val consent = VpnService.prepare(context)
                if (consent != null) {
                    WarpVpnManager.setPreparing("Waiting for Android VPN permission…")
                    consentLauncher.launch(consent)
                } else {
                    WarpVpnService.connect(context)
                }
                note = "Endpoint: ${profile.endpoint}"
            } catch (error: Throwable) {
                WarpVpnManager.setError(error.message ?: "Could not start WARP VPN.")
            } finally {
                busy = false
            }
        }
    }

    fun disconnect() {
        note = null
        WarpVpnService.disconnect(context)
    }

    fun resetRegistration() {
        if (busy) return
        scope.launch {
            WarpVpnService.disconnect(context)
            withContext(Dispatchers.IO) { WarpCredentialStore.clear(context) }
            WarpVpnManager.setDisconnected()
            note = "WARP registration cleared."
        }
    }

    val statusLabel = when (state.status) {
        WarpVpnStatus.Disconnected -> "Off"
        WarpVpnStatus.Preparing -> "Preparing"
        WarpVpnStatus.Connecting -> "Connecting"
        WarpVpnStatus.Connected -> "Connected"
        WarpVpnStatus.Error -> "Error"
    }
    val statusColor = when (state.status) {
        WarpVpnStatus.Connected -> Success
        WarpVpnStatus.Preparing, WarpVpnStatus.Connecting -> Warning
        WarpVpnStatus.Error -> Danger
        WarpVpnStatus.Disconnected -> TextSecondary
    }
    val transitioning = state.status == WarpVpnStatus.Preparing || state.status == WarpVpnStatus.Connecting

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenHeader(
            title = "WARP VPN",
            subtitle = "Cloudflare WireGuard tunnel",
            onBack = onBack,
        )

        GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFFF6821F).copy(alpha = 0.16f)),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = Color(0xFFF6821F),
                        modifier = Modifier.size(28.dp),
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = state.detail,
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "Cloudflare WARP · WireGuard",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                }
                StatusPill(text = statusLabel, color = statusColor)
            }

            state.endpoint?.let { endpoint ->
                Spacer(Modifier.height(14.dp))
                InfoRow("Endpoint", endpoint)
            }
            if (state.status == WarpVpnStatus.Connected) {
                Spacer(Modifier.height(6.dp))
                InfoRow("Received", formatBytes(state.rxBytes))
                Spacer(Modifier.height(6.dp))
                InfoRow("Sent", formatBytes(state.txBytes))
            }
            state.error?.let { error ->
                Spacer(Modifier.height(12.dp))
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = Danger,
                )
            }

            Spacer(Modifier.height(16.dp))
            if (state.status == WarpVpnStatus.Connected) {
                SecondaryButton(
                    text = "Disconnect",
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                    onClick = ::disconnect,
                )
            } else {
                PrimaryButton(
                    text = when (state.status) {
                        WarpVpnStatus.Error -> "Retry connection"
                        WarpVpnStatus.Preparing, WarpVpnStatus.Connecting -> "Connecting…"
                        else -> "Connect WARP"
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !transitioning && !busy,
                    onClick = ::connect,
                )
            }
        }

        note?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = CronosCyan,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }

        SectionLabel("How it works")
        GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
            FeatureRow("Anonymous WARP registration — no account or login required.")
            Spacer(Modifier.height(10.dp))
            FeatureRow("All device traffic is routed through Cloudflare's WireGuard network.")
            Spacer(Modifier.height(10.dp))
            FeatureRow("DNS goes through 1.1.1.1 inside the tunnel.")
            Spacer(Modifier.height(10.dp))
            FeatureRow("Your WireGuard private key is encrypted with Android Keystore.")
        }

        SecondaryButton(
            text = "Reset WARP registration",
            modifier = Modifier.fillMaxWidth(),
            enabled = !transitioning && !busy && state.status != WarpVpnStatus.Connected,
            onClick = ::resetRegistration,
        )
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun FeatureRow(text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(
            imageVector = Icons.Rounded.Lock,
            contentDescription = null,
            tint = CronosCyan,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
        )
    }
}
