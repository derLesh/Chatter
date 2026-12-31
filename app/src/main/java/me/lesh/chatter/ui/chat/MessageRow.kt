package me.lesh.chatter.ui.chat

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.util.LruCache
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.network.HttpException
import coil3.request.ImageRequest
import coil3.request.transformations
import kotlinx.coroutines.delay
import me.lesh.chatter.R
import me.lesh.chatter.badges.Badge
import me.lesh.chatter.badges.NamePaint
import me.lesh.chatter.chat.AutoModHold
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.LinkText
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.PowerUp
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.emotes.FfzEffects
import me.lesh.chatter.settings.DeletedMessages
import me.lesh.chatter.settings.SpecialMessage

private const val BADGE_EM = 1.35f

/** A whisper's signs are glyphs rather than pictures, so they stay near the text's size. */
private val WhisperGlyph.em: Float get() = if (this == WhisperGlyph.To) 1f else 1.15f

private val WhisperGlyph.icon: Int get() = when (this) {
    WhisperGlyph.Received -> R.drawable.ic_drafts
    WhisperGlyph.Sent -> R.drawable.ic_outgoing_mail
    WhisperGlyph.To -> R.drawable.ic_arrow_right_alt
}
/** Height of a site icon in front of a link, a little taller than the letters. */
private const val SITE_ICON_EM = 1.1f
private val SITE_ICON_CORNER = 3.dp
/** How strongly a rule's highlight color tints the background. */
private const val HIGHLIGHT_ALPHA = 0.2f
/**
 * History is dimmed so live chat stands out. Half leaves text on black at about 5:1, but on white
 * at about 3:1, so the light theme keeps more to look as dimmed and stay as readable.
 */
private const val HISTORICAL_ALPHA = 0.5f
private const val HISTORICAL_ALPHA_LIGHT = 0.65f
private const val STRUCK_THROUGH_ALPHA = 0.4f
/** For the other looks of a deleted message, whose gray or missing text already tells it apart. */
private const val DELETED_ALPHA = 0.65f
private const val EMOTE_EM = 2.1f
/** About twice the height of a normal line. */
private const val LARGE_EMOTE_EM = 3f
private val DIVIDER_WIDTH = 1.dp
/** Large enough to recognize the picture, small enough not to fill the screen. */
private val IMAGE_MAX_WIDTH = 220.dp
private val IMAGE_MAX_HEIGHT = 180.dp
/**
 * Size of a picture that shares the row. Two fit side by side on the narrowest phone, so the row
 * only wraps when they really do not fit.
 */
private val IMAGE_SHARED_MAX_WIDTH = 150.dp
private val IMAGE_SHARED_MAX_HEIGHT = 130.dp
private val IMAGE_GAP = 4.dp
/**
 * How long a linked image may take before its link and a spinner stand in for it. Pictures from
 * the cache arrive well within it, so scrolling back does not flash the link.
 */
private const val IMAGE_LOADING_HINT_DELAY_MS = 300L

/** Between an image's link and the spinner or error sign in front of it. */
private val LINK_SIGN_GAP = 6.dp

/**
 * How a message was touched; the screen decides what each does. [Thread] is a tap on the reply
 * line; [Allow] and [Deny] are the buttons under a message AutoMod holds.
 */
enum class MessageGesture { Tap, NameTap, Hold, Thread, Allow, Deny }

