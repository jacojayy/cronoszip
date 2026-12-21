package herz.cronos.utility.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.graphics.toArgb

enum class AppIconStyle(val aliasSuffix: String, val enabledByDefault: Boolean) {
    Default(".MainActivityAliasDefault", true),
    Red(".MainActivityAliasRed", false),
    Green(".MainActivityAliasGreen", false),
    Purple(".MainActivityAliasPurple", false),
    Amber(".MainActivityAliasAmber", false),
    Light(".MainActivityAliasLight", false),
    LightRed(".MainActivityAliasLightRed", false),
    LightGreen(".MainActivityAliasLightGreen", false),
    LightPurple(".MainActivityAliasLightPurple", false),
    LightAmber(".MainActivityAliasLightAmber", false),
}

/**
 * Syncs the Android home-screen launcher icon with the user's selected theme / accent color
 * via manifest activity-aliases.
 *
 * The icon itself is a single monochrome PNG (res/drawable-nodpi/ic_cronos_logo.png) that is
 * tinted per theme variant, so swapping the logo only requires replacing that one PNG.
 * Adaptive icons intentionally omit <monochrome> so launchers with "Themed icons" enabled
 * still render the accent-colored foreground instead of overriding it.
 *
 * Updates are deferred until the app moves to the background (MainActivity.onStop) so
 * changing themes or dragging the color wheel never kicks the user out of the app. The
 * pending flag is persisted so a sync is not lost if the process is killed first.
 */
object AppIconManager {
    private const val ICON_PREFS = "cronoszip.icon"
    private const val KEY_PENDING_SYNC = "pending_sync"

    @Volatile
    private var pendingSync: Boolean = false

    fun resolveStyle(
        mode: ThemeMode,
        lightMode: Boolean,
        customColor: Int,
        dynamicAccent: Int? = null,
    ): AppIconStyle {
        val accent = when (mode) {
            ThemeMode.Cronos -> 0xFF2F7CFF.toInt()
            ThemeMode.Custom -> customColor
            ThemeMode.Material, ThemeMode.PureMaterial -> dynamicAccent ?: 0xFF2F7CFF.toInt()
        }
        val hsv = FloatArray(3)
        AndroidColor.colorToHSV(accent, hsv)
        val hue = hsv[0]
        val sat = hsv[1]
        val accentStyle = when {
            sat < 0.18f -> AppIconStyle.Default
            hue < 22f || hue >= 335f -> AppIconStyle.Red
            hue < 65f -> AppIconStyle.Amber
            hue < 185f -> AppIconStyle.Green
            hue < 245f -> AppIconStyle.Default
            else -> AppIconStyle.Purple
        }
        if (!lightMode) return accentStyle
        return when (accentStyle) {
            AppIconStyle.Red -> AppIconStyle.LightRed
            AppIconStyle.Amber -> AppIconStyle.LightAmber
            AppIconStyle.Green -> AppIconStyle.LightGreen
            AppIconStyle.Purple -> AppIconStyle.LightPurple
            else -> AppIconStyle.Light
        }
    }

    private fun dynamicAccent(context: Context, lightMode: Boolean): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return runCatching {
            val scheme = if (lightMode) dynamicLightColorScheme(context) else dynamicDarkColorScheme(context)
            scheme.primary.toArgb()
        }.getOrNull()
    }

    /** Marks the launcher icon to be synced silently the next time the app goes to background. */
    fun markPendingSync(context: Context) {
        pendingSync = true
        runCatching {
            context.applicationContext
                .getSharedPreferences(ICON_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_PENDING_SYNC, true)
                .commit()
        }
    }

    /** Applies the pending icon change safely when the user leaves (or reopens) the app. */
    fun applyPendingIfNeeded(context: Context) {
        val prefs = runCatching {
            context.applicationContext.getSharedPreferences(ICON_PREFS, Context.MODE_PRIVATE)
        }.getOrNull()
        val storedPending = prefs?.getBoolean(KEY_PENDING_SYNC, false) == true
        if (!pendingSync && !storedPending) return

        AppPrefs.load(context)
        val mode = AppPrefs.themeMode
        val lightMode = AppPrefs.lightMode
        val target = resolveStyle(
            mode = mode,
            lightMode = lightMode,
            customColor = AppPrefs.customThemeColor,
            dynamicAccent = if (mode == ThemeMode.Material || mode == ThemeMode.PureMaterial) {
                dynamicAccent(context, lightMode)
            } else {
                null
            },
        )
        if (apply(context, target)) {
            pendingSync = false
            runCatching {
                prefs?.edit()?.putBoolean(KEY_PENDING_SYNC, false)?.commit()
            }
        }
    }

    /**
     * Reconciles every alias against [target] instead of trusting a single early-return check.
     * That also repairs states left inconsistent by a crash or an OEM package manager.
     */
    fun apply(context: Context, target: AppIconStyle): Boolean = runCatching {
        val appCtx = context.applicationContext
        val pm = appCtx.packageManager
        val pkg = appCtx.packageName

        fun isEffectivelyEnabled(style: AppIconStyle): Boolean = when (
            pm.getComponentEnabledSetting(ComponentName(pkg, pkg + style.aliasSuffix))
        ) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED -> false
            else -> style.enabledByDefault
        }

        fun retireIfNeeded(style: AppIconStyle) {
            val cn = ComponentName(pkg, pkg + style.aliasSuffix)
            val current = pm.getComponentEnabledSetting(cn)
            val alreadyDisabled = current == PackageManager.COMPONENT_ENABLED_STATE_DISABLED ||
                (current == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && !style.enabledByDefault)
            if (alreadyDisabled) return
            pm.setComponentEnabledSetting(
                cn,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
        }

        // Enable the new launcher entry first, then retire all other aliases.
        if (!isEffectivelyEnabled(target)) {
            val cn = ComponentName(pkg, pkg + target.aliasSuffix)
            pm.setComponentEnabledSetting(
                cn,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
        for (style in AppIconStyle.entries) {
            if (style != target) retireIfNeeded(style)
        }
        true
    }.getOrDefault(false)
}
