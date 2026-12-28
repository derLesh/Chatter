package me.lesh.chatter.chat

import me.lesh.chatter.irc.IrcMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InboxWhisperTest {
    private fun whisper(line: String) = InboxWhisper.from(IrcMessage.parse(line)!!)

    @Test
    fun readsSenderAndText() {
        val w = whisper(
            "@badges=;color=#FF0000;display-name=Friend;message-id=7;thread-id=12-34;user-id=12 " +
                ":friend!friend@friend.tmi.twitch.tv WHISPER lukas :are you there?",
        )!!
        assertEquals("friend", w.login)
        assertEquals("Friend", w.displayName)
        assertEquals("are you there?", w.text)
        assertEquals(0xFFFF0000.toInt(), w.color)
        assertEquals("12-34-7", w.id)
    }

    @Test
    fun fallsBackToTheLoginWhenTagsAreMissing() {
        val w = whisper(":friend!friend@friend.tmi.twitch.tv WHISPER lukas :hi")!!
        assertEquals("friend", w.displayName)
        assertNull(w.color)
    }

    @Test
    fun keepsTheEmotePositions() {
        val w = whisper("@emotes=25:0-4;user-id=12 :friend!friend@friend.tmi.twitch.tv WHISPER lukas :Kappa hi")!!
        assertEquals("25:0-4", w.emotes)
        assertNull("an empty tag is none", whisper("@emotes= :friend!friend@friend.tmi.twitch.tv WHISPER lukas :hi")!!.emotes)
    }

    @Test
    fun ignoresALineWithoutText() {
        assertNull(whisper(":friend!friend@friend.tmi.twitch.tv WHISPER lukas"))
    }
}
