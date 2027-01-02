package me.lesh.chatter.emotes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProviderEmotesTest {
    private fun emote(name: String, provider: EmoteProvider) =
        Emote(name, "$provider-$name", "https://example.invalid/$name", provider)

    private fun scope(vararg emotes: Emote) = ProviderEmotes(
        ffz = emotes.filter { it.provider == EmoteProvider.Ffz }.associateBy { it.name },
        bttv = emotes.filter { it.provider == EmoteProvider.Bttv }.associateBy { it.name },
        sevenTv = emotes.filter { it.provider == EmoteProvider.SevenTv }.associateBy { it.name },
    )

    @Test
    fun aSevenTvRemovalLeavesTheBttvEmote() {
        val before = scope(emote("susge", EmoteProvider.Bttv), emote("susge", EmoteProvider.SevenTv))
        val after = before.withSevenTv(emptyMap())
        assertEquals(EmoteProvider.Bttv, after.byName["susge"]?.provider)
        assertNull(after.sevenTv["susge"])
    }
}