/**
 * One message. [onGesture] receives taps, holds and name taps; without it the row is display only,
 * as in the user card. [channel] shows the channel's picture in front, for mixed lists.
 * [onBadgeHold] receives a held badge; a tap on one still counts as a tap on the message.
 * [selectable]: the row sits in a SelectionContainer, so a hold on a link selects text instead of
 * opening it; a tap still opens it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageRow(
    item: ChatItem,
    style: ChatStyle,
    imageLoader: ImageLoader,
    onGesture: ((ChatItem, MessageGesture) -> Unit)?,
    onEmoteClick: ((EmoteTap) -> Unit)? = null,
    channel: ChannelMark? = null,
    onBadgeHold: ((Badge) -> Unit)? = null,
    selectable: Boolean = false,
) {
    val currentItem by rememberUpdatedState(item)
    val currentGesture by rememberUpdatedState(onGesture)
    // The name is a link inside the text, so a tap on it is distinguishable from one on the
    // message. Kept stable; a new instance would rebuild the line on every recomposition.
    val nameTap = remember { LinkInteractionListener { currentGesture?.invoke(currentItem, MessageGesture.NameTap) } }
    val nameClickable = onGesture != null && item.login != null
    val rowStyle = remember(item, style) { style.forRow(item) }
    val built = remember(item, rowStyle, nameClickable, channel, selectable) {
        buildLine(item, rowStyle, nameTap.takeIf { nameClickable }, channel, selectable)
    }
    // Stable wrapper, so a new callback instance does not rebuild the inline content.
    val currentEmoteClick by rememberUpdatedState(onEmoteClick)
    val emoteClick = remember { { seg: Segment.EmoteSeg -> currentEmoteClick?.invoke(EmoteTap(seg, currentItem.channel)); Unit } }
    val labels = style.gestureLabels
    val tapLabel = labels?.tapOn(item, style.deletedMessages)
    val currentBadgeHold by rememberUpdatedState(onBadgeHold)
    val badgeGestures = remember(tapLabel, labels?.hideBadge) {
        BadgeGestures(
            onTap = { currentGesture?.invoke(currentItem, MessageGesture.Tap) },
            onHold = { badge -> currentBadgeHold?.invoke(badge) },
            tapLabel = tapLabel,
            holdLabel = labels?.hideBadge,
        )
    }
    val measured = pendingAspects(built)
    val emoteEm = if (style.largeEmotes) LARGE_EMOTE_EM else EMOTE_EM
    val heldBadges = badgeGestures.takeIf { onBadgeHold != null }
    val inlineContent = remember(built, imageLoader, measured, style.smallEmotes, style.emoteFrameRate, style.largeEmotes, heldBadges, style.haptics) {
        built.inline.mapValues { (_, data) ->
            inlineFor(
                data, imageLoader, emoteClick.takeIf { onEmoteClick != null }, style.smallEmotes, style.emoteFrameRate,
                emoteEm, style.largeEmotes, heldBadges, style.haptics,
            )
        }
    }

    val firstMessage = item.isFirstMessage && SpecialMessage.FirstMessage in style.specialMessages
    val background = style.rowBackground(item)
    val deletedLook = style.deletedMessages.lookOf(item)
    val spokenState = style.deletedMessages.spokenState(item)?.let { stringResource(it) }
    val hold = item.autoMod
    // Allowed, it arrives in the chat on its own, so its held copy keeps only the mark.
    val bodyShown = hold?.state != AutoModHold.State.Allowed
    // Pictures and posts show as their link until they have loaded.
    val attachmentStyle = remember(rowStyle, deletedLook) { rowStyle.withLinksFor(deletedLook) }

    Column(
        Modifier
            .fillMaxWidth()
            .background(background)
            .then(style.dividerColor?.let { color -> Modifier.drawBehind { drawDivider(color) } } ?: Modifier)
            .then(
                if (onGesture == null) Modifier else Modifier.combinedClickable(
                    onClickLabel = tapLabel,
                    onLongClickLabel = labels?.holdOn(item, style.deletedMessages),
                    onClick = { onGesture(item, MessageGesture.Tap) },
                    onLongClick = { onGesture(item, MessageGesture.Hold) },
                    hapticFeedbackEnabled = style.haptics,
                ),
            )
            .then(spokenState?.let { state -> Modifier.semantics(mergeDescendants = true) { stateDescription = state } } ?: Modifier)
            .padding(horizontal = 8.dp, vertical = 2.dp)
            // Modulated per draw instead of Modifier.alpha, which renders each dimmed row into an
            // offscreen layer: tens of thousands of saveLayers while scrolling dimmed history. Text
            // and emotes never overlap, so the result looks the same.
            .graphicsLayer {
                alpha = when {
                    hold?.undecided == false -> DELETED_ALPHA
                    deletedLook == DeletedMessages.StruckThrough -> STRUCK_THROUGH_ALPHA
                    item.historical -> if (style.dark) HISTORICAL_ALPHA else HISTORICAL_ALPHA_LIGHT
                    deletedLook != null -> DELETED_ALPHA
                    else -> 1f
                }
                compositingStrategy = CompositingStrategy.ModulateAlpha
            },
    ) {
        hold?.let { AutoModMark(it, style, rowStyle) }
        item.suspicion?.let { suspicion ->
            val labelSize = (style.fontSize - 2).sp
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(
                    ImageVector.vectorResource(R.drawable.ic_visibility),
                    contentDescription = null,
                    tint = rowStyle.warning,
                    modifier = Modifier.size(with(LocalDensity.current) { labelSize.toDp() }),
                )
                Text(
                    text = suspicionMark(suspicion),
                    color = rowStyle.warning,
                    fontSize = labelSize,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        if (firstMessage) {
            val labelSize = (style.fontSize - 2).sp
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(
                    ImageVector.vectorResource(R.drawable.ic_waving_hand),
                    contentDescription = null,
                    tint = rowStyle.accent,
                    modifier = Modifier.size(with(LocalDensity.current) { labelSize.toDp() }),
                )
                Text(
                    text = stringResource(R.string.first_message),
                    color = rowStyle.accent,
                    fontSize = labelSize,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        if (item.rewardId != null && SpecialMessage.Reward in style.specialMessages) {
            Text(
                text = style.rewardNames[item.rewardId]?.let { stringResource(R.string.reward_redeemed_named, it) }
                    ?: stringResource(R.string.reward_redeemed),
                color = rowStyle.accent,
                fontSize = (style.fontSize - 2).sp,
                fontWeight = FontWeight.Medium,
            )
        }
        if (item.powerUp == PowerUp.Effect && SpecialMessage.Effect in style.specialMessages) {
            Text(
                text = stringResource(R.string.message_effect),
                color = style.secondaryText,
                fontSize = (style.fontSize - 2).sp,
            )
        }
        // With the text replaced, only the author is left of it.
        item.reply?.takeIf { deletedLook != DeletedMessages.TextReplaced }?.let { reply ->
            // The quote is inserted where the string puts it, whatever order a language uses.
            val template = if (style.answersBlocked(reply)) stringResource(R.string.reply_to_blocked)
            else stringResource(R.string.reply_to, style.nameOf(reply.parentLogin, reply.parentDisplayName), QUOTE_MARK)
            val quote = remember(template, item, rowStyle) { buildQuote(template, item.quote, reply.parentBody, rowStyle, item.channel) }
            val quoteMeasured = pendingAspects(quote)
            val quoteContent = remember(quote, imageLoader, quoteMeasured, style.smallEmotes, style.emoteFrameRate) {
                quote.inline.mapValues { (_, data) ->
                    inlineFor(data, imageLoader, null, style.smallEmotes, style.emoteFrameRate, QUOTE_EMOTE_EM)
                }
            }
            Text(
                text = if (style.hidesQuoteOf(item)) AnnotatedString(template.replace(QUOTE_MARK, style.deletedText)) else quote.text,
                inlineContent = quoteContent,
                color = style.secondaryText,
                fontSize = (style.fontSize - 2).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                // Its own tap target, so opening the conversation is not the same tap as answering.
                modifier = if (onGesture == null) Modifier else Modifier
                    .fillMaxWidth()
                    .clickable(onClickLabel = labels?.tapOnReplyLine(item, style.deletedMessages)) { onGesture(item, MessageGesture.Thread) },
            )
        }
        val header = item.watchStreak?.let { streams ->
            val name = style.nameOf(item.login, item.displayName)
            pluralStringResource(R.plurals.watch_streak, streams, name, streams)
        } ?: item.systemText
        if (item.kind == MessageKind.UserNotice && header != null) {
            // The channel goes in front of the header, since subs and raids often have no message
            // of their own.
            Text(
                text = remember(header, channel) {
                    buildAnnotatedString {
                        if (channel != null) appendChannel(channel)
                        append(header)
                    }
                },
                inlineContent = if (channel == null) emptyMap() else remember(channel, imageLoader) {
                    mapOf(CHANNEL_ID to inlineFor(InlineData.ChannelData(channel), imageLoader, null))
                },
                color = rowStyle.accent,
                fontSize = style.fontSize.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        if (built.text.isNotEmpty() && bodyShown) {
            val paint = item.paint?.takeIf { style.paints && built.nameRange != null }
            val uriHandler = LocalUriHandler.current
            val textLayout = remember { TextLayoutHolder() }
            val glyphColor = if (style.dark) MaterialTheme.colorScheme.onSurface.toArgb() else null
            val lineModifier = (if (!selectable) Modifier else Modifier.openLinksOnTap(built.text, textLayout, uriHandler::openUri))
                .siteIcons(rememberSiteIconPictures(built.siteIcons, imageLoader, glyphColor), textLayout, style.fontSize.sp)
            val bodyStyle = LocalTextStyle.current.copy(
                fontSize = style.fontSize.sp,
                lineHeight = style.lineHeight,
                lineHeightStyle = LINES_FIT_EMOTES,
            )
            val bodyText = remember(built, style.lineSpacing, emoteEm) { built.bodyText(style.lineSpacing, emoteEm) }
            val line = @Composable {
                if (paint == null) {
                    Text(
                        text = bodyText,
                        inlineContent = inlineContent,
                        style = bodyStyle,
                        onTextLayout = { textLayout.result = it },
                        modifier = lineModifier,
                    )
                } else {
                    PaintedLine(built, bodyText, paint, inlineContent, rowStyle, bodyStyle, imageLoader, lineModifier, onTextLayout = { textLayout.result = it })
                }
            }
            val links = remember(built, selectable) { if (selectable) built.text.plainLinks() else emptyList() }
            if (links.isEmpty()) line() else LinkStops(links, textLayout, uriHandler::openUri, text = line)
        }
        if ((built.images.isNotEmpty() || built.gifs.isNotEmpty()) && bodyShown) {
            // Side by side while they fit; two pictures in a message usually belong together.
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(IMAGE_GAP),
                verticalArrangement = Arrangement.spacedBy(IMAGE_GAP),
                modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
            ) {
                val alone = built.images.size + built.gifs.size == 1
                built.images.forEach { url -> LinkedImage(url, attachmentStyle, imageLoader, alone) }
                built.gifs.forEach { gif -> LinkedImage(gif.url, attachmentStyle, imageLoader, alone, title = gif.title) }
            }
        }
        style.postCard?.takeIf { bodyShown }?.let { card -> built.posts.forEach { PostCard(it, card, attachmentStyle, imageLoader, item.channel, item.sourceRoomId) } }
        if (hold?.open == true && onGesture != null) {
            AutoModButtons { allow -> onGesture(item, if (allow) MessageGesture.Allow else MessageGesture.Deny) }
        }
    }
}

/**
 * A message's text alone, with its emotes, for a place that draws its own frame around it, such as
 * a whisper's bubble. Emotes keep the size they have in the chat, whatever [textStyle]'s size.
 * With [onLinkTap], a short tap on a link calls it instead of opening the link, and a hold passes
 * through to whatever holds the text: a Compose link takes the whole touch. [linkStops]: TalkBack
 * and the Tab key reach those links too. [author] is said in front of the text, for a place that
 * shows who wrote it by other means.
 */
