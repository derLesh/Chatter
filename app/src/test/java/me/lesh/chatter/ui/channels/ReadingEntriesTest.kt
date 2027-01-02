package me.lesh.chatter.ui.channels

import me.lesh.chatter.R
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingEntriesTest {
    private val opened = mutableListOf<String>()

    private fun entries(moderates: Boolean, listsChatters: Boolean) = readingEntries(
        moderates = moderates,
        listsChatters = listsChatters,
        onSearch = { opened += "search" },
        onModActivity = { opened += "activity" },
        onChatters = { opened += "chatters" },
    )

    @Test
    fun `everyone can search, also a login too old to list chatters`() {
        assertEquals(listOf(R.string.chat_search_title), entries(moderates = false, listsChatters = true).map { it.label })
        assertEquals(
            listOf(R.string.chat_search_title, R.string.mod_activity_title),
            entries(moderates = true, listsChatters = false).map { it.label },
        )
    }

    @Test
    fun `a mod reaches everything that only reads`() {
        entries(moderates = true, listsChatters = true).forEach { it.onClick() }
        assertEquals(listOf("search", "activity", "chatters"), opened)
    }
}
