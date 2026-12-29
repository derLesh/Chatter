package me.lesh.chatter.ui.chat

import me.lesh.chatter.R
import me.lesh.chatter.chat.EmoteSource
import me.lesh.chatter.chat.MentionMatcher
import me.lesh.chatter.chat.MessageBuilder
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.irc.IrcMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EmoteOriginTest {
    private val noEmotes = object : EmoteSource {
        override fun lookup(channelId: String?, word: String): Emote? = null
        override fun lookupOwnTwitch(channelId: String?, word: String): Emote? = null
    }

    @Test
    fun aSubscriberEmoteInSomebodyElsesMessageIsNotCalledGlobal() {
        val line = "@emotes=emotesv2_1:0-6;id=1;display-name=Friend :friend!friend@friend.tmi.twitch.tv PRIVMSG #forsen :forsenE"
        val item = MessageBuilder(noEmotes, { _, _, _ -> emptyList() })
            .build(IrcMessage.parse(line)!!, "lukas", "1", MentionMatcher("lukas", emptyList()))!!
        assertNull((item.segments.single() as Segment.EmoteSeg).emote.origin)
    }

    @Test
    fun whatIsKnownIsSaid() {
        assertEquals(R.string.emote_channel, Emote("forsenE", "1", "", EmoteProvider.Twitch, isChannel = true).origin)
        assertEquals(R.string.emote_channel, Emote("forsenPls", "1", "", EmoteProvider.SevenTv, isChannel = true).origin)
        assertEquals(R.string.emote_global, Emote("EZ", "1", "", EmoteProvider.SevenTv).origin)
    }
}
