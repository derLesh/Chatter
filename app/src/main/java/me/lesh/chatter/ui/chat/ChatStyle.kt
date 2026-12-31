package me.lesh.chatter.ui.chat

import androidx.annotation.StringRes
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.isUnspecified
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import me.lesh.chatter.R
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageBuilder
import me.lesh.chatter.chat.ReplyInfo
import me.lesh.chatter.chat.SiteIconSource
import me.lesh.chatter.chat.chatterName
import me.lesh.chatter.emotes.HiddenEmotes
import me.lesh.chatter.settings.DeletedMessages
import me.lesh.chatter.settings.EmoteSize
import me.lesh.chatter.settings.LineSpacing
import me.lesh.chatter.settings.NameStyle
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.settings.SpecialMessage
import me.lesh.chatter.settings.TimestampFormat
import me.lesh.chatter.settings.siteIconsAskedFrom
import me.lesh.chatter.ui.LocalTimeZone
import me.lesh.chatter.ui.theme.MAX_LUMA_ON_LIGHT
import me.lesh.chatter.ui.theme.NameColorPalette
import me.lesh.chatter.ui.theme.chatColor
import me.lesh.chatter.ui.theme.highlightBackground
import me.lesh.chatter.ui.theme.isAppInDarkTheme
import me.lesh.chatter.ui.theme.isPureBlack
import me.lesh.chatter.ui.theme.maxLumaOnLight
import java.time.ZoneId

/** What a message row needs besides the message. Changes rarely. */
@Immutable
data class ChatStyle(
    val fontSize: Float,
    val timestamps: TimestampFormat,
    val timeZone: ZoneId = ZoneId.systemDefault(),
    val dark: Boolean,
    val secondaryText: Color,
    val linkColor: Color,
    val linkDecoration: TextDecoration = TextDecoration.Underline,
    val failedImageLinkColor: Color = linkColor,
    val mentionBackground: Color,
    /** Background of every other message, or null when alternating backgrounds are off. */
    val alternateBackground: Color?,
    val noticeBackground: Color,
    val firstMessageBackground: Color,
    val accent: Color,
    /** The mark on a monitored or restricted chatter's message. */
    val warning: Color = Color.Unspecified,
    /** Background of a monitored or restricted chatter's message. */
    val suspiciousBackground: Color = Color.Transparent,
    /** How name colors are adjusted for readability. */
    val nameColors: NameColorPalette,
    /** Nicknames by lowercase login. */
    val nicknames: Map<String, String>,
    val nameStyle: NameStyle = NameStyle.OtherScripts,
    /** Lowercase logins of the people the user blocked. */
    val blocked: Set<String> = emptySet(),
    /** Whether holding a message vibrates. */
    val haptics: Boolean,
    /** Hosts whose image links are shown as images. Empty when linked images are off. */
    val imageHosts: List<String>,
    /** Whether GIFs are drawn below the line; false leaves their title as a link. */
    val gifs: Boolean = false,
    /** How links to posts are shown as a card; null leaves them links, as under either saver. */
    val postCard: PostCardStyle? = null,
    /** Whether long links are shortened to site and path start; see [LinkText]. */
    val shortLinks: Boolean = true,
    /** Whether a link has its site's icon in front; see [me.lesh.chatter.chat.SiteIcons]. */
    val siteIcons: Boolean = false,
    /** Where [siteIcons] are asked from, the first first; never empty while [siteIcons] is on. */
    val siteIconSources: List<SiteIconSource> = SiteIconSource.entries,
    /** Smallest emote size, to save data; see [me.lesh.chatter.net.DataSaving]. */
    val smallEmotes: Boolean = false,
    /** Frame rate animated emotes ask for; see [EmoteFrameRate]. */
    val emoteFrameRate: Float = EmoteFrameRate.ACTIVE,
    /** Whether names are drawn with their 7TV paint. */
    val paints: Boolean = true,
    /** Special messages shown the way Twitch shows them. */
    val specialMessages: Set<SpecialMessage> = emptySet(),
    /** Background of a message highlighted with channel points. */
    val highlightedBackground: Color = Color.Transparent,
    val whisperBackground: Color = Color.Transparent,
    /** What TalkBack says for the mark of a whisper received or sent. */
    val whisperReceivedText: String = "",
    val whisperSentText: String = "",
    /** What TalkBack says for the arrow between the two names of a whisper. */
    val whisperToText: String = "",
    /** Channel point reward titles by reward id; only the user's own channel's are known. */
    val rewardNames: Map<String, String> = emptyMap(),
    /** Line height as a multiple of [fontSize]; see [LineSpacing]. */
    val lineSpacing: Float = LineSpacing.Normal.factor,
    /** Line under every message, or null when dividers are off. */
    val dividerColor: Color? = null,
    /** Emotes drawn larger, from a sharper image. */
    val largeEmotes: Boolean = false,
    /** Emotes drawn as their name. */
    val hiddenEmotes: HiddenEmotes = HiddenEmotes.NONE,
    /** Kinds of badges left out; see [me.lesh.chatter.badges.Badge.kind]. */
    val hiddenBadges: Set<String> = emptySet(),
    val deletedMessages: DeletedMessages = DeletedMessages.StruckThrough,
    /** Channels that show deleted messages in spite of [DeletedMessages.Hidden]; see [showingDeletedIn]. */
    val deletedShownIn: Set<String> = emptySet(),
    /** What stands in for the text under [DeletedMessages.TextReplaced]. */
    val deletedText: String = "",
    /** [deletedText] with the mod who deleted it, `%1$s`. */
    val deletedByText: String = "",
    /** After the text of a message that is still shown, the mod who deleted it, `%1$s`. */
    val deletedByNote: String = "",
    /** What TalkBack says touching a message does; null where messages are display only. */
    val gestureLabels: GestureLabels? = null,
    /** Whether a message can be pulled aside to answer it, where touching one does anything at all. */
    val swipeToReply: Boolean = false,
    /** What the rows are drawn on, under every row's tint: the chat, or a sheet's surface; see [over]. */
    val background: Color = Color.Unspecified,
    /**
     * On a light theme, the opaque color right behind one row's text when that row is tinted; see
     * [forRow]. Unspecified for the plain chat and on dark themes.
     */
    val textBackground: Color = Color.Unspecified,
    /** Words a search found, marked in the text on [searchMarkBackground]; see [me.lesh.chatter.chat.ChatSearch]. */
    val searchMarks: List<String> = emptyList(),
    val searchMarkBackground: Color = Color.Unspecified,
)

