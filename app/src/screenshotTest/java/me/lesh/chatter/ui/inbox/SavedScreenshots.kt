package me.lesh.chatter.ui.inbox

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import coil3.ImageLoader
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.channels.ChannelInfo
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageBody
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.SavedMessage
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.chat.Snippet
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.chat.rememberChatStyle
import me.lesh.chatter.ui.theme.ChatterTheme

/* The inbox's Saved tab with made-up snippets and messages, in Chatter's own colors. */

private const val HOUR = 3_600_000L

/** A fixed time, so the date on the rows stays the same from one run to the next. */
private const val NOW = 1_764_000_000_000L

private val SNIPPETS = listOf(
    Snippet("s1", "Hello everyone, nice to have you here!"),
    Snippet("s2", "The rules are below the stream, please read them once"),
)

private val MESSAGES = listOf(
    SavedMessage("m1", "northlight", "northlight", "Northlight", "Schedule: Mon, Wed and Fri at 7 pm", NOW - 3 * HOUR),
    SavedMessage("m2", "coffeecat", "mila", "Mila", "The seed for today's map is 4815162342", NOW - 50 * HOUR),
)

/** The first message as the chat draws it, the second still plain while it is drawn. */
private val DRAWN = mapOf(
    "m1" to ChatItem(
        "m1", "northlight", MessageKind.Chat, NOW - 3 * HOUR, login = "northlight", displayName = "Northlight",
        color = 0xFF3F7DE8.toInt(), body = MessageBody.of(listOf(Segment.Text(MESSAGES[0].text))), text = MESSAGES[0].text,
    ),
)

private val CHANNELS = listOf(
    ChannelInfo("northlight", displayName = "Northlight"),
    ChannelInfo("coffeecat", displayName = "CoffeeCat"),
).associateBy { it.login }

@Composable
private fun Saved(dark: Boolean, empty: Boolean = false) {
    ChatterTheme(themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light, dynamicColor = false) {
        val context = LocalContext.current
        // As in the inbox's Scaffold, which gives the chat lines their text color.
        Surface(color = MaterialTheme.colorScheme.surface) {
            SavedList(
                snippets = if (empty) emptyList() else SNIPPETS,
                messages = if (empty) emptyList() else MESSAGES,
                drawn = DRAWN,
                style = rememberChatStyle(Settings(), emptyMap()),
                info = CHANNELS,
                imageLoader = remember { ImageLoader(context) },
                onNewSnippet = {},
                onEditSnippet = {},
                actions = SavedMessageActions(onCopy = {}, onOpen = {}, onKeepAsSnippet = {}, onRemove = {}, canOpen = { true }),
            )
        }
    }
}

@PreviewTest @Preview(widthDp = 411, heightDp = 640)
@Composable fun SavedLight() = Saved(dark = false)

@PreviewTest @Preview(widthDp = 411, heightDp = 640)
@Composable fun SavedDark() = Saved(dark = true)

@PreviewTest @Preview(widthDp = 411, heightDp = 640)
@Composable fun SavedEmpty() = Saved(dark = false, empty = true)
