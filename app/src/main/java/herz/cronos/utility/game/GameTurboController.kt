package herz.cronos.utility.game

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import herz.cronos.utility.data.AppPrefs
import herz.cronos.utility.data.PrivilegedFileAccess
import herz.cronos.utility.download.CronosDownloadManager
import herz.cronos.utility.download.DownloadStatus
import herz.cronos.utility.fps.FpsMetricsReader
import herz.cronos.utility.lan.LanServerService
import herz.cronos.utility.lan.LanShare
import herz.cronos.utility.service.WarpVpnService
import herz.cronos.utility.vpn.WarpVpnManager
import herz.cronos.utility.vpn.WarpVpnStatus
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Game Turbo engine: probes sysfs performance controls, applies temporary tweaks through
 * Shizuku/root, persists revert data, watches temperature and restores everything on exit.
 */
object GameTurboController {
    private const val WATCHDOG_INTERVAL_MS = 2_500L
    private const val PROBE_TIMEOUT_MS = 20_000L
    private const val WRITE_TIMEOUT_MS = 20_000L
    private const val DEEP_CLEAN_TIMEOUT_MS = 25_000L
    private const val TEMP_TIMEOUT_MS = 8_000L
    private const val BATTERY_TEMP_PATHS = "/sys/class/power_supply/battery/temp"

    private val _state = MutableStateFlow(GameUiState())
    val state: StateFlow<GameUiState> = _state

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val operationMutex = Mutex()
    private val initLock = Any()
    private val snapshotLock = Any()

    @Volatile
    private var appContext: Context? = null
    @Volatile
    private var initialized = false
    @Volatile
    private var safetyInstalled = false

    private var store: GameStore? = null
    private var snapshotFile: File? = null
    private var snapshot = RevertSnapshot()
    private var metricsReader: FpsMetricsReader? = null
    private var watchdogJob: Job? = null
    private var previousDndFilter: Int? = null
    private var dndChangedBySession = false
    private var sessionDeepCleanSummary: String? = null
    private var pausedDownloadIds: List<String> = emptyList()
    private var lanRestartAfterSession = false

    fun initialize(context: Context) {
        if (initialized) return
        synchronized(initLock) {
            if (initialized) return
            val ctx = context.applicationContext
            appContext = ctx
            val gameStore = GameStore(ctx)
            store = gameStore
            snapshotFile = File(ctx.filesDir, PerfLogic.SNAPSHOT_FILE_NAME)
            metricsReader = FpsMetricsReader(ctx)
            val thermal = gameStore.thermalSettings()
            _state.update {
                it.copy(
                    thermalSettings = thermal,
                    thermalCeilingC = PerfLogic.ceilingFor(thermal, emptyList()),
                )
            }
            loadSnapshotFromDisk()
            installSafetyNets(ctx)
            runCatching { restorePendingDndIfNeeded(ctx) }
            initialized = true
        }
        if (hasDirtyNodes()) {
            scope.launch {
                runCatching { refreshAccessInternal(probeIfAvailable = false) }
            }
        }
    }

    fun updateThermalSettings(context: Context, settings: ThermalLimitSettings) {
        initialize(context)
        val normalized = settings.copy(
            manualCeilingC = settings.manualCeilingC.coerceIn(PerfLogic.MIN_CEILING_C, PerfLogic.MAX_CEILING_C),
        )
        store?.saveThermalSettings(normalized)
        _state.update { current ->
            val trips = current.inventory?.thermalTripsC.orEmpty()
            current.copy(
                thermalSettings = normalized,
                thermalCeilingC = PerfLogic.ceilingFor(normalized, trips),
            )
        }
    }

    suspend fun refreshAccess(force: Boolean = true) {
        if (!initialized) return
        operationMutex.withLock {
            refreshAccessInternal(probeIfAvailable = true)
        }
    }

    suspend fun probe() {
        if (!initialized) return
        operationMutex.withLock {
            probeInventoryInternal()
        }
    }

    suspend fun refreshMetrics(context: Context) {
        initialize(context)
        val reader = metricsReader ?: FpsMetricsReader(context.applicationContext).also { metricsReader = it }
        val sample = withContext(Dispatchers.IO) { runCatching { reader.sample() }.getOrNull() } ?: return
        _state.update { current ->
            val sampleTemp = listOfNotNull(sample.cpuTempC, sample.batteryTempC).maxOrNull()
            val shownTemp = listOfNotNull(current.currentTempC, sampleTemp).maxOrNull()
            val nextMax = if (current.session.active) {
                listOfNotNull(current.maxSessionTempC, sampleTemp).maxOrNull()
            } else {
                current.maxSessionTempC
            }
            current.copy(
                metrics = sample,
                currentTempC = shownTemp,
                maxSessionTempC = nextMax,
            )
        }
    }

