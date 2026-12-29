package me.lesh.chatter.ui.chat

import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import me.lesh.chatter.badges.Badge
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.LinkPreviews
import me.lesh.chatter.chat.LinkText
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.PostLink
import me.lesh.chatter.chat.PowerUp
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.chat.SiteIcons
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.settings.DeletedMessages
import me.lesh.chatter.settings.SpecialMessage
import me.lesh.chatter.ui.theme.chatColor
import me.lesh.chatter.ui.theme.readableNameColor
import java.text.SimpleDateFormat
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * A message as styled text, built once per message and style: timestamp, badges, name and body,
 * with placeholders for the pictures in [inline]. [MessageRow] draws it.
 */
internal class BuiltLine(
    val text: AnnotatedString,
    val inline: Map<String, InlineData>,
    /** URLs of images taken out of the line and drawn below it. */
    val images: List<String> = emptyList(),
    /** Links to posts taken out of the line and drawn below it as cards. */
    val posts: List<PostLink> = emptyList(),
    /** GIFs taken out of the line and drawn below it, after [images]. */
    val gifs: List<Segment.Gif> = emptyList(),
    /** Where the sender's name is in [text], for drawing a paint over it; null for none. */
    val nameRange: IntRange? = null,
    val siteIcons: List<SiteIconAt> = emptyList(),
)

/**
 * The icon of a link's site, drawn over the spaces at [offset] in a [BuiltLine] that are kept free
 * for it. Not an inline picture: Android may break a line right after one, which would leave the
 * icon at the end of one line and its link on the next. The spaces are non-breaking, so they stay
 * with the link. [urls] are asked in order, see [SiteIcons.iconUrls]. [fallbackTint] is the link's
 * color, for the link sign of a site without an icon.
 */
@Immutable
internal class SiteIconAt(val offset: Int, val urls: List<String>, val fallbackTint: Color)

/**
 * Aspect ratios of emotes in [line] whose size is not known yet. Reading them while composing
 * relayouts the row once a BTTV emote's size is known.
 */
internal fun pendingAspects(line: BuiltLine): List<Float> = line.inline.values.mapNotNull { data ->
    (data as? InlineData.EmoteData)?.seg?.takeIf { s -> !s.emote.sizeKnown || s.overlays.any { !it.sizeKnown } }
        ?.let { s -> (s.overlays + s.emote).maxOf { EmoteSizes.aspectRatio(it) } }
}

/** What a placeholder in a [BuiltLine] stands for. */
internal sealed interface InlineData {
    data class ChannelData(val mark: ChannelMark) : InlineData
    data class BadgeData(val badge: Badge) : InlineData
    /** [giant]: the emote of a giant emote power-up. */
    data class EmoteData(val seg: Segment.EmoteSeg, val giant: Boolean = false) : InlineData
    /** Not clickable: the emote card would offer to type "Cheer100" into the input. */
    data class CheerData(val picture: Emote) : InlineData
    /** A sign of a whisper shown in the chat, drawn in [tint]. */
    data class WhisperData(val glyph: WhisperGlyph, val tint: Color) : InlineData
}

// SimpleDateFormat is not thread-safe: one per pattern and thread.
private val timeFormats = object : ThreadLocal<MutableMap<String, SimpleDateFormat>>() {
    override fun initialValue() = mutableMapOf<String, SimpleDateFormat>()
}

private fun formatTime(pattern: String, at: Long, zone: ZoneId): String =
    timeFormats.get()!!.getOrPut(pattern) { SimpleDateFormat(pattern, Locale.getDefault()) }
        // The phone may have travelled since.
        .apply { if (timeZone.id != zone.id) timeZone = TimeZone.getTimeZone(zone) }
        .format(Date(at))

/** Placeholder id of the channel picture; see [appendChannel]. */
internal const val CHANNEL_ID = "c"

/** The signs on a whisper's line: its mark in front, and the arrow between the two names. */
internal enum class WhisperGlyph { Received, Sent, To }

/** Placeholder ids of a whisper's mark and arrow. */
private const val WHISPER_MARK_ID = "w"
private const val WHISPER_TO_ID = "wt"

/** The picture of the message's channel, at the start of the line. */
internal fun AnnotatedString.Builder.appendChannel(channel: ChannelMark) {
    appendInlineContent(CHANNEL_ID, channel.name)
    append(' ')
}

/**
 * [selectable]: the line sits in a SelectionContainer. Its links are then only styled and carry
 * their URL under [URL_TAG], since a Compose link takes the whole touch and a hold would open it
 * instead of selecting.
 */
