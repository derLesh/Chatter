package me.lesh.chatter.ui.chat

import androidx.compose.ui.graphics.Color
import me.lesh.chatter.chat.ReplyInfo
import me.lesh.chatter.settings.SpecialMessage
import me.lesh.chatter.settings.TimestampFormat
import me.lesh.chatter.ui.theme.NameColorPalette
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockedInReplyTest {
    private val style = ChatStyle(
        fontSize = 14f,
        timestamps = TimestampFormat.Off,
        dark = true,
        secondaryText = Color.Gray,
        linkColor = Color.Blue,
        mentionBackground = Color.Red,
        alternateBackground = null,
        noticeBackground = Color.Blue,
        firstMessageBackground = Color.Magenta,
        accent = Color.Blue,
        nameColors = NameColorPalette.HslLuma,
        nicknames = mapOf("blocked" to "A nickname"),
        blocked = setOf("blocked"),
        haptics = false,
        imageHosts = emptyList(),
        highlightedBackground = Color.Blue,
        specialMessages = SpecialMessage.entries.toSet(),
        background = Color.Black,
    )

    private fun replyTo(login: String, name: String = login) = ReplyInfo("1", login, name, "words", threadId = "1")

    @Test
    fun onlyAReplyToABlockedPersonIsCovered() {
        assertTrue(style.answersBlocked(replyTo("blocked", "ブロック")))
        assertTrue(style.answersBlocked(replyTo("Blocked")))
        assertFalse(style.answersBlocked(replyTo("someone", "blocked")))
    }

    @Test
    fun anUnblockedPersonShowsAgain() {
        assertFalse(style.copy(blocked = emptySet()).answersBlocked(replyTo("blocked")))
    }
}
