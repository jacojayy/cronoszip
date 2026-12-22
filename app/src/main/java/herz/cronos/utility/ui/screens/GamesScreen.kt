package herz.cronos.utility.ui.screens

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import herz.cronos.utility.data.InstalledApp
import herz.cronos.utility.data.InstalledApps
import herz.cronos.utility.data.ShizukuHelper
import herz.cronos.utility.fps.SensorReadings
import herz.cronos.utility.game.FeatureOutcomeKind
import herz.cronos.utility.game.GamePanelService
import herz.cronos.utility.game.GameStore
import herz.cronos.utility.game.GameSummary
import herz.cronos.utility.game.GameTurboController
import herz.cronos.utility.game.GameUiState
import herz.cronos.utility.game.PerfInventory
import herz.cronos.utility.game.PerfLogic
import herz.cronos.utility.game.SessionOption
import herz.cronos.utility.game.ThermalLimitMode
import herz.cronos.utility.game.ThermalLimitSettings
import herz.cronos.utility.game.TurboFeature
import herz.cronos.utility.ui.components.CronosBottomSheet
import herz.cronos.utility.ui.components.GlassCard
import herz.cronos.utility.ui.components.GlassChip
import herz.cronos.utility.ui.components.PrimaryButton
import herz.cronos.utility.ui.components.ScreenHeader
import herz.cronos.utility.ui.components.SecondaryButton
import herz.cronos.utility.ui.components.SectionLabel
import herz.cronos.utility.ui.components.StatTile
import herz.cronos.utility.ui.components.StatusPill
import herz.cronos.utility.ui.components.bounceClick
import herz.cronos.utility.ui.theme.CronosBlue
import herz.cronos.utility.ui.theme.CronosCyan
import herz.cronos.utility.ui.theme.Danger
import herz.cronos.utility.ui.theme.GlassWhite
import herz.cronos.utility.ui.theme.Success
import herz.cronos.utility.ui.theme.TextPrimary
import herz.cronos.utility.ui.theme.TextSecondary
import herz.cronos.utility.ui.theme.Warning
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

