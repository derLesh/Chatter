package me.lesh.chatter.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The search on the whispers tab finds people by any of their names and whispers by their text. */
class WhisperSearchTest {
    private fun whisper(id: String, login: String, text: String, timestamp: Long, name: String = login, outgoing: Boolean = false) =
        InboxWhisper(id = id, login = login, userId = "id-$login", displayName = name, text = text, timestamp = timestamp, outgoing = outgoing)

    private val conversations = conversationsOf(
        listOf(
            whisper("4", "mila", "Bis morgen beim Turnier", timestamp = 40, name = "Mila"),
            whisper("3", "bytebaron", "Wann fängt das Turnier an?", timestamp = 30, name = "ByteBaron"),
            whisper("2", "bytebaron", "Ich schicke dir den Link", timestamp = 20, outgoing = true),
            whisper("1", "mila", "Hallo!", timestamp = 10, name = "Mila"),
        ),
    )

    @Test
    fun findsPeopleByDisplayNameLoginAndNickname() {
        assertEquals(listOf("bytebaron"), searchWhispers(conversations, "Baron", emptyMap()).people.map { it.login })
        assertEquals(listOf("mila"), searchWhispers(conversations, "MIL", emptyMap()).people.map { it.login })
        assertEquals(listOf("bytebaron"), searchWhispers(conversations, "bert", mapOf("bytebaron" to "Bert")).people.map { it.login })
    }

    @Test
    fun ignoresAnAtBeforeAName() {
        assertEquals(listOf("mila"), searchWhispers(conversations, "@mila", emptyMap()).people.map { it.login })
    }

    @Test
    fun findsWhispersFromBothSidesNewestFirst() {
        val found = searchWhispers(conversations, "turnier", emptyMap()).whispers
        assertEquals(listOf("4", "3"), found.map { it.whisper.id })
        assertEquals(listOf("mila", "bytebaron"), found.map { it.conversation.login })
        assertEquals(listOf("2"), searchWhispers(conversations, "link", emptyMap()).whispers.map { it.whisper.id })
    }

    @Test
    fun findsNothingForABlankQuery() {
        assertTrue(searchWhispers(conversations, "  ", emptyMap()).isEmpty)
        assertTrue(searchWhispers(conversations, "@", emptyMap()).people.isEmpty())
    }

    @Test
    fun excerptKeepsAMatchNearTheStart() {
        assertEquals("Wann fängt das Turnier an?", excerptAround("Wann fängt das Turnier an?", "turnier"))
    }

    @Test
    fun excerptStartsAtAWordBeforeALateMatch() {
        val text = "Ich habe lange überlegt, was ich sagen soll, aber jetzt weiß ich es: das Turnier war super"
        assertEquals("…jetzt weiß ich es: das Turnier war super", excerptAround(text, "Turnier"))
    }

    @Test
    fun excerptCutsALongWordWithoutSpaces() {
        val text = "a".repeat(40) + "match"
        assertEquals("…" + "a".repeat(24) + "match", excerptAround(text, "match"))
    }
}
