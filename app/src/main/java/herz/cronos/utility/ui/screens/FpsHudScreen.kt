package herz.cronos.utility.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import herz.cronos.utility.fps.FpsHudController
import herz.cronos.utility.fps.FpsHudLayout
import herz.cronos.utility.fps.FpsHudMode
import herz.cronos.utility.fps.FpsHudSettings
import herz.cronos.utility.fps.FpsSettingsStore
import herz.cronos.utility.service.FpsHudService
import herz.cronos.utility.ui.components.GlassCard
import herz.cronos.utility.ui.components.GlassChip
import herz.cronos.utility.ui.components.PrimaryButton
import herz.cronos.utility.ui.components.ScreenHeader
import herz.cronos.utility.ui.components.SecondaryButton
import herz.cronos.utility.ui.components.SectionLabel
import herz.cronos.utility.ui.components.StatTile
import herz.cronos.utility.ui.components.StatusPill
import herz.cronos.utility.ui.components.bounceClick
import herz.cronos.utility.ui.theme.CronosCyan
import herz.cronos.utility.ui.theme.Danger
import herz.cronos.utility.ui.theme.GlassWhite
import herz.cronos.utility.ui.theme.Success
import herz.cronos.utility.ui.theme.TextPrimary
import herz.cronos.utility.ui.theme.TextSecondary
import herz.cronos.utility.ui.theme.Warning
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun FpsHudScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val state by FpsHudController.state.collectAsState()
    val settings by FpsHudController.settings.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    var overlayGranted by remember { mutableStateOf(Settings.canDrawOverlays(context)) }

    fun update(transform: (FpsHudSettings) -> FpsHudSettings) {
        val next = transform(FpsHudController.settings.value)
        FpsHudController.setSettings(next)
        FpsSettingsStore.save(context, next)
    }

    LaunchedEffect(Unit) {
        val stored = FpsSettingsStore.load(context)
        FpsHudController.setSettings(stored)
    }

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
            if (state.running && !state.random) {
                state.frameSourceLabel?.let { source ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Frame source: $source",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                    )
                }
                if (state.mode == FpsHudMode.Measure) {
                    Spacer(Modifier.height(10.dp))
                    SecondaryButton(
                        text = if (state.measuring) "Stop & calculate" else "Start measuring",
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { FpsHudService.toggleMeasure(context) },
                    )
                }
            }
        }

        SectionLabel("Look & layout")
        GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
            Text(
                text = "Layout",
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "Stacked is compact vertically; side by side keeps the HUD short and wide.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GlassChip(
                    text = "Stacked",
                    selected = settings.layout == FpsHudLayout.Vertical,
                    modifier = Modifier.weight(1f),
                    onClick = { update { it.copy(layout = FpsHudLayout.Vertical) } },
                )
                GlassChip(
                    text = "Side by side",
                    selected = settings.layout == FpsHudLayout.Horizontal,
                    modifier = Modifier.weight(1f),
                    onClick = { update { it.copy(layout = FpsHudLayout.Horizontal) } },
                )
            }
            SettingSlider(
                title = "Size",
                detail = "Scale the whole HUD from compact to large.",
                value = settings.scale,
                range = 0.65f..1.6f,
                valueLabel = "${(settings.scale * 100f).roundToInt()}%",
                onChange = { value -> update { it.copy(scale = value) } },
            )
            SettingSlider(
                title = "HUD opacity",
                detail = "Overall transparency of the overlay.",
                value = settings.opacity,
                range = 0.2f..1f,
                valueLabel = "${(settings.opacity * 100f).roundToInt()}%",
                onChange = { value -> update { it.copy(opacity = value) } },
            )
            SettingSlider(
                title = "Panel opacity",
                detail = "Background darkness behind the readings.",
                value = settings.panelOpacity,
                range = 0f..1f,
                valueLabel = "${(settings.panelOpacity * 100f).roundToInt()}%",
                onChange = { value -> update { it.copy(panelOpacity = value) } },
            )
            Divider()
            ToggleRow(
                title = "Accent follows app theme",
                detail = "Use the active Cronos, Material You or custom theme color for the HUD.",
                checked = settings.accentFollowsTheme,
                onCheckedChange = { value -> update { it.copy(accentFollowsTheme = value) } },
                last = true,
            )
            if (!settings.accentFollowsTheme) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Custom HUD accent",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(customSwatches, key = { it }) { argb ->
                        val picked = argb == settings.accentArgb
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(Color(argb))
                                .border(
                                    width = if (picked) 2.5.dp else 1.dp,
                                    color = if (picked) TextPrimary else GlassWhite.copy(alpha = 0.22f),
                                    shape = CircleShape,
                                )
                                .bounceClick(pressedScale = 0.9f) {
                                    update { it.copy(accentArgb = argb, accentFollowsTheme = false) }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (picked) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                HsvColorWheelPicker(
                    colorArgb = settings.accentArgb,
                    onColorChanged = { argb ->
                        update { it.copy(accentArgb = argb, accentFollowsTheme = false) }
                    },
                )
            }
        }

        SectionLabel("Values shown")
        GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 2.dp)) {
            ToggleRow(
                title = "Header bar",
                detail = "Drag handle, mode pill and close button.",
                checked = settings.showHeader,
                onCheckedChange = { value -> update { it.copy(showHeader = value) } },
            )
            ToggleRow(
                title = "FPS counter",
                detail = "Large live frames-per-second reading.",
                checked = settings.showFps,
                onCheckedChange = { value -> update { it.copy(showFps = value) } },
            )
            ToggleRow(
                title = "Average, 1% lows & max",
                detail = "Summary line with measurement results.",
                checked = settings.showSummary,
                onCheckedChange = { value -> update { it.copy(showSummary = value) } },
            )
            ToggleRow(
                title = "GPU usage",
                detail = "Best-effort GPU busy percentage.",
                checked = settings.showGpu,
                onCheckedChange = { value -> update { it.copy(showGpu = value) } },
            )
            ToggleRow(
                title = "CPU usage",
                detail = "CPU load from cpufreq clocks; shows -- if unsupported.",
                checked = settings.showCpu,
                onCheckedChange = { value -> update { it.copy(showCpu = value) } },
            )
            ToggleRow(
                title = "Battery temperature",
                detail = "Battery temperature in °C.",
                checked = settings.showBatteryTemp,
                onCheckedChange = { value -> update { it.copy(showBatteryTemp = value) } },
            )
            ToggleRow(
                title = "CPU temperature",
                detail = "CPU/SoC thermal zone temperature in °C.",
                checked = settings.showCpuTemp,
                onCheckedChange = { value -> update { it.copy(showCpuTemp = value) } },
            )
            ToggleRow(
                title = "Text labels",
                detail = "Show names like GPU and CPU next to values.",
                checked = settings.showLabels,
                onCheckedChange = { value -> update { it.copy(showLabels = value) } },
            )
            ToggleRow(
                title = "START / STOP button",
                detail = "Measure control inside the HUD.",
                checked = settings.showStartButton,
                onCheckedChange = { value -> update { it.copy(showStartButton = value) } },
            )
            ToggleRow(
                title = "Status & hints",
                detail = "Measurement progress, results and help text.",
                checked = settings.showStatus,
                onCheckedChange = { value -> update { it.copy(showStatus = value) } },
                last = true,
            )
        }

        SectionLabel("High refresh FPS")
        GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 2.dp)) {
            ToggleRow(
                title = "Measure above display refresh rate",
                detail = "Reads foreground layer frame submissions through Root/Shizuku so emulator FPS above 60/120 is reported accurately. Falls back to the display frame clock when unavailable.",
                checked = settings.highFpsLayerSource,
                onCheckedChange = { value -> update { it.copy(highFpsLayerSource = value) } },
                last = true,
            )
        }

        SectionLabel("Position")
        GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
            Text(
                text = "Drag the HUD anywhere on screen. The saved position is restored the next time it starts.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
            Spacer(Modifier.height(12.dp))
            SecondaryButton(
                text = "Reset HUD position",
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    FpsSettingsStore.resetPosition(context)
                    FpsHudService.resetPosition(context)
                },
            )
        }

        SectionLabel("What it shows")
        GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
            InfoLine("FPS counter — live FPS from foreground layer frames (Root/Shizuku) or the display frame clock.")
            Spacer(Modifier.height(8.dp))
            InfoLine("Average, Max / High and 1% lows — calculated when you tap STOP on the HUD.")
            Spacer(Modifier.height(8.dp))
            InfoLine("GPU usage & CPU usage — sysfs busy counters and cpufreq clock load; shows -- if unsupported.")
            Spacer(Modifier.height(8.dp))
            InfoLine("Battery temp & CPU temp — from Android battery stats and thermal zones.")
            Spacer(Modifier.height(8.dp))
            InfoLine("Random mode shows simulated values. Measure mode has a START/STOP button on the floating HUD and reveals the average after measuring.")
            Spacer(Modifier.height(8.dp))
            InfoLine("Drag any part of the HUD (except buttons) to move it; colors follow the active app theme by default.")
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun ToggleRow(
    title: String,
    detail: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    last: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .bounceClick(pressedScale = 0.98f) { onCheckedChange(!checked) }
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            Text(detail, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
    if (!last) Divider()
}

@Composable
private fun Divider() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(0.6.dp)
            .background(GlassWhite.copy(alpha = 0.08f)),
    )
}

@Composable
private fun SettingSlider(
    title: String,
    detail: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    valueLabel: String,
    onChange: (Float) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(detail, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
            Spacer(Modifier.width(10.dp))
            Text(
                valueLabel,
                style = MaterialTheme.typography.labelMedium,
                color = CronosCyan,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
        )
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
