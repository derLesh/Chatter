package me.lesh.chatter.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.unit.Constraints
import coil3.ImageLoader
import coil3.compose.AsyncImage
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.ui.DrawnEmotes
import me.lesh.chatter.ui.isPicked
import me.lesh.chatter.util.Autocomplete
import kotlin.math.roundToInt

/** An emote's name in a typed text, from [start] to [end]. */
internal data class EmoteInText(val start: Int, val end: Int, val emote: Emote)

/**
 * The emotes [drawn] in [value]. The word the cursor is in stays text, so it can be written and
 * changed. FFZ's effects do too, as they have no image of their own.
 */
internal fun emotesIn(value: TextFieldValue, drawn: DrawnEmotes): List<EmoteInText> {
    val text = value.text
    val selection = value.selection
    if (Autocomplete.isCommand(text)) return emptyList()
    return WORD.findAll(text).mapNotNull { word ->
        val start = word.range.first
        val end = word.range.last + 1
        if (selection.collapsed && selection.start in start + 1..end) return@mapNotNull null
        if (drawn.pickedOnly && !value.isPicked(start, end)) return@mapNotNull null
        drawn.named(word.value)?.takeIf { it.modifier == 0 }?.let { EmoteInText(start, end, it) }
    }.toList()
}

private val WORD = Regex("[^ \n]+")

/**
 * Draws emotes over their names in a text field, which has no room for images in its text. A name
 * stays in the text, see-through and as wide as its emote, so the cursor, copying and TalkBack work
 * as with any word. It is only hidden once the image has loaded.
 */
internal class EmotesInText(
    private val emotes: List<EmoteInText>,
    val transformation: VisualTransformation,
    private val layoutState: MutableState<TextLayoutResult?>,
    private val style: TextStyle,
    private val imageLoader: ImageLoader,
    private val onLoaded: (Emote) -> Unit,
) {
    var textLayout by layoutState

    /** [text] with the emotes on it, scrolling once it is higher than [maxLines]. */
    @Composable
    fun Over(maxLines: Int, text: @Composable () -> Unit) {
        val lineHeight = with(LocalDensity.current) { style.lineHeight.toPx() }
        Box(
            Modifier
                .heightIn(max = with(LocalDensity.current) { (lineHeight * maxLines).toDp() })
                .verticalScroll(rememberScrollState()),
        ) {
            text()
            val seen = HashMap<String, Int>()
            emotes.forEach { shown ->
                val count = seen.merge(shown.emote.url, 1, Int::plus)
                // By emote rather than place, so an animation does not start over while typing before it.
                key(shown.emote.url, count) { EmoteImage(shown, lineHeight) }
            }
        }
    }

    @Composable
    private fun EmoteImage(shown: EmoteInText, height: Float) {
        val emote = shown.emote
        val measured = EmoteSizes.onLoaded(emote)
        AsyncImage(
            model = emoteRequest(emote),
            contentDescription = null,
            imageLoader = imageLoader,
            onSuccess = {
                measured?.invoke(it)
                onLoaded(emote)
            },
            modifier = Modifier.layout { measurable, _ ->
                val image = measurable.measure(Constraints.fixed(emoteWidth(emote, height).roundToInt(), height.roundToInt()))
                // Takes no room; where the name is, is known once the text has been laid out.
                layout(0, 0) {
                    textLayout?.centerOf(shown)?.let { center ->
                        image.place((center.x - image.width / 2f).roundToInt(), (center.y - image.height / 2f).roundToInt())
                    }
                }
            },
        )
    }
}

/** Null while the layout is still the one of another text. */
private fun TextLayoutResult.centerOf(shown: EmoteInText): Offset? {
    val text = layoutInput.text.text
    if (!text.startsWith(shown.emote.name, shown.start) || shown.end > text.length) return null
    val line = getLineForOffset(shown.start)
    val left = getHorizontalPosition(shown.start, usePrimaryDirection = true)
    // At the end of a line the position after the name may be on the next one.
    val right = getBoundingBox(shown.end - 1).takeIf { getLineForOffset(shown.end - 1) == line }?.right ?: getLineRight(line)
    return Offset((left + right) / 2, (getLineTop(line) + getLineBottom(line)) / 2)
}

private fun emoteWidth(emote: Emote, height: Float) = height * EmoteSizes.aspectRatio(emote).coerceAtMost(MAX_ASPECT_RATIO)

/** As in the suggestions: a wider emote is drawn smaller. */
private const val MAX_ASPECT_RATIO = 2.3f

@Composable
internal fun rememberEmotesInText(
    value: TextFieldValue,
    drawn: DrawnEmotes,
    imageLoader: ImageLoader,
    style: TextStyle,
): EmotesInText {
    val emotes = remember(value.annotatedString, value.selection, drawn) { emotesIn(value, drawn) }
    // One loader may only have the still of an animated emote.
    val loaded = remember(imageLoader) { mutableStateSetOf<String>() }
    val textLayout = remember { mutableStateOf<TextLayoutResult?>(null) }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val lineHeight = with(density) { style.lineHeight.toPx() }
    val hidden = emotes.filter { it.emote.url in loaded }
    val widths = hidden.map { emoteWidth(it.emote, lineHeight) }
    val transformation = remember(hidden, widths, style, density) {
        val spans = hidden.zip(widths) { shown, width ->
            val nameWidth = measurer.measure(shown.emote.name, style, softWrap = false).size.width.coerceAtLeast(1)
            val asWideAsEmote = SpanStyle(color = Color.Transparent, textGeometricTransform = TextGeometricTransform(scaleX = width / nameWidth))
            AnnotatedString.Range(asWideAsEmote, shown.start, shown.end)
        }
        if (spans.isEmpty()) VisualTransformation.None
        else VisualTransformation { TransformedText(AnnotatedString(it.text, spans.filter { span -> span.end <= it.length }), OffsetMapping.Identity) }
    }
    return EmotesInText(emotes, transformation, textLayout, style, imageLoader, onLoaded = { loaded += it.url })
}
