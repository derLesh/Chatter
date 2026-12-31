package me.lesh.chatter.ui.inbox

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.tooling.preview.Preview
import coil3.ImageLoader
import coil3.asImage
import coil3.intercept.Interceptor
import coil3.request.SuccessResult
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.R
import me.lesh.chatter.channels.ChannelInfo
import me.lesh.chatter.chat.InboxMention
import me.lesh.chatter.chat.InboxWhisper
import me.lesh.chatter.chat.SavedMessage
import me.lesh.chatter.chat.Snippet
import me.lesh.chatter.chat.conversationWith
import me.lesh.chatter.chat.conversationsOf
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.chat.InputBar
import me.lesh.chatter.ui.chat.rememberChatStyle
import me.lesh.chatter.ui.theme.ChatterTheme
import me.lesh.chatter.ui.theme.readableNameColor
import me.lesh.chatter.util.INBOX_TAB_MENTIONS
import me.lesh.chatter.util.INBOX_TAB_SAVED
import me.lesh.chatter.util.INBOX_TAB_WHISPERS

/*
 * The inbox with made-up mentions and whispers, to look at without a login. The colors are the
 * phone's own: Material You and pure black as set in Chatter, so it looks like the real app. On the phone:
 * adb shell am start -n me.lesh.chatter.dev/androidx.compose.ui.tooling.PreviewActivity \
 *   --es composable me.lesh.chatter.ui.inbox.InboxPreviewsKt.MentionsLight
 */

@Preview @Composable fun MentionsLight() = SampleInbox(dark = false, tab = INBOX_TAB_MENTIONS)
@Preview @Composable fun MentionsDark() = SampleInbox(dark = true, tab = INBOX_TAB_MENTIONS)
@Preview @Composable fun WhispersLight() = SampleInbox(dark = false, tab = INBOX_TAB_WHISPERS)
@Preview @Composable fun WhispersDark() = SampleInbox(dark = true, tab = INBOX_TAB_WHISPERS)
@Preview @Composable fun WhisperSearchLight() = SampleInbox(dark = false, tab = INBOX_TAB_WHISPERS, query = "link")
@Preview @Composable fun WhisperSearchDark() = SampleInbox(dark = true, tab = INBOX_TAB_WHISPERS, query = "mi")
@Preview @Composable fun EmptyLight() = SampleInbox(dark = false, tab = INBOX_TAB_MENTIONS, empty = true)
@Preview @Composable fun ClearLight() = SampleInbox(dark = false, tab = INBOX_TAB_MENTIONS, clearing = true)
@Preview @Composable fun ChatLight() = SampleChat(dark = false)
@Preview @Composable fun ChatDark() = SampleChat(dark = true)
@Preview @Composable fun NewChatDark() = SampleChat(dark = true, empty = true)
@Preview @Composable fun EmptyDark() = SampleInbox(dark = true, tab = INBOX_TAB_WHISPERS, empty = true)
@Preview @Composable fun SavedLight() = SampleInbox(dark = false, tab = INBOX_TAB_SAVED)
@Preview @Composable fun SavedDark() = SampleInbox(dark = true, tab = INBOX_TAB_SAVED)
@Preview @Composable fun SavedEmptyDark() = SampleInbox(dark = true, tab = INBOX_TAB_SAVED, empty = true)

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
private fun SampleInbox(dark: Boolean, tab: Int, empty: Boolean = false, clearing: Boolean = false, query: String? = null) {
    val now = remember { System.currentTimeMillis() }
    val mentions = if (empty) emptyList() else sampleMentions(now)
    val whispers = if (empty) emptyList() else sampleWhispers(now)
    SampleTheme(dark) {
        InboxContent(
            pager = rememberPagerState(initialPage = tab) { 3 },
            mentions = mentions,
            conversations = conversationsOf(whispers),
            mentionUnread = mentions.count { !it.read },
            whisperUnread = whispers.count { !it.read },
            info = SampleChannels,
            pictures = SamplePictures,
            nameOf = { _, displayName -> displayName },
            nicknames = emptyMap(),
            ownLogin = "lesh",
            imageLoader = sampleImageLoader(),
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
            savedTab = {
                SavedList(
                    snippets = if (empty) emptyList() else SampleSnippets,
                    messages = if (empty) emptyList() else sampleSaved(now),
                    drawn = emptyMap(),
                    style = rememberChatStyle(Settings(), emptyMap()),
                    info = SampleChannels,
                    imageLoader = sampleImageLoader(),
                    onNewSnippet = {},
                    onEditSnippet = {},
                    actions = SavedMessageActions(onCopy = {}, onOpen = {}, onKeepAsSnippet = {}, onRemove = {}, canOpen = { true }),
                )
            },
        )
        if (clearing) ClearInboxSheet(tab, onConfirm = {}, onDismiss = {})
    }
}