@Composable
fun MessageText(
    segments: List<Segment>,
    style: ChatStyle,
    imageLoader: ImageLoader,
    textStyle: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    onLinkTap: ((url: String) -> Unit)? = null,
    linkStops: Boolean = true,
    author: String? = null,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    val plainLinks = onLinkTap != null
    val built = remember(segments, style, plainLinks) { buildBody(segments, style, plainLinks) }
    val measured = pendingAspects(built)
    val chatEmoteEm = if (style.largeEmotes) LARGE_EMOTE_EM else EMOTE_EM
    val emoteEm = chatEmoteEm * style.fontSize / textStyle.fontSize.value
    val inlineContent = remember(built, imageLoader, measured, emoteEm, style.smallEmotes, style.emoteFrameRate, style.largeEmotes) {
        built.inline.mapValues { (_, data) ->
            inlineFor(data, imageLoader, null, style.smallEmotes, style.emoteFrameRate, emoteEm, style.largeEmotes)
        }
    }
    val lineSpacing = textStyle.lineHeight.value / textStyle.fontSize.value
    val text = remember(built, lineSpacing, emoteEm) { built.bodyText(lineSpacing, emoteEm) }
    val textLayout = remember { TextLayoutHolder() }
    val currentOnLinkTap by rememberUpdatedState(onLinkTap)
    // Only text with a link listens for taps; most has none.
    val links = remember(text, plainLinks) { if (plainLinks) text.plainLinks() else emptyList() }
    val openLink = { url: String -> currentOnLinkTap?.invoke(url); Unit }
    val line = @Composable { lineModifier: Modifier ->
        Text(
            text = text,
            inlineContent = inlineContent,
            color = color,
            style = textStyle.copy(lineHeightStyle = LINES_FIT_EMOTES),
            onTextLayout = {
                textLayout.result = it
                onTextLayout?.invoke(it)
            },
            modifier = if (author == null) lineModifier else lineModifier.saidBy(author, text.text),
        )
    }
    if (links.isEmpty()) line(modifier)
    // Wrapped without stops too: a text that moves into or out of the wrapper starts over, its emotes included.
    else LinkStops(if (linkStops) links else emptyList(), textLayout, openLink, modifier) {
        line(Modifier.openLinksOnTap(text, textLayout, openLink))
    }
}

