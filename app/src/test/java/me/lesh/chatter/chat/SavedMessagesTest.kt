package me.lesh.chatter.chat

import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.testing.MemoryStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedMessagesTest {
    private fun message(id: String, text: String = "hi") = SavedMessage(id, "forsen", "a", "A", text, 0)

    @Test
    fun theNewestComesFirstAndASecondSaveKeepsOne() = runTest {
        val saved = SavedMessages(MemoryStore(), backgroundScope)
        saved.save(message("1"))
        saved.save(message("2"))
        assertTrue(saved.save(message("1")))
        runCurrent()
        assertEquals(listOf("2", "1"), saved.messages.value.map { it.id })
    }

    @Test
    fun aFullListTakesNoMoreAndKeepsItsOldest() = runTest {
        val saved = SavedMessages(MemoryStore(), backgroundScope)
        saved.replaceAll((1..SavedMessages.MAX_MESSAGES).map { message("$it") }, null)
        assertFalse(saved.save(message("new")))
        runCurrent()
        assertEquals(SavedMessages.MAX_MESSAGES, saved.messages.value.size)
        assertEquals("1", saved.messages.value.first().id)
    }

    @Test
    fun removingTakesOnlyThatOne() = runTest {
        val saved = SavedMessages(MemoryStore(), backgroundScope)
        saved.save(message("1"))
        saved.save(message("2"))
        saved.remove("1")
        runCurrent()
        assertEquals(listOf("2"), saved.messages.value.map { it.id })
    }

    @Test
    fun snippetsAreTrimmedKeptOnceAndEdited() = runTest {
        val saved = SavedMessages(MemoryStore(), backgroundScope)
        assertFalse(saved.putSnippet("   "))
        assertTrue(saved.putSnippet(" hello chat "))
        assertTrue(saved.putSnippet("hello chat"))
        runCurrent()
        val hello = saved.snippets.value.single()
        assertEquals("hello chat", hello.text)

        saved.putSnippet("hi chat", hello.id)
        runCurrent()
        assertEquals(listOf(Snippet(hello.id, "hi chat")), saved.snippets.value)

        saved.removeSnippet(hello.id)
        runCurrent()
        assertTrue(saved.snippets.value.isEmpty())
    }

    @Test
    fun anEditMatchingAnotherSnippetKeepsBoth() = runTest {
        val saved = SavedMessages(MemoryStore(), backgroundScope)
        saved.putSnippet("hello")
        saved.putSnippet("bye")
        runCurrent()
        val bye = saved.snippets.value.first { it.text == "bye" }
        assertTrue(saved.putSnippet("hello", bye.id))
        runCurrent()
        assertEquals(listOf("hello", "hello"), saved.snippets.value.map { it.text })
    }

    @Test
    fun aSnippetIsCutToWhatTwitchTakes() = runTest {
        val saved = SavedMessages(MemoryStore(), backgroundScope)
        saved.putSnippet("a".repeat(600))
        runCurrent()
        assertEquals(SendLimits.MAX_LENGTH, saved.snippets.value.single().text.length)
    }

    @Test
    fun aSnippetOfEmojiIsCutBetweenThem() = runTest {
        val grin = String(Character.toChars(0x1F600))
        val saved = SavedMessages(MemoryStore(), backgroundScope)
        saved.putSnippet(grin.repeat(600))
        runCurrent()
        assertEquals(grin.repeat(SendLimits.MAX_LENGTH), saved.snippets.value.single().text)
    }

    @Test
    fun fullSnippetsTakeNoMore() = runTest {
        val saved = SavedMessages(MemoryStore(), backgroundScope)
        saved.replaceAll(null, (1..SavedMessages.MAX_SNIPPETS).map { Snippet("$it", "text $it") })
        assertFalse(saved.putSnippet("one more"))
        // Editing still works when full.
        assertTrue(saved.putSnippet("changed", "1"))
    }

    @Test
    fun aListItCannotReadIsNotWrittenOver() = runTest {
        val store = MemoryStore(preferencesOf(stringPreferencesKey("saved_messages") to "not json"))
        val saved = SavedMessages(store, backgroundScope)
        assertFalse(saved.save(message("1")))
        assertEquals("not json", store.data.first()[stringPreferencesKey("saved_messages")])
    }

    @Test
    fun twitchEmotesAreReadFromTheDrawnMessage() {
        val kappa = Emote("Kappa", "25", "https://static-cdn.jtvnw.net/emoticons/v2/25/default/dark/1.0", EmoteProvider.Twitch)
        val kekw = Emote("KEKW", "abc", "https://cdn.7tv.app/emote/abc/1x.webp", EmoteProvider.SevenTv)
        val body = MessageBody.of(listOf(Segment.EmoteSeg(kappa), Segment.Text(" "), Segment.EmoteSeg(kekw)))
        val item = ChatItem("1", "forsen", MessageKind.Action, 5, login = "a", displayName = "A", body = body, text = "Kappa KEKW")
        val saved = SavedMessage.of(item)
        assertEquals(mapOf("Kappa" to "25"), saved.emotes)
        assertTrue(saved.action)
        assertEquals("/me Kappa KEKW", saved.typed)
    }

    @Test
    fun emotesTagCountsCodePoints() {
        // The emoji is two chars but one code point, as Twitch counts.
        val saved = SavedMessage("1", "forsen", "a", "A", "😀 Kappa hi Kappa", 0, emotes = mapOf("Kappa" to "25"))
        assertEquals("25:2-6,11-15", saved.emotesTag())
    }

    @Test
    fun emotesTagIsNullWithoutTwitchEmotes() {
        assertNull(message("1", "KEKW").emotesTag())
        assertNull(SavedMessage("1", "forsen", "a", "A", "nothing here", 0, emotes = mapOf("Kappa" to "25")).emotesTag())
    }
}
