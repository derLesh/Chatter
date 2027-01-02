package me.lesh.chatter.ui.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.style.TextDecoration
import me.lesh.chatter.badges.Badge
import me.lesh.chatter.badges.BadgeProvider
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageBody
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.ReplyInfo
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.settings.DeletedMessages
import me.lesh.chatter.settings.TimestampFormat
import me.lesh.chatter.ui.theme.NameColorPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is left of a deleted message in its row, for each way to show one. */
class DeletedLineTest {
    private fun style(look: DeletedMessages) = ChatStyle(
        fontSize = 14f,
        timestamps = TimestampFormat.Off,
        dark = true,
        secondaryText = Color.Gray,
        linkColor = Color.Blue,
        mentionBackground = Color.Red,
        alternateBackground = null,
        noticeBackground = Color.Red,
        firstMessageBackground = Color.Red,
        accent = Color.Blue,
        nameColors = NameColorPalette.HslLuma,
        nicknames = emptyMap(),
        haptics = false,
        imageHosts = listOf("example.com"),
        gifs = true,
        deletedMessages = look,
        deletedText = "Message deleted",
        deletedByText = "Message deleted by %1${'$'}s",
        deletedByNote = "(deleted by %1${'$'}s)",
    )

    private val message = ChatItem(
        id = "1", channel = "forsen", kind = MessageKind.Chat, timestamp = 0, login = "bob", displayName = "Bob",
        text = "secret Kappa https://example.com/a.png",
        body = MessageBody.of(
            listOf(
                Segment.Text("secret "),
                Segment.EmoteSeg(Emote("Kappa", "25", "https://example.com/25", EmoteProvider.Twitch)),
                Segment.Link("https://example.com/a.png", "https://example.com/a.png"),
                Segment.Gif("https://example.com/a.gif", "[GIF]"),
            ),
            badges = listOf(Badge("https://example.com/b", "Subscriber", BadgeProvider.Twitch, "subscriber")),
        ),
        deleted = true,
    )

    private fun line(look: DeletedMessages, item: ChatItem = message) = buildLine(item, style(look), onName = null, channel = null)

    private fun BuiltLine.isStruckThrough() = text.spanStyles.any { it.item.textDecoration == TextDecoration.LineThrough }

    @Test
    fun aQuoteShowsDeletedWordsOnlyWhereTheMessageItselfDoes() {
        fun answer(channel: String, parentDeleted: Boolean = true) = message.copy(
            channel = channel,
            deleted = false,
            reply = ReplyInfo("0", "troll", "troll", "awful", parentDeleted = parentDeleted),
        )
        val hidden = style(DeletedMessages.Hidden).copy(deletedShownIn = setOf("xqc"))
        assertTrue(hidden.hidesQuoteOf(answer("forsen")))
        assertFalse("the user is a mod there", hidden.hidesQuoteOf(answer("xqc")))
        assertTrue(style(DeletedMessages.TextReplaced).hidesQuoteOf(answer("forsen")))
        assertFalse(style(DeletedMessages.StruckThrough).hidesQuoteOf(answer("forsen")))
        assertFalse(style(DeletedMessages.GrayedOut).hidesQuoteOf(answer("forsen")))
        assertFalse(hidden.hidesQuoteOf(answer("forsen", parentDeleted = false)))
    }

    @Test
    fun replacedTextLeavesNothingOfTheMessage() {
        val line = line(DeletedMessages.TextReplaced)
        // This is also all TalkBack reads.
        assertEquals("Subscriber Bob: Message deleted", line.text.text)
        assertTrue("only the badge", line.inline.values.single() is InlineData.BadgeData)
        assertTrue(line.images.isEmpty() && line.gifs.isEmpty() && line.posts.isEmpty())
    }

    @Test
    fun grayedOutKeepsTheTextWithoutALineThroughIt() {
        val line = line(DeletedMessages.GrayedOut)
        assertTrue("secret" in line.text.text)
        assertFalse(line.isStruckThrough())
        val over = line.text.spanStyles.last()
        assertEquals("the whole line", listOf(0, line.text.length), listOf(over.start, over.end))
        assertEquals(Color.Gray, over.item.color)
        assertEquals("no paint on the name", null, line.nameRange)
    }

    @Test
    fun hiddenOnesAreStruckThroughWhereTheyStillShow() {
        assertTrue(line(DeletedMessages.StruckThrough).isStruckThrough())
        assertTrue(line(DeletedMessages.Hidden).isStruckThrough())
    }

    @Test
    fun linksAreStruckThroughToo() {
        val withLink = message.copy(body = MessageBody.of(listOf(Segment.Text("see "), Segment.Link("https://example.org", "example.org"))))
        fun decoration(item: ChatItem): TextDecoration? {
            val text = line(DeletedMessages.StruckThrough, item).text
            return (text.getLinkAnnotations(0, text.length).single().item as LinkAnnotation.Url).styles?.style?.textDecoration
        }
        assertEquals(TextDecoration.Underline + TextDecoration.LineThrough, decoration(withLink))
        assertEquals(TextDecoration.Underline, decoration(withLink.copy(deleted = false)))
    }

    @Test
    fun theModWhoDeletedItIsNamedInEveryLook() {
        val named = message.copy(deletedBy = "Mod")
        assertEquals("Subscriber Bob: Message deleted by Mod", line(DeletedMessages.TextReplaced, named).text.text)
        listOf(DeletedMessages.StruckThrough, DeletedMessages.GrayedOut, DeletedMessages.Hidden).forEach { look ->
            val text = line(look, named).text
            assertTrue(look.name, text.text.endsWith(" (deleted by Mod)"))
            val note = text.text.indexOf("(deleted")
            assertFalse("the name is not struck through", text.spanStyles.any { it.start <= note && it.end > note && it.item.textDecoration == TextDecoration.LineThrough })
        }
    }

    @Test
    fun aMessageTwitchRefusedIsNotCalledDeleted() {
        val line = line(DeletedMessages.TextReplaced, message.copy(id = "local-1"))
        assertTrue("secret" in line.text.text && line.isStruckThrough())
    }

    @Test
    fun theOthersLookAsAlways() {
        val shown = message.copy(deleted = false)
        DeletedMessages.entries.forEach { assertEquals(line(DeletedMessages.StruckThrough, shown).text, line(it, shown).text) }
        assertFalse(line(DeletedMessages.StruckThrough, shown).isStruckThrough())
    }
}
