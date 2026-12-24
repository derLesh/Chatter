package me.lesh.chatter.ui.chat

import me.lesh.chatter.emotes.Emoji
import me.lesh.chatter.emotes.EmojiGroup
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.EmoteProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class PickerListsTest {
    private fun emote(name: String, provider: EmoteProvider, isChannel: Boolean = false) =
        Emote(name, name, "", provider, isChannel = isChannel)

    private val emotes = listOf(
        emote("Kappa", EmoteProvider.Twitch),
        emote("zulul", EmoteProvider.SevenTv, isChannel = true),
        emote("EZ", EmoteProvider.SevenTv),
        emote("Clap", EmoteProvider.SevenTv, isChannel = true),
        emote("monkaS", EmoteProvider.Bttv),
    )
    private val emoji = listOf(Emoji("😄", EmojiGroup.Smileys, listOf("smile")))

    private fun PickerTab.names() = sections.flatMap { it.items }.map {
        when (it) {
            is PickerItem.EmoteItem -> it.emote.name
            is PickerItem.EmojiItem -> it.emoji.value
        }
    }

    @Test
    fun aPickChangesOnlyTheRecentTab() {
        val lists = PickerLists.of(emotes, emptyMap(), emoji)
        val before = lists.tabs(listOf("Kappa"))
        val after = lists.tabs(listOf("😄", "Kappa"))
        assertEquals(listOf("Kappa"), before[0].names())
        assertEquals(listOf("😄", "Kappa"), after[0].names())
        before.drop(1).zip(after.drop(1)).forEach { (old, new) -> assertSame(old, new) }
    }

    @Test
    fun openingThePickerAgainSortsNothingAnew() {
        val lists = PickerLists.of(emotes, emptyMap(), emoji)
        assertSame(lists, PickerLists.of(emotes.toList(), emptyMap(), emoji.toList()))
        assertNotSame(lists, PickerLists.of(emotes.drop(1), emptyMap(), emoji))
    }

    @Test
    fun aProvidersTabStartsWithTheChannelsEmotes() {
        assertEquals(listOf("Clap", "zulul", "EZ"), PickerLists.of(emotes, emptyMap(), emoji).tabs(emptyList())[2].names())
    }

    @Test
    fun aRecentEmoteThatIsNotThereAnymoreIsLeftOut() {
        assertEquals(listOf("EZ"), PickerLists.of(emotes, emptyMap(), emoji).tabs(listOf("gone", "EZ"))[0].names())
    }
}
