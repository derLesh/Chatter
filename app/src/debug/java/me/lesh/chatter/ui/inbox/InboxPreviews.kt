package me.lesh.chatter.ui.inbox

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import coil3.ImageLoader
import coil3.asImage
import coil3.intercept.Interceptor
import coil3.request.SuccessResult
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.channels.ChannelInfo
import me.lesh.chatter.chat.InboxMention
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.theme.ChatterTheme
import me.lesh.chatter.util.INBOX_TAB_MENTIONS
import me.lesh.chatter.util.INBOX_TAB_WHISPERS

/*
 * The inbox with made-up mentions and whispers, to look at without a login. The colors are the
 * phone's own: Material You and pure black as set in Chatter, so it looks like the real app. On the phone:
 * adb shell am start -n me.lesh.chatter.dev/androidx.compose.ui.tooling.PreviewActivity \
 *   --es composable me.lesh.chatter.ui.inbox.InboxPreviewsKt.MentionsLight
 */

@Preview @Composable fun MentionsLight() = SampleInbox(dark = false, tab = INBOX_TAB_MENTIONS)
@Preview @Composable fun MentionsDark() = SampleInbox(dark = true, tab = INBOX_TAB_MENTIONS)
@Preview @Composable fun EmptyLight() = SampleInbox(dark = false, tab = INBOX_TAB_MENTIONS, empty = true)
@Preview @Composable fun ClearLight() = SampleInbox(dark = false, tab = INBOX_TAB_MENTIONS, clearing = true)
@Preview @Composable fun EmptyDark() = SampleInbox(dark = true, tab = INBOX_TAB_WHISPERS, empty = true)

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE

@Composable
private fun SampleTheme(dark: Boolean, content: @Composable () -> Unit) {
    val app = LocalContext.current.applicationContext as ChatterApp
    val settings by app.container.settings.settings.collectAsState()
    ChatterTheme(
        themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light,
        dynamicColor = settings.dynamicColor,
        pureBlack = settings.pureBlack,
        content = content,
    )
}

@Composable
private fun SampleInbox(dark: Boolean, tab: Int, empty: Boolean = false, clearing: Boolean = false) {
    val now = remember { System.currentTimeMillis() }
    val mentions = if (empty) emptyList() else sampleMentions(now)
    SampleTheme(dark) {
        InboxContent(
            pager = rememberPagerState(initialPage = tab) { 3 },
            mentions = mentions,
            conversations = emptyList(),
            mentionUnread = mentions.count { !it.read },
            whisperUnread = 0,
            info = SampleChannels,
            pictures = SamplePictures,
            nameOf = { _, displayName -> displayName },
            nicknames = emptyMap(),
            ownLogin = "lesh",
            imageLoader = sampleImageLoader(),
            snackbar = remember { SnackbarHostState() },
            whisperQuery = null,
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
        if (clearing) ClearInboxSheet(tab, onConfirm = {}, onDismiss = {})
    }
}

private val SampleChannels = listOf(
    ChannelInfo("nordlicht_tv", displayName = "Nordlicht_TV", avatarUrl = "sample:#3F7DE8", isLive = true),
    ChannelInfo("pixelmara", displayName = "PixelMara", avatarUrl = "sample:#E8613F"),
    ChannelInfo("kaffeekatze", displayName = "KaffeeKatze", avatarUrl = "sample:#2FA36B", isLive = true),
    // On Twitch's default picture, which the badge replaces with the initial.
    ChannelInfo("speedrunsandra", displayName = "SpeedrunSandra", avatarUrl = "https://static-cdn.jtvnw.net/user-default-pictures-uv/default.png"),
).associateBy { it.login }

/** Everyone has a picture on Twitch, if only the default one; Tobi keeps his initial to show it. */
private val SamplePictures = mapOf(
    "flo_zockt" to "sample:#3FA7D6",
    "mila" to "sample:#E05A9C",
    "bytebaron" to "sample:#5B6EE1",
    "pixelmara" to "sample:#E8613F",
    "jana_draws" to "sample:#D9A43A",
    "kaffeekatze" to "sample:#2FA36B",
)

private fun sampleMentions(now: Long) = listOf(
    InboxMention("m1", "nordlicht_tv", "flo_zockt", "Flo_zockt", "@lesh kommst du heute Abend noch in den Raid? Wir starten um 20 Uhr", now - 2 * MINUTE),
    InboxMention("m2", "kaffeekatze", "mila", "Mila", "lesh danke für den Tipp mit den Einstellungen, läuft jetzt viel flüssiger", now - 18 * MINUTE),
    InboxMention("m3", "nordlicht_tv", "bytebaron", "ByteBaron", "@lesh hast du den Clip von gestern gesehen? Der Sprung am Ende war unglaublich", now - 47 * MINUTE, read = true),
    InboxMention("m4", "pixelmara", "pixelmara", "PixelMara", "Shoutout an @lesh für die Hilfe beim Overlay heute!", now - 3 * HOUR, read = true),
    InboxMention("m5", "speedrunsandra", "tobi_rennt", "Tobi_rennt", "lesh welchen Split benutzt du für Welt 4? Ich verliere da immer Zeit", now - 26 * HOUR, read = true),
    InboxMention("m6", "kaffeekatze", "kaffeekatze", "KaffeeKatze", "@lesh willkommen zurück! Lange nicht gesehen", now - 30 * HOUR, read = true),
    InboxMention("m7", "nordlicht_tv", "jana_draws", "Jana_draws", "@lesh das Fanart ist fertig, schau mal in den Discord", now - 4 * 24 * HOUR, read = true),
)

/** Draws each `sample:#RRGGBB` avatar as a coloured circle instead of loading it. */
@Composable
private fun sampleImageLoader(): ImageLoader {
    val context = LocalContext.current
    return remember {
        ImageLoader.Builder(context).components {
            add(
                Interceptor { chain ->
                    val color = android.graphics.Color.parseColor(chain.request.data.toString().removePrefix("sample:"))
                    SuccessResult(sampleAvatar(color).asImage(), chain.request)
                },
            )
        }.build()
    }
}

private fun sampleAvatar(color: Int): Bitmap {
    val size = 160
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(color)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = android.graphics.Color.argb(70, 255, 255, 255)
        typeface = Typeface.DEFAULT_BOLD
    }
    canvas.drawCircle(size * 0.5f, size * 0.42f, size * 0.2f, paint)
    canvas.drawCircle(size * 0.5f, size * 1.05f, size * 0.38f, paint)
    return bitmap
}
