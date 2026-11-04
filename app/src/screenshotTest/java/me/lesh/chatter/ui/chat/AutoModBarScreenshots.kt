package me.lesh.chatter.ui.chat

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import coil3.ImageLoader
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.HeldMessage
import me.lesh.chatter.chat.MessageBody
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.eventsub.HoldReason
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.theme.ChatterTheme

/* The bar with the first of two held messages, as a mod sees it above the chat. */

private fun held(id: String, name: String, color: Long, text: String, reason: HoldReason) = HeldMessage(
    item = ChatItem(
        id = id,
        channel = "channel",
        kind = MessageKind.Chat,
        timestamp = 0L,
        login = name.lowercase(),
        displayName = name,
        color = color.toInt(),
        body = MessageBody.of(listOf(Segment.Text(text))),
    ),
    reason = reason,
    heldAt = 0L,
    owner = "1",
)

private val queue = listOf(
    held("1", "Northlight", 0xFFFF7F50, "you are all so bad at this game", HoldReason.AutoMod("bullying", 2)),
    held("2", "CoffeeCat", 0xFF1E90FF, "some blocked word here", HoldReason.BlockedTerm),
)

@Composable
private fun HeldBar(dark: Boolean) {
    ChatterTheme(themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light, dynamicColor = false) {
        val context = LocalContext.current
        val imageLoader = remember { ImageLoader(context) }
        Surface(color = MaterialTheme.colorScheme.background) {
            val style = rememberChatStyle(Settings(), nicknames = emptyMap())
            AutoModBar(queue, style, imageLoader, onResolve = { _, _ -> })
        }
    }
}

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun AutoModBarLight() = HeldBar(dark = false)

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun AutoModBarDark() = HeldBar(dark = true)