    suspend fun applyTweaks(context: Context, features: Set<TurboFeature>) {
        initialize(context)
        operationMutex.withLock {
            applyFeaturesInternal(features, announce = true)
        }
    }

    suspend fun revertTweaks(context: Context, reason: String = "Performance tweaks reverted.") {
        initialize(context)
        operationMutex.withLock {
            if (!hasDirtyNodes() && _state.value.appliedFeatures.isEmpty()) {
                _state.update { it.copy(message = "No performance tweaks are active.") }
                return@withLock
            }
            if (!hasElevatedAccess()) {
                _state.update { it.copy(message = "Grant Shizuku or root access to restore performance tweaks.") }
                return@withLock
            }
            revertSnapshotInternal(reason = reason, announce = true)
        }
    }

    suspend fun deepClean(context: Context) {
        initialize(context)
        operationMutex.withLock {
            performDeepCleanInternal()
        }
    }

    suspend fun startSession(
        context: Context,
        packageName: String?,
        gameLabel: String?,
        features: Set<TurboFeature>,
        options: Set<SessionOption>,
        launchGame: Boolean = true,
    ) {
        initialize(context)
        val ctx = context.applicationContext
        operationMutex.withLock {
            if (_state.value.session.active) {
                _state.update { it.copy(message = "Stop the current game session first.") }
                return@withLock
            }
            sessionDeepCleanSummary = null
            _state.update {
                it.copy(
                    summary = null,
                    maxSessionTempC = null,
                    currentTempC = null,
                    message = null,
                    deepCleanResult = null,
                )
            }

            val issues = ArrayList<String>()
            if (SessionOption.DeepCleanOnStart in options) {
                val cleaned = performDeepCleanInternal()
                if (cleaned != null) {
                    sessionDeepCleanSummary = cleaned.summary()
                } else {
                    issues.add("Deep clean needs Shizuku or root access.")
                }
            }

            applyFeaturesInternal(features, announce = false)
            if (features.isNotEmpty() && _state.value.appliedFeatures.isEmpty()) {
                _state.value.message?.takeIf { it.isNotBlank() }?.let { issues.add(it) }
            }

            val effects = ArrayList<String>()
            if (SessionOption.PauseDownloads in options) {
                val activeIds = CronosDownloadManager.state.value.activeTasks.map { it.id }
                if (activeIds.isNotEmpty()) {
                    runCatching { CronosDownloadManager.pauseAll() }
                    pausedDownloadIds = activeIds
                    effects.add("Paused ${activeIds.size} download(s)")
                }
            }
            if (SessionOption.StopLan in options && LanShare.status.value.running) {
                withContext(Dispatchers.Main.immediate) {
                    runCatching { LanServerService.stop(ctx) }
                }
                lanRestartAfterSession = true
                effects.add("Stopped LAN sharing")
            }
            if (SessionOption.DisconnectVpn in options) {
                val vpnStatus = WarpVpnManager.state.value.status
                if (vpnStatus != WarpVpnStatus.Disconnected) {
                    withContext(Dispatchers.Main.immediate) {
                        runCatching { WarpVpnService.disconnect(ctx) }
                    }
                    effects.add("VPN disconnect requested")
                }
            }
            if (SessionOption.Dnd in options) {
                withContext(Dispatchers.Main.immediate) {
                    applyDnd(ctx, effects, issues)
                }
            }

            val now = System.currentTimeMillis()
            var sessionState = GameSessionState(
                active = true,
                packageName = packageName,
                gameLabel = gameLabel?.takeIf { it.isNotBlank() } ?: packageName?.let { it } ?: "Quick boost session",
                startedAtMillis = now,
                sideEffects = effects,
                issues = issues.toList(),
            )
            if (launchGame && packageName != null) {
                val launchError = launchGamePackage(ctx, packageName)
                if (launchError != null) {
                    sessionState = sessionState.copy(issues = sessionState.issues + launchError)
                }
            }
            _state.update { current ->
                current.copy(
                    session = sessionState,
                    message = when {
                        sessionState.issues.isNotEmpty() -> sessionState.issues.joinToString(" · ")
                        features.isNotEmpty() && current.appliedFeatures.isNotEmpty() -> "Game session started with ${current.appliedFeatures.size} tweak(s) active."
                        else -> "Game session started."
                    },
                )
            }
            ensureWatchdog()
            if (runCatching { Settings.canDrawOverlays(ctx) }.getOrDefault(false)) {
                GamePanelService.start(ctx, openPanel = false)
            }
        }
    }

    suspend fun stopSession(context: Context, reason: String = "Game session ended.") {
        initialize(context)
        val ctx = context.applicationContext
        operationMutex.withLock {
            if (!_state.value.session.active) {
                _state.update { it.copy(message = "No game session is running.") }
                return@withLock
            }
            stopSessionInternal(ctx, reason = reason, watchdogTriggered = false)
        }
    }