/** The error color of a dark theme is so pale that a link in it looks pink. */
private val FAILED_IMAGE_LINK_ON_DARK = Color(0xFFFF5449)

val ChatStyle.lineHeight: TextUnit get() = (fontSize * lineSpacing).sp

/** How [item] is drawn if it was deleted; null if it was not. */
fun DeletedMessages.lookOf(item: ChatItem): DeletedMessages? = when {
    !item.deleted -> null
    // Twitch refused it, so nobody deleted it, and a notice says why.
    item.id.startsWith(MessageBuilder.OWN_ID_PREFIX) -> DeletedMessages.StruckThrough
    // Only the chat hides them; the user card still lists them.
    this == DeletedMessages.Hidden -> DeletedMessages.StruckThrough
    else -> this
}

/** Whether the words [item] quotes were deleted and are not to be seen. */
fun ChatStyle.hidesQuoteOf(item: ChatItem): Boolean = item.reply?.parentDeleted == true && when (deletedMessages) {
    DeletedMessages.TextReplaced -> true
    DeletedMessages.Hidden -> item.channel !in deletedShownIn
    DeletedMessages.StruckThrough, DeletedMessages.GrayedOut -> false
}

/** This style with deleted messages shown in the [moderated] channels, where the [settings] ask for it. */
@Composable
fun ChatStyle.showingDeletedIn(moderated: Set<String>, settings: Settings): ChatStyle =
    remember(this, moderated, settings.showDeletedWhereMod) {
        if (settings.showDeletedWhereMod) copy(deletedShownIn = moderated) else this
    }

/**
 * Whether [item] can be answered: not a notice, not the user's own message before Twitch confirmed
 * it, and not one whose text a deletion took away, as the input would quote it.
 */
fun DeletedMessages.canAnswer(item: ChatItem): Boolean =
    item.canReply && !item.id.startsWith(MessageBuilder.OWN_ID_PREFIX) && lookOf(item) != DeletedMessages.TextReplaced

/**
 * What a screen reader says of [item] where only its look shows that it is gone. Null for the
 * others, and where its line says it in words already.
 */
