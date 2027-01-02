package me.lesh.chatter.net

import org.junit.Assert.assertEquals
import org.junit.Test

class HelixChatterPageTest {
    @Test
    fun aPageCountsEveryoneInTheChat() {
        val json = """
            {"data":[{"user_id":"42","user_login":"viewer","user_name":"Viewer"}],
             "pagination":{"cursor":"abc"},"total":8}
        """
        val page = AppJson.decodeFromString<HelixPage<HelixChatter>>(json)
        assertEquals(listOf(HelixChatter("42", "viewer", "Viewer")), page.data)
        assertEquals("abc", page.pagination?.cursor)
        assertEquals(8, page.total)
    }
}