    suspend fun launchGame(context: Context, packageName: String): String? {
        initialize(context)
        return launchGamePackage(context.applicationContext, packageName)
    }

    private suspend fun refreshAccessInternal(probeIfAvailable: Boolean) {
        val status = runCatching { PrivilegedFileAccess.detect(forceRefresh = true) }.getOrNull()
        val access = if (status == null) {
            GameAccessState()
        } else {
            GameAccessState(
                rootAvailable = status.rootAvailable,
                rootEnabled = AppPrefs.rootAccessEnabled,
                shizukuRunning = status.shizukuRunning,
                shizukuPermission = status.shizukuPermission,
            )
        }
        _state.update { it.copy(access = access) }
        val ctx = appContext
        if (ctx != null && !_state.value.session.active) {
            withContext(Dispatchers.Main.immediate) {
                runCatching { restorePendingDndIfNeeded(ctx) }
            }
        }
        if (!access.elevated) return
        if (hasDirtyNodes()) {
            revertSnapshotInternal(reason = "Restored previous performance tweaks on launch.", announce = true)
        }
        if (probeIfAvailable && _state.value.inventory == null) {
            probeInventoryInternal(silent = true)
        }
    }

    private suspend fun probeInventoryInternal(silent: Boolean = false): Result<PerfInventory> {
        if (!hasElevatedAccess()) {
            if (!silent) {
                _state.update { it.copy(message = "Grant Shizuku or root access to inspect performance controls.") }
            }
            return Result.failure(IllegalStateException("Grant Shizuku or root access."))
        }
        _state.update { it.copy(probing = true) }
        val result = runCatching {
            withContext(Dispatchers.IO) {
                PrivilegedFileAccess.runElevatedShell(PerfLogic.probeScript(), PROBE_TIMEOUT_MS).getOrThrow()
            }
        }
        _state.update { it.copy(probing = false) }
        return result.fold(
            onSuccess = { output ->
                val inventory = PerfLogic.parseInventory(output)
                _state.update { current ->
                    val ceiling = PerfLogic.ceilingFor(current.thermalSettings, inventory.thermalTripsC)
                    current.copy(
                        inventory = inventory,
                        thermalCeilingC = ceiling,
                        message = if (!silent) {
                            buildString {
                                append("Found ${inventory.cpu.size} CPU core(s)")
                                append(", ${inventory.gpuNodeCount} GPU node(s)")
                                append(", ${inventory.thermalZones.size} thermal zone(s)")
                                append(", ${inventory.fans.size} fan control(s).")
                            }
                        } else {
                            current.message
                        },
                    )
                }
                Result.success(inventory)
            },
            onFailure = { error ->
                val message = error.message ?: "Could not inspect device performance controls."
                _state.update { it.copy(message = message) }
                Result.failure(IllegalStateException(message, error))
            },
        )
    }

