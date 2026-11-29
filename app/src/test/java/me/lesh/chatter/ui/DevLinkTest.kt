package me.lesh.chatter.ui

import me.lesh.chatter.util.INBOX_TAB_MENTIONS
import me.lesh.chatter.util.INBOX_TAB_SAVED
import me.lesh.chatter.util.INBOX_TAB_WHISPERS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DevLinkTest {
    @Test
    fun opensTheChatOrOneOfItsChannels() {
        assertEquals(DevLink.Chat(null), DevLink.parse("chatter-dev://chat"))
        assertEquals(DevLink.Chat("xqc"), DevLink.parse("chatter-dev://chat/XQC"))
        assertEquals(DevLink.ChannelPage("xqc"), DevLink.parse("chatter-dev://channel/xqc/"))
    }

    @Test
    fun opensTheInboxOnATab() {
        assertEquals(DevLink.Inbox(INBOX_TAB_MENTIONS), DevLink.parse("chatter-dev://inbox"))
        assertEquals(DevLink.Inbox(INBOX_TAB_WHISPERS), DevLink.parse("chatter-dev://inbox/whispers"))
        assertEquals(DevLink.Inbox(INBOX_TAB_SAVED), DevLink.parse("chatter-dev://inbox/saved"))
    }

    @Test
    fun opensASettingsPageAndThePageWithin() {
        assertEquals(DevLink.Settings(null, null), DevLink.parse("chatter-dev://settings"))
        assertEquals(DevLink.Settings(SettingsPage.Storage, null), DevLink.parse("chatter-dev://settings/storage"))
        assertEquals(
            DevLink.Settings(SettingsPage.Filters, SettingsSubPage.MuteKeywords),
            DevLink.parse("chatter-dev://settings/filters/mute-keywords"),
        )
        assertEquals(DevLink.Settings(null, SettingsSubPage.Log), DevLink.parse("chatter-dev://settings/log?x=1"))
    }

    @Test
    fun aLinkNamingNoScreenOpensNothing() {
        assertNull(DevLink.parse("chatter://login?token=abc"))
        assertNull(DevLink.parse("chatter-dev://"))
        assertNull(DevLink.parse("chatter-dev://settings/nowhere"))
        assertNull(DevLink.parse("chatter-dev://settings/about/storage"))
        assertNull(DevLink.parse("chatter-dev://inbox/drafts"))
        assertNull(DevLink.parse("chatter-dev://chat/a/b"))
    }
}
