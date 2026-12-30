package me.lesh.chatter.ui.chat

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.focusable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.round
import me.lesh.chatter.R
import kotlin.math.ceil

/** The last layout of a line. Not a state, so keeping it recomposes nothing. */
internal class TextLayoutHolder(var result: TextLayoutResult? = null)

/** A link that is only styled text, and where it stands in its line. */
internal data class PlainLink(val label: String, val url: String, val start: Int, val end: Int)

/** The links of a line built to be selected; see [URL_TAG]. */
internal fun AnnotatedString.plainLinks(): List<PlainLink> =
    getStringAnnotations(URL_TAG, 0, length).map { PlainLink(text.substring(it.start, it.end), it.item, it.start, it.end) }

/**
 * [text], whose [links] open on a tap that only a finger can give, with a stop on each of them for
 * TalkBack and the Tab key. The stops take no touches: those reach the text as if nothing lay over
 * it, so a hold on a link still selects.
 */
@Composable
internal fun LinkStops(
    links: List<PlainLink>,
    /** Holds the layout of [text] once that is measured. */
    layout: TextLayoutHolder,
    open: (url: String) -> Unit,
    modifier: Modifier = Modifier,
    text: @Composable () -> Unit,
) {
    Layout(
        content = {
            text()
            links.forEach { link -> key(link) { LinkStop(link, layout, open) } }
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val line = measurables.first().measure(constraints)
        val stops = measurables.drop(1).mapIndexed { i, stop ->
            val bounds = layout.pathOf(links[i]).getBounds()
            stop.measure(Constraints.fixed(ceil(bounds.width).toInt(), ceil(bounds.height).toInt())) to bounds.topLeft.round()
        }
        layout(line.width, line.height) {
            line.place(0, 0)
            stops.forEach { (stop, at) -> stop.place(at) }
        }
    }
}

@Composable
private fun LinkStop(link: PlainLink, layout: TextLayoutHolder, open: (url: String) -> Unit) {
    val openLabel = stringResource(R.string.open)
    val inputMode = LocalInputModeManager.current
    val interactions = remember { MutableInteractionSource() }
    Box(
        Modifier
            .clip(remember(link, layout) { LinkShape(link, layout) })
            .semantics(mergeDescendants = true) {
                contentDescription = link.label
                onClick(openLabel) {
                    open(link.url)
                    true
                }
            }
            .onKeyEvent { event ->
                if (event.key !in OPENING_KEYS) return@onKeyEvent false
                if (event.type == KeyEventType.KeyUp) open(link.url)
                true
            }
            // Like anything clickable: without a keyboard in use it must not take the focus.
            .focusProperties { canFocus = inputMode.inputMode == InputMode.Keyboard }
            .focusable(interactionSource = interactions)
            .indication(interactions, LocalIndication.current),
    )
}

/** Only the link's own letters: the box around a link over two lines also holds the words beside it. */
private class LinkShape(private val link: PlainLink, private val layout: TextLayoutHolder) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val path = layout.pathOf(link)
        path.translate(-path.getBounds().topLeft)
        return Outline.Generic(path)
    }
}

private fun TextLayoutHolder.pathOf(link: PlainLink): Path =
    result?.takeIf { link.end <= it.layoutInput.text.length }?.getPathForRange(link.start, link.end) ?: Path()

/** The keys that press a button in Compose. */
private val OPENING_KEYS = setOf(Key.Enter, Key.NumPadEnter, Key.DirectionCenter, Key.Spacebar)