    private suspend fun applyFeaturesInternal(features: Set<TurboFeature>, announce: Boolean): Boolean {
        if (features.isEmpty()) {
            if (hasDirtyNodes() || _state.value.appliedFeatures.isNotEmpty()) {
                if (!hasElevatedAccess()) {
                    _state.update { it.copy(message = "Grant Shizuku or root access to restore performance tweaks.") }
                    return false
                }
                val restored = revertSnapshotInternal(reason = "Performance tweaks turned off.", announce = announce)
                if (restored) {
                    _state.update { it.copy(appliedFeatures = emptySet(), outcomes = emptyMap()) }
                }
                return restored
            }
            _state.update {
                it.copy(
                    appliedFeatures = emptySet(),
                    outcomes = emptyMap(),
                    message = if (announce) "Performance tweaks are off." else it.message,
                )
            }
            return true
        }

        if (!hasElevatedAccess()) {
            val outcomes = features.associateWith {
                FeatureOutcome(FeatureOutcomeKind.Failed, "Grant Shizuku or root access.")
            }
            _state.update {
                it.copy(
                    appliedFeatures = emptySet(),
                    outcomes = outcomes,
                    message = "Grant Shizuku or root access to apply performance tweaks.",
                )
            }
            return false
        }

        _state.update { it.copy(applying = true) }
        try {
            if (hasDirtyNodes()) {
                val restoredBefore = revertSnapshotInternal(reason = null, announce = false)
                if (!restoredBefore) {
                    _state.update {
                        it.copy(
                            applying = false,
                            message = "Could not restore previous tweaks before applying a new profile.",
                        )
                    }
                    return false
                }
            }

            val inventoryResult = probeInventoryInternal(silent = true)
            if (inventoryResult.isFailure) {
                val error = inventoryResult.exceptionOrNull()?.message ?: "Could not inspect performance controls."
                val outcomes = features.associateWith { FeatureOutcome(FeatureOutcomeKind.Failed, error) }
                _state.update {
                    it.copy(
                        applying = false,
                        appliedFeatures = emptySet(),
                        outcomes = outcomes,
                        message = error,
                    )
                }
                return false
            }
            val inventory = inventoryResult.getOrThrow()
            val plans = features.sortedBy { it.ordinal }.map { PerfLogic.plan(inventory, it) }

            val writes = LinkedHashMap<String, String>()
            val originals = LinkedHashMap<String, String>()
            for (plan in plans) {
                if (!plan.supported) continue
                for ((path, value) in plan.writes) {
                    if (!writes.containsKey(path)) {
                        writes[path] = value
                        plan.originals[path]?.let { originals[path] = it }
                    }
                }
            }

            if (writes.isEmpty()) {
                val outcomes = LinkedHashMap<TurboFeature, FeatureOutcome>()
                for (plan in plans) {
                    outcomes[plan.feature] = if (!plan.supported) {
                        FeatureOutcome(FeatureOutcomeKind.Unsupported, plan.reason)
                    } else {
                        FeatureOutcome(
                            FeatureOutcomeKind.Applied,
                            plan.note ?: "Already at target; no changes were needed.",
                        )
                    }
                }
                val applied = features.filter { outcomes[it]?.kind == FeatureOutcomeKind.Applied }.toSet()
                _state.update { current ->
                    current.copy(
                        applying = false,
                        appliedFeatures = applied,
                        outcomes = outcomes,
                        restorePending = false,
                        message = if (applied.isEmpty()) {
                            "No selected tweaks are supported with the current access."
                        } else if (announce) {
                            "Selected tweaks are already at their target values."
                        } else {
                            current.message
                        },
                    )
                }
                ensureWatchdog()
                return true
            }

            if (originals.size != writes.size) {
                val outcomes = features.associateWith {
                    FeatureOutcome(FeatureOutcomeKind.Failed, "Could not read current values; nothing was changed.")
                }
                _state.update {
                    it.copy(
                        applying = false,
                        appliedFeatures = emptySet(),
                        outcomes = outcomes,
                        message = "Could not read current control values; no changes were made.",
                    )
                }
                return false
            }

            val pendingSnapshot = RevertSnapshot(dirty = true, nodes = LinkedHashMap(originals))
            if (!writeSnapshotToDisk(pendingSnapshot)) {
                val outcomes = features.associateWith {
                    FeatureOutcome(FeatureOutcomeKind.Failed, "Could not save the revert snapshot; nothing was changed.")
                }
                _state.update {
                    it.copy(
                        applying = false,
                        appliedFeatures = emptySet(),
                        outcomes = outcomes,
                        message = "Could not save the revert snapshot; no changes were made.",
                    )
                }
                return false
            }
            setSnapshot(pendingSnapshot)
            _state.update { it.copy(restorePending = true) }

            val writeResult = runCatching {
                withContext(Dispatchers.IO) {
                    PrivilegedFileAccess.runElevatedShell(PerfLogic.writeVerifyScript(writes), WRITE_TIMEOUT_MS).getOrThrow()
                }
            }
            if (writeResult.isFailure) {
                val error = writeResult.exceptionOrNull()?.message ?: "Elevated write failed."
                val restored = revertSnapshotInternal(reason = null, announce = false)
                val detail = if (restored) {
                    "$error Changed controls were restored."
                } else {
                    "$error Revert is still pending."
                }
                val outcomes = features.associateWith { FeatureOutcome(FeatureOutcomeKind.Failed, detail) }
                _state.update {
                    it.copy(
                        applying = false,
                        appliedFeatures = emptySet(),
                        outcomes = outcomes,
                        message = detail,
                    )
                }
                return false
            }

            val output = writeResult.getOrThrow()
            val nodeResults = PerfLogic.evaluateWrites(writes, output)
            val outcomes = LinkedHashMap<TurboFeature, FeatureOutcome>()
            val remainingPaths = HashSet<String>()
            val changedPathsByFeature = HashMap<TurboFeature, List<String>>()

            for (plan in plans) {
                if (!plan.supported) {
                    outcomes[plan.feature] = FeatureOutcome(FeatureOutcomeKind.Unsupported, plan.reason)
                    continue
                }
                val pathResults = plan.writes.keys.mapNotNull { nodeResults[it] }
                val failed = pathResults.filter { !it.success }
                if (failed.isEmpty()) {
                    outcomes[plan.feature] = FeatureOutcome(
                        FeatureOutcomeKind.Applied,
                        plan.note ?: if (plan.writes.isEmpty()) {
                            "Already at target; no changes were needed."
                        } else {
                            "Applied ${plan.writes.size} control(s)."
                        },
                    )
                    remainingPaths.addAll(plan.writes.keys)
                } else {
                    outcomes[plan.feature] = FeatureOutcome(
                        FeatureOutcomeKind.Failed,
                        "${failed.size} of ${plan.writes.size} control write(s) did not stick.",
                    )
                    val changed = plan.writes.keys.filter { path ->
                        val result = nodeResults[path]
                        result != null && (result.success || result.actual != null)
                    }
                    changedPathsByFeature[plan.feature] = changed
                    remainingPaths.addAll(changed)
                }
            }

            val revertFailedWrites = LinkedHashMap<String, String>()
            for (plan in plans) {
                if (outcomes[plan.feature]?.kind != FeatureOutcomeKind.Failed) continue
                val failed = changedPathsByFeature[plan.feature].orEmpty()
                for (path in failed) {
                    originals[path]?.let { revertFailedWrites[path] = it }
                }
            }
            if (revertFailedWrites.isNotEmpty()) {
                val revertResult = runCatching {
                    withContext(Dispatchers.IO) {
                        PrivilegedFileAccess.runElevatedShell(
                            PerfLogic.writeVerifyScript(revertFailedWrites),
                            WRITE_TIMEOUT_MS,
                        ).getOrThrow()
                    }
                }
                if (revertResult.isSuccess) {
                    val revertEval = PerfLogic.evaluateWrites(revertFailedWrites, revertResult.getOrThrow())
                    val restoredPaths = revertEval.values.filter { it.success }.map { it.path }.toSet()
                    remainingPaths.removeAll(restoredPaths)
                    for (plan in plans) {
                        val outcome = outcomes[plan.feature] ?: continue
                        if (outcome.kind != FeatureOutcomeKind.Failed) continue
                        val changed = changedPathsByFeature[plan.feature].orEmpty()
                        if (changed.isEmpty()) continue
                        val allRestored = changed.all { it in restoredPaths }
                        val detail = outcome.detail.orEmpty() + if (allRestored) {
                            " Changed controls were restored."
                        } else {
                            " Some controls could not be restored; revert will retry."
                        }
                        outcomes[plan.feature] = outcome.copy(detail = detail.trim())
                    }
                } else {
                    for (plan in plans) {
                        val outcome = outcomes[plan.feature] ?: continue
                        if (outcome.kind != FeatureOutcomeKind.Failed) continue
                        if (changedPathsByFeature[plan.feature].isNullOrEmpty()) continue
                        outcomes[plan.feature] = outcome.copy(
                            detail = outcome.detail.orEmpty() + " Revert could not run; retry from Revert tweaks.",
                        )
                    }
                }
            }

            val finalSnapshot = RevertSnapshot(
                dirty = remainingPaths.isNotEmpty(),
                nodes = LinkedHashMap(
                    originals.filterKeys { it in remainingPaths },
                ),
            )
            setSnapshot(finalSnapshot)
            writeSnapshotToDisk(finalSnapshot)

            val appliedSet = features.filter { outcomes[it]?.kind == FeatureOutcomeKind.Applied }.toSet()
            val failedCount = outcomes.values.count { it.kind == FeatureOutcomeKind.Failed }
            val unsupportedCount = outcomes.values.count { it.kind == FeatureOutcomeKind.Unsupported }
            val message = buildString {
                when {
                    appliedSet.isNotEmpty() -> append("${appliedSet.size} tweak(s) active")
                    else -> append("No tweaks are active")
                }
                if (failedCount > 0) append(" · $failedCount failed")
                if (unsupportedCount > 0) append(" · $unsupportedCount unsupported")
                if (remainingPaths.isNotEmpty()) append(" · revert armed")
                append('.')
            }
            _state.update {
                it.copy(
                    applying = false,
                    appliedFeatures = appliedSet,
                    outcomes = outcomes,
                    restorePending = remainingPaths.isNotEmpty(),
                    message = message,
                )
            }
            ensureWatchdog()
            return failedCount == 0
        } catch (error: Exception) {
            _state.update { it.copy(applying = false, message = error.message ?: "Could not apply performance tweaks.") }
            return false
        }
    }

