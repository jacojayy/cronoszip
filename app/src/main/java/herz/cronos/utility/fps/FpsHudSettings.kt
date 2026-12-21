package herz.cronos.utility.fps

import android.content.Context
import android.os.Build
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import herz.cronos.utility.data.AppPrefs
import herz.cronos.utility.data.ThemeMode

object FpsSettingsStore {
    private const val PREFS = "cronos_fps_hud"
    private const val KEY_LAYOUT = "layout"
    private const val KEY_SCALE = "scale"
    private const val KEY_OPACITY = "opacity"
    private const val KEY_PANEL_OPACITY = "panel_opacity"
    private const val KEY_SHOW_HEADER = "show_header"
    private const val KEY_SHOW_FPS = "show_fps"
    private const val KEY_SHOW_SUMMARY = "show_summary"
    private const val KEY_SHOW_GPU = "show_gpu"
    private const val KEY_SHOW_CPU = "show_cpu"
    private const val KEY_SHOW_BATTERY = "show_battery"
    private const val KEY_SHOW_CPU_TEMP = "show_cpu_temp"
    private const val KEY_SHOW_LABELS = "show_labels"
    private const val KEY_SHOW_START = "show_start"
    private const val KEY_SHOW_STATUS = "show_status"
    private const val KEY_ACCENT_FOLLOWS_THEME = "accent_follows_theme"
    private const val KEY_ACCENT_ARGB = "accent_argb"
    private const val KEY_HIGH_FPS_SOURCE = "high_fps_source"
    private const val KEY_POS_X = "pos_x"
    private const val KEY_POS_Y = "pos_y"
    private const val KEY_HAS_POSITION = "has_position"

    fun load(context: Context): FpsHudSettings {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val layout = prefs.getString(KEY_LAYOUT, null)
            ?.let { name -> FpsHudLayout.entries.firstOrNull { it.name == name } }
            ?: FpsHudLayout.Vertical
        return FpsHudSettings(
            layout = layout,
            scale = prefs.getFloat(KEY_SCALE, 1f).coerceIn(0.65f, 1.6f),
            opacity = prefs.getFloat(KEY_OPACITY, 1f).coerceIn(0.2f, 1f),
            panelOpacity = prefs.getFloat(KEY_PANEL_OPACITY, 0.9f).coerceIn(0f, 1f),
            showHeader = prefs.getBoolean(KEY_SHOW_HEADER, true),
            showFps = prefs.getBoolean(KEY_SHOW_FPS, true),
            showSummary = prefs.getBoolean(KEY_SHOW_SUMMARY, true),
            showGpu = prefs.getBoolean(KEY_SHOW_GPU, true),
            showCpu = prefs.getBoolean(KEY_SHOW_CPU, true),
            showBatteryTemp = prefs.getBoolean(KEY_SHOW_BATTERY, true),
            showCpuTemp = prefs.getBoolean(KEY_SHOW_CPU_TEMP, true),
            showLabels = prefs.getBoolean(KEY_SHOW_LABELS, true),
            showStartButton = prefs.getBoolean(KEY_SHOW_START, true),
            showStatus = prefs.getBoolean(KEY_SHOW_STATUS, true),
            accentFollowsTheme = prefs.getBoolean(KEY_ACCENT_FOLLOWS_THEME, true),
            accentArgb = prefs.getInt(KEY_ACCENT_ARGB, 0xFF35D6FF.toInt()),
            highFpsLayerSource = prefs.getBoolean(KEY_HIGH_FPS_SOURCE, true),
        )
    }

    fun save(context: Context, settings: FpsHudSettings) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LAYOUT, settings.layout.name)
            .putFloat(KEY_SCALE, settings.scale.coerceIn(0.65f, 1.6f))
            .putFloat(KEY_OPACITY, settings.opacity.coerceIn(0.2f, 1f))
            .putFloat(KEY_PANEL_OPACITY, settings.panelOpacity.coerceIn(0f, 1f))
            .putBoolean(KEY_SHOW_HEADER, settings.showHeader)
            .putBoolean(KEY_SHOW_FPS, settings.showFps)
            .putBoolean(KEY_SHOW_SUMMARY, settings.showSummary)
            .putBoolean(KEY_SHOW_GPU, settings.showGpu)
            .putBoolean(KEY_SHOW_CPU, settings.showCpu)
            .putBoolean(KEY_SHOW_BATTERY, settings.showBatteryTemp)
            .putBoolean(KEY_SHOW_CPU_TEMP, settings.showCpuTemp)
            .putBoolean(KEY_SHOW_LABELS, settings.showLabels)
            .putBoolean(KEY_SHOW_START, settings.showStartButton)
            .putBoolean(KEY_SHOW_STATUS, settings.showStatus)
            .putBoolean(KEY_ACCENT_FOLLOWS_THEME, settings.accentFollowsTheme)
            .putInt(KEY_ACCENT_ARGB, settings.accentArgb)
            .putBoolean(KEY_HIGH_FPS_SOURCE, settings.highFpsLayerSource)
            .apply()
    }

    fun loadPosition(context: Context): Pair<Int, Int>? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_HAS_POSITION, false)) return null
        return prefs.getInt(KEY_POS_X, 0) to prefs.getInt(KEY_POS_Y, 0)
    }

    fun savePosition(context: Context, x: Int, y: Int) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_HAS_POSITION, true)
            .putInt(KEY_POS_X, x)
            .putInt(KEY_POS_Y, y)
            .apply()
    }

    fun resetPosition(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_HAS_POSITION)
            .remove(KEY_POS_X)
            .remove(KEY_POS_Y)
            .apply()
    }
}

