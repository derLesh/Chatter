package me.lesh.chatter.ui.inbox

import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import coil3.ImageLoader
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.chat.InboxWhisper
import me.lesh.chatter.chat.conversationsOf
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.theme.ChatterTheme
import me.lesh.chatter.util.INBOX_TAB_WHISPERS

/* The inbox's whispers tab with made-up conversations, in Chatter's own colors, and its search. */

private const val MINUTE = 60_000L

/** A fixed time, so the dates on the rows stay the same from one run to the next. */
private const val NOW = 1_764_000_000_000L

private val WHISPERS = listOf(
    InboxWhisper("w1", "mila", displayName = "Mila", text = "Can you send me the link to the tournament again?", timestamp = NOW - 4 * MINUTE, color = 0xFFFF69B4.toInt()),
    InboxWhisper("w2", "bytebaron", displayName = "ByteBaron", text = "Thanks for joining yesterday, that was fun", timestamp = NOW - 52 * MINUTE, color = 0xFF1E90FF.toInt(), read = true),
    InboxWhisper("w3", "flo_plays", displayName = "Flo_plays", text = "Here is the link: we start at 8 pm, the brackets are up on the website", timestamp = NOW - 300 * MINUTE, read = true, outgoing = true),
    InboxWhisper("w4", "mila", displayName = "Mila", text = "I lost the link to the tournament, sorry", timestamp = NOW - 3_000 * MINUTE, color = 0xFFFF69B4.toInt(), read = true),
)

@Composable
private fun Whispers(dark: Boolean, query: String? = null) {
    ChatterTheme(themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light, dynamicColor = false) {
        val context = LocalContext.current
        InboxContent(
            pager = rememberPagerState(initialPage = INBOX_TAB_WHISPERS) { 3 },
            mentions = emptyList(),
            conversations = conversationsOf(WHISPERS),
            mentionUnread = 0,
            whisperUnread = WHISPERS.count { !it.read },
            info = emptyMap(),
            pictures = emptyMap(),
            nameOf = { _, displayName -> displayName },
            nicknames = mapOf("bytebaron" to "Bert"),
            ownLogin = "lesh",
            imageLoader = remember { ImageLoader(context) },
            snackbar = remember { SnackbarHostState() },
            whisperQuery = query,
            onWhisperQuery = {},
            onBack = {},
            onOpenMention = {},
            onOpenConversation = {},
            onOpenWhisper = { _, _ -> },
            onNewWhisper = {},
            onMarkAllRead = {},
            onClear = {},
            savedTab = {},
        )
    }
}

@PreviewTest @Preview(widthDp = 411, heightDp = 640)
@Composable fun WhispersLight() = Whispers(dark = false)

@PreviewTest @Preview(widthDp = 411, heightDp = 640)
@Composable fun WhisperSearchLight() = Whispers(dark = false, query = "link")

@PreviewTest @Preview(widthDp = 411, heightDp = 640)
@Composable fun WhisperSearchDark() = Whispers(dark = true, query = "mi")

@PreviewTest @Preview(widthDp = 411, heightDp = 640)
@Composable fun WhisperSearchNothingDark() = Whispers(dark = true, query = "raid")
