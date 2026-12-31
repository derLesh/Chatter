package me.lesh.chatter.ui.channels

import me.lesh.chatter.channels.ChannelSettingsForm
import me.lesh.chatter.channels.SettingsPart
import me.lesh.chatter.channels.StreamDetails
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What closing the app would lose on a channel page's Settings tab. */
class ChannelSettingsUnsavedTest {
    private val state = ChannelSettingsState(
        ChannelSettingsForm(SettingsPart.Ready(StreamDetails(title = "Tea", category = null, tags = listOf("Cozy"), language = "en")), SettingsPart.Hidden),
    )

    @Test
    fun aLookChangesNothing() = assertFalse(state.hasUnsaved)

    @Test
    fun aTitleIsUnsavedUntilItIsSaved() {
        state.title = "More tea"
        assertTrue(state.hasUnsaved)
        state.startFrom(state.change)
        assertFalse(state.hasUnsaved)
    }

    @Test
    fun aTagIsUnsavedFromTheFirstLetter() {
        state.tagInput = "Ca"
        assertTrue(state.hasUnsaved)
    }
}
