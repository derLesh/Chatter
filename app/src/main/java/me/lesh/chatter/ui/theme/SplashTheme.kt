package me.lesh.chatter.ui.theme

import android.content.res.Resources
import androidx.annotation.StyleRes
import me.lesh.chatter.R
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.settings.ThemeMode

/**
 * The style for the splash screen, which Android draws before Chatter runs and can read its
 * settings; without one it follows the phone.
 *
 * Not `UiModeManager.setApplicationNightMode`, made for the same purpose: storing it, Android 13 to
 * 16 drop the language picked for Chatter in the phone's settings, which is gone after a restart.
 */
@StyleRes
fun splashTheme(settings: Settings): Int = when (settings.themeMode) {
    ThemeMode.System -> if (settings.pureBlack) R.style.Theme_Chatter_Splash_SystemPureBlack else Resources.ID_NULL
    ThemeMode.Light -> R.style.Theme_Chatter_Splash_Light
    ThemeMode.Dark -> if (settings.pureBlack) R.style.Theme_Chatter_Splash_PureBlack else R.style.Theme_Chatter_Splash_Dark
}