    private suspend fun revertSnapshotInternal(reason: String?, announce: Boolean): Boolean {
        if (!hasDirtyNodes()) {
            setSnapshot(RevertSnapshot())
            _state.update {
                it.copy(
                    appliedFeatures = emptySet(),
                    restorePending = false,
                    outcomes = it.outcomes.mapValues { (_, outcome) ->
                        if (outcome.kind == FeatureOutcomeKind.Applied) {
                            FeatureOutcome(FeatureOutcomeKind.Reverted, "Restored to original value.")
                        } else {
                            outcome
                        }
                    },
                )
            }
            if (announce && reason != null) _state.update { it.copy(message = reason) }
            return true
        }
        if (!hasElevatedAccess()) {
            _state.update {
                it.copy(
                    message = "Grant Shizuku or root access to restore performance tweaks.",
                    restorePending = true,
                )
            }
            return false
        }

        val current = currentSnapshot()
        _state.update { it.copy(reverting = true) }
        val result = runCatching {
            withContext(Dispatchers.IO) {
                PrivilegedFileAccess.runElevatedShell(PerfLogic.writeVerifyScript(current.nodes), WRITE_TIMEOUT_MS).getOrThrow()
            }
        }
        val remaining = LinkedHashMap(current.nodes)
        var errorDetail: String? = null
        if (result.isSuccess) {
            val evaluations = PerfLogic.evaluateWrites(current.nodes, result.getOrThrow())
            for ((path, nodeResult) in evaluations) {
                if (nodeResult.success) remaining.remove(path)
            }
            if (remaining.isNotEmpty()) {
                errorDetail = "Could not restore ${remaining.size} performance node(s); kept for retry."
            }
        } else {
            errorDetail = result.exceptionOrNull()?.message ?: "Restore failed."
        }
        val next = RevertSnapshot(dirty = remaining.isNotEmpty(), nodes = remaining)
        setSnapshot(next)
        writeSnapshotToDisk(next)
        val allRestored = remaining.isEmpty()
        _state.update { previous ->
            val nextOutcomes = if (allRestored) {
                previous.outcomes.mapValues { (_, outcome) ->
                    if (outcome.kind == FeatureOutcomeKind.Applied) {
                        FeatureOutcome(FeatureOutcomeKind.Reverted, "Restored to original value.")
                    } else {
                        outcome
                    }
                }
            } else {
                previous.outcomes
            }
            previous.copy(
                reverting = false,
                appliedFeatures = if (allRestored) emptySet() else previous.appliedFeatures,
                restorePending = !allRestored,
                outcomes = nextOutcomes,
                message = when {
                    allRestored && (announce || reason != null) -> reason ?: "Performance tweaks reverted."
                    !allRestored -> errorDetail ?: "Some performance tweaks could not be restored."
                    else -> previous.message
                },
            )
        }
        return allRestored
    }

