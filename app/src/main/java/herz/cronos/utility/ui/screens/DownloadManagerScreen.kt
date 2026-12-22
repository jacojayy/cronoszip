package herz.cronos.utility.ui.screens

import android.content.ClipboardManager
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import herz.cronos.utility.data.AppPrefs
import herz.cronos.utility.data.ThemeMode
import herz.cronos.utility.download.CronosDownloadManager
import herz.cronos.utility.download.DownloadLogic
import herz.cronos.utility.download.DownloadState
import herz.cronos.utility.download.DownloadStatus
import herz.cronos.utility.download.DownloadTask
import herz.cronos.utility.download.downloadDirectoryLabel
import herz.cronos.utility.ui.components.GlassCard
import herz.cronos.utility.ui.components.PrimaryButton
import herz.cronos.utility.ui.components.ScreenHeader
import herz.cronos.utility.ui.components.SecondaryButton
import herz.cronos.utility.ui.components.StatusPill
import herz.cronos.utility.ui.components.bounceClick
import herz.cronos.utility.ui.theme.CronosBlue
import herz.cronos.utility.ui.theme.CronosCyan
import herz.cronos.utility.ui.theme.Danger
import herz.cronos.utility.ui.theme.GlassWhite
import herz.cronos.utility.ui.theme.IsLightTheme
import herz.cronos.utility.ui.theme.Success
import herz.cronos.utility.ui.theme.TextPrimary
import herz.cronos.utility.ui.theme.TextSecondary
import herz.cronos.utility.ui.theme.Warning
import herz.cronos.utility.util.FileOpener
import herz.cronos.utility.util.formatBytes
import herz.cronos.utility.util.formatSpeed
import herz.cronos.utility.util.formatTime
import herz.cronos.utility.util.hasStorageAccess
import herz.cronos.utility.util.requestAllFilesAccess
import java.io.File
import kotlinx.coroutines.launch

