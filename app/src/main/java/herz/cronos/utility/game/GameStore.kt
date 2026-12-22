package herz.cronos.utility.game

import android.content.Context

/** Persists pinned games, per-game profiles and the thermal watchdog preference. */
class GameStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun pinnedGames(): List<String> =
        PerfLogic.decodeList(prefs.getString(KEY_PINNED, null)).toList()

    fun savePinnedGames(packages: Collection<String>) {
        prefs.edit().putString(KEY_PINNED, PerfLogic.encodeList(packages)).apply()
    }

    fun lastGamePackage(): String? =
        prefs.getString(KEY_LAST_GAME, null)?.takeIf { it.isNotBlank() }

    fun saveLastGamePackage(packageName: String?) {
        prefs.edit().apply {
            if (packageName.isNullOrBlank()) remove(KEY_LAST_GAME) else putString(KEY_LAST_GAME, packageName)
        }.apply()
    }

    fun featureSelection(packageName: String?): Set<TurboFeature> {
        val key = profileKey(KEY_FEATURES_PREFIX, packageName)
        if (!prefs.contains(key)) return DEFAULT_FEATURES
        return PerfLogic.decodeFeatures(prefs.getString(key, null))
    }

    fun saveFeatureSelection(packageName: String?, features: Set<TurboFeature>) {
        prefs.edit()
            .putString(profileKey(KEY_FEATURES_PREFIX, packageName), PerfLogic.encodeFeatures(features))
            .apply()
    }

    fun sessionOptions(packageName: String?): Set<SessionOption> {
        val key = profileKey(KEY_OPTIONS_PREFIX, packageName)
        if (!prefs.contains(key)) return DEFAULT_OPTIONS
        return PerfLogic.decodeOptions(prefs.getString(key, null))
    }

    fun saveSessionOptions(packageName: String?, options: Set<SessionOption>) {
        prefs.edit()
            .putString(profileKey(KEY_OPTIONS_PREFIX, packageName), PerfLogic.encodeOptions(options))
            .apply()
    }

    fun thermalSettings(): ThermalLimitSettings {
        val mode = runCatching {
            ThermalLimitMode.valueOf(prefs.getString(KEY_THERMAL_MODE, ThermalLimitMode.Auto.name)!!)
        }.getOrDefault(ThermalLimitMode.Auto)
        val manual = prefs.getInt(KEY_THERMAL_MANUAL, PerfLogic.FALLBACK_CEILING_C)
            .coerceIn(PerfLogic.MIN_CEILING_C, PerfLogic.MAX_CEILING_C)
        return ThermalLimitSettings(mode = mode, manualCeilingC = manual)
    }

    fun saveThermalSettings(settings: ThermalLimitSettings) {
        val normalized = settings.copy(
            manualCeilingC = settings.manualCeilingC.coerceIn(PerfLogic.MIN_CEILING_C, PerfLogic.MAX_CEILING_C),
        )
        prefs.edit()
            .putString(KEY_THERMAL_MODE, normalized.mode.name)
            .putInt(KEY_THERMAL_MANUAL, normalized.manualCeilingC)
            .apply()
    }

    /** Previous interruption filter that still needs restoring after a DND change or a crash. */
    fun pendingDndFilter(): Int? =
        if (prefs.contains(KEY_PENDING_DND)) prefs.getInt(KEY_PENDING_DND, -1).takeIf { it >= 0 } else null

    fun savePendingDndFilter(filter: Int?) {
        prefs.edit().apply {
            if (filter == null) remove(KEY_PENDING_DND) else putInt(KEY_PENDING_DND, filter)
        }.apply()
    }

    private fun profileKey(prefix: String, packageName: String?): String =
        if (packageName.isNullOrBlank()) "${prefix}__default__" else "$prefix$packageName"

    companion object {
        private const val PREFS_NAME = "cronos_games"
        private const val KEY_PINNED = "pinned_games"
        private const val KEY_LAST_GAME = "last_game"
        private const val KEY_FEATURES_PREFIX = "features:"
        private const val KEY_OPTIONS_PREFIX = "options:"
        private const val KEY_THERMAL_MODE = "thermal_mode"
        private const val KEY_THERMAL_MANUAL = "thermal_manual"
        private const val KEY_PENDING_DND = "pending_dnd_restore"

        val DEFAULT_FEATURES: Set<TurboFeature> = setOf(
            TurboFeature.CpuGovernor,
            TurboFeature.CpuLockMax,
            TurboFeature.GpuMaxClock,
        )

        val DEFAULT_OPTIONS: Set<SessionOption> = setOf(
            SessionOption.PauseDownloads,
            SessionOption.StopLan,
        )
    }
}