/** Lets a screen reader say [text] as the chat writes a message, "[author]: [text]". */
internal fun Modifier.saidBy(author: String, text: String): Modifier = semantics { contentDescription = "$author: $text" }

/**
 * Each line is as tall as the line spacing asks, and a line with an emote as tall as its emote.
 * Compose's usual mode gives every line of a message the same height, so one emote would either
 * reach into the line above or spread all lines of the message as far apart as the emote is tall.
 */
private val LINES_FIT_EMOTES = LineHeightStyle.Default.copy(mode = LineHeightStyle.Mode.PerLine)

/** Whether this badge, emote or cheer makes its line taller than [lineSpacing], in em. */
private fun InlineData.tallerThan(lineSpacing: Float, emoteEm: Float): Boolean = when (this) {
    is InlineData.BadgeData, is InlineData.ChannelData -> BADGE_EM > lineSpacing
    is InlineData.CheerData -> emoteEm > lineSpacing
    is InlineData.EmoteData -> giant || emoteEm > lineSpacing
    is InlineData.WhisperData -> glyph.em > lineSpacing
}

/** The message text, with [withRunPerWord] from the first picture taller than the line on. */
private fun BuiltLine.bodyText(lineSpacing: Float, emoteEm: Float): AnnotatedString {
    val pictures = text.getStringAnnotations(0, text.length).filter { it.item in inline }
    val firstTall = pictures.filter { inline.getValue(it.item).tallerThan(lineSpacing, emoteEm) }.minOfOrNull { it.start }
        ?: return text
    return text.withRunPerWord(firstTall, pictures.map { it.start until it.end })
}