/** 1DM-style download manager: multi-part transfers, pause/resume, direct links and progress. */
@Composable
fun DownloadManagerScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val state by CronosDownloadManager.state.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    var urlInput by remember { mutableStateOf("") }
    var hasAccess by remember { mutableStateOf(hasStorageAccess(context)) }

    LaunchedEffect(Unit) {
        CronosDownloadManager.ensureInitialized(context)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasAccess = hasStorageAccess(context)
                CronosDownloadManager.ensureInitialized(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val showMessage: (String) -> Unit = { message ->
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Short)
        }
    }

    val submitUrl: () -> Unit = {
        val url = urlInput.trim()
        if (url.isNotEmpty()) {
            CronosDownloadManager.enqueue(context = context, url = url)
                .onSuccess {
                    urlInput = ""
                    showMessage("Download added")
                }
                .onFailure { showMessage(it.message ?: "Could not add download") }
        }
    }

    val pasteLink: () -> Unit = {
        val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip
        val pasted = if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0).coerceToText(context)?.toString()?.trim().orEmpty()
        } else {
            ""
        }
        if (pasted.isNotEmpty()) {
            urlInput = pasted
        } else {
            showMessage("Clipboard has no text")
        }
    }

    val bg = when {
        AppPrefs.themeMode == ThemeMode.PureMaterial -> MaterialTheme.colorScheme.background
        IsLightTheme -> Color(0xFFF3F6FB)
        AppPrefs.amoled -> Color.Black
        else -> Color(0xFF06090F)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bg),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "header") {
                ScreenHeader(
                    title = "Download Manager",
                    subtitle = "Multi-part · ${downloadDirectoryLabel(context)}",
                    onBack = onBack,
                )
            }

            if (!hasAccess) {
                item(key = "permission") {
                    GlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        glow = Warning,
                        contentPadding = PaddingValues(14.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.FolderOpen,
                                contentDescription = null,
                                tint = Warning,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Allow storage access",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = "Save files in Download/Cronos so other apps can open them.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            ActionPill("Allow", Warning) { requestAllFilesAccess(context) }
                        }
                    }
                }
            }

            item(key = "add") {
                AddDownloadCard(
                    urlInput = urlInput,
                    onUrlChange = { urlInput = it },
                    hasAccess = hasAccess,
                    onSubmit = submitUrl,
                    onPaste = pasteLink,
                )
            }

            if (state.tasks.isNotEmpty()) {
                item(key = "summary") {
                    DownloadSummaryCard(state = state)
                }
            }

            if (state.tasks.isEmpty()) {
                item(key = "empty") {
                    EmptyDownloadsCard()
                }
            } else {
                items(state.tasks, key = { it.id }) { task ->
                    DownloadTaskCard(task = task, onMessage = showMessage)
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

@Composable
private fun AddDownloadCard(
    urlInput: String,
    onUrlChange: (String) -> Unit,
    hasAccess: Boolean,
    onSubmit: () -> Unit,
    onPaste: () -> Unit,
) {
    val fieldBg = if (IsLightTheme) Color.White else GlassWhite.copy(alpha = 0.07f)
    val fieldRim = if (IsLightTheme) Color(0xFF0F172A).copy(alpha = 0.10f) else Color.White.copy(alpha = 0.12f)
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        glow = CronosCyan,
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(CronosCyan.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Link,
                    contentDescription = null,
                    tint = CronosCyan,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    text = "Add download",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Direct link · HTTP or HTTPS",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(fieldBg)
                .border(0.8.dp, fieldRim, RoundedCornerShape(16.dp))
                .padding(start = 12.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Link,
                contentDescription = null,
                tint = TextSecondary,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(8.dp))
            BasicTextField(
                value = urlInput,
                onValueChange = onUrlChange,
                modifier = Modifier.weight(1f),
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, color = TextPrimary),
                cursorBrush = SolidColor(CronosCyan),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(onGo = { onSubmit() }),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (urlInput.isEmpty()) {
                            Text(
                                text = "https://example.com/file.zip",
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondary,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                },
            )
            if (urlInput.isNotEmpty()) {
                IconButton(
                    onClick = { onUrlChange("") },
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Clear link",
                        tint = TextSecondary,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SecondaryButton("Paste", Modifier.weight(0.42f), onClick = onPaste)
            PrimaryButton(
                text = "Download",
                modifier = Modifier.weight(0.58f),
                icon = Icons.Rounded.Download,
                enabled = urlInput.isNotBlank(),
                onClick = onSubmit,
            )
        }
        if (!hasAccess) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Without storage access, files are saved to app storage and stay private to Cronos.",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
            )
        }
    }
}

@Composable
private fun DownloadSummaryCard(state: DownloadState) {
    val active = state.tasks.count { it.isActive }
    val paused = state.tasks.count {
        it.status == DownloadStatus.Paused || it.status == DownloadStatus.Failed
    }
    val completed = state.tasks.count { it.status == DownloadStatus.Completed }
    val finished = state.tasks.count { it.isFinished }
    val title = when {
        active > 0 -> "Downloading $active"
        paused > 0 -> "$paused paused"
        else -> "${state.tasks.size} downloaded"
    }
    val subtitle = buildString {
        append("$completed completed")
        if (state.totalSpeedBps > 0.0) {
            append(" · ${formatSpeed(state.totalSpeedBps)} total")
        }
    }
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        glow = CronosBlue,
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
            }
            if (active > 0) {
                ActionPill("Pause all", Warning) { CronosDownloadManager.pauseAll() }
            }
        }
        if (paused > 0 || finished > 0) {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (paused > 0) {
                    ActionPill("Resume all", Success) {
                        CronosDownloadManager.state.value.tasks
                            .filter {
                                it.status == DownloadStatus.Paused || it.status == DownloadStatus.Failed
                            }
                            .forEach { CronosDownloadManager.resume(it.id) }
                    }
                }
                if (finished > 0) {
                    ActionPill("Clear finished", TextSecondary) {
                        CronosDownloadManager.clearFinished()
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyDownloadsCard() {
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        glow = CronosCyan,
        contentPadding = PaddingValues(20.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(CronosCyan.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Download,
                    contentDescription = null,
                    tint = CronosCyan,
                    modifier = Modifier.size(28.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = "No downloads yet",
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Paste a direct link above or tap a download link in the Browser. " +
                    "Large files are split across several connections and resume where they left off.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun DownloadTaskCard(
    task: DownloadTask,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val statusColor = when (task.status) {
        DownloadStatus.Queued -> CronosBlue
        DownloadStatus.Downloading -> CronosCyan
        DownloadStatus.Paused -> Warning
        DownloadStatus.Completed -> Success
        DownloadStatus.Failed -> Danger
    }
    val statusLabel = when (task.status) {
        DownloadStatus.Queued -> "Queued"
        DownloadStatus.Downloading -> "Downloading"
        DownloadStatus.Paused -> "Paused"
        DownloadStatus.Completed -> "Complete"
        DownloadStatus.Failed -> "Failed"
    }
    val icon = when (task.status) {
        DownloadStatus.Queued -> Icons.Rounded.Schedule
        DownloadStatus.Downloading -> Icons.Rounded.Download
        DownloadStatus.Paused -> Icons.Rounded.Pause
        DownloadStatus.Completed -> Icons.Rounded.Check
        DownloadStatus.Failed -> Icons.Rounded.ErrorOutline
    }
    val address = task.finalUrl.ifBlank { task.url }
    val host = if (DownloadLogic.isHttpUrl(address)) {
        DownloadLogic.hostOf(address)
    } else {
        "Saved from browser"
    }
    val parts = if (task.partCount > 1) " · ${task.partCount} parts" else ""

    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        glow = statusColor,
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(statusColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = statusColor,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(11.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = task.fileName,
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    StatusPill(text = statusLabel, color = statusColor)
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "$host$parts",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        if (task.status == DownloadStatus.Downloading && task.totalBytes <= 0L) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(50)),
                color = statusColor,
                trackColor = Color.White.copy(alpha = 0.08f),
            )
        } else {
            LinearProgressIndicator(
                progress = { task.progress.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(50)),
                color = statusColor,
                trackColor = Color.White.copy(alpha = 0.08f),
            )
        }

        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = taskProgressText(task),
                style = MaterialTheme.typography.labelMedium,
                color = TextPrimary,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = taskSpeedText(task),
                style = MaterialTheme.typography.labelMedium,
                color = if (task.status == DownloadStatus.Downloading) statusColor else TextSecondary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }

        if (!task.error.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = task.error.orEmpty(),
                style = MaterialTheme.typography.labelSmall,
                color = Danger,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(Modifier.height(10.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (task.status) {
                DownloadStatus.Queued, DownloadStatus.Downloading -> {
                    ActionPill("Pause", Warning) { CronosDownloadManager.pause(task.id) }
                    ActionPill("Cancel", Danger) { CronosDownloadManager.remove(task.id) }
                }

                DownloadStatus.Paused -> {
                    ActionPill("Resume", Success) { CronosDownloadManager.resume(task.id) }
                    ActionPill("Remove", Danger) { CronosDownloadManager.remove(task.id) }
                }

                DownloadStatus.Failed -> {
                    ActionPill("Retry", CronosCyan) { CronosDownloadManager.resume(task.id) }
                    ActionPill("Remove", Danger) { CronosDownloadManager.remove(task.id) }
                }

                DownloadStatus.Completed -> {
                    ActionPill("Open", Success) {
                        FileOpener.open(context, task.filePath)
                            .onFailure { onMessage(it.message ?: "Could not open file") }
                    }
                    ActionPill("Share", CronosCyan) {
                        FileOpener.share(context, listOf(task.filePath))
                            .onFailure { onMessage(it.message ?: "Could not share file") }
                    }
                    ActionPill("Delete", Danger) {
                        val deleted = runCatching { File(task.filePath).delete() }.getOrDefault(false)
                        CronosDownloadManager.remove(task.id)
                        onMessage(if (deleted) "Deleted ${task.fileName}" else "Removed from list")
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionPill(
    text: String,
    color: Color,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(color.copy(alpha = 0.14f))
            .border(0.8.dp, color.copy(alpha = 0.38f), shape)
            .bounceClick(pressedScale = 0.94f, onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = color,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

private fun taskProgressText(task: DownloadTask): String {
    val downloaded = formatBytes(task.downloadedBytes)
    return when {
        task.totalBytes > 0L -> "$downloaded of ${formatBytes(task.totalBytes)} · ${task.percent}%"
        task.status == DownloadStatus.Completed -> downloaded
        else -> downloaded
    }
}

private fun taskSpeedText(task: DownloadTask): String = when (task.status) {
    DownloadStatus.Downloading -> {
        if (task.speedBps > 0.0) {
            val eta = task.etaSeconds
            if (eta != null) {
                "${formatSpeed(task.speedBps)} · ${DownloadLogic.formatEta(eta)}"
            } else {
                formatSpeed(task.speedBps)
            }
        } else {
            "Starting…"
        }
    }

    DownloadStatus.Queued -> "Queued"
    DownloadStatus.Paused -> "${task.percent}% · paused"
    DownloadStatus.Completed -> formatTime(task.completedAt).ifBlank { "Complete" }
    DownloadStatus.Failed -> "Failed"
}