internal fun buildLine(
    item: ChatItem,
    style: ChatStyle,
    onName: LinkInteractionListener?,
    channel: ChannelMark?,
    selectable: Boolean = false,
): BuiltLine {
    val inline = HashMap<String, InlineData>()
    // Subs and raids have the channel in front of their header instead.
    val lineChannel = channel.takeIf { item.kind != MessageKind.UserNotice }
    lineChannel?.let { inline[CHANNEL_ID] = InlineData.ChannelData(it) }
    val deletedLook = style.deletedMessages.lookOf(item)
    val textReplaced = deletedLook == DeletedMessages.TextReplaced
    val grayedOut = deletedLook == DeletedMessages.GrayedOut
    val pulled = LinkPreviews.pull(if (textReplaced) emptyList() else item.segments, style.imageHosts, style.postCard?.sites.orEmpty(), style.gifs)
    val siteIcons = ArrayList<SiteIconAt>(0)
    val segments = pulled.rest
    if (item.kind == MessageKind.Notice) {
        val text = buildAnnotatedString {
            lineChannel?.let { appendChannel(it) }
            withStyle(SpanStyle(color = style.secondaryText, fontStyle = FontStyle.Italic)) {
                style.timestamps.pattern?.let { append(formatTime(it, item.timestamp, style.timeZone) + " ") }
                append(item.systemText ?: item.text)
                if (segments.isNotEmpty()) {
                    append(' ')
                    appendSegments(segments, inline, style, item.channel, selectable = selectable, siteIcons = siteIcons)
                }
            }
        }
        return BuiltLine(text, inline, pulled.images, pulled.posts, pulled.gifs, siteIcons = siteIcons)
    }
    if (item.kind == MessageKind.UserNotice && item.segments.isEmpty()) return BuiltLine(AnnotatedString(""), inline)

    val nameColor = readableNameColor(item.color, item.login, style.dark, style.nameColors, style.textBackground)
    val isAction = item.kind == MessageKind.Action
    var nameStart = 0
    var nameEnd = 0
    val text = buildAnnotatedString {
        lineChannel?.let { appendChannel(it) }
        style.timestamps.pattern?.let { pattern ->
            withStyle(SpanStyle(color = style.secondaryText, fontSize = (style.fontSize - 2).sp)) {
                append(formatTime(pattern, item.timestamp, style.timeZone))
            }
            append(' ')
        }
        item.whisper?.let { whisper ->
            inline[WHISPER_MARK_ID] = InlineData.WhisperData(if (whisper.outgoing) WhisperGlyph.Sent else WhisperGlyph.Received, style.secondaryText)
            // TalkBack reads the placeholder's text in place of the picture.
            appendInlineContent(WHISPER_MARK_ID, if (whisper.outgoing) style.whisperSentText else style.whisperReceivedText)
            append(' ')
        }
        item.badges.forEachIndexed { i, badge ->
            if (badge.kind in style.hiddenBadges) return@forEachIndexed
            val id = "b$i"
            inline[id] = InlineData.BadgeData(badge)
            appendInlineContent(id, badge.title)
            append(' ')
        }
        nameStart = length
        withStyle(SpanStyle(color = nameColor, fontWeight = FontWeight.Bold)) {
            if (onName == null) append(style.nameOf(item.login, item.displayName))
            // Styled like any name: every name can be tapped, so marking them would only add noise.
            else withLink(LinkAnnotation.Clickable("name", TextLinkStyles(SpanStyle()), onName)) {
                append(style.nameOf(item.login, item.displayName))
            }
        }
        nameEnd = length
        item.whisper?.let { whisper ->
            // An icon rather than "→", which most fonts set below the middle of the names.
            inline[WHISPER_TO_ID] = InlineData.WhisperData(WhisperGlyph.To, style.secondaryText)
            append(' ')
            appendInlineContent(WHISPER_TO_ID, style.whisperToText)
            append(' ')
            val toColor = readableNameColor(whisper.toColor, whisper.toLogin, style.dark, style.nameColors, style.textBackground)
            withStyle(SpanStyle(color = toColor, fontWeight = FontWeight.Bold)) { append(style.nameOf(whisper.toLogin, whisper.toDisplayName)) }
        }
        if (textReplaced) {
            append(": ")
            withStyle(SpanStyle(color = style.secondaryText, fontStyle = FontStyle.Italic)) {
                append(item.deletedBy?.let { style.deletedByText.format(it) } ?: style.deletedText)
            }
            return@buildAnnotatedString
        }
        append(if (isAction) " " else ": ")

        val body = SpanStyle(
            color = if (isAction) nameColor else Color.Unspecified,
            fontStyle = if (isAction) FontStyle.Italic else FontStyle.Normal,
            textDecoration = if (deletedLook == DeletedMessages.StruckThrough) TextDecoration.LineThrough else null,
        )
        val giantAt = if (item.powerUp == PowerUp.GiantEmote && SpecialMessage.GiantEmote in style.specialMessages) segments.indexOfLast { it is Segment.EmoteSeg } else -1
        withStyle(body) { appendSegments(segments, inline, style.withLinksFor(deletedLook), item.channel, giantAt, selectable, siteIcons) }
        // Outside the body's style, so the name is not struck through with the text.
        item.deletedBy?.takeIf { deletedLook != null }?.let { mod ->
            append(' ')
            withStyle(SpanStyle(color = style.secondaryText, fontStyle = FontStyle.Italic, fontSize = (style.fontSize - 2).sp)) {
                append(style.deletedByNote.format(mod))
            }
        }
        if (grayedOut) addStyle(SpanStyle(color = style.secondaryText), 0, length)
    }
    // Without its place a name gets no paint, which would not be gray.
    val nameRange = (nameStart until nameEnd).takeIf { !it.isEmpty() && !grayedOut }
    return BuiltLine(text, inline, pulled.images, pulled.posts, pulled.gifs, nameRange, siteIcons)
}