    private suspend fun performDeepCleanInternal(): DeepCleanResult? {
        if (!hasElevatedAccess()) {
            _state.update { it.copy(message = "Grant Shizuku or root access to run Deep clean.") }
            return null
        }
        _state.update { it.copy(deepCleaning = true) }
        val result = runCatching {
            withContext(Dispatchers.IO) {
                PrivilegedFileAccess.runElevatedShell(PerfLogic.deepCleanScript(), DEEP_CLEAN_TIMEOUT_MS).getOrThrow()
            }
        }
        _state.update { it.copy(deepCleaning = false) }
        return result.fold(
            onSuccess = { output ->
                val parsed = PerfLogic.parseDeepClean(output)
                _state.update { it.copy(deepCleanResult = parsed) }
                parsed
            },
            onFailure = { error ->
                _state.update { it.copy(message = error.message ?: "Deep clean failed.") }
                null
            },
        )
    }

    private suspend fun stopSessionInternal(ctx: Context, reason: String, watchdogTriggered: Boolean) {
        val current = _state.value
        val session = current.session
        val appliedBefore = current.appliedFeatures.toList()
        val outcomesBefore = current.outcomes
        val restoredEffects = ArrayList<String>()
        val sideEffectIssues = ArrayList<String>()
        if (session.active) {
            restoreSessionSideEffects(ctx, restoredEffects, sideEffectIssues)
        }
        val restored = if (hasDirtyNodes()) {
            revertSnapshotInternal(reason = null, announce = false)
        } else {
            true
        }
        val failures = ArrayList<String>()
        outcomesBefore.forEach { (feature, outcome) ->
            if (outcome.kind == FeatureOutcomeKind.Failed || outcome.kind == FeatureOutcomeKind.Unsupported) {
                failures.add("${feature.label}: ${outcome.detail ?: outcome.kind.name.lowercase(Locale.US)}")
            }
        }
        session.issues.forEach { if (it.isNotBlank() && it !in failures) failures.add(it) }
        sideEffectIssues.forEach { if (it.isNotBlank() && it !in failures) failures.add(it) }
        if (!restored) failures.add("Some performance tweaks could not be restored yet.")
        val ended = System.currentTimeMillis()
        val summary = GameSummary(
            gameLabel = session.gameLabel ?: "Boost session",
            packageName = session.packageName,
            durationSeconds = PerfLogic.sessionDurationSeconds(session.startedAtMillis, ended),
            appliedFeatures = appliedBefore,
            failures = failures,
            maxTempC = _state.value.maxSessionTempC,
            deepCleanSummary = sessionDeepCleanSummary,
            sideEffects = session.sideEffects + restoredEffects,
            watchdogTriggered = watchdogTriggered,
            thermalCeilingC = current.thermalCeilingC,
            endedAtMillis = ended,
        )
        sessionDeepCleanSummary = null
        _state.update { previous ->
            previous.copy(
                session = GameSessionState(),
                appliedFeatures = if (restored) emptySet() else previous.appliedFeatures,
                summary = summary,
                currentTempC = null,
                restorePending = !restored,
                message = when {
                    watchdogTriggered -> reason
                    !restored -> "Session ended, but some performance tweaks could not be restored yet."
                    else -> reason
                },
            )
        }
    }

