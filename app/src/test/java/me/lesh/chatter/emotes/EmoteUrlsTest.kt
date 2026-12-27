package me.lesh.chatter.emotes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Emote sizes in the URLs; each provider encodes them differently. */
class EmoteUrlsTest {
    private fun emote(url: String, provider: EmoteProvider) = Emote("e", "1", url, provider)

    @Test
    fun smallUrlAsksEveryProviderForItsSmallestSize() {
        assertEquals(
            "https://static-cdn.jtvnw.net/emoticons/v2/25/default/dark/1.0",
            emote(twitchEmoteUrl("25"), EmoteProvider.Twitch).smallUrl,
        )
        assertEquals(
            "https://cdn.7tv.app/emote/abc/1x.webp",
            emote("https://cdn.7tv.app/emote/abc/2x.webp", EmoteProvider.SevenTv).smallUrl,
        )
        assertEquals(
            "https://cdn.betterttv.net/emote/abc/1x.webp",
            emote("https://cdn.betterttv.net/emote/abc/2x.webp", EmoteProvider.Bttv).smallUrl,
        )
        assertEquals(
            "https://cdn.frankerfacez.com/emote/42/1",
            emote("https://cdn.frankerfacez.com/emote/42/2", EmoteProvider.Ffz).smallUrl,
        )
        assertEquals(
            "https://cdn.frankerfacez.com/emote/42/animated/1",
            emote("https://cdn.frankerfacez.com/emote/42/animated/2", EmoteProvider.Ffz).smallUrl,
        )
    }

    @Test
    fun anFfzEmoteWithOnlyOneSizeStaysAsItIs() {
        val url = "https://cdn.frankerfacez.com/emote/42/1"
        assertEquals(url, emote(url, EmoteProvider.Ffz).smallUrl)
    }

    @Test
    fun everyProviderHasAStillFileInEachSize() {
        val twitch = Emote("e", "emotesv2_a", twitchEmoteUrl("emotesv2_a"), EmoteProvider.Twitch)
        assertStill(twitch, twitch.url, "https://static-cdn.jtvnw.net/emoticons/v2/emotesv2_a/static/dark/2.0")
        assertStill(twitch, twitch.smallUrl, "https://static-cdn.jtvnw.net/emoticons/v2/emotesv2_a/static/dark/1.0")

        val sevenTv = emote("https://cdn.7tv.app/emote/abc/2x.webp", EmoteProvider.SevenTv).copy(animated = true)
        assertStill(sevenTv, sevenTv.url, "https://cdn.7tv.app/emote/abc/2x_static.webp")
        assertStill(sevenTv, sevenTv.smallUrl, "https://cdn.7tv.app/emote/abc/1x_static.webp")
        assertStill(sevenTv, sevenTv.largeUrl, "https://cdn.7tv.app/emote/abc/4x_static.webp")

        val bttv = emote("https://cdn.betterttv.net/emote/abc/2x.webp", EmoteProvider.Bttv).copy(animated = true)
        assertStill(bttv, bttv.url, "https://cdn.betterttv.net/emote/abc/static/2x.webp")
        assertStill(bttv, bttv.smallUrl, "https://cdn.betterttv.net/emote/abc/static/1x.webp")
        assertStill(bttv, bttv.largeUrl, "https://cdn.betterttv.net/emote/abc/static/3x.webp")

        val ffz = emote("https://cdn.frankerfacez.com/emote/42/animated/2", EmoteProvider.Ffz)
        assertStill(ffz, ffz.url, "https://cdn.frankerfacez.com/emote/42/2")
        assertStill(ffz, ffz.smallUrl, "https://cdn.frankerfacez.com/emote/42/1")
    }

    @Test
    fun aCheermoteHasAStillFile() {
        val cheer = emote("https://d3aqoihi2n8ty8.cloudfront.net/actions/cheer/dark/animated/100/2.gif", EmoteProvider.Twitch)
        assertStill(cheer, cheer.url, "https://d3aqoihi2n8ty8.cloudfront.net/actions/cheer/dark/static/100/2.png")
    }

    @Test
    fun anEmoteNotKnownToMoveIsAskedForNoStillFile() {
        listOf(
            emote("https://cdn.7tv.app/emote/abc/2x.webp", EmoteProvider.SevenTv),
            emote("https://cdn.betterttv.net/emote/abc/2x.webp", EmoteProvider.Bttv),
            emote("https://cdn.frankerfacez.com/emote/42/2", EmoteProvider.Ffz),
            Emote("Kappa", "25", twitchEmoteUrl("25"), EmoteProvider.Twitch),
        ).forEach { assertNull(it.stillOf(it.url)) }
    }

    private fun assertStill(emote: Emote, address: String, still: String) = assertEquals(still, emote.stillOf(address))
}
