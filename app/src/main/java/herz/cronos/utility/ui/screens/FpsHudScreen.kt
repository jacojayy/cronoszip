package herz.cronos.utility.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import herz.cronos.utility.fps.FpsHudController
import herz.cronos.utility.fps.FpsHudMode
import herz.cronos.utility.service.FpsHudService
import herz.cronos.utility.ui.components.GlassCard
import herz.cronos.utility.ui.components.GlassChip
import herz.cronos.utility.ui.components.PrimaryButton
import herz.cronos.utility.ui.components.ScreenHeader
import herz.cronos.utility.ui.components.SectionLabel
import herz.cronos.utility.ui.components.StatTile
import herz.cronos.utility.ui.components.StatusPill
import herz.cronos.utility.ui.theme.CronosCyan
import herz.cronos.utility.ui.theme.Danger
import herz.cronos.utility.ui.theme.Success
import herz.cronos.utility.ui.theme.TextPrimary
import herz.cronos.utility.ui.theme.TextSecondary
import herz.cronos.utility.ui.theme.Warning
import java.util.Locale

@Composable
fun FpsHudScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val state by FpsHudController.state.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    var overlayGranted by remember { mutableStateOf(Settings.canDrawOverlays(context)) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        overlayGranted = Settings.canDrawOverlays(context)
        if (overlayGranted) {
            FpsHudController.clearError()
            FpsHudService.start(context, FpsHudController.state.value.mode)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                overlayGranted = Settings.canDrawOverlays(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenHeader(
            title = "FPS HUD",
            subtitle = "Floating FPS, GPU, CPU & temperature overlay",
            onBack = onBack,
        )

        SectionLabel("Mode")
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GlassChip(
                text = "Random",
                selected = state.mode == FpsHudMode.Random,
                modifier = Modifier.weight(1f),
                onClick = { FpsHudController.setMode(FpsHudMode.Random) },
            )
            GlassChip(
                text = "Measure FPS",
                selected = state.mode == FpsHudMode.Measure,
                modifier = Modifier.weight(1f),
                onClick = { FpsHudController.setMode(FpsHudMode.Measure) },
            )
        }
        Text(
            text = state.mode.description,
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            modifier = Modifier.padding(horizontal = 4.dp),
        )

        GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = if (state.running) "HUD is running" else "HUD is hidden",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = when {
                            state.running && state.random -> "Showing random demo stats"
                            state.running && state.measuring -> "Measuring frame times…"
                            state.running -> "Measure mode · tap START on HUD"
                            else -> "Use Measure FPS for real readings"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                }
                StatusPill(
                    text = if (state.running) "On" else "Off",
                    color = if (state.running) Success else TextSecondary,
                )
            }

            Spacer(Modifier.height(12.dp))
            if (!overlayGranted) {
                Text(
                    text = "Cronos needs \"Display over other apps\" permission to draw the FPS HUD on top of games and other apps.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Warning,
                )
                Spacer(Modifier.height(12.dp))
            }
            PrimaryButton(
                text = when {
                    !overlayGranted -> "Grant overlay permission"
                    state.running -> "Hide FPS HUD"
                    else -> "Show FPS HUD"
                },
                icon = if (state.running) null else Icons.Rounded.PlayArrow,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    if (!overlayGranted) {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${context.packageName}"),
                        )
                        runCatching { permissionLauncher.launch(intent) }
                            .onFailure { FpsHudController.setError("Could not open overlay permission settings.") }
                    } else if (state.running) {
                        FpsHudService.stop(context)
                    } else {
                        FpsHudController.clearError()
                        FpsHudService.start(context, state.mode)
                    }
                },
            )
            state.error?.let { error ->
                Spacer(Modifier.height(10.dp))
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = Danger,
                )
            }
        }

        SectionLabel("Live stats")
        GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("FPS", fmtFps(state.liveFps), Modifier.weight(1f), valueColor = CronosCyan)
                StatTile("Average", fmtFps(state.avgFps), Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("1% Lows", fmtFps(state.onePercentLow), Modifier.weight(1f), valueColor = Warning)
                StatTile("Max / High", fmtFps(state.maxFps), Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("GPU Usage", fmtPercent(state.gpuPercent), Modifier.weight(1f))
                StatTile("CPU Usage", fmtPercent(state.cpuPercent), Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("Battery Temp", fmtTemp(state.batteryTempC), Modifier.weight(1f))
                StatTile("CPU Temp", fmtTemp(state.cpuTempC), Modifier.weight(1f))
            }
            if (state.running && state.random) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Random demo values — not real device readings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Warning,
                )
            } else if (state.measuring) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Measuring… ${fmt1(state.elapsedSeconds)}s · ${state.frames} frames",
                    style = MaterialTheme.typography.bodySmall,
                    color = Warning,
                )
            } else {
                state.result?.let { result ->
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Average ${fmt1(result.averageFps)} FPS · 1% low ${fmt1(result.onePercentLowFps)} FPS " +
                            "over ${fmt1(result.durationSeconds)}s (${result.frames} frames)",
                        style = MaterialTheme.typography.bodySmall,
                        color = Success,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        SectionLabel("What it shows")
        GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
            InfoLine("FPS counter — live frames per second from the display frame clock.")
            Spacer(Modifier.height(8.dp))
            InfoLine("Average, Max / High and 1% lows — calculated when you tap STOP on the HUD.")
            Spacer(Modifier.height(8.dp))
            InfoLine("GPU usage & CPU usage — best-effort sysfs/proc readings; shows -- if unsupported.")
            Spacer(Modifier.height(8.dp))
            InfoLine("Battery temp & CPU temp — from Android battery stats and thermal zones.")
            Spacer(Modifier.height(8.dp))
            InfoLine("Random mode shows simulated values. Measure mode has a START/STOP button on the floating HUD and reveals the average after measuring.")
            Spacer(Modifier.height(8.dp))
            InfoLine("Drag the HUD by its title, tap the mode pill to switch, or tap ✕ to close.")
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun InfoLine(text: String) {
    Text(
        text = "•  $text",
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
    )
}

private fun fmt1(value: Float?): String =
    if (value == null || value.isNaN()) "--" else String.format(Locale.US, "%.1f", value)

private fun fmtFps(value: Float?): String =
    if (value == null || value.isNaN()) "--" else String.format(Locale.US, "%.0f FPS", value)

private fun fmtPercent(value: Float?): String =
    if (value == null || value.isNaN()) "--" else String.format(Locale.US, "%.0f%%", value)

private fun fmtTemp(value: Float?): String =
    if (value == null || value.isNaN()) "--" else String.format(Locale.US, "%.1f°C", value)