    private fun applyDnd(ctx: Context, effects: MutableList<String>, issues: MutableList<String>) {
        val manager = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (manager == null) {
            issues.add("Do Not Disturb is not available on this device.")
            return
        }
        if (!manager.isNotificationPolicyAccessGranted) {
            issues.add("Notification policy access is needed for Do Not Disturb.")
            return
        }
        val current = manager.currentInterruptionFilter
        if (current == NotificationManager.INTERRUPTION_FILTER_PRIORITY) {
            effects.add("Do Not Disturb was already in Priority mode")
            return
        }
        val changed = runCatching {
            manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        }.isSuccess && manager.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_PRIORITY
        if (changed) {
            previousDndFilter = current
            dndChangedBySession = true
            store?.savePendingDndFilter(current)
            effects.add("Do Not Disturb set to Priority")
        } else {
            issues.add("Could not change the Do Not Disturb filter.")
        }
    }

    /** Restores the interruption filter saved by this session or by a previous crashed session. */
    private fun restoreDnd(ctx: Context): Boolean {
        val previous = previousDndFilter ?: store?.pendingDndFilter() ?: return false
        val manager = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val ok = manager != null &&
            manager.isNotificationPolicyAccessGranted &&
            runCatching { manager.setInterruptionFilter(previous) }.isSuccess &&
            manager.currentInterruptionFilter == previous
        if (ok) {
            dndChangedBySession = false
            previousDndFilter = null
            store?.savePendingDndFilter(null)
        }
        return ok
    }

    private fun restorePendingDndIfNeeded(ctx: Context) {
        if (_state.value.session.active) return
        if (store?.pendingDndFilter() == null) return
        restoreDnd(ctx)
    }

    private suspend fun restoreSessionSideEffects(
        ctx: Context,
        restoredEffects: MutableList<String>,
        issues: MutableList<String>,
    ) {
        if (dndChangedBySession || store?.pendingDndFilter() != null) {
            val restored = withContext(Dispatchers.Main.immediate) {
                runCatching { restoreDnd(ctx) }.getOrDefault(false)
            }
            if (restored) {
                restoredEffects.add("Restored Do Not Disturb")
            } else {
                issues.add("Could not restore Do Not Disturb; grant notification policy access.")
            }
        }

        val ids = pausedDownloadIds
        pausedDownloadIds = emptyList()
        if (ids.isNotEmpty()) {
            val tasksById = CronosDownloadManager.state.value.tasks.associateBy { it.id }
            val resumeIds = ids.filter { tasksById[it]?.status == DownloadStatus.Paused }
            resumeIds.forEach { id -> runCatching { CronosDownloadManager.resume(id) } }
            if (resumeIds.isNotEmpty()) {
                restoredEffects.add("Resumed ${resumeIds.size} download(s)")
            }
        }

        if (lanRestartAfterSession) {
            lanRestartAfterSession = false
            withContext(Dispatchers.Main.immediate) {
                runCatching { LanServerService.start(ctx) }
            }
            restoredEffects.add("LAN sharing restart requested")
        }
    }

    private suspend fun launchGamePackage(ctx: Context, packageName: String): String? {
        val intent = runCatching {
            ctx.packageManager.getLaunchIntentForPackage(packageName)
        }.getOrNull() ?: return "No launchable activity was found for $packageName."
        return withContext(Dispatchers.Main.immediate) {
            runCatching {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(intent)
            }.fold(
                onSuccess = { null },
                onFailure = { error -> error.message ?: "Could not launch the game." },
            )
        }
    }

    private fun ensureWatchdog() {
        if (!initialized) return
        if (watchdogJob?.isActive == true) return
        watchdogJob = scope.launch {
            while (isActive) {
                delay(WATCHDOG_INTERVAL_MS)
                if (!_state.value.session.active && !hasDirtyNodes()) break
                runCatching { watchdogTick() }
            }
        }
    }