/**
 * StaticLayout hands a line's final height on to the next line while both lie in the same span
 * run, so with [LINES_FIT_EMOTES] every line after an emote's line would stay as tall. A neutral
 * size span ends a run wherever a line can break after [from], and that resets it. A span on every
 * other word is enough, since a run ends where a span starts as well as where it ends.
 *
 * [pictures] are the badges and emotes, which stand in for their title. A title may have spaces,
 * such as "1-Year Subscriber", and a run that ended inside it would measure the picture once for
 * every piece. Text without spaces, such as Chinese, still breaks inside a run.
 */
internal fun AnnotatedString.withRunPerWord(from: Int, pictures: List<IntRange>): AnnotatedString {
    val sorted = pictures.sortedBy { it.first }
    var picture = 0
    val runEnds = ArrayList<Int>()
    var i = from
    while (i < length) {
        while (picture < sorted.size && sorted[picture].last < i) picture++
        if (picture < sorted.size && i >= sorted[picture].first) {
            i = sorted[picture].last + 1
            continue
        }
        val char = this[i++]
        val breakAfter = char.isWhitespace() || char in BREAKS_AFTER
        if (breakAfter && i < length && !this[i].isWhitespace()) runEnds += i
    }
    if (runEnds.isEmpty()) return this
    runEnds += length
    return AnnotatedString.Builder(this).apply {
        var start = from
        runEnds.forEachIndexed { index, end ->
            if (index % 2 == 0) addStyle(SAME_SIZE, start, end)
            start = end
        }
    }.toAnnotatedString()
}

/** Where a line also breaks between two words: in links and hyphenated words. */
private const val BREAKS_AFTER = "/-‐–—"

private val SAME_SIZE = SpanStyle(fontSize = 1.em)

/** The row's own tint over the chat: a mention, a highlight, a sub, a whisper; transparent for most. */
internal fun ChatStyle.rowBackground(item: ChatItem): Color {
    val firstMessage = item.isFirstMessage && SpecialMessage.FirstMessage in specialMessages
    return when {
        // Never a mention or a rule's match: those are only looked for in channel messages.
        item.whisper != null -> whisperBackground
        item.highlight == ChatItem.MENTION_HIGHLIGHT -> mentionBackground
        // A rule's own color beats the mention color.
        item.highlight != null -> Color(item.highlight).copy(alpha = HIGHLIGHT_ALPHA)
        item.isMention -> mentionBackground
        // Above the paid highlights: a mod has to see it whatever else the message is. A message
        // AutoMod holds takes the same red until someone decided.
        item.suspicion != null || item.autoMod?.undecided == true -> suspiciousBackground
        item.powerUp == PowerUp.Highlighted && SpecialMessage.Highlighted in specialMessages -> highlightedBackground
        firstMessage -> firstMessageBackground
        // Cheers stand out a little, like subs.
        item.kind == MessageKind.UserNotice || item.bits > 0 -> noticeBackground
        item.alternate && alternateBackground != null -> alternateBackground
        else -> Color.Transparent
    }
}

/** A hairline along the row's bottom edge, across its full width. */
private fun DrawScope.drawDivider(color: Color) {
    val y = size.height - DIVIDER_WIDTH.toPx() / 2
    drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = DIVIDER_WIDTH.toPx())
}

/**
 * A line whose name has a 7TV paint. The paint is placed once the line is laid out and the name's
 * bounds are known; see [NamePaintBrush].
 */
@Composable
private fun PaintedLine(
    built: BuiltLine,
    bodyText: AnnotatedString,
    paint: NamePaint,
    inlineContent: Map<String, InlineTextContent>,
    style: ChatStyle,
    textStyle: TextStyle,
    imageLoader: ImageLoader,
    modifier: Modifier,
    onTextLayout: (TextLayoutResult) -> Unit,
) {
    val range = built.nameRange ?: return
    val image = paint.imageUrl?.let { rememberPaintImage(it, imageLoader, style.dark) }
    val brush = remember(built, paint, image, style) {
        if (paint.kind == NamePaint.Kind.Image && image == null) null else NamePaintBrush(paint, image, style)
    }
    val density = LocalDensity.current
    val text = remember(bodyText, paint, brush, density, style) {
        AnnotatedString.Builder(bodyText).apply {
            addStyle(namePaintStyle(paint, brush, density, style), range.first, range.last + 1)
        }.toAnnotatedString()
    }
    Text(
        text = text,
        inlineContent = inlineContent,
        style = textStyle,
        onTextLayout = { layout ->
            brush?.place(layout, range)
            onTextLayout(layout)
        },
        modifier = modifier,
    )
}

/**
 * Opens the link under a short tap on a line built to be selected, whose links are only styled
 * text with their URL under [URL_TAG]. The touch is never consumed, so a hold still reaches the
 * SelectionContainer and selects.
 */