@StringRes
internal fun DeletedMessages.spokenState(item: ChatItem): Int? = when {
    !item.deleted -> null
    item.id.startsWith(MessageBuilder.OWN_ID_PREFIX) -> R.string.whisper_not_sent
    item.deletedBy != null || lookOf(item) == DeletedMessages.TextReplaced -> null
    else -> R.string.message_deleted
}

/**
 * This style with the links of a message that looks like [look]. A link's own color and decoration
 * replace those of the text around it, so a deleted message's links need theirs set.
 */
fun ChatStyle.withLinksFor(look: DeletedMessages?): ChatStyle = when (look) {
    DeletedMessages.StruckThrough -> copy(linkDecoration = TextDecoration.Underline + TextDecoration.LineThrough)
    DeletedMessages.GrayedOut -> copy(linkColor = secondaryText)
    else -> this
}

/** This style with linked pictures, GIFs and posts left as links. */
fun ChatStyle.withoutAttachments(): ChatStyle = copy(imageHosts = emptyList(), gifs = false, postCard = null)

/**
 * The channel a message was written in, for lists that mix channels: its picture, and its name for
 * accessibility.
 */
@Immutable
data class ChannelMark(val avatarUrl: String?, val name: String)

/** The name of the chatter [login], shown as the user chose; see [chatterName]. */
fun ChatStyle.nameOf(login: String?, displayName: String?): String =
    chatterName(displayName, login, nameStyle, login?.let { nicknames[it.lowercase()] })

/**
 * Whether [reply] answers someone the user blocked, whose name and words it would bring back. Looked up
 * when drawing, so unblocking shows them again.
 */
fun ChatStyle.answersBlocked(reply: ReplyInfo): Boolean = reply.parentLogin.lowercase() in blocked

/**
 * The chat style from the settings.
 *
 * [powerSave] is Android's battery saver and [saveData] Data Saver or the user's save-data choice
 * on metered networks. Both stop linked images, GIFs, post cards and site icons, like they still animated emotes;
 * [saveData] also loads emotes in their smallest size.
 */
