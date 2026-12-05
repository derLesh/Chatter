package me.lesh.chatter.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import coil3.ImageLoader
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageBody
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.settings.DeletedMessages
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.theme.ChatterTheme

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
private fun DeletedMessageLooks(dark: Boolean) {
    ChatterTheme(themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light, dynamicColor = false) {
        val context = LocalContext.current
        val imageLoader = remember { ImageLoader(context) }
        Surface(color = MaterialTheme.colorScheme.background) {
            Column {
                (DeletedMessages.entries - DeletedMessages.Hidden).forEach { look ->
                    val style = rememberChatStyle(Settings(deletedMessages = look), nicknames = emptyMap())
                    messages(look).forEach { MessageRow(it, style, imageLoader, onGesture = { _, _ -> }) }
                }
            }
        }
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
