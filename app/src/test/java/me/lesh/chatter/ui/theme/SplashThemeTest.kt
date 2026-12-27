package me.lesh.chatter.ui.theme

import android.content.res.Resources
import me.lesh.chatter.R
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.settings.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Test

class SplashThemeTest {
    private fun splash(theme: ThemeMode, pureBlack: Boolean = false) = splashTheme(Settings(themeMode = theme, pureBlack = pureBlack))

    @Test
    fun aThemePickedInChatterIsTheSplashScreensToo() {
        assertEquals(R.style.Theme_Chatter_Splash_Light, splash(ThemeMode.Light))
        assertEquals(R.style.Theme_Chatter_Splash_Dark, splash(ThemeMode.Dark))
        assertEquals(R.style.Theme_Chatter_Splash_PureBlack, splash(ThemeMode.Dark, pureBlack = true))
    }

    @Test
    fun followingThePhoneGivesTheChoiceBackToAndroid() {
        assertEquals(Resources.ID_NULL, splash(ThemeMode.System))
        assertEquals("black only while the phone is dark", R.style.Theme_Chatter_Splash_SystemPureBlack, splash(ThemeMode.System, pureBlack = true))
    }

    @Test
    fun pureBlackLeavesALightThemeLight() {
        assertEquals(R.style.Theme_Chatter_Splash_Light, splash(ThemeMode.Light, pureBlack = true))
    }
}