data class FpsHudPalette(
    val key: Long,
    val accent: Int,
    val accentStrong: Int,
    val onAccent: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val panel: Int,
    val danger: Int,
    val warning: Int,
    val success: Int,
)

object FpsHudTheme {
    private var cachedInputs: List<Any>? = null
    private var cachedPalette: FpsHudPalette? = null

    fun palette(context: Context, settings: FpsHudSettings): FpsHudPalette {
        AppPrefs.load(context)
        val light = AppPrefs.lightMode
        val mode = AppPrefs.themeMode
        val custom = AppPrefs.customThemeColor
        val inputs = listOf(mode, light, custom, settings.accentFollowsTheme, settings.accentArgb)
        cachedPalette?.takeIf { cachedInputs == inputs }?.let { return it }
        val scheme = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            (mode == ThemeMode.Material || mode == ThemeMode.PureMaterial)
        ) {
            runCatching {
                if (light) dynamicLightColorScheme(context) else dynamicDarkColorScheme(context)
            }.getOrNull()
        } else {
            null
        }

        val accentColor = if (!settings.accentFollowsTheme) {
            Color(settings.accentArgb)
        } else {
            when (mode) {
                ThemeMode.Cronos -> if (light) Color(0xFF0284C7) else Color(0xFF35D6FF)
                ThemeMode.Custom -> {
                    val seed = Color(AppPrefs.customThemeColor)
                    if (light) lerp(seed, Color.Black, 0.14f) else lerp(seed, Color.White, 0.25f)
                }
                ThemeMode.Material, ThemeMode.PureMaterial -> scheme?.tertiary
                    ?: if (light) Color(0xFF0284C7) else Color(0xFF35D6FF)
            }
        }

        val strongColor = if (!settings.accentFollowsTheme) {
            lerp(accentColor, Color.Black, if (light) 0.18f else 0.34f)
        } else {
            when (mode) {
                ThemeMode.Cronos -> if (light) Color(0xFF2563EB) else Color(0xFF2F7CFF)
                ThemeMode.Custom -> Color(AppPrefs.customThemeColor)
                ThemeMode.Material, ThemeMode.PureMaterial -> scheme?.primary
                    ?: if (light) Color(0xFF2563EB) else Color(0xFF2F7CFF)
            }
        }

        val panelColor = when {
            mode == ThemeMode.PureMaterial && scheme != null -> scheme.surface
            light -> Color(0xFFFFFFFF)
            else -> Color(0xFF0A1018)
        }
        val textPrimaryColor = when {
            scheme != null -> scheme.onSurface
            light -> Color(0xFF0F172A)
            else -> Color(0xFFF2F7FF)
        }
        val textSecondaryColor = when {
            scheme != null -> scheme.onSurfaceVariant
            light -> Color(0xFF475569)
            else -> Color(0xFFA9BEDB)
        }
        val onAccentColor = if (accentColor.luminance() > 0.55f) Color(0xFF050A12) else Color.White

        val accent = accentColor.toArgb()
        val strong = strongColor.toArgb()
        val onAccent = onAccentColor.toArgb()
        val primaryText = textPrimaryColor.toArgb()
        val secondaryText = textSecondaryColor.toArgb()
        val panel = panelColor.toArgb()
        val danger = 0xFFFF6B6B.toInt()
        val warning = 0xFFFFC857.toInt()
        val success = 0xFF4ADE80.toInt()
        val key = listOf(accent, strong, onAccent, primaryText, secondaryText, panel).fold(1125899906842597L) { acc, value ->
            acc * 31L + value
        }
        val palette = FpsHudPalette(
            key = key,
            accent = accent,
            accentStrong = strong,
            onAccent = onAccent,
            textPrimary = primaryText,
            textSecondary = secondaryText,
            panel = panel,
            danger = danger,
            warning = warning,
            success = success,
        )
        cachedInputs = inputs
        cachedPalette = palette
        return palette
    }
}
