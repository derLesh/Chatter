package me.lesh.chatter.ui.inbox

import me.lesh.chatter.util.INBOX_TAB_MENTIONS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InboxNavigationTest {
    private val inbox = InboxNavigation()

    @Test
    fun `a conversation opened before the first account is known stays open`() {
        inbox.openWhisper("Someone", userId = "1", displayName = null)
        inbox.useAccount("me")
        assertEquals("someone", inbox.whisperTarget.value?.login)
    }

    @Test
    fun `logging out closes the open conversation`() {
        inbox.useAccount("me")
        inbox.openWhisper("someone", userId = "1", displayName = null, at = "w1")
        inbox.useAccount(null)
        assertNull(inbox.whisperTarget.value)
        assertNull(inbox.requestedWhisper.value)
    }

    @Test
    fun `switching to another account closes the open conversation`() {
        inbox.useAccount("me")
        inbox.openWhisper("someone", userId = "1", displayName = null)
        inbox.useAccount("other")
        assertNull(inbox.whisperTarget.value)
    }

    @Test
    fun `opening a tab closes the conversation above it`() {
        inbox.openWhisper("someone", userId = "1", displayName = null)
        inbox.openTab(INBOX_TAB_MENTIONS)
        assertNull(inbox.whisperTarget.value)
        assertEquals(INBOX_TAB_MENTIONS, inbox.requestedTab.value)
    }

    @Test
    fun `the same account again keeps the conversation`() {
        inbox.useAccount("me")
        inbox.openWhisper("someone", userId = "1", displayName = null)
        inbox.useAccount("me")
        assertEquals("someone", inbox.whisperTarget.value?.login)
    }
}
