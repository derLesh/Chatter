package me.lesh.chatter.ui

import kotlinx.coroutines.flow.MutableStateFlow
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.emotes.HiddenEmote
import me.lesh.chatter.emotes.HiddenEmotes
import me.lesh.chatter.settings.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InputEmotesTest {
    @Test fun reusesTheListUntilItsChannelFiltersOrVersionChange() {
        val settings = MutableStateFlow(Settings())
        val hidden = MutableStateFlow(HiddenEmotes())
        val version = MutableStateFlow(1)
        val emote = Emote("Wave", "1", "", EmoteProvider.SevenTv)
        var reads = 0
        val emotes = InputEmotes(settings, version, hidden) {
            reads++
            listOf(emote)
        }
        repeat(2) { assertEquals(listOf(emote), emotes.forChannel("one")) }
        assertEquals(1, reads)
        hidden.value = HiddenEmotes(listOf(HiddenEmote(emote.provider, emote.id, emote.name, channel = "one")))
        assertTrue(emotes.forChannel("one").isEmpty())
        assertEquals(listOf(emote), emotes.forChannel("two"))
        settings.value = settings.value.copy(globalEmotesOff = setOf(emote.provider))
        assertTrue(emotes.forChannel("two").isEmpty())
        version.value++
        emotes.forChannel("two")
        assertEquals(5, reads)
    }
}