private fun Modifier.openLinksOnTap(text: AnnotatedString, layout: TextLayoutHolder, open: (String) -> Unit) =
    pointerInput(text) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation() }
                ?: return@awaitEachGesture
            val result = layout.result ?: return@awaitEachGesture
            // The offset is the nearest gap between characters; the one tapped is on either side.
            val offset = result.getOffsetForPosition(up.position)
            val tapped = listOf(offset, offset - 1).firstOrNull { it in text.indices && up.position in result.getBoundingBox(it) }
                ?: return@awaitEachGesture
            text.getStringAnnotations(URL_TAG, tapped, tapped + 1).firstOrNull()?.let { open(it.item) }
        }
    }

/**
 * A linked image or GIF shown in place of its URL. Tapping shows it full screen in [LocalImageViewer],
 * or opens the link where there is none. The link, written as [title] if there is one, stands in
 * with a spinner while a slow image loads, and in red after an error sign when it failed to load.
 * [alone]: the only picture in the message, which may use more width.
 */
@Composable
private fun LinkedImage(url: String, style: ChatStyle, loader: ImageLoader, alone: Boolean, title: String? = null) {
    val retry = remember(url) { PictureRetry() }
    // Stays while the picture is asked for again, so the row does not change its height each time.
    var failed by remember(url) { mutableStateOf(false) }
    var loaded by remember(url) { mutableStateOf(false) }
    var slow by remember(url) { mutableStateOf(false) }
    LaunchedEffect(url) {
        delay(IMAGE_LOADING_HINT_DELAY_MS)
        slow = true
    }
    retry.AskAgain()
    val uriHandler = LocalUriHandler.current
    val viewer = LocalImageViewer.current
    val origin = remember(url) { ImageOrigin() }
    // A recycled row is attached again for another message; the viewer must not shrink into it.
    DisposableEffect(origin) { onDispose { origin.coordinates = null } }
    val maxWidth = if (alone) IMAGE_MAX_WIDTH else IMAGE_SHARED_MAX_WIDTH
    // Until it has loaded the image takes no room, so only the link drawn over it shows.
    Box {
        if (retry.error == null) {
            AsyncImage(
                model = url,
                contentDescription = title?.removeSurrounding("[", "]") ?: stringResource(R.string.linked_image),
                imageLoader = loader,
                contentScale = ContentScale.Fit,
                alignment = Alignment.TopStart,
                onSuccess = {
                    origin.image = it.result.image
                    loaded = true
                },
                onError = {
                    failed = true
                    retry.error = it.result.throwable
                },
                modifier = Modifier
                    .sizeIn(maxWidth = maxWidth, maxHeight = if (alone) IMAGE_MAX_HEIGHT else IMAGE_SHARED_MAX_HEIGHT)
                    .onPlaced { origin.coordinates = it }
                    .graphicsLayer { alpha = if (viewer?.covers(origin) == true) 0f else 1f }
                    .clip(RoundedCornerShape(LINKED_IMAGE_CORNER))
                    .clickable { viewer?.show(url, title, origin) ?: uriHandler.openUri(url) },
            )
        }
        when {
            loaded -> Unit
            failed -> FailedLink(url, title, style)
            slow -> LoadingLink(url, title, style, maxWidth)
        }
    }
}

/** The link of an image that failed to load, whole, with the error sign on its first line. */
@Composable
private fun FailedLink(url: String, title: String?, style: ChatStyle) {
    val density = LocalDensity.current
    val signSize = with(density) { style.fontSize.sp.toDp() }
    val firstLineHeight = with(density) { style.lineHeight.toDp() }
    Row(horizontalArrangement = Arrangement.spacedBy(LINK_SIGN_GAP)) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.height(firstLineHeight)) {
            Icon(
                ImageVector.vectorResource(R.drawable.ic_error),
                contentDescription = stringResource(R.string.image_viewer_failed),
                tint = style.failedImageLinkColor,
                modifier = Modifier.size(signSize),
            )
        }
        Text(
            text = remember(url, title, style) { linkText(url, style.copy(linkColor = style.failedImageLinkColor), title) },
            fontSize = style.fontSize.sp,
            lineHeight = style.lineHeight,
        )
    }
}

/** The link of an image that is still loading, after a spinner and cut to [maxWidth]. */
@Composable
private fun LoadingLink(url: String, title: String?, style: ChatStyle, maxWidth: Dp) {
    val spinnerSize = with(LocalDensity.current) { style.fontSize.sp.toDp() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LINK_SIGN_GAP),
        modifier = Modifier.widthIn(max = maxWidth),
    ) {
        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(spinnerSize))
        Text(
            text = remember(url, title, style.linkColor, style.linkDecoration, style.shortLinks) { linkText(url, style, title) },
            fontSize = style.fontSize.sp,
            lineHeight = style.lineHeight,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** [url] as a link in the chat, for a picture or post that could not be shown. */
internal fun linkText(url: String, style: ChatStyle, title: String? = null) = buildAnnotatedString {
    withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = style.linkColor, textDecoration = style.linkDecoration)))) {
        append(title ?: LinkText.display(url, style.shortLinks))
    }
}

/**
 * Icon URLs that answered with an error, such as a 404. That answer is not cached, so without this
 * every row with such a link would ask again. Bounded: a few hundred short URLs.
 */
