package herz.cronos.utility.game

/** Temporary performance tweaks applied through the elevated shell (Shizuku or root). */
enum class TurboFeature(
    val key: String,
    val label: String,
    val description: String,
    val aggressive: Boolean = false,
) {
    CpuGovernor(
        key = "cpu_governor",
        label = "CPU performance governor",
        description = "Ask every writable CPU cluster to use the performance governor.",
    ),
    CpuLockMax(
        key = "cpu_lock_max",
        label = "Lock CPU to max clock",
        description = "Pin each core's minimum frequency to its maximum frequency.",
    ),
    AllCoresOnline(
        key = "all_cores_online",
        label = "Keep all cores online",
        description = "Bring hot-pluggable CPU cores online for the session.",
    ),
    GpuMaxClock(
        key = "gpu_max_clock",
        label = "GPU max clock lock",
        description = "Lock writable GPU clock controls to their highest available clock.",
    ),
    ThermalDisable(
        key = "thermal_disable",
        label = "Disable thermal throttling",
        description = "Disable writable thermal zone limits while the temperature watchdog stays armed.",
        aggressive = true,
    ),
    FanMax(
        key = "fan_max",
        label = "Maximize fan",
        description = "Drive supported fan controls to their maximum state.",
    ),
    ;

    companion object {
        fun fromKey(key: String): TurboFeature? = entries.firstOrNull { it.key == key }
    }
}

/** Non-privileged side effects applied for a game session and restored/cleaned up afterwards. */
enum class SessionOption(val key: String, val label: String, val description: String) {
    PauseDownloads(
        key = "pause_downloads",
        label = "Pause downloads",
        description = "Pause active Cronos download tasks while gaming.",
    ),
    StopLan(
        key = "stop_lan",
        label = "Stop LAN sharing",
        description = "Shut down the Cronos LAN server during the session.",
    ),
    DisconnectVpn(
        key = "disconnect_vpn",
        label = "Disconnect VPN",
        description = "Ask the Cronos VPN service to disconnect for lower latency.",
    ),
    Dnd(
        key = "dnd",
        label = "Do Not Disturb",
        description = "Switch interruption filter to Priority and restore it when the session ends.",
    ),
    DeepCleanOnStart(
        key = "deep_clean",
        label = "Deep clean on start",
        description = "Run background-process cleanup and cache drop before the session starts.",
    ),
    ;

    companion object {
        fun fromKey(key: String): SessionOption? = entries.firstOrNull { it.key == key }
    }
}

enum class ThermalLimitMode(val label: String) {
    Auto("Auto · device trip points"),
    Manual("Manual ceiling"),
}

data class ThermalLimitSettings(
    val mode: ThermalLimitMode = ThermalLimitMode.Auto,
    val manualCeilingC: Int = 85,
)

enum class FeatureOutcomeKind {
    Applied,
    Unsupported,
    Failed,
    Reverted,
}

data class FeatureOutcome(
    val kind: FeatureOutcomeKind,
    val detail: String? = null,
)

data class CpuNode(
    val index: Int,
    val governorPath: String,
    val governorExists: Boolean,
    val governorWritable: Boolean,
    val governor: String?,
    val availableGovernors: List<String>,
    val minPath: String,
    val minExists: Boolean,
    val minWritable: Boolean,
    val minValue: String?,
    val maxPath: String,
    val maxExists: Boolean,
    val maxWritable: Boolean,
    val maxValue: String?,
    val cpuinfoMaxKhz: Long?,
    val onlinePath: String,
    val onlineExists: Boolean,
    val onlineWritable: Boolean,
    val onlineValue: String?,
) {
    val effectiveMaxKhz: Long?
        get() = maxValue?.toLongOrNull()?.takeIf { it > 0L }
            ?: cpuinfoMaxKhz?.takeIf { it > 0L }
}

data class GpuDevfreqNode(
    val path: String,
    val governorPath: String,
    val governorExists: Boolean,
    val governorWritable: Boolean,
    val governor: String?,
    val availableGovernors: List<String>,
    val minPath: String,
    val minExists: Boolean,
    val minWritable: Boolean,
    val minValue: String?,
    val maxPath: String,
    val maxExists: Boolean,
    val maxWritable: Boolean,
    val maxValue: String?,
)

data class KgslNode(
    val root: String,
    val governorPath: String,
    val governorWritable: Boolean,
    val governor: String?,
    val availableGovernors: List<String>,
    val minClockPath: String,
    val minClockWritable: Boolean,
    val minClockMhz: String?,
    val maxClockPath: String,
    val maxClockWritable: Boolean,
    val maxClockMhz: String?,
    val forceClkPath: String,
    val forceClkWritable: Boolean,
    val forceClkValue: String?,
    val forceBusPath: String,
    val forceBusWritable: Boolean,
    val forceBusValue: String?,
)