@Composable
fun GamesScreen(onOpenFpsHud: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by GameTurboController.state.collectAsState()
    val store = remember { GameStore(context) }

    var apps by remember { mutableStateOf<List<InstalledApp>>(emptyList()) }
    var appsLoading by remember { mutableStateOf(true) }
    var pinned by remember { mutableStateOf(store.pinnedGames()) }
    var selectedPackage by remember { mutableStateOf(store.lastGamePackage()) }
    var selectedLabel by remember { mutableStateOf<String?>(null) }
    var selectedFeatures by remember {
        mutableStateOf(store.featureSelection(selectedPackage))
    }
    var selectedOptions by remember {
        mutableStateOf(store.sessionOptions(selectedPackage))
    }
    var showGamePicker by remember { mutableStateOf(false) }
    var pickerQuery by remember { mutableStateOf("") }
    var localNotice by remember { mutableStateOf<String?>(null) }
    var dndAccess by remember { mutableStateOf(hasDndAccess(context)) }
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val selectedApp = apps.firstOrNull { it.packageName == selectedPackage }
    val activeLabel = selectedApp?.label
        ?: selectedLabel?.takeIf { it.isNotBlank() }
        ?: selectedPackage?.substringAfterLast('.')?.replaceFirstChar { it.uppercase() }
        ?: "No game selected"

    fun selectGame(app: InstalledApp?) {
        selectedPackage = app?.packageName
        selectedLabel = app?.label
        selectedFeatures = store.featureSelection(app?.packageName)
        selectedOptions = store.sessionOptions(app?.packageName)
        store.saveLastGamePackage(app?.packageName)
        localNotice = null
    }

    fun togglePin(packageName: String) {
        val next = if (packageName in pinned) pinned - packageName else pinned + packageName
        pinned = next
        store.savePinnedGames(next)
    }

    fun toggleFeature(feature: TurboFeature, enabled: Boolean) {
        val next = if (enabled) selectedFeatures + feature else selectedFeatures - feature
        selectedFeatures = next
        store.saveFeatureSelection(selectedPackage, next)
        scope.launch { GameTurboController.applyTweaks(context, next) }
    }

    fun toggleOption(option: SessionOption, enabled: Boolean) {
        val next = if (enabled) selectedOptions + option else selectedOptions - option
        selectedOptions = next
        store.saveSessionOptions(selectedPackage, next)
    }

    fun startSession(launch: Boolean) {
        if (state.session.active) return
        localNotice = null
        val pkg = selectedPackage
        val label = pkg?.let { activeLabel }
        val features = selectedFeatures
        val options = selectedOptions
        scope.launch {
            GameTurboController.startSession(
                context = context,
                packageName = pkg,
                gameLabel = label,
                features = features,
                options = options,
                launchGame = launch && pkg != null,
            )
        }
    }

    fun launchGameWithProfile(app: InstalledApp) {
        if (state.session.active) {
            localNotice = "Stop the current game session first."
            return
        }
        selectGame(app)
        val features = store.featureSelection(app.packageName)
        val options = store.sessionOptions(app.packageName)
        scope.launch {
            GameTurboController.startSession(
                context = context,
                packageName = app.packageName,
                gameLabel = app.label,
                features = features,
                options = options,
                launchGame = true,
            )
        }
    }

    fun openDndSettings() {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }.onFailure {
            localNotice = "Could not open notification access settings."
        }
    }

    fun openGamePanel() {
        localNotice = null
        if (!Settings.canDrawOverlays(context)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            )
            runCatching { context.startActivity(intent) }.onFailure {
                localNotice = "Could not open overlay permission settings."
            }
            return
        }
        GamePanelService.start(context, openPanel = true)
    }

    LaunchedEffect(Unit) {
        GameTurboController.initialize(context)
        GameTurboController.refreshAccess()
    }

    LaunchedEffect(Unit) {
        while (true) {
            GameTurboController.refreshMetrics(context)
            delay(1_000L)
        }
    }

    LaunchedEffect(state.session.active) {
        while (state.session.active) {
            nowMillis = System.currentTimeMillis()
            delay(1_000L)
        }
    }

    LaunchedEffect(Unit) {
        appsLoading = true
        val loaded = InstalledApps.listAsync(context)
        apps = loaded
        appsLoading = false
        if (loaded.isNotEmpty()) {
            val installed = loaded.map { it.packageName }.toSet()
            val cleanedPins = pinned.filter { it in installed }
            if (cleanedPins.size != pinned.size) {
                pinned = cleanedPins
                store.savePinnedGames(cleanedPins)
            }
            if (selectedPackage != null && selectedLabel == null) {
                selectedLabel = loaded.firstOrNull { it.packageName == selectedPackage }?.label
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val listener = Shizuku.OnRequestPermissionResultListener { requestCode, _ ->
            if (requestCode == ShizukuHelper.REQUEST_CODE) {
                scope.launch { GameTurboController.refreshAccess() }
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                dndAccess = hasDndAccess(context)
                scope.launch { GameTurboController.refreshAccess() }
            }
        }
        Shizuku.addRequestPermissionResultListener(listener)
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            Shizuku.removeRequestPermissionResultListener(listener)
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val pinnedApps = remember(pinned, apps) {
        pinned.mapNotNull { pkg -> apps.firstOrNull { it.packageName == pkg } }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            ScreenHeader(
                title = "Games",
                subtitle = "Game Turbo · temporary tweaks with automatic restore",
                trailing = {
                    StatusPill(
                        text = state.access.label,
                        color = when {
                            state.access.elevated -> Success
                            state.access.shizukuRunning -> Warning
                            else -> TextSecondary
                        },
                    )
                },
            )
        }

        item { SectionLabel("Elevated access") }
        item {
            GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = if (state.access.elevated) Success else Warning,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = when {
                                state.access.rootActive -> "Root shell active"
                                state.access.shizukuPermission -> "Shizuku shell active"
                                state.access.shizukuRunning -> "Shizuku permission needed"
                                state.access.rootAvailable && !state.access.rootEnabled -> "Root is disabled"
                                else -> "Shizuku not connected"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = when {
                                state.access.elevated -> "CPU, GPU, thermal and fan controls use Shizuku/root with read-back checks and a persisted revert snapshot."
                                state.access.shizukuRunning -> "Shizuku is running. Grant permission to enable privileged Game Turbo tweaks."
                                state.access.rootAvailable && !state.access.rootEnabled -> "Enable Root access in Settings → Root & Shizuku, or connect Shizuku."
                                else -> "Start Shizuku (wireless debugging or root) and grant permission for CPU/GPU/thermal tweaks. Game profiles, session cleanup and launching work without it."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.access.shizukuRunning && !state.access.shizukuPermission) {
                        PrimaryButton(
                            text = "Grant Shizuku",
                            modifier = Modifier.weight(1f),
                            enabled = !state.probing,
                            icon = Icons.Rounded.Shield,
                        ) {
                            localNotice = try {
                                ShizukuHelper.requestPermission()
                                null
                            } catch (error: Exception) {
                                error.message ?: "Could not request Shizuku permission."
                            }
                        }
                    }
                    SecondaryButton(
                        text = if (state.probing) "Checking…" else "Refresh access",
                        modifier = Modifier.weight(1f),
                        icon = Icons.Rounded.Refresh,
                        enabled = !state.probing,
                        onClick = {
                            scope.launch { GameTurboController.refreshAccess() }
                        },
                    )
                }
                if (state.restorePending) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Previous performance tweaks are still waiting to be restored. Grant access to finish restoring them.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Warning,
                        fontWeight = FontWeight.Medium,
                    )
                }
                localNotice?.let { notice ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = Danger,
                    )
                }
            }
        }

        item { SectionLabel("Device controls") }
        item {
            CapabilitiesCard(
                state = state,
                onProbe = { scope.launch { GameTurboController.probe() } },
                onThermalChange = { settings ->
                    GameTurboController.updateThermalSettings(context, settings)
                },
            )
        }

        item { SectionLabel("Game session") }
        item {
            GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val activePackage = selectedPackage
                    if (activePackage != null) {
                        GameAppIcon(context, activePackage, 40)
                    } else {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(GlassWhite.copy(alpha = 0.08f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SportsEsports,
                                contentDescription = null,
                                tint = CronosCyan,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (state.session.active) {
                                state.session.gameLabel ?: activeLabel
                            } else {
                                activeLabel
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = when {
                                state.session.active -> "Session running · ${formatDuration(PerfLogic.sessionDurationSeconds(state.session.startedAtMillis, nowMillis))}"
                                selectedPackage != null -> "Per-game profile: $selectedPackage"
                                else -> "Pick a game or start a quick boost session."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.session.active) Success else TextSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!state.session.active) {
                        Spacer(Modifier.width(8.dp))
                        GlassChip(
                            text = "Change",
                            onClick = {
                                pickerQuery = ""
                                showGamePicker = true
                            },
                        )
                    }
                }

                if (state.session.active) {
                    Spacer(Modifier.height(12.dp))
                    SessionMetrics(state)
                    Spacer(Modifier.height(8.dp))
                    val liveTemp = PerfLogic.displayTempC(state.currentTempC, state.metrics)
                    val limit = state.thermalCeilingC
                    val tempColor = when {
                        liveTemp != null && liveTemp >= limit -> Danger
                        liveTemp != null && liveTemp >= limit - 5 -> Warning
                        else -> Success
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        StatusPill(
                            text = "Watchdog ${limit} °C",
                            color = if (state.appliedFeatures.isEmpty() && state.restorePending.not()) TextSecondary else Success,
                        )
                        StatusPill(
                            text = liveTemp?.let { "Now ${fmtTemp(it)}" } ?: "Temp --",
                            color = tempColor,
                        )
                    }
                    state.session.sideEffects.forEach { effect ->
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "•  $effect",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                    state.session.issues.forEach { issue ->
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "•  $issue",
                            style = MaterialTheme.typography.bodySmall,
                            color = Warning,
                        )
                    }
                    localNotice?.let { notice ->
                        Spacer(Modifier.height(6.dp))
                        Text(text = notice, style = MaterialTheme.typography.bodySmall, color = Danger)
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton(
                            text = "Stop session",
                            modifier = Modifier.weight(1f),
                            icon = Icons.Rounded.Restore,
                            onClick = {
                                localNotice = null
                                scope.launch { GameTurboController.stopSession(context) }
                            },
                        )
                        if (state.session.packageName != null) {
                            SecondaryButton(
                                text = "Open game",
                                modifier = Modifier.weight(1f),
                                icon = Icons.Rounded.PlayArrow,
                                onClick = {
                                    val pkg = state.session.packageName ?: return@SecondaryButton
                                    scope.launch {
                                        localNotice = GameTurboController.launchGame(context, pkg)
                                    }
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton(
                        text = "Floating game panel",
                        modifier = Modifier.fillMaxWidth(),
                        icon = Icons.Rounded.SportsEsports,
                        onClick = { openGamePanel() },
                    )
                } else {
                    Spacer(Modifier.height(12.dp))
                    if (selectedPackage != null || selectedFeatures.isNotEmpty()) {
                        SessionMetrics(state)
                        Spacer(Modifier.height(10.dp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton(
                            text = if (selectedPackage != null) "Start session & launch" else "Start boost session",
                            modifier = Modifier.weight(1f),
                            icon = Icons.Rounded.PlayArrow,
                            enabled = !state.applying && !state.reverting,
                            onClick = { startSession(launch = selectedPackage != null) },
                        )
                        SecondaryButton(
                            text = "FPS HUD",
                            modifier = Modifier.weight(1f),
                            icon = Icons.Rounded.Speed,
                            onClick = onOpenFpsHud,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton(
                        text = "Floating game panel",
                        modifier = Modifier.fillMaxWidth(),
                        icon = Icons.Rounded.SportsEsports,
                        onClick = { openGamePanel() },
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Starting a session applies the selected tweaks, pauses background side effects, and restores everything on Stop, app exit or thermal limit.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                }

                Spacer(Modifier.height(10.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(GlassWhite.copy(alpha = 0.08f)))
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "DURING SESSION",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.1.sp,
                )
                SessionOption.entries.forEach { option ->
                    OptionToggleRow(
                        option = option,
                        checked = option in selectedOptions,
                        onChange = { toggleOption(option, it) },
                    )
                }
                if (SessionOption.Dnd in selectedOptions && !dndAccess) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Notification policy access is required to toggle Do Not Disturb.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Warning,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        GlassChip(text = "Grant", onClick = { openDndSettings() })
                    }
                }
                if (state.session.active) {
                    Text(
                        text = "Changes to session options apply to the next session.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }

        item {
            SectionLabel(
                text = "Performance tweaks",
                trailing = when {
                    state.applying -> "Applying…"
                    state.reverting -> "Restoring…"
                    state.appliedFeatures.isNotEmpty() || state.restorePending -> "${state.appliedFeatures.size} active"
                    else -> null
                },
            )
        }
        item {
            GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 2.dp)) {
                if (state.applying || state.reverting) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        color = CronosCyan,
                        trackColor = GlassWhite.copy(alpha = 0.08f),
                    )
                    Spacer(Modifier.height(4.dp))
                }
                TurboFeature.entries.forEachIndexed { index, feature ->
                    FeatureToggleRow(
                        feature = feature,
                        checked = feature in selectedFeatures,
                        state = state,
                        enabled = !state.applying && !state.reverting,
                        onChange = { toggleFeature(feature, it) },
                    )
                    if (index != TurboFeature.entries.lastIndex) {
                        Box(Modifier.fillMaxWidth().height(0.6.dp).background(GlassWhite.copy(alpha = 0.08f)))
                    }
                }
            }
        }

        item { SectionLabel("Actions") }
        item {
            GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton(
                        text = if (state.deepCleaning) "Cleaning…" else "Deep clean",
                        modifier = Modifier.weight(1f),
                        icon = Icons.Rounded.CleaningServices,
                        enabled = !state.deepCleaning && state.access.elevated,
                        onClick = { scope.launch { GameTurboController.deepClean(context) } },
                    )
                    SecondaryButton(
                        text = if (state.reverting) "Restoring…" else "Revert tweaks",
                        modifier = Modifier.weight(1f),
                        icon = Icons.Rounded.Restore,
                        enabled = !state.reverting && (state.appliedFeatures.isNotEmpty() || state.restorePending),
                        onClick = { scope.launch { GameTurboController.revertTweaks(context) } },
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Deep clean runs am kill-all and drops caches (cache drop requires root). Manual tweaks stay temporary: stopping the session, closing Cronos or reaching the thermal limit restores every changed node.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
                state.deepCleanResult?.let { result ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = result.summary(),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (result.killOk || result.dropOk) Success else Warning,
                        fontWeight = FontWeight.Medium,
                    )
                }
                state.message?.let { message ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                }
                localNotice?.let { notice ->
                    Spacer(Modifier.height(6.dp))
                    Text(text = notice, style = MaterialTheme.typography.bodySmall, color = Danger)
                }
            }
        }

        item {
            SectionLabel(
                text = "Game library",
                trailing = if (appsLoading) "Loading…" else "${pinnedApps.size} pinned",
            )
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (appsLoading) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Loading installed games…", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                } else if (pinnedApps.isEmpty()) {
                    Text(
                        text = "Pin your installed games for one-tap launch shortcuts and per-game profiles.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(pinnedApps, key = { it.packageName }) { app ->
                            PinnedGameCard(
                                context = context,
                                app = app,
                                selected = app.packageName == selectedPackage,
                                activeSession = state.session.active,
                                onSelect = { selectGame(app) },
                                onLaunch = { launchGameWithProfile(app) },
                            )
                        }
                    }
                }
                SecondaryButton(
                    text = if (pinnedApps.isEmpty()) "Find and pin games" else "Manage pinned games",
                    modifier = Modifier.fillMaxWidth(),
                    icon = Icons.Rounded.Add,
                    onClick = {
                        pickerQuery = ""
                        showGamePicker = true
                    },
                )
            }
        }

        state.summary?.let { summary ->
            item { SectionLabel("Last session") }
            item { SessionSummaryCard(summary) }
        }

        item {
            Text(
                text = "Shizuku permissions differ by kernel and device. Controls that are absent, read-only or rejected by the kernel are reported as unsupported or failed — Cronos never shows fake boosts.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary.copy(alpha = 0.85f),
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            )
        }
    }

    if (showGamePicker) {
        val pickerApps = remember(apps, pickerQuery) {
            val query = pickerQuery.trim()
            apps.filter { app ->
                !app.isSystem && (
                    query.isEmpty() ||
                        app.label.contains(query, ignoreCase = true) ||
                        app.packageName.contains(query, ignoreCase = true)
                    )
            }.sortedBy { it.label.lowercase(Locale.US) }
        }
        CronosBottomSheet(
            onDismissRequest = { showGamePicker = false },
            glow = CronosCyan,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Choose games",
                        style = MaterialTheme.typography.titleLarge,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Pin games and select the active profile.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                }
                GlassChip(text = "Done", onClick = { showGamePicker = false })
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = pickerQuery,
                onValueChange = { pickerQuery = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search installed apps", color = TextSecondary) },
                singleLine = true,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = TextSecondary,
                    )
                },
            )
            Spacer(Modifier.height(8.dp))
            if (appsLoading) {
                Box(
                    modifier = Modifier.fillMaxWidth().height(140.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp)
                }
            } else if (pickerApps.isEmpty()) {
                Text(
                    text = "No user apps match that search.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    modifier = Modifier.padding(vertical = 18.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 430.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(pickerApps, key = { it.packageName }) { app ->
                        PickerAppRow(
                            context = context,
                            app = app,
                            selected = app.packageName == selectedPackage,
                            pinned = app.packageName in pinned,
                            onSelect = {
                                if (!state.session.active) {
                                    selectGame(app)
                                    showGamePicker = false
                                } else {
                                    localNotice = "Stop the current game session before changing games."
                                }
                            },
                            onTogglePin = { togglePin(app.packageName) },
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun CapabilitiesCard(
    state: GameUiState,
    onProbe: () -> Unit,
    onThermalChange: (ThermalLimitSettings) -> Unit,
) {
    val inventory = state.inventory
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
        if (inventory == null) {
            Text(
                text = if (state.access.elevated) {
                    "Probe the device to discover writable CPU, GPU, thermal and fan controls."
                } else {
                    "Connect Shizuku or enable root, then probe the device. Without elevated access the Games tab still launches games, saves profiles and manages session side effects."
                },
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
            Spacer(Modifier.height(10.dp))
            SecondaryButton(
                text = if (state.probing) "Probing…" else "Probe controls",
                modifier = Modifier.fillMaxWidth(),
                icon = Icons.Rounded.Memory,
                enabled = state.access.elevated && !state.probing,
                onClick = onProbe,
            )
        } else {
            InventoryTiles(inventory, state.thermalCeilingC)
            Spacer(Modifier.height(10.dp))
            val printed = state.thermalSettings
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GlassChip(
                    text = ThermalLimitMode.Auto.label,
                    selected = printed.mode == ThermalLimitMode.Auto,
                    onClick = {
                        onThermalChange(printed.copy(mode = ThermalLimitMode.Auto))
                    },
                )
                GlassChip(
                    text = "Manual",
                    selected = printed.mode == ThermalLimitMode.Manual,
                    onClick = {
                        onThermalChange(printed.copy(mode = ThermalLimitMode.Manual))
                    },
                )
            }
            if (printed.mode == ThermalLimitMode.Manual) {
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Manual ceiling",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "${printed.manualCeilingC} °C",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Slider(
                    value = printed.manualCeilingC.toFloat().coerceIn(
                        PerfLogic.MIN_CEILING_C.toFloat(),
                        PerfLogic.MAX_CEILING_C.toFloat(),
                    ),
                    onValueChange = { value ->
                        onThermalChange(
                            printed.copy(
                                mode = ThermalLimitMode.Manual,
                                manualCeilingC = value.roundToInt().coerceIn(
                                    PerfLogic.MIN_CEILING_C,
                                    PerfLogic.MAX_CEILING_C,
                                ),
                            ),
                        )
                    },
                    valueRange = PerfLogic.MIN_CEILING_C.toFloat()..PerfLogic.MAX_CEILING_C.toFloat(),
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = buildString {
                    append("Watchdog ceiling: ${state.thermalCeilingC} °C")
                    val trips = inventory.thermalTripsC
                    if (trips.isNotEmpty()) {
                        append(" · device trip points: ${trips.joinToString(", ")} °C")
                    } else {
                        append(" · no trip points found, using ${PerfLogic.FALLBACK_CEILING_C} °C fallback")
                    }
                    append(". Tweaks revert automatically at or above this temperature.")
                },
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
            Spacer(Modifier.height(8.dp))
            SecondaryButton(
                text = if (state.probing) "Probing…" else "Re-probe controls",
                modifier = Modifier.fillMaxWidth(),
                icon = Icons.Rounded.Refresh,
                enabled = state.access.elevated && !state.probing,
                onClick = onProbe,
            )
        }
    }
}

@Composable
private fun InventoryTiles(inventory: PerfInventory, ceilingC: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile(
                label = "CPU cores",
                value = inventory.cpu.size.toString(),
                modifier = Modifier.weight(1f),
                icon = Icons.Rounded.Memory,
            )
            StatTile(
                label = "GPU nodes",
                value = inventory.gpuNodeCount.toString(),
                modifier = Modifier.weight(1f),
                icon = Icons.Rounded.Bolt,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile(
                label = "Thermal zones",
                value = inventory.thermalZones.size.toString(),
                modifier = Modifier.weight(1f),
                icon = Icons.Rounded.Thermostat,
            )
            StatTile(
                label = "Fan controls",
                value = inventory.fans.size.toString(),
                modifier = Modifier.weight(1f),
                icon = Icons.Rounded.Speed,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile(
                label = "Watchdog limit",
                value = "$ceilingC °C",
                modifier = Modifier.weight(1f),
                valueColor = Warning,
                icon = Icons.Rounded.Thermostat,
            )
            StatTile(
                label = "Sensor trips",
                value = if (inventory.thermalTripsC.isEmpty()) "Fallback" else "${inventory.thermalTripsC.size} points",
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun SessionMetrics(state: GameUiState) {
    val metrics: SensorReadings = state.metrics
    val liveTemp = PerfLogic.displayTempC(state.currentTempC, metrics)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile(
                label = "CPU load",
                value = fmtPercent(metrics.cpuPercent),
                modifier = Modifier.weight(1f),
            )
            StatTile(
                label = "GPU load",
                value = fmtPercent(metrics.gpuPercent),
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile(
                label = "Temperature",
                value = fmtTemp(liveTemp),
                modifier = Modifier.weight(1f),
                valueColor = if (liveTemp != null && liveTemp >= state.thermalCeilingC) Danger else TextPrimary,
            )
            StatTile(
                label = "Battery",
                value = fmtTemp(metrics.batteryTempC),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun FeatureToggleRow(
    feature: TurboFeature,
    checked: Boolean,
    state: GameUiState,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    val outcome = state.outcomes[feature]
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .bounceClick(enabled = enabled, pressedScale = 0.99f) { onChange(!checked) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = feature.label,
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = feature.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
            }
            Spacer(Modifier.width(10.dp))
            Switch(
                checked = checked,
                onCheckedChange = onChange,
                enabled = enabled,
            )
        }
        if (outcome != null || (!state.access.elevated && checked) || (feature.aggressive && checked)) {
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (outcome?.kind) {
                    FeatureOutcomeKind.Applied -> StatusPill("Applied", Success)
                    FeatureOutcomeKind.Unsupported -> StatusPill("Unsupported", Warning)
                    FeatureOutcomeKind.Failed -> StatusPill("Failed", Danger)
                    FeatureOutcomeKind.Reverted -> StatusPill("Restored", TextSecondary)
                    null -> if (!state.access.elevated && checked) {
                        StatusPill("Needs access", Warning)
                    }
                }
                val detail = outcome?.detail ?: when {
                    !state.access.elevated && checked -> "Grant Shizuku or root to apply this tweak."
                    feature.aggressive && checked -> "Temperature watchdog stays armed while this tweak is applied."
                    else -> null
                }
                if (!detail.isNullOrBlank()) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = when (outcome?.kind) {
                            FeatureOutcomeKind.Unsupported -> Warning
                            FeatureOutcomeKind.Failed -> Danger
                            else -> TextSecondary
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun OptionToggleRow(
    option: SessionOption,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .bounceClick(pressedScale = 0.99f) { onChange(!checked) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = option.label,
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = option.description,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
        }
        Spacer(Modifier.width(10.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun PinnedGameCard(
    context: Context,
    app: InstalledApp,
    selected: Boolean,
    activeSession: Boolean,
    onSelect: () -> Unit,
    onLaunch: () -> Unit,
) {
    GlassCard(
        modifier = Modifier.width(202.dp),
        glow = if (selected) CronosCyan else CronosBlue,
        contentPadding = PaddingValues(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GameAppIcon(context, app.packageName, 38)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = app.label,
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (selected) "Profile selected" else "Tap to select",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) CronosCyan else TextSecondary,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.height(9.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlassChip(
                text = if (selected) "Selected" else "Select",
                selected = selected,
                modifier = Modifier.weight(1f),
                onClick = if (activeSession) null else onSelect,
            )
            GlassChip(
                text = "Launch",
                selected = false,
                modifier = Modifier.weight(1f),
                onClick = if (activeSession) null else onLaunch,
            )
        }
    }
}

@Composable
private fun PickerAppRow(
    context: Context,
    app: InstalledApp,
    selected: Boolean,
    pinned: Boolean,
    onSelect: () -> Unit,
    onTogglePin: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) CronosBlue.copy(alpha = 0.16f) else Color.Transparent)
            .bounceClick(pressedScale = 0.98f, onClick = onSelect)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GameAppIcon(context, app.packageName, 38)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = app.label,
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (selected) "${app.packageName} · selected" else app.packageName,
                style = MaterialTheme.typography.bodySmall,
                color = if (selected) CronosCyan else TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        GlassChip(
            text = if (pinned) "Pinned" else "Pin",
            selected = pinned,
            onClick = onTogglePin,
        )
    }
}

@Composable
private fun SessionSummaryCard(summary: GameSummary) {
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        glow = if (summary.watchdogTriggered) Warning else CronosBlue,
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = summary.gameLabel ?: "Boost session",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "Duration ${formatDuration(summary.durationSeconds)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
            }
            if (summary.watchdogTriggered) {
                StatusPill("Thermal auto-revert", Warning)
            } else {
                StatusPill("Restored", Success)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile(
                label = "Max temp",
                value = fmtTemp(summary.maxTempC),
                modifier = Modifier.weight(1f),
                valueColor = if (summary.maxTempC != null && summary.maxTempC >= summary.thermalCeilingC) Warning else TextPrimary,
            )
            StatTile(
                label = "Ceiling",
                value = "${summary.thermalCeilingC} °C",
                modifier = Modifier.weight(1f),
            )
        }
        if (summary.appliedFeatures.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Tweaks: ${summary.appliedFeatures.joinToString(" · ") { it.label }}",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
        }
        summary.deepCleanSummary?.let { clean ->
            Spacer(Modifier.height(4.dp))
            Text(text = "Deep clean: $clean", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
        if (summary.sideEffects.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            summary.sideEffects.forEach { effect ->
                Text(
                    text = "•  $effect",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
            }
        }
        if (summary.failures.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            summary.failures.forEach { failure ->
                Text(
                    text = "•  $failure",
                    style = MaterialTheme.typography.bodySmall,
                    color = Warning,
                )
            }
        }
    }
}

@Composable
private fun GameAppIcon(context: Context, packageName: String, sizeDp: Int) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, packageName) {
        value = withContext(Dispatchers.IO) {
            InstalledApps.icon(context, packageName, 112)?.asImageBitmap()
        }
    }
    val shape = RoundedCornerShape(12.dp)
    val image = bitmap
    if (image != null) {
        Image(
            bitmap = image,
            contentDescription = null,
            modifier = Modifier.size(sizeDp.dp).clip(shape),
        )
    } else {
        Box(
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(shape)
                .background(GlassWhite.copy(alpha = 0.08f))
                .border(0.8.dp, GlassWhite.copy(alpha = 0.12f), shape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.SportsEsports,
                contentDescription = null,
                tint = CronosCyan,
                modifier = Modifier.size((sizeDp * 0.55f).dp),
            )
        }
    }
}

private fun hasDndAccess(context: Context): Boolean = runCatching {
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
    manager?.isNotificationPolicyAccessGranted == true
}.getOrDefault(false)

private fun fmtPercent(value: Float?): String =
    if (value == null || value.isNaN()) "--" else String.format(Locale.US, "%.0f%%", value)

private fun fmtTemp(value: Float?): String =
    if (value == null || value.isNaN()) "--" else String.format(Locale.US, "%.1f °C", value)

private fun formatDuration(seconds: Long): String {
    val total = seconds.coerceAtLeast(0L)
    val hours = total / 3600L
    val minutes = (total % 3600L) / 60L
    val secs = total % 60L
    return when {
        hours > 0L -> String.format(Locale.US, "%dh %02dm", hours, minutes)
        minutes > 0L -> String.format(Locale.US, "%dm %02ds", minutes, secs)
        else -> "${secs}s"
    }
}