/**
 * The line above a reply: [template] is the localized "Replying to @name: …" with [QUOTE_MARK]
 * where the answered message goes, given as [quote] segments or as plain [fallback] text. Links are
 * always shortened and not clickable: the whole line opens the conversation and has room for one
 * line only.
 */
internal fun buildQuote(template: String, quote: List<Segment>, fallback: String, style: ChatStyle, channel: String): BuiltLine {
    val inline = HashMap<String, InlineData>()
    val at = template.indexOf(QUOTE_MARK)
    val text = buildAnnotatedString {
        if (at < 0) {
            append(template)
            return@buildAnnotatedString
        }
        append(template, 0, at)
        if (quote.isEmpty()) append(fallback)
        else quote.forEachIndexed { i, seg ->
            when (seg) {
                is Segment.Text -> append(seg.text)
                is Segment.EmoteSeg -> appendEmote(seg, "q$i", inline, style, channel)
                is Segment.Link -> withStyle(SpanStyle(color = style.linkColor)) { append(LinkText.display(seg.text, short = true)) }
                is Segment.Mention -> append(seg.name)
                is Segment.Cheer -> appendCheer(seg, "q$i", inline, style)
                is Segment.Gif -> append(seg.title)
            }
        }
        append(template, at + QUOTE_MARK.length, template.length)
    }
    return BuiltLine(text, inline)
}

/**
 * [segments] alone, without a name in front, for text that is not a chat line; see [MessageText].
 * [plainLinks]: links carry their URL under [URL_TAG] as in a [buildLine] built to be selected.
 */
internal fun buildBody(segments: List<Segment>, style: ChatStyle, plainLinks: Boolean = false): BuiltLine {
    val inline = HashMap<String, InlineData>()
    // Hidden in no channel: only emotes hidden everywhere stay words.
    val text = buildAnnotatedString { appendSegments(segments, inline, style, channel = "", selectable = plainLinks) }
    return BuiltLine(text, inline)
}

/** Placeholder for the answered message in the reply template; never part of a message. */
internal const val QUOTE_MARK = "\uE000"

