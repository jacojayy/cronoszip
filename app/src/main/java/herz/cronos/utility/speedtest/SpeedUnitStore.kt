package herz.cronos.utility.speedtest

import android.content.Context

/** Remembers the selected speedtest display unit. */
object SpeedUnitStore {
    private const val PREFS = "cronoszip.speedtest"
    private const val KEY_UNIT = "speed_unit"

    fun load(context: Context): SpeedUnit {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_UNIT, null)
        return SpeedUnit.entries.firstOrNull { it.name == raw } ?: SpeedUnit.Mbps
    }

    fun save(context: Context, unit: SpeedUnit) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_UNIT, unit.name)
            .apply()
    }
}
