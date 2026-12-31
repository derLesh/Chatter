package me.lesh.chatter.util

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import me.lesh.chatter.BuildConfig
import me.lesh.chatter.R
import java.time.LocalDate

/** Where an icon is listed in the picker. */
enum class AppIconGroup(val title: Int) {
    Colors(R.string.app_icon_group_colors),
    Seasons(R.string.app_icon_group_seasons),
    Build(R.string.app_icon_group_build),
}

/**
 * The launcher icon. Each icon is an activity-alias in the manifest and exactly one is enabled; the
 * package manager is the only place that knows which. The picker draws the same [background]
 * and [foreground] as the launcher.
 */
enum class AppIcon(
    private val alias: String,
    val label: Int,
    val background: Int,
    val group: AppIconGroup,
    val foreground: Int = R.drawable.ic_launcher_foreground_dark,
    val season: IconSeason? = null,
) {
    Light(".LauncherLight", R.string.app_icon_light, R.drawable.ic_launcher_background_white, AppIconGroup.Colors, foreground = R.drawable.ic_launcher_foreground),
    Dark(".LauncherDark", R.string.app_icon_dark, R.drawable.ic_launcher_background_black, AppIconGroup.Colors),
    Purple(".LauncherPurple", R.string.app_icon_purple, R.drawable.ic_launcher_background_purple, AppIconGroup.Colors),
    Blue(".LauncherBlue", R.string.app_icon_blue, R.drawable.ic_launcher_background_blue, AppIconGroup.Colors),
    Teal(".LauncherTeal", R.string.app_icon_teal, R.drawable.ic_launcher_background_teal, AppIconGroup.Colors),
    Green(".LauncherGreen", R.string.app_icon_green, R.drawable.ic_launcher_background_green, AppIconGroup.Colors),
    Yellow(".LauncherYellow", R.string.app_icon_yellow, R.drawable.ic_launcher_background_yellow, AppIconGroup.Colors, foreground = R.drawable.ic_launcher_foreground),
    Orange(".LauncherOrange", R.string.app_icon_orange, R.drawable.ic_launcher_background_orange, AppIconGroup.Colors),
    Red(".LauncherRed", R.string.app_icon_red, R.drawable.ic_launcher_background_red, AppIconGroup.Colors),
    Pink(".LauncherPink", R.string.app_icon_pink, R.drawable.ic_launcher_background_pink, AppIconGroup.Colors),
    Pride(".LauncherPride", R.string.app_icon_pride, R.drawable.ic_launcher_background_pride, AppIconGroup.Colors),
    Valentine(".LauncherValentine", R.string.app_icon_valentine, R.drawable.ic_launcher_background_valentine, AppIconGroup.Seasons, season = IconSeason.Valentine),
    Easter(".LauncherEaster", R.string.app_icon_easter, R.drawable.ic_launcher_background_easter, AppIconGroup.Seasons, foreground = R.drawable.ic_launcher_foreground, season = IconSeason.Easter),
    Halloween(".LauncherHalloween", R.string.app_icon_halloween, R.drawable.ic_launcher_background_halloween, AppIconGroup.Seasons, foreground = R.drawable.ic_launcher_foreground_halloween, season = IconSeason.Halloween),
    Christmas(".LauncherChristmas", R.string.app_icon_christmas, R.drawable.ic_launcher_background_christmas, AppIconGroup.Seasons, season = IconSeason.Christmas),
    NewYear(".LauncherNewYear", R.string.app_icon_new_year, R.drawable.ic_launcher_background_newyear, AppIconGroup.Seasons, foreground = R.drawable.ic_launcher_foreground_newyear, season = IconSeason.NewYear),
    Nightly(".LauncherNightly", R.string.app_icon_nightly, R.drawable.ic_launcher_background_night, AppIconGroup.Build),
    DevBuild(".LauncherDevBuild", R.string.app_icon_dev_build, R.drawable.ic_launcher_background_blueprint, AppIconGroup.Build),
    ;

    /** Whether the picker lists it: the build icons only in their own build. */
    val listed: Boolean
        get() = when (this) {
            Nightly -> BuildConfig.NIGHTLY
            DevBuild -> BuildConfig.DEV_BUILD
            else -> true
        }

    /** Whether it can be picked on [date]; a seasonal icon only on its days. */
    fun isOpen(date: LocalDate): Boolean = season?.isOn(date) ?: true

    // The manifest names the aliases after the namespace, which the benchmark and profiling builds
    // do not share with their package name.
    private fun component(context: Context) = ComponentName(context.packageName, LAUNCHER_NAMESPACE + alias)

    private fun isEnabled(pm: PackageManager, context: Context): Boolean =
        when (pm.getComponentEnabledSetting(component(context))) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            // Never changed: the manifest enables the default.
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> this == default
            else -> false
        }

    private fun enabledSetting(context: Context, state: Int) =
        PackageManager.ComponentEnabledSetting(component(context), state, PackageManager.DONT_KILL_APP)

    companion object {
        /** `namespace` in build.gradle.kts. */
        private const val LAUNCHER_NAMESPACE = "me.lesh.chatter"

        /** The icon a fresh install starts with; Nightly and the debug build their own, so they differ from Chatter's. */
        val default: AppIcon
            get() = when {
                BuildConfig.NIGHTLY -> Nightly
                BuildConfig.DEV_BUILD -> DevBuild
                else -> Light
            }

        fun current(context: Context): AppIcon {
            val pm = context.packageManager
            return entries.firstOrNull { it.isEnabled(pm, context) } ?: default
        }

        /**
         * Android closes an app opened through an alias that gets disabled, about a second later.
         * Hence only once the app was left, see [AppIconSwitcher].
         */
        fun set(context: Context, icon: AppIcon) {
            val pm = context.packageManager
            val replaced = entries.filter { it != icon && it.isEnabled(pm, context) }
            // In one call, so that the launcher never sees two entries or none.
            pm.setComponentEnabledSettings(
                replaced.map { it.enabledSetting(context, PackageManager.COMPONENT_ENABLED_STATE_DISABLED) } +
                    icon.enabledSetting(context, PackageManager.COMPONENT_ENABLED_STATE_ENABLED),
            )
        }

        /** Whether [component] is the alias of an icon that is no longer the launcher's. */
        fun isReplaced(context: Context, component: ComponentName?): Boolean =
            entries.any { it.component(context) == component && !it.isEnabled(context.packageManager, context) }
    }
}
