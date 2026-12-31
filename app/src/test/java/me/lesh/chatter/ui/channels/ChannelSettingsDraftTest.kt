package me.lesh.chatter.ui.channels

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.channels.ChannelSettingsChange
import me.lesh.chatter.channels.ChannelSettingsForm
import me.lesh.chatter.channels.SettingsPart
import me.lesh.chatter.channels.StreamDetails
import me.lesh.chatter.testing.MainDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The draft outlives the screen, which is made anew when the phone turns before Twitch answered. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChannelSettingsDraftTest {
    @get:Rule
    val main = MainDispatcher()

    private val draft = ChannelSettingsDraft().apply {
        val details = StreamDetails(title = "Tea", category = null, tags = emptyList(), language = "en")
        keep(PAGE, ACCOUNT, ChannelSettingsState(ChannelSettingsForm(SettingsPart.Ready(details), SettingsPart.Hidden)))
    }
    private val form get() = draft.of(PAGE, ACCOUNT)!!
    private val answer = CompletableDeferred<ChannelSettingsChange>()

    @Test
    fun whatWasSavedIsNoLongerUnsaved() = runTest {
        form.title = "More tea"
        draft.save(PAGE, ACCOUNT, answer)
        assertTrue(draft.saving)

        answer.complete(form.change)
        runCurrent()
        assertFalse(draft.saving)
        assertFalse(form.hasUnsaved)
        assertEquals("More tea", form.title)
    }

    @Test
    fun whatTwitchRefusedStaysToTryAgain() = runTest {
        form.title = "More tea"
        draft.save(PAGE, ACCOUNT, answer)
        answer.complete(ChannelSettingsChange())
        runCurrent()
        assertFalse(draft.saving)
        assertTrue(form.canSave)
    }

    private companion object {
        const val PAGE = "forsen"
        const val ACCOUNT = "1"
    }
}
