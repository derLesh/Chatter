package me.lesh.chatter.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.compose.AsyncImagePreviewHandler
import coil3.compose.LocalAsyncImagePreviewHandler
import me.lesh.chatter.badges.Badge
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageBody
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.theme.ChatterTheme

internal fun coffeeCatSays(vararg segments: Segment, badges: List<Badge> = emptyList(), deleted: Boolean = false) = ChatItem(
    id = "screenshot",
    channel = "channel",
    kind = MessageKind.Chat,
    timestamp = 0L,
    login = "coffeecat",
    displayName = "CoffeeCat",
    color = 0xFF1E90FF.toInt(),
    body = MessageBody.of(segments.toList(), badges),
    deleted = deleted,
)

/** The [messages] one below the other, with [pictures] in place of what would be loaded. */
@OptIn(ExperimentalCoilApi::class)
@Composable
internal fun ScreenshotMessages(messages: List<ChatItem>, settings: Settings, dark: Boolean, pictures: AsyncImagePreviewHandler) {
    CompositionLocalProvider(LocalAsyncImagePreviewHandler provides pictures) { ScreenshotMessages(messages, settings, dark) }
}

@Composable
internal fun ScreenshotMessages(messages: List<ChatItem>, settings: Settings, dark: Boolean) {
    ChatterTheme(themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light, dynamicColor = false) {
        val context = LocalContext.current
        val imageLoader = remember { ImageLoader(context) }
        Surface(color = MaterialTheme.colorScheme.background) {
            Column {
                val style = rememberChatStyle(settings, nicknames = emptyMap())
                messages.forEach { MessageRow(it, style, imageLoader, onGesture = { _, _ -> }) }
            }
        }
    }
}
