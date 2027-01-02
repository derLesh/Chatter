package me.lesh.chatter.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageBody
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.settings.DeletedMessages
import me.lesh.chatter.settings.Settings

/*
 * Deleted messages in each look, between messages that stay: from the history first, then live, and
 * live once more with the mod who deleted it.
 */

private fun message(
    id: String,
    name: String,
    color: Long,
    vararg segments: Segment,
    deleted: Boolean = false,
    historical: Boolean = false,
    deletedBy: String? = null,
) = ChatItem(
    id = id,
    channel = "channel",
    kind = MessageKind.Chat,
    timestamp = 0L,
    login = name.lowercase(),
    displayName = name,
    color = color.toInt(),
    body = MessageBody.of(segments.toList()),
    deleted = deleted,
    historical = historical,
    deletedBy = deletedBy,
)

private fun messages(look: DeletedMessages) = listOf(true, false).flatMap { historical ->
    listOf(
        message("$look-$historical-1", "CoffeeCat", 0xFF1E90FF, Segment.Text("good morning everyone"), historical = historical),
        message(
            "$look-$historical-2", "Northlight", 0xFFFF7F50,
            Segment.Text("${look.name}: follow "), Segment.Mention("@CoffeeCat", "coffeecat", 0xFF1E90FF.toInt()),
            Segment.Text(" to "), Segment.Link("https://example.com/page", "example.com/page"),
            deleted = true, historical = historical,
        ),
    )
} + message("$look-named", "PixelPal", 0xFF2E8B57, Segment.Text("buy followers at example.com"), deleted = true, deletedBy = "ModMarie")

@Composable
private fun DeletedMessageLooks(dark: Boolean) = Column {
    (DeletedMessages.entries - DeletedMessages.Hidden).forEach { look ->
        ScreenshotMessages(messages(look), Settings(deletedMessages = look), dark)
    }
}

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun DeletedMessagesLight() = DeletedMessageLooks(dark = false)

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun DeletedMessagesDark() = DeletedMessageLooks(dark = true)
