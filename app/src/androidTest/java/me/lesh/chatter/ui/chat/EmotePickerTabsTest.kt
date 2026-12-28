package me.lesh.chatter.ui.chat

import android.content.res.Configuration
import android.os.SystemClock
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.ui.said
import me.lesh.chatter.ui.screenReaderStops
import me.lesh.chatter.ui.showing
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/** The names on the emote picker's tabs, in every width, text size and language they have to fit in. */
@RunWith(AndroidJUnit4::class)
class EmotePickerTabsTest {
    private data class Look(val widthDp: Int, val textSize: Float, val language: String)

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Before
    fun readAsGuest() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<ChatterApp>()
        app.container.settings.setOnboardingSeen(true)
        app.container.auth.continueAsGuest()
    }

    @Test
    fun noTabNameIsCutOff() {
        val looks = listOf("en", "de").flatMap { language ->
            listOf(320, 360, 411, 600).flatMap { width -> listOf(0.85f, 1f, 1.15f, 1.3f, 1.5f, 2f).map { Look(width, it, language) } }
        }
        var look by mutableStateOf(looks.first())
        var drawn: Look? = null
        showing({
            val context = LocalContext.current
            val images = remember { ImageLoader(context) }
            key(look) {
                val configuration = Configuration(LocalConfiguration.current).apply {
                    fontScale = look.textSize
                    setLocale(Locale.forLanguageTag(look.language))
                }
                SideEffect { drawn = look }
                val sized = context.createConfigurationContext(configuration)
                CompositionLocalProvider(
                    LocalContext provides sized,
                    LocalConfiguration provides configuration,
                    LocalDensity provides Density(sized),
                ) {
                    EmotePicker(
                        emptyList(), emptyMap(), emptyList(), emptyList(), images, {}, {}, {},
                        Modifier.requiredWidth(look.widthDp.dp).height(300.dp),
                    )
                }
            }
        }) {
            val cut = looks.associateWith {
                instrumentation.runOnMainSync { look = it }
                tabsOnceDrawn { drawn == it }.filter { tab -> tab.isCutOff() }.map { tab -> tab.said }
            }.filterValues { it.isNotEmpty() }
            assertEquals("Cut off in ${cut.size} of ${looks.size}", emptyMap<Look, List<String>>(), cut)
        }
    }

    private fun tabsOnceDrawn(drawn: () -> Boolean): List<SemanticsNode> {
        val giveUpAt = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < giveUpAt) {
            SystemClock.sleep(100)
            if (!drawn()) continue
            instrumentation.waitForIdleSync()
            val tabs = screenReaderStops().filter { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab }
            if (tabs.size == 6 && tabs.all { SemanticsActions.GetTextLayoutResult in it.config }) return tabs
        }
        error("The picker was not drawn")
    }

    private fun SemanticsNode.isCutOff(): Boolean {
        val layouts = mutableListOf<TextLayoutResult>()
        instrumentation.runOnMainSync { config[SemanticsActions.GetTextLayoutResult].action!!(layouts) }
        return layouts.single().isLineEllipsized(0)
    }
}
