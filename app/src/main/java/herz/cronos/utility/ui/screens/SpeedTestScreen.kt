package herz.cronos.utility.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import herz.cronos.utility.data.AppPrefs
import herz.cronos.utility.data.ThemeMode
import herz.cronos.utility.speedtest.SpeedMath
import herz.cronos.utility.speedtest.SpeedTestEngine
import herz.cronos.utility.speedtest.SpeedTestProgress
import herz.cronos.utility.speedtest.SpeedTestResult
import herz.cronos.utility.speedtest.SpeedTestStage
import herz.cronos.utility.speedtest.SpeedUnit
import herz.cronos.utility.speedtest.SpeedUnitStore
import herz.cronos.utility.ui.components.GlassCard
import herz.cronos.utility.ui.components.GlassChip
import herz.cronos.utility.ui.components.PrimaryButton
import herz.cronos.utility.ui.components.ProgressRing
import herz.cronos.utility.ui.components.ScreenHeader
import herz.cronos.utility.ui.components.SectionLabel
import herz.cronos.utility.ui.components.StatTile
import herz.cronos.utility.ui.theme.CronosBlue
import herz.cronos.utility.ui.theme.CronosCyan
import herz.cronos.utility.ui.theme.Danger
import herz.cronos.utility.ui.theme.IsLightTheme
import herz.cronos.utility.ui.theme.Success
import herz.cronos.utility.ui.theme.TextPrimary
import herz.cronos.utility.ui.theme.TextSecondary
import herz.cronos.utility.util.formatTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Ping, jitter, download and upload speedtest with selectable display units. */
@Composable
fun SpeedTestScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var unit by remember { mutableStateOf(SpeedUnitStore.load(context)) }
    val progressFlow = remember {
        MutableStateFlow(SpeedTestProgress(stage = SpeedTestStage.Idle))
    }
    val progress by progressFlow.collectAsState()
    var result by remember { mutableStateOf<SpeedTestResult?>(null) }
    var running by remember { mutableStateOf(false) }
    var cancelling by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    val activeEngine = remember { mutableStateOf<SpeedTestEngine?>(null) }

    DisposableEffect(Unit) {
        onDispose { activeEngine.value?.cancel() }
    }

    val startTest: () -> Unit = {
        if (!running) {
            val engine = SpeedTestEngine()
            activeEngine.value = engine
            running = true
            cancelling = false
            errorText = null
            result = null
            progressFlow.value = SpeedTestProgress(stage = SpeedTestStage.Ping)
            scope.launch {
                try {
                    val outcome = withContext(Dispatchers.IO) {
                        engine.run { update -> progressFlow.value = update }
                    }
                    result = outcome
                    progressFlow.value = SpeedTestProgress(
                        stage = SpeedTestStage.Done,
                        liveBps = outcome.downloadBps,
                        downloadBps = outcome.downloadBps,
                        uploadBps = outcome.uploadBps,
                        pingMs = outcome.pingMs,
                        jitterMs = outcome.jitterMs,
                    )
                } catch (_: CancellationException) {
                    progressFlow.value = SpeedTestProgress(stage = SpeedTestStage.Idle)
                } catch (failure: Throwable) {
                    progressFlow.value = SpeedTestProgress(stage = SpeedTestStage.Idle)
                    errorText = friendlySpeedTestError(failure)
                } finally {
                    running = false
                    cancelling = false
                    if (activeEngine.value === engine) activeEngine.value = null
                }
            }
        }
    }

    val stage = progress.stage
    val ping = progress.pingMs ?: result?.pingMs
    val jitter = progress.jitterMs ?: result?.jitterMs
    val gaugeBps = when (stage) {
        SpeedTestStage.Download, SpeedTestStage.Upload -> progress.liveBps
        SpeedTestStage.Done -> result?.downloadBps ?: progress.downloadBps
        else -> 0.0
    }
    val centerLabel = when (stage) {
        SpeedTestStage.Idle -> "READY"
        SpeedTestStage.Ping -> "PING"
        SpeedTestStage.Download -> "DOWNLOAD"
        SpeedTestStage.Upload -> "UPLOAD"
        SpeedTestStage.Done -> "DOWNLOAD"
    }
    val centerValue = when {
        stage == SpeedTestStage.Idle -> "--"
        stage == SpeedTestStage.Ping -> "..."
        else -> SpeedMath.formatValue(gaugeBps, unit)
    }
    val statusText = when (stage) {
        SpeedTestStage.Idle -> "Tap Start test to measure latency, download and upload."
        SpeedTestStage.Ping -> "Measuring latency to the nearest Cloudflare edge…"
        SpeedTestStage.Download -> "Measuring download speed…"
        SpeedTestStage.Upload -> "Measuring upload speed…"
        SpeedTestStage.Done -> {
            val server = result?.server
            if (server.isNullOrBlank()) "Test complete." else "Test complete · $server"
        }
    }

    val bg = when {
        AppPrefs.themeMode == ThemeMode.PureMaterial -> MaterialTheme.colorScheme.background
        IsLightTheme -> Color(0xFFF3F6FB)
        AppPrefs.amoled -> Color.Black
        else -> Color(0xFF06090F)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenHeader(
            title = "Speedtest",
            subtitle = "Ping · download · upload via Cloudflare edge",
            onBack = onBack,
        )

        SectionLabel("Measurement unit")
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SpeedUnit.entries.chunked(3).forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    row.forEach { candidate ->
                        GlassChip(
                            text = candidate.label,
                            selected = unit == candidate,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                unit = candidate
                                SpeedUnitStore.save(context, candidate)
                            },
                        )
                    }
                }
            }
        }

        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            glow = CronosCyan,
            contentPadding = PaddingValues(18.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier.size(200.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ProgressRing(
                        progress = SpeedMath.gaugeFraction(gaugeBps),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = centerLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 1.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = centerValue,
                                style = MaterialTheme.typography.headlineMedium,
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (stage == SpeedTestStage.Download ||
                                stage == SpeedTestStage.Upload ||
                                stage == SpeedTestStage.Done
                            ) {
                                Text(
                                    text = unit.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = CronosCyan,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    textAlign = TextAlign.Center,
                )
            }
        }

        if (running) {
            PrimaryButton(
                text = if (cancelling) "Cancelling…" else "Cancel test",
                modifier = Modifier.fillMaxWidth(),
                icon = Icons.Rounded.Close,
                enabled = !cancelling,
                onClick = {
                    cancelling = true
                    activeEngine.value?.cancel()
                },
            )
        } else {
            PrimaryButton(
                text = if (result != null) "Test again" else "Start test",
                modifier = Modifier.fillMaxWidth(),
                icon = Icons.Rounded.Speed,
                onClick = startTest,
            )
        }

        errorText?.let { message ->
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                glow = Danger,
                contentPadding = PaddingValues(14.dp),
            ) {
                Text(
                    text = "Speedtest failed",
                    style = MaterialTheme.typography.titleSmall,
                    color = Danger,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StatTile(
                label = "Latency",
                value = SpeedMath.formatLatency(ping),
                modifier = Modifier.weight(1f),
            )
            StatTile(
                label = "Jitter",
                value = SpeedMath.formatLatency(jitter),
                modifier = Modifier.weight(1f),
            )
        }

        result?.let { finished ->
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                glow = CronosBlue,
                contentPadding = PaddingValues(16.dp),
            ) {
                Text(
                    text = "RESULT",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.2.sp,
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ResultMetric(
                        label = "Download",
                        value = SpeedMath.formatValue(finished.downloadBps, unit),
                        unit = unit.label,
                        color = CronosCyan,
                        modifier = Modifier.weight(1f),
                    )
                    ResultMetric(
                        label = "Upload",
                        value = SpeedMath.formatValue(finished.uploadBps, unit),
                        unit = unit.label,
                        color = Success,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Server · ${finished.server}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val finishedAt = formatTime(finished.completedAt)
                if (finishedAt.isNotBlank()) {
                    Text(
                        text = "Completed $finishedAt",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                    )
                }
            }
        }

        Text(
            text = "Results are measured live against Cloudflare's speedtest endpoints and are not uploaded anywhere.",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun ResultMetric(
    label: String,
    value: String,
    unit: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.headlineSmall,
            color = color,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = unit,
            style = MaterialTheme.typography.labelMedium,
            color = TextSecondary,
            fontWeight = FontWeight.Medium,
        )
    }
}

private fun friendlySpeedTestError(error: Throwable): String = when (error) {
    is java.net.UnknownHostException -> "No internet connection, or the speedtest server could not be reached."
    is java.net.SocketTimeoutException -> "The connection timed out. Try again on a stronger network."
    is javax.net.ssl.SSLException -> "Could not establish a secure connection."
    else -> error.message?.takeIf { it.isNotBlank() } ?: "Speedtest failed. Please try again."
}
