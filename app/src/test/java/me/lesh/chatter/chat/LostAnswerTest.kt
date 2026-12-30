package me.lesh.chatter.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** The phone changes networks right after a message went out, so Twitch's answer to it never arrives. */
@OptIn(ExperimentalCoroutinesApi::class)
class LostAnswerTest : JoinGapSetup() {
    private val handedBack = mutableListOf<String>()

    @Before
    fun openTheChat() {
        openApp()
        say("c1", "first")
        pass(15_000)
        scope.launch { chat.refused.collect { handedBack += it.sendId } }
    }

    private fun send(sendId: String, text: String = "hello") {
        scope.launch { chat.send("c1", text, replyTo = null, sendId = sendId, account = "9") }
        pass(100)
    }

    private fun ownLine(id: String, text: String) = "@id=$id;tmi-sent-ts=${phoneTime()};user-id=9 :me!me@me PRIVMSG #c1 :$text"

    /** Everybody else reads it, and the history service has it. */
    private fun twitchTakes(id: String, text: String = "hello") {
        said += Said("c1", phoneTime(), ownLine(id, text))
    }

    private fun changeNetwork() {
        connection.setNetwork(2, validated = true)
        confirmed.clear()
        pass(300)
        welcome()
    }

    /** The user's messages in the chat, and whether each is struck out. */
    private fun own(): List<Pair<String, Boolean>> {
        var found = emptyList<ChatItem>()
        scope.launch { found = chat.messagesFrom("c1", "me") }
        pass(100)
        return found.map { it.id to it.deleted }
    }

    private fun assertSent(vararg ids: String) {
        assertEquals(ids.map { it to false }, own())
        assertEquals("nothing to send again", emptyList<String>(), handedBack)
        assertEquals("no line says that Twitch did not confirm it", 0, noticesIn("c1").size)
    }

    @Test
    fun aMessageTheHistoryBringsBackCountsAsSent() {
        send("mine")
        twitchTakes("real")
        changeNetwork()
        pass(2_000)
        assertSent("real")
        pass(20_000)
        assertSent("real")
    }

    @Test
    fun aReplyFromANotificationIsConfirmedByTheHistory() {
        val answer = scope.async { chat.sendAndHearBack("c1", "hello", account = "9", maxWaitMs = 20_000) }
        pass(100)
        twitchTakes("real")
        changeNetwork()
        pass(20_000)
        assertEquals(TwitchAnswer.Taken, answer.getCompleted())
    }

    @Test
    fun aMessageTwitchNeverGotIsStillHandedBack() {
        send("mine")
        changeNetwork()
        pass(20_000)
        assertEquals(listOf("mine"), handedBack)
        assertEquals(listOf("local-mine" to true), own())
        assertEquals(1, noticesIn("c1").size)
    }

    @Test
    fun oneLineOfTheHistoryStandsForOneOfTwoEqualMessages() {
        send("one")
        twitchTakes("real")
        send("two")
        // A viewer's second message waits a second.
        pass(1_500)
        changeNetwork()
        pass(20_000)
        assertEquals(listOf("two"), handedBack)
        assertEquals(listOf("real" to false, "local-two" to true), own())
    }

    @Test
    fun twoEqualMessagesTwitchTookAreBothSent() {
        send("one")
        twitchTakes("real1")
        send("two")
        // A viewer's second message waits a second.
        pass(1_500)
        twitchTakes("real2", "hello" + RepeatedMessages.SUFFIX)
        changeNetwork()
        pass(20_000)
        assertSent("real1", "real2")
    }

    /** Written on a PC while this phone's connection was already dead. */
    @Test
    fun anOlderMessageWithTheSameWordsIsNotTakenForIt() {
        twitchTakes("older")
        pass(10_000)
        send("mine")
        changeNetwork()
        pass(20_000)
        assertEquals(listOf("mine"), handedBack)
        assertEquals(listOf("older" to false, "local-mine" to true), own())
    }

    /** Twitch only got to it once the new connection was up, and sends it there like any other. */
    @Test
    fun aMessageThatComesBackLiveCountsAsSent() {
        send("mine")
        changeNetwork()
        pass(1_000)
        transmit("c1", ownLine("real", "hello"))
        pass(20_000)
        assertSent("real")
    }
}