    private suspend fun watchdogTick() {
        val ctx = appContext ?: return
        val current = _state.value
        var temp: Float? = null

        if (hasElevatedAccess()) {
            val paths = ArrayList<String>()
            current.inventory?.let { paths.addAll(PerfLogic.thermalSensorPaths(it)) }
            paths.add(BATTERY_TEMP_PATHS)
            paths.add("/sys/class/power_supply/bms/temp")
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    PrivilegedFileAccess.runElevatedShell(
                        PerfLogic.tempSampleScript(paths.filter { it.isNotBlank() }),
                        TEMP_TIMEOUT_MS,
                    ).getOrThrow()
                }
            }.getOrNull()
            if (result != null) {
                temp = PerfLogic.parseSampledTemps(result).values.maxOrNull()
            }
        }
        if (temp == null) {
            val reader = metricsReader ?: FpsMetricsReader(ctx).also { metricsReader = it }
            val sample = withContext(Dispatchers.IO) { runCatching { reader.sample() }.getOrNull() }
            if (sample != null) {
                temp = sample.cpuTempC ?: sample.batteryTempC
                _state.update { it.copy(metrics = sample) }
            }
        }

        if (temp != null) {
            _state.update { state ->
                val nextMax = if (state.session.active) {
                    listOfNotNull(state.maxSessionTempC, temp).maxOrNull()
                } else {
                    state.maxSessionTempC
                }
                state.copy(currentTempC = temp, maxSessionTempC = nextMax)
            }
        }

        val ceiling = _state.value.thermalCeilingC
        if (!PerfLogic.shouldRevert(temp, ceiling)) return
        if (!hasDirtyNodes() && _state.value.appliedFeatures.isEmpty()) return

        val limitText = String.format(Locale.US, "%.1f", temp)
        val reason = "Thermal limit reached (${limitText}°C ≥ ${ceiling}°C); performance tweaks reverted."
        operationMutex.withLock {
            if (_state.value.session.active) {
                stopSessionInternal(ctx, reason = reason, watchdogTriggered = true)
            } else {
                revertSnapshotInternal(reason = reason, announce = true)
            }
        }
    }

    private fun hasElevatedAccess(): Boolean =
        runCatching { PrivilegedFileAccess.canUseElevatedAccess() }.getOrDefault(false)

    private fun currentSnapshot(): RevertSnapshot = synchronized(snapshotLock) {
        RevertSnapshot(dirty = snapshot.dirty, nodes = LinkedHashMap(snapshot.nodes))
    }

    private fun setSnapshot(value: RevertSnapshot) {
        synchronized(snapshotLock) {
            snapshot = RevertSnapshot(dirty = value.dirty, nodes = LinkedHashMap(value.nodes))
        }
    }

    private fun hasDirtyNodes(): Boolean = synchronized(snapshotLock) { snapshot.nodes.isNotEmpty() }

    private fun loadSnapshotFromDisk() {
        val file = snapshotFile ?: return
        val decoded = runCatching {
            if (file.isFile) PerfSnapshotCodec.decode(file.readText()) else null
        }.getOrNull()
        val loaded = if (decoded != null && decoded.dirty && decoded.nodes.isNotEmpty()) {
            decoded
        } else {
            RevertSnapshot()
        }
        setSnapshot(loaded)
        _state.update { it.copy(restorePending = loaded.nodes.isNotEmpty()) }
    }

    private fun writeSnapshotToDisk(value: RevertSnapshot): Boolean {
        val file = snapshotFile ?: return false
        return runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            val payload = if (value.dirty && value.nodes.isNotEmpty()) {
                PerfSnapshotCodec.encode(value)
            } else {
                PerfSnapshotCodec.encode(RevertSnapshot(dirty = false, nodes = LinkedHashMap()))
            }
            tmp.writeText(payload)
            if (!tmp.renameTo(file)) {
                file.writeText(payload)
                tmp.delete()
            }
            true
        }.getOrDefault(false)
    }

    private fun installSafetyNets(ctx: Context) {
        if (safetyInstalled) return
        synchronized(initLock) {
            if (safetyInstalled) return
            safetyInstalled = true
            runCatching {
                Runtime.getRuntime().addShutdownHook(
                    Thread({
                        runCatching {
                            if (hasDirtyNodes()) {
                                runBlocking { runCatching { restoreSynchronously() } }
                            }
                        }
                    }, "cronos-game-revert"),
                )
            }
            runCatching {
                val previous = Thread.getDefaultUncaughtExceptionHandler()
                Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                    runCatching {
                        if (hasDirtyNodes()) {
                            runBlocking { restoreSynchronously() }
                        }
                    }
                    previous?.uncaughtException(thread, throwable)
                }
            }
        }
    }

    private suspend fun restoreSynchronously() {
        if (!hasDirtyNodes()) return
        if (!hasElevatedAccess()) return
        val current = currentSnapshot()
        val result = runCatching {
            PrivilegedFileAccess.runElevatedShell(PerfLogic.writeVerifyScript(current.nodes), WRITE_TIMEOUT_MS).getOrThrow()
        }
        val remaining = LinkedHashMap(current.nodes)
        if (result.isSuccess) {
            val eval = PerfLogic.evaluateWrites(current.nodes, result.getOrThrow())
            eval.forEach { (path, nodeResult) -> if (nodeResult.success) remaining.remove(path) }
        }
        val next = RevertSnapshot(dirty = remaining.isNotEmpty(), nodes = remaining)
        setSnapshot(next)
        writeSnapshotToDisk(next)
        _state.update { it.copy(restorePending = remaining.isNotEmpty()) }
    }
}
