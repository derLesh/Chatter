package me.lesh.chatter.ui

import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.SearchHit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Opening the chat search, leaving it for a message it found, and coming back to it. */
class ChatSearchControllerTest {
    private val opened = mutableListOf<String>()
    private val search = ChatSearchController { channel, id -> opened += "$channel/$id" }

    @Test
    fun opensANewSearchOfThePage() {
        search.open("a")
        val session = search.session.value!!
        assertEquals("a", session.page)
        assertEquals("", session.query)
        assertTrue(session.shown)
    }

    @Test
    fun keepsWhatWasTypedWhenTheSamePageOpensItAgain() {
        search.open("a")
        search.change { it.copy(query = "hello") }
        search.hide()
        search.open("a")
        assertEquals("hello", search.session.value!!.query)
        assertTrue(search.session.value!!.shown)
    }

    @Test
    fun anotherPageStartsANewSearch() {
        search.open("a")
        val first = search.session.value!!
        search.change { it.copy(query = "hello") }
        search.open("b")
        val second = search.session.value!!
        assertEquals("b", second.page)
        assertEquals("", second.query)
        assertNotEquals(first.key, second.key)
    }

    @Test
    fun aSearchOfEveryPageStaysOnAnyPage() {
        search.open("a")
        search.change { it.copy(query = "hello", allChannels = true) }
        search.open("b")
        assertEquals("hello", search.session.value!!.query)
        assertEquals("a", search.session.value!!.page)
    }

    @Test
    fun aHitHidesTheSearchAndOpensItsMessage() {
        search.open("a")
        search.openHit(SearchHit("a", ChatItem(id = "m1", channel = "a", kind = MessageKind.Chat, timestamp = 0)))
        assertFalse(search.session.value!!.shown)
        assertEquals(listOf("a/m1"), opened)

        search.returnTo()
        assertTrue(search.session.value!!.shown)
    }

    @Test
    fun changesNothingWithoutASearch() {
        search.change { it.copy(query = "hello") }
        search.returnTo()
        assertNull(search.session.value)
    }

    @Test
    fun aRemovedPageTakesItsSearchAlong() {
        search.open("a")
        search.endFor("b")
        assertEquals("a", search.session.value!!.page)
        search.endFor("a")
        assertNull(search.session.value)
    }
}