@Composable
private fun SampleChat(dark: Boolean, empty: Boolean = false) {
    val now = remember { System.currentTimeMillis() }
    SampleTheme(dark) {
        WhisperChat(
            name = "Mila",
            ownName = "You",
            nameColor = readableNameColor(0xFFFF69B4.toInt(), "mila", dark),
            pictureUrl = SamplePictures["mila"],
            imageLoader = sampleImageLoader(),
            messages = if (empty) emptyList() else conversationsOf(sampleWhispers(now)).conversationWith("mila", null)?.whispers.orEmpty(),
            unsent = emptyList(),
            drawn = emptyMap(),
            style = rememberChatStyle(Settings(), emptyMap()),
            snackbar = remember { SnackbarHostState() },
            jumpTo = null,
            onJumped = {},
            onBack = {},
            onOpenUser = {},
            onDelete = {},
            onRetry = {},
            onDeleteUnsent = {},
        ) { background ->
            InputBar(
                value = TextFieldValue(""),
                onValueChange = {},
                enabled = true,
                replyTo = null,
                suggestions = emptyList(),
                imageLoader = sampleImageLoader(),
                onSuggestion = {},
                onCancelReply = null,
                emotePicker = null,
                onSend = {},
                recentlySent = { emptyList() },
                onReuseSent = {},
                hint = stringResource(R.string.whisper_reply_title, "Mila"),
                modifier = Modifier.fillMaxWidth().background(background).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
            )
        }
    }
}

private val SampleSnippets = listOf(
    Snippet("s1", "Hallo zusammen, schön dass ihr da seid!"),
    Snippet("s2", "Die Regeln stehen unter dem Stream, bitte einmal lesen"),
)

private fun sampleSaved(now: Long) = listOf(
    SavedMessage("v1", "nordlicht_tv", "nordlicht_tv", "Nordlicht_TV", "Discord: discord.gg/nordlicht – Stream ab jetzt Mo, Mi, Fr um 19 Uhr", now - 3 * HOUR),
    SavedMessage("v2", "kaffeekatze", "mila", "Mila", "Der Seed für die Karte von heute ist 4815162342", now - 2 * 24 * HOUR),
)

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

/** Newest first, as the inbox keeps them; the conversation with Mila has both sides. */
private fun sampleWhispers(now: Long) = listOf(
    InboxWhisper("w1", "mila", displayName = "Mila", text = "Er antwortet auf keinen Befehl mehr 😅", timestamp = now - 4 * MINUTE, color = 0xFFFF69B4.toInt()),
    InboxWhisper("w1a", "mila", displayName = "Mila", text = "Hey, hast du kurz Zeit? Ich komme mit dem Bot nicht weiter", timestamp = now - 5 * MINUTE, color = 0xFFFF69B4.toInt()),
    InboxWhisper("w1b", "mila", displayName = "Mila", text = "Klar, schick mir einfach den Link, wenn es soweit ist", timestamp = now - 26 * HOUR, read = true, outgoing = true),
    InboxWhisper("w1c", "mila", displayName = "Mila", text = "Magst du nächste Woche wieder mitmachen?", timestamp = now - 26 * HOUR - 3 * MINUTE, color = 0xFFFF69B4.toInt(), read = true),
    InboxWhisper("w1d", "mila", displayName = "Mila", text = "Danke nochmal für gestern!", timestamp = now - 26 * HOUR - 4 * MINUTE, color = 0xFFFF69B4.toInt(), read = true),
    InboxWhisper("w2", "bytebaron", displayName = "ByteBaron", text = "Danke fürs Mitmachen gestern, das war echt lustig 😄", timestamp = now - 52 * MINUTE, color = 0xFF1E90FF.toInt()),
    InboxWhisper("w3", "flo_zockt", displayName = "Flo_zockt", text = "Hier ist der Link zum Turnier", timestamp = now - 5 * HOUR, read = true, outgoing = true),
    InboxWhisper("w3a", "flo_zockt", displayName = "Flo_zockt", text = "Kannst du mir den Link zum Turnier schicken?", timestamp = now - 5 * HOUR - 2 * MINUTE, color = 0xFF00FF7F.toInt(), read = true),
    InboxWhisper("w4", "jana_draws", displayName = "Jana_draws", text = "Ich hab dir das Bild per Mail geschickt, sag Bescheid ob es passt", timestamp = now - 28 * HOUR, color = 0xFFDAA520.toInt(), read = true),
    InboxWhisper("w5", "tobi_rennt", displayName = "Tobi_rennt", text = "gg!", timestamp = now - 3 * 24 * HOUR, read = true),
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