private fun AnnotatedString.Builder.appendSegments(
    segments: List<Segment>,
    inline: MutableMap<String, InlineData>,
    style: ChatStyle,
    channel: String,
    giantAt: Int = -1,
    selectable: Boolean = false,
    siteIcons: MutableList<SiteIconAt>? = null,
) {
    segments.forEachIndexed { i, seg ->
        when (seg) {
            is Segment.Text -> appendMarked(seg.text, style)
            is Segment.EmoteSeg -> appendEmote(seg, "e$i", inline, style, channel, giant = i == giantAt)
            is Segment.Link -> {
                if (style.siteIcons && siteIcons != null) SiteIcons.iconUrls(seg.url, style.siteIconSources)?.let { urls ->
                    siteIcons += SiteIconAt(length, urls, style.linkColor)
                    withStyle(SpanStyle(letterSpacing = SITE_ICON_SPACING.em)) { append(SITE_ICON_SPACE) }
                }
                appendLink(seg.url, LinkText.display(seg.text, style.shortLinks), style, selectable)
            }
            is Segment.Mention -> {
                val color = seg.login?.let { readableNameColor(seg.color, it, style.dark, style.nameColors, style.textBackground) } ?: Color.Unspecified
                withStyle(SpanStyle(color = color, fontWeight = FontWeight.Bold)) { appendMarked(seg.name, style) }
            }
            is Segment.Cheer -> appendCheer(seg, "e$i", inline, style)
            // A GIF left in the line, while GIFs are off or a saver is on, is its title as a link.
            is Segment.Gif -> appendLink(seg.url, seg.title, style, selectable)
        }
    }
}

/** [text], with each of the style's search marks in it on their background. */
private fun AnnotatedString.Builder.appendMarked(text: String, style: ChatStyle) {
    val start = length
    append(text)
    for (word in style.searchMarks) {
        if (word.isEmpty()) continue
        var at = text.indexOf(word, ignoreCase = true)
        while (at >= 0) {
            addStyle(SpanStyle(background = style.searchMarkBackground), start + at, start + at + word.length)
            at = text.indexOf(word, at + word.length, ignoreCase = true)
        }
    }
}

/**
 * The room for a site icon: two figure spaces, which no line breaks after, each about half an em
 * wide. With [SITE_ICON_SPACING] they hold the icon and the gap to its link.
 */
private const val SITE_ICON_SPACE = "\u2007\u2007"
private const val SITE_ICON_SPACING = 0.15f

/** Annotation tag of a link's URL in a line built to be selected; see [buildLine]. */
internal const val URL_TAG = "url"

private fun AnnotatedString.Builder.appendLink(url: String, text: String, style: ChatStyle, selectable: Boolean) {
    val linkStyle = SpanStyle(color = style.linkColor, textDecoration = style.linkDecoration)
    if (!selectable) {
        withLink(LinkAnnotation.Url(url, TextLinkStyles(linkStyle))) { append(text) }
        return
    }
    pushStringAnnotation(URL_TAG, url)
    withStyle(linkStyle) { append(text) }
    pop()
}

/**
 * [seg] as a picture, with emotes the user hid in [channel] as their name. The layers still shown
 * stay stacked; a hidden bottom emote's name goes before them, hidden layers' names after.
 */
private fun AnnotatedString.Builder.appendEmote(
    seg: Segment.EmoteSeg,
    id: String,
    inline: MutableMap<String, InlineData>,
    style: ChatStyle,
    channel: String,
    giant: Boolean = false,
) {
    val hidden = style.hiddenEmotes
    val layers = listOf(seg.emote) + seg.overlays
    val shown = if (hidden.isEmpty()) layers else layers.filterNot { hidden.hides(it, channel) }
    val modifiers = if (hidden.isEmpty()) seg.modifiers else seg.modifiers.filterNot { hidden.hides(it, channel) }
    if (shown.size == layers.size && modifiers.size == seg.modifiers.size) {
        inline[id] = InlineData.EmoteData(seg, giant)
        appendInlineContent(id, seg.emote.name)
        return
    }
    val hiddenNames = layers.filter { it !in shown }.map { it.name } + seg.modifiers.filter { it !in modifiers }.map { it.name }
    val baseHidden = seg.emote !in shown
    if (baseHidden) append(hiddenNames.first())
    if (shown.isNotEmpty()) {
        if (baseHidden) append(' ')
        val stack = Segment.EmoteSeg(shown.first(), shown.drop(1), modifiers)
        inline[id] = InlineData.EmoteData(stack, giant)
        appendInlineContent(id, stack.emote.name)
    }
    (if (baseHidden) hiddenNames.drop(1) else hiddenNames).forEach { append(' '); append(it) }
}

/** The cheermote in the theme's variant, then the amount in its tier's color. */
private fun AnnotatedString.Builder.appendCheer(seg: Segment.Cheer, id: String, inline: MutableMap<String, InlineData>, style: ChatStyle) {
    val picture = if (style.dark) seg.dark else seg.light
    inline[id] = InlineData.CheerData(picture)
    appendInlineContent(id, picture.name)
    withStyle(SpanStyle(color = chatColor(seg.color, style.dark, style.textBackground), fontWeight = FontWeight.Bold)) { append(seg.amount.toString()) }
}