private val missingSiteIcons = LruCache<String, Unit>(256)

/** A site's icon as it loads, and whether no service has one. */
private class SiteIconPicture(val painter: Painter, val missing: State<Boolean>)

/**
 * The first of [urls] that has an icon: a service that answers with an error passes on to the
 * next. [glyphColor]: what a dark glyph is drawn in, on a dark chat; see [DarkGlyphs].
 */
@Composable
private fun rememberSiteIcon(urls: List<String>, loader: ImageLoader, glyphColor: Int?): SiteIconPicture {
    val asking = remember(urls) { mutableStateOf(urls.firstOrNull { missingSiteIcons.get(it) == null }) }
    val missing = remember(urls) { derivedStateOf { asking.value == null } }
    val context = LocalPlatformContext.current
    val request = remember(asking.value, glyphColor) {
        asking.value?.let { url ->
            ImageRequest.Builder(context).data(url).apply { glyphColor?.let { transformations(DarkGlyphs.Lighten(it)) } }.build()
        }
    }
    val retry = remember(asking.value) { PictureRetry() }
    retry.AskAgain()
    val painter = key(retry.timesAskedAgain) {
        rememberAsyncImagePainter(
            model = request,
            imageLoader = loader,
            // Only an answer counts; without a connection the icon is asked for again later.
            onError = { error ->
                val url = error.result.request.data as? String
                val failure = error.result.throwable
                if (failure !is HttpException || failure.response.code == PictureWaits.NO_NETWORK) {
                    retry.error = failure
                } else if (url != null && url == asking.value) {
                    missingSiteIcons.put(url, Unit)
                    asking.value = urls.getOrNull(urls.indexOf(url) + 1)
                }
            },
        )
    }
    return remember(painter, missing) { SiteIconPicture(painter, missing) }
}

/** The [BuiltLine.siteIcons] of a line with their pictures, in the same order. */
private class SiteIconPictures(val icons: List<SiteIconAt>, val pictures: List<SiteIconPicture>, val linkSign: Painter)

/** Null for a line without site icons. */
@Composable
private fun rememberSiteIconPictures(icons: List<SiteIconAt>, loader: ImageLoader, glyphColor: Int?): SiteIconPictures? {
    if (icons.isEmpty()) return null
    val pictures = icons.mapIndexed { i, icon -> key(i, icon.urls) { rememberSiteIcon(icon.urls, loader, glyphColor) } }
    val linkSign = rememberVectorPainter(ImageVector.vectorResource(R.drawable.ic_link))
    return SiteIconPictures(icons, pictures, linkSign)
}

/**
 * Draws a line's site icons over the spaces kept for them, once [layout] knows where those are. A
 * site without an icon gets the link sign in its link's color.
 */
private fun Modifier.siteIcons(icons: SiteIconPictures?, layout: TextLayoutHolder, fontSize: TextUnit): Modifier =
    if (icons == null) this else drawWithContent {
        drawContent()
        val result = layout.result ?: return@drawWithContent
        val side = (fontSize * SITE_ICON_EM).toPx()
        val corner = CornerRadius(SITE_ICON_CORNER.toPx())
        val iconSize = Size(side, side)
        val clip = Path().apply { addRoundRect(RoundRect(0f, 0f, side, side, corner)) }
        icons.icons.forEachIndexed { i, icon ->
            if (icon.offset >= result.layoutInput.text.length) return@forEachIndexed
            val box = result.getBoundingBox(icon.offset)
            translate(box.left, box.center.y - side / 2) {
                val picture = icons.pictures[i]
                if (picture.missing.value) {
                    with(icons.linkSign) { draw(Size(side, side), colorFilter = ColorFilter.tint(icon.fallbackTint)) }
                    return@translate
                }
                clipPath(clip) { with(picture.painter) { draw(iconSize) } }
            }
        }
    }

/** What a badge in a line does when touched; kept stable so the inline content is not rebuilt. */
private class BadgeGestures(val onTap: () -> Unit, val onHold: (Badge) -> Unit, val tapLabel: String?, val holdLabel: String?)

