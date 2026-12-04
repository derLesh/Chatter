package me.lesh.chatter.chat

import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.irc.IrcMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What an answer of the recent-messages service deletes. Times are in milliseconds; the service
 * receives everything [DELAY] after Twitch sent it.
 */
class HistoryLinesTest {
    private val builder = MessageBuilder(
        object : EmoteSource {
            override fun lookup(channelId: String?, word: String): Emote? = null
            override fun lookupOwnTwitch(channelId: String?, word: String): Emote? = null
        },
        { _, _, _ -> emptyList() },
    )

    private fun times(at: Int) = "tmi-sent-ts=$at;rm-received-ts=${at + DELAY};historical=1"
    private fun privmsg(id: String, login: String, at: Int, deleted: Boolean = false) =
        "@id=$id;${if (deleted) "rm-deleted=1;" else ""}${times(at)} :$login!$login@$login.tmi.twitch.tv PRIVMSG #a :hello"
    private fun timeout(login: String, at: Int) = "@ban-duration=1;${times(at)} :tmi.twitch.tv CLEARCHAT #a $login"
    private fun deletion(id: String, at: Int) = "@target-msg-id=$id;${times(at)} :tmi.twitch.tv CLEARMSG #a :hello"
    private fun chatCleared(at: Int) = "@${times(at)} :tmi.twitch.tv CLEARCHAT #a"

    private fun built(line: String, historical: Boolean) =
        builder.build(IrcMessage.parse(line)!!, "", null, MentionMatcher("", emptyList()), historical)!!

    private fun live(id: String, login: String, at: Int) = built(privmsg(id, login, at), historical = false)

    /** The ids of the messages in [lines] that are deleted. */
    private fun deletedIn(vararg lines: String): List<String> = items(*lines).filter { it.deleted }.map { it.id }

    private fun items(vararg lines: String) =
        HistoryLines(lines.toList()).items { builder.build(it, "", null, MentionMatcher("", emptyList()), historical = true) }

    @Test
    fun aMessageTheServiceMarksIsDeleted() {
        assertEquals(listOf("1"), deletedIn(privmsg("1", "bob", 1_000, deleted = true), privmsg("2", "bob", 2_000)))
        assertEquals(
            "a resub has a text of its own",
            listOf("3"),
            deletedIn("@id=3;msg-id=resub;login=bob;rm-deleted=1;${times(1_000)} :tmi.twitch.tv USERNOTICE #a :hello"),
        )
    }

    @Test
    fun onlyMessagesAreKeptToShow() {
        val shown = items(privmsg("1", "bob", 1_000), timeout("bob", 2_000), deletion("1", 3_000), chatCleared(4_000))
        assertEquals(listOf("1"), shown.map { it.id })
    }

    @Test
    fun aDeletionReachesAMessageTheChatAlreadyHad() {
        val history = HistoryLines(listOf(deletion("1", 5_000)))
        assertTrue(history.deletes(live("1", "bob", 1_000)))
        assertFalse(history.deletes(live("2", "bob", 1_000)))
    }

    @Test
    fun aTimeoutDeletesOnlyWhatWasWrittenBeforeIt() {
        val history = HistoryLines(listOf(timeout("bob", 5_000)))
        assertTrue(history.deletes(live("1", "bob", 4_999)))
        assertFalse("back from the timeout", history.deletes(live("2", "bob", 5_001)))
        assertFalse("somebody else", history.deletes(live("3", "alice", 4_999)))

        assertEquals(
            listOf("1"),
            deletedIn(privmsg("1", "bob", 4_999), timeout("bob", 5_000), privmsg("2", "bob", 5_001)),
        )
    }

    @Test
    fun theLastOfTwoTimeoutsCounts() {
        val history = HistoryLines(listOf(timeout("bob", 5_000), timeout("bob", 9_000)))
        assertTrue(history.deletes(live("1", "bob", 7_000)))
        assertFalse(history.deletes(live("2", "bob", 9_001)))
    }

    /** As when it happens live: the service marks these, but nobody meant the single messages. */
    @Test
    fun aClearedChatStaysReadable() {
        assertEquals(
            listOf("2", "4"),
            deletedIn(
                privmsg("1", "bob", 1_000, deleted = true),
                privmsg("2", "eve", 2_000, deleted = true),
                timeout("eve", 2_500),
                chatCleared(3_000),
                privmsg("4", "bob", 4_000, deleted = true),
            ),
        )
    }

    private companion object {
        const val DELAY = 80
    }
}