data class ThermalZoneNode(
    val path: String,
    val type: String,
    val tempRaw: String?,
    val tempC: Float?,
    val modePath: String,
    val modeExists: Boolean,
    val modeWritable: Boolean,
    val modeValue: String?,
)

data class FanNode(
    val path: String,
    val type: String,
    val currentValue: String?,
    val maxValue: String?,
    val writable: Boolean,
)

data class PerfInventory(
    val cpu: List<CpuNode> = emptyList(),
    val gpuDevfreq: List<GpuDevfreqNode> = emptyList(),
    val kgsl: KgslNode? = null,
    val thermalZones: List<ThermalZoneNode> = emptyList(),
    val thermalTripsC: List<Int> = emptyList(),
    val fans: List<FanNode> = emptyList(),
    val amAvailable: Boolean = false,
    val dropCachesWritable: Boolean = false,
) {
    val gpuNodeCount: Int
        get() = (if (kgsl != null) 1 else 0) + gpuDevfreq.size
}

data class FeaturePlan(
    val feature: TurboFeature,
    val supported: Boolean,
    val reason: String? = null,
    val writes: Map<String, String> = emptyMap(),
    val originals: Map<String, String> = emptyMap(),
    val note: String? = null,
)

data class NodeWriteResult(
    val path: String,
    val target: String,
    val actual: String?,
    val success: Boolean,
)

data class DeepCleanResult(
    val killOk: Boolean,
    val killDetail: String? = null,
    val dropOk: Boolean,
    val availableBeforeKb: Long? = null,
    val availableAfterKb: Long? = null,
) {
    val freedKb: Long?
        get() = if (availableBeforeKb != null && availableAfterKb != null) {
            (availableAfterKb - availableBeforeKb).coerceAtLeast(0L)
        } else {
            null
        }

    fun summary(): String = buildString {
        append(
            when {
                killOk && dropOk -> "Background processes cleared and caches dropped."
                killOk -> "Background processes cleared · cache drop unavailable."
                dropOk -> "Caches dropped · background cleanup unavailable."
                else -> "Deep clean could not change this device."
            },
        )
        freedKb?.takeIf { it > 0L }?.let { kb ->
            append(" Freed about ")
            append(formatKb(kb))
            append('.')
        }
        killDetail?.takeIf { it.isNotBlank() && !killOk }?.let { detail ->
            append(" (").append(detail.take(120)).append(')')
        }
    }

    private fun formatKb(kb: Long): String = when {
        kb >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.2f GB", kb / (1024.0 * 1024.0))
        kb >= 1024L -> String.format(java.util.Locale.US, "%.0f MB", kb / 1024.0)
        else -> "$kb KB"
    }
}

data class GameAccessState(
    val rootAvailable: Boolean = false,
    val rootEnabled: Boolean = false,
    val shizukuRunning: Boolean = false,
    val shizukuPermission: Boolean = false,
) {
    val rootActive: Boolean get() = rootAvailable && rootEnabled
    val elevated: Boolean get() = rootActive || (shizukuRunning && shizukuPermission)

    val label: String
        get() = when {
            rootActive -> "Root"
            shizukuRunning && shizukuPermission -> "Shizuku"
            shizukuRunning -> "Shizuku needs permission"
            rootAvailable && !rootEnabled -> "Root is disabled"
            else -> "No elevated access"
        }
}

data class GameSessionState(
    val active: Boolean = false,
    val packageName: String? = null,
    val gameLabel: String? = null,
    val startedAtMillis: Long = 0L,
    val sideEffects: List<String> = emptyList(),
    val issues: List<String> = emptyList(),
)

data class GameSummary(
    val gameLabel: String?,
    val packageName: String?,
    val durationSeconds: Long,
    val appliedFeatures: List<TurboFeature>,
    val failures: List<String>,
    val maxTempC: Float?,
    val deepCleanSummary: String?,
    val sideEffects: List<String>,
    val watchdogTriggered: Boolean,
    val thermalCeilingC: Int,
    val endedAtMillis: Long,
)

data class GameUiState(
    val access: GameAccessState = GameAccessState(),
    val inventory: PerfInventory? = null,
    val probing: Boolean = false,
    val applying: Boolean = false,
    val reverting: Boolean = false,
    val deepCleaning: Boolean = false,
    val appliedFeatures: Set<TurboFeature> = emptySet(),
    val outcomes: Map<TurboFeature, FeatureOutcome> = emptyMap(),
    val thermalSettings: ThermalLimitSettings = ThermalLimitSettings(),
    val thermalCeilingC: Int = 85,
    val currentTempC: Float? = null,
    val maxSessionTempC: Float? = null,
    val metrics: herz.cronos.utility.fps.SensorReadings = herz.cronos.utility.fps.SensorReadings(),
    val session: GameSessionState = GameSessionState(),
    val summary: GameSummary? = null,
    val message: String? = null,
    val deepCleanResult: DeepCleanResult? = null,
    val restorePending: Boolean = false,
)
