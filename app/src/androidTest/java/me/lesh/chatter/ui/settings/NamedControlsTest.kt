package me.lesh.chatter.ui.settings

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.MainActivity
import me.lesh.chatter.R
import me.lesh.chatter.chat.ChatRule
import me.lesh.chatter.chat.MentionMatcher
import me.lesh.chatter.ui.DevLink
import me.lesh.chatter.ui.MainViewModel
import me.lesh.chatter.ui.SettingsPage
import me.lesh.chatter.ui.SettingsSubPage
import me.lesh.chatter.ui.chat.ReportSheet
import me.lesh.chatter.ui.theme.ChatterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What a screen reader gets from switches, check boxes, choices and sliders: each one says what it
 * is for. Read from the semantics Compose hands to Android, so TalkBack need not be installed.
 */
@RunWith(AndroidJUnit4::class)
class NamedControlsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = ApplicationProvider.getApplicationContext<ChatterApp>()

    @Before
    fun readAsGuest() = runBlocking<Unit> {
        app.container.settings.setOnboardingSeen(true)
        app.container.auth.continueAsGuest()
        app.container.rules.replaceAll(listOf(ChatRule("1", "giveaway")))
    }

    @Test
    fun everyControlOnTheSettingsPagesHasAName() = inActivity { activity ->
        val vm = ViewModelProvider(activity)[MainViewModel::class.java]
        val pages = SettingsPage.entries.filter { it.inThisBuild }.map { DevLink.Settings(it, null) } +
            SettingsSubPage.entries.map { DevLink.Settings(null, it) }
        var found = 0
        val nameless = pages.flatMap { page ->
            instrumentation.runOnMainSync { vm.requestedDevLink.value = page }
            SystemClock.sleep(PAGE_MS)
            controls().also { found += it.size }.filter { it.name.isEmpty() }.map { "${page.page ?: page.subPage}: $it" }
        }
        assertTrue("Only $found controls found", found > 60)
        assertEquals("${nameless.size} of $found controls have no name", emptyList<String>(), nameless)
    }

    @Test
    fun aSwitchRowIsOneStop() {
        var on by mutableStateOf(false)
        showing({ SwitchItem(R.string.settings_keywords, on, { on = it }, R.string.settings_keywords_hint) }) {
            val row = controls().single()
            assertEquals(listOf(text(R.string.settings_keywords), text(R.string.settings_keywords_hint)), row.name)
            assertEquals(Role.Switch, row.role)
            assertEquals(ToggleableState.Off, row.toggled)
            assertEquals(1, clickable().size)

            row.click()
            assertEquals(ToggleableState.On, controls().single().toggled)
        }
    }

    @Test
    fun aSwitchThatCannotBeChangedSaysSo() = showing({
        BetaSwitchItem(R.string.settings_assistant, checked = false, {}, R.string.settings_assistant_unsupported, enabled = false)
    }) {
        val row = controls().single()
        assertTrue(text(R.string.settings_assistant) in row.name)
        assertTrue(row.disabled)
    }

    @Test
    fun theSoundButtonOfAChannelStaysAStopOfItsOwn() {
        var on by mutableStateOf(true)
        var soundOpened = 0
        showing({ ChannelAlertSwitch("Example", on, { on = it }, onSoundSettings = { soundOpened++ }) }) {
            assertEquals(listOf("Example"), controls().single().name)
            val sound = clickable().single { it.name == listOf(text(R.string.settings_channel_sound, "Example")) }
            sound.click()
            assertEquals(1, soundOpened)
            assertTrue(on)

            controls().single().click()
            assertEquals(false, on)
        }
    }

    @Test
    fun theSwitchesOfTheRuleEditorHaveNames() = showing({
        RuleEditorPage(ChatRule("1", "giveaway"), emptyList(), MentionMatcher("", emptyList()), { emptyList() }, {}, {})
    }) {
        val switches = controls().filter { it.role == Role.Switch }
        assertTrue(switches.isNotEmpty())
        assertEquals(emptyList<Control>(), switches.filter { it.name.isEmpty() })
    }

    @Test
    fun theOptionsOfAChoiceHaveNames() {
        var picked = 1
        showing({ ChoiceSheet(R.string.uploads_keep, 1, listOf(1, 2), { "Option $it" }, { picked = it }, {}) }) {
            assertEquals(listOf(listOf("Option 1"), listOf("Option 2")), controls().map { it.name })
            assertEquals(listOf(true, false), controls().map { it.selected })
            assertEquals(2, clickable().count { it.role == Role.RadioButton })

            controls().last().click()
            assertEquals(2, picked)
        }
    }

    @Test
    fun aSliderSaysItsNameAndValue() {
        var value by mutableFloatStateOf(15f)
        showing({ SliderItem(R.string.settings_font_size, "${value.toInt()} pt", value, { value = it }, {}, 10f..24f, 13) }) {
            val slider = controls().single()
            assertEquals(listOf(text(R.string.settings_font_size)), slider.name)
            assertEquals("15 pt", slider.state)

            instrumentation.runOnMainSync { slider.node.config[SemanticsActions.SetProgress].action!!(20f) }
            SystemClock.sleep(SETTLED_MS)
            assertEquals("20 pt", controls().single().state)
        }
    }

    @Test
    fun theCheckBoxOfAReportHasAName() = showing({ ReportSheet("Example", "example", "", alreadyBlocked = false, {}, {}) }) {
        assertEquals(listOf(text(R.string.report_also_block)), controls().single().name)
    }

    private fun text(id: Int, vararg arguments: Any): String = app.getString(id, *arguments)

    private fun showing(content: @Composable () -> Unit, test: () -> Unit) = inActivity { activity ->
        instrumentation.runOnMainSync {
            activity.setContent { ChatterTheme { content() } }
        }
        SystemClock.sleep(PAGE_MS)
        test()
    }

    private fun inActivity(test: (MainActivity) -> Unit) {
        // Not an ActivityScenario: closing one takes 45 seconds here; see MovingChatTouchTest.
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        try {
            test(activity)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            val closedBy = SystemClock.uptimeMillis() + CLOSED_MS
            while (!activity.isDestroyed && SystemClock.uptimeMillis() < closedBy) SystemClock.sleep(50)
        }
    }

    /** A place a screen reader stops at, with the texts it reads there. */
    private inner class Control(val node: SemanticsNode) {
        val name = node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        val role = node.config.getOrNull(SemanticsProperties.Role)
        val toggled = node.config.getOrNull(SemanticsProperties.ToggleableState)
        val selected = node.config.getOrNull(SemanticsProperties.Selected)
        val state = node.config.getOrNull(SemanticsProperties.StateDescription)
        val disabled = SemanticsProperties.Disabled in node.config

        fun click() {
            instrumentation.runOnMainSync { node.config[SemanticsActions.OnClick].action!!() }
            SystemClock.sleep(SETTLED_MS)
        }

        override fun toString() = "$role at ${node.boundsInRoot} ${name.ifEmpty { "without a name" }}"
    }

    private fun controls(): List<Control> {
        val switchesAndChoices = nodes(merged = true).filter {
            it.role == Role.Switch || it.role == Role.Checkbox || it.role == Role.RadioButton || it.toggled != null
        }
        // The row around a slider would lend it its title; a screen reader stops at the slider itself.
        val sliders = nodes(merged = false).filter { SemanticsActions.SetProgress in it.node.config }
        return switchesAndChoices + sliders
    }

    private fun clickable() = nodes(merged = true).filter { SemanticsActions.OnClick in it.node.config }

    private fun nodes(merged: Boolean): List<Control> {
        var found = emptyList<Control>()
        instrumentation.runOnMainSync {
            // Sheets have a window of their own.
            found = WindowInspector.getGlobalWindowViews().flatMap { it.composeRoots() }
                .flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = merged) }
                .map { Control(it) }
        }
        return found
    }

    private fun View.composeRoots(): List<RootForTest> = when (this) {
        is RootForTest -> listOf(this)
        is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).composeRoots() }
        else -> emptyList()
    }

    private companion object {
        const val PAGE_MS = 1_500L
        const val SETTLED_MS = 500L
        const val CLOSED_MS = 10_000L
    }
}