@Composable
fun rememberChatStyle(
    settings: Settings,
    nicknames: Map<String, String>,
    rewardNames: Map<String, String> = emptyMap(),
    powerSave: Boolean = false,
    saveData: Boolean = false,
    emoteFrameRate: Float = EmoteFrameRate.ACTIVE,
    hiddenEmotes: HiddenEmotes = HiddenEmotes.NONE,
    hiddenBadges: Set<String> = emptySet(),
    gestureLabels: GestureLabels? = null,
    blocked: Set<String> = emptySet(),
    swipeToReply: Boolean = false,
): ChatStyle {
    val dark = isAppInDarkTheme()
    val timeZone = LocalTimeZone.current
    val colors = MaterialTheme.colorScheme
    val deletedText = stringResource(R.string.message_deleted)
    val deletedByText = stringResource(R.string.message_deleted_by)
    val deletedByNote = stringResource(R.string.message_deleted_by_note)
    val whisperReceivedText = stringResource(R.string.whisper_line_received)
    val whisperSentText = stringResource(R.string.whisper_line_sent)
    val whisperToText = stringResource(R.string.whisper_line_to)
    return remember(
        settings.fontSize, settings.lineSpacing, settings.emoteSize, settings.timestamps, settings.nameStyle, settings.highlightColor,
        settings.alternateBackground, settings.messageDividers,
        settings.nameColors, settings.haptics, postCardStyle(settings),
        settings.inlineImages, settings.imageHosts, settings.showGifs, settings.fullLinks, settings.siteIcons, settings.siteIconSources, settings.siteIconOrder, settings.sevenTvPaints, settings.specialMessages, powerSave, saveData, emoteFrameRate, nicknames, blocked, hiddenEmotes, hiddenBadges, rewardNames, settings.deletedMessages, deletedText, deletedByText, deletedByNote, gestureLabels, swipeToReply, dark, timeZone, colors,
    ) {
        ChatStyle(
            fontSize = settings.fontSize,
            timestamps = settings.timestamps,
            timeZone = timeZone,
            dark = dark,
            secondaryText = colors.onSurfaceVariant,
            linkColor = colors.primary,
            failedImageLinkColor = if (dark) FAILED_IMAGE_LINK_ON_DARK else colors.error,
            mentionBackground = highlightBackground(settings.highlightColor, colors),
            // Every other row slightly lighter; stronger on black, where the usual shade is too
            // faint.
            alternateBackground = if (settings.alternateBackground) {
                colors.onSurface.copy(alpha = if (colors.isPureBlack) 0.08f else 0.05f)
            } else null,
            // On a light theme the pale container all but vanishes, so subs and cheers take a light
            // wash of the accent instead.
            noticeBackground = if (dark) colors.primaryContainer.copy(alpha = 0.35f) else colors.primary.copy(alpha = 0.16f),
            firstMessageBackground = colors.tertiary.copy(alpha = 0.18f),
            accent = colors.primary,
            warning = colors.error,
            // The pale error color of a dark theme only greys the row; its deep red container reads as red.
            suspiciousBackground = if (dark) colors.errorContainer.copy(alpha = 0.4f) else colors.error.copy(alpha = 0.14f),
            nameColors = settings.nameColors,
            nicknames = nicknames,
            nameStyle = settings.nameStyle,
            blocked = blocked,
            haptics = settings.haptics,
            // Off or either saver means no allowed hosts, so the row checks only one thing. Links
            // stay links.
            imageHosts = if (settings.inlineImages && !powerSave && !saveData) settings.imageHosts else emptyList(),
            gifs = settings.showGifs && !powerSave && !saveData,
            postCard = postCardStyle(settings).takeIf { it.sites.isNotEmpty() && !powerSave && !saveData },
            shortLinks = !settings.fullLinks,
            siteIcons = settings.siteIcons && settings.siteIconsAskedFrom.isNotEmpty() && !powerSave && !saveData,
            siteIconSources = settings.siteIconsAskedFrom,
            smallEmotes = saveData,
            emoteFrameRate = emoteFrameRate,
            paints = settings.sevenTvPaints,
            specialMessages = settings.specialMessages,
            // A near-white accent at the usual strength would wash out the timestamps on these rows.
            highlightedBackground = colors.primary.copy(alpha = if (colors.primary.luminance() > 0.8f) 0.14f else 0.28f),
            whisperBackground = if (dark) colors.secondaryContainer.copy(alpha = 0.45f) else colors.secondary.copy(alpha = 0.14f),
            whisperReceivedText = whisperReceivedText,
            whisperSentText = whisperSentText,
            whisperToText = whisperToText,
            rewardNames = rewardNames,
            lineSpacing = settings.lineSpacing.factor,
            dividerColor = if (settings.messageDividers) colors.outlineVariant else null,
            largeEmotes = settings.emoteSize == EmoteSize.Large,
            hiddenEmotes = hiddenEmotes,
            hiddenBadges = hiddenBadges,
            deletedMessages = settings.deletedMessages,
            deletedText = deletedText,
            deletedByText = deletedByText,
            deletedByNote = deletedByNote,
            gestureLabels = gestureLabels,
            swipeToReply = swipeToReply,
            background = colors.background,
        )
    }
}

/** This style for rows drawn on [surface] instead of the chat, such as a sheet or a card. */
fun ChatStyle.over(surface: Color): ChatStyle = if (surface == background) this else copy(background = surface)

/**
 * This style for [item]'s row. On a light theme, a tinted row (a mention, a highlight, a sub) or a
 * grey surface gets names, cheers, links and labels dark enough to keep their contrast there too.
 */
fun ChatStyle.forRow(item: ChatItem): ChatStyle {
    // A whisper is private: its links stay links, and no other site learns of them.
    val base = if (item.whisper != null) withoutAttachments().copy(siteIcons = false) else this
    return base.tintedFor(item)
}

private fun ChatStyle.tintedFor(item: ChatItem): ChatStyle {
    if (dark || background.isUnspecified) return this
    val tint = rowBackground(item)
    if (tint.alpha == 0f && maxLumaOnLight(background) >= MAX_LUMA_ON_LIGHT) return this
    val behind = tint.compositeOver(background)
    return copy(
        textBackground = behind,
        linkColor = chatColor(linkColor.toArgb(), dark = false, background = behind),
        failedImageLinkColor = chatColor(failedImageLinkColor.toArgb(), dark = false, background = behind),
        accent = chatColor(accent.toArgb(), dark = false, background = behind),
        warning = if (warning.isUnspecified) warning else chatColor(warning.toArgb(), dark = false, background = behind),
    )
}