@OptIn(ExperimentalFoundationApi::class)
private fun inlineFor(
    data: InlineData,
    loader: ImageLoader,
    onEmoteClick: ((Segment.EmoteSeg) -> Unit)?,
    smallEmotes: Boolean = false,
    frameRate: Float = EmoteFrameRate.ACTIVE,
    emoteEm: Float = EMOTE_EM,
    largeEmotes: Boolean = false,
    badgeGestures: BadgeGestures? = null,
    haptics: Boolean = true,
): InlineTextContent = when (data) {
    is InlineData.ChannelData -> InlineTextContent(
        Placeholder(BADGE_EM.em, BADGE_EM.em, PlaceholderVerticalAlign.Center),
    ) {
        RetriedImage(
            model = data.mark.avatarUrl,
            contentDescription = data.mark.name,
            loader = loader,
            modifier = Modifier.fillMaxSize().clip(CircleShape),
        )
    }
    is InlineData.BadgeData -> InlineTextContent(
        Placeholder(BADGE_EM.em, BADGE_EM.em, PlaceholderVerticalAlign.Center),
    ) {
        RetriedImage(
            model = badgePicture(data.badge.url, data.badge.urlOnLight),
            contentDescription = data.badge.title,
            loader = loader,
            modifier = Modifier.fillMaxSize().badgeBackground(data.badge.background).then(
                if (badgeGestures == null) Modifier else Modifier.combinedClickable(
                    onClickLabel = badgeGestures.tapLabel,
                    onLongClickLabel = badgeGestures.holdLabel,
                    onClick = badgeGestures.onTap,
                    onLongClick = { badgeGestures.onHold(data.badge) },
                    hapticFeedbackEnabled = haptics,
                ),
            ),
        )
    }
    // Centered on the letters, not the line: a line spaced wider than the text would put a sign
    // centered on it below the middle of the names.
    is InlineData.WhisperData -> InlineTextContent(
        Placeholder(data.glyph.em.em, data.glyph.em.em, PlaceholderVerticalAlign.TextCenter),
    ) {
        Icon(
            painter = painterResource(data.glyph.icon),
            contentDescription = null,
            tint = data.tint,
            modifier = Modifier.fillMaxSize(),
        )
    }
    is InlineData.CheerData -> InlineTextContent(
        Placeholder(emoteEm.em, emoteEm.em, PlaceholderVerticalAlign.Center),
    ) {
        SharedEmoteImage(
            url = data.picture.url,
            still = data.picture.stillOf(data.picture.url),
            contentDescription = data.picture.name,
            loader = loader,
            onLoaded = EmoteSizes.onSize(data.picture),
            modifier = Modifier.fillMaxSize().preferredFrameRate(frameRate),
        )
    }
    is InlineData.EmoteData -> {
        val base = data.seg.emote
        val effects = FfzEffects.of(data.seg.modifiers)
        // Wide zero-width overlays should not be clipped, so the widest aspect ratio is used.
        val aspect = (data.seg.overlays + base).maxOf { EmoteSizes.aspectRatio(it) } * (if (effects and FfzEffects.GROW_X != 0) 2 else 1)
        // A giant emote keeps Twitch's size whatever the emote size.
        val em = if (data.giant) EMOTE_EM * GIANT_EMOTE_SCALE else emoteEm
        InlineTextContent(
            Placeholder((em * aspect).em, em.em, PlaceholderVerticalAlign.Center),
        ) {
            Box(
                Modifier.fillMaxSize().preferredFrameRate(frameRate).ffzEffects(effects)
                    .then(if (onEmoteClick != null) Modifier.clickable { onEmoteClick(data.seg) } else Modifier),
            ) {
                (listOf(base) + data.seg.overlays).forEach { e ->
                    val url = when {
                        smallEmotes -> e.smallUrl
                        // The usual size would be blurry this large.
                        data.giant || largeEmotes -> e.largeUrl
                        else -> e.url
                    }
                    SharedEmoteImage(
                        url = url,
                        still = e.stillOf(url),
                        contentDescription = e.name,
                        loader = loader,
                        onLoaded = EmoteSizes.onSize(e),
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

/**
 * FFZ's effects on a stack of emotes. A wide one has a placeholder twice as wide, which the emote,
 * fitted by its height, fills once stretched.
 */
private fun Modifier.ffzEffects(effects: Int): Modifier = if (effects == 0) this else graphicsLayer {
    scaleX = (if (effects and FfzEffects.GROW_X != 0) 2f else 1f) * (if (effects and FfzEffects.FLIP_X != 0) -1f else 1f)
    scaleY = if (effects and FfzEffects.FLIP_Y != 0) -1f else 1f
    if (effects and FfzEffects.CURSED != 0) renderEffect = CURSED_EFFECT
}

/** FFZ's cursed look, as its CSS has it: grayscale(1) brightness(.7) contrast(2.5). Lazy, as it needs Android. */
private val CURSED_EFFECT by lazy {
    // Brightness .7, then contrast 2.5 around the middle: v * 1.75 - 191.25.
    val harsh = ColorMatrix(floatArrayOf(1.75f, 0f, 0f, 0f, -191.25f, 0f, 1.75f, 0f, 0f, -191.25f, 0f, 0f, 1.75f, 0f, -191.25f, 0f, 0f, 0f, 1f, 0f))
    val cursed = ColorMatrix().apply { setSaturation(0f) }.apply { postConcat(harsh) }
    RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(cursed)).asComposeRenderEffect()
}

/** About the size Twitch draws a giant emote at, next to its usual one. */
private const val GIANT_EMOTE_SCALE = 3f

/** Smaller emotes in the reply line, so it keeps its line height. */
private const val QUOTE_EMOTE_EM = 1.5f
