package me.lesh.chatter.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.TextFieldValue

/** Marks an emote's name the user picked rather than typed. In the text itself, so it stays with a draft. */
private const val PICKED = "picked"

/** What one change replaced in a text: from [start] to [oldEnd] before it, and to [newEnd] after it. */
internal class TextChange(before: String, after: TextFieldValue) {
    val start: Int
    val oldEnd: Int
    val newEnd: Int

    init {
        val text = after.text
        val grownBy = (text.length - before.length).coerceAtLeast(0)
        // Next to the same letters the change could be in several places; the cursor tells which.
        start = before.commonPrefixWith(text).length.coerceAtMost((after.selection.start - grownBy).coerceAtLeast(0))
        val sameEnd = before.commonSuffixWith(text).length.coerceAtMost(minOf(before.length, text.length) - start)
        oldEnd = before.length - sameEnd
        newEnd = text.length - sameEnd
    }
}

private val TextFieldValue.picked: List<AnnotatedString.Range<String>>
    get() = annotatedString.getStringAnnotations(PICKED, 0, text.length)

internal fun TextFieldValue.isPicked(start: Int, end: Int): Boolean = picked.any { it.start == start && it.end == end }

/** With [name] at [start] marked as picked. */
internal fun TextFieldValue.withPicked(name: String, start: Int): TextFieldValue =
    withPicked(picked + AnnotatedString.Range(name, start, start + name.length))

private fun TextFieldValue.withPicked(names: List<AnnotatedString.Range<String>>): TextFieldValue = copy(
    annotatedString = buildAnnotatedString {
        append(text)
        names.forEach { addStringAnnotation(PICKED, it.item, it.start, it.end) }
    },
)

/** This text with what was picked in [before], which the text field drops with every change; a name since edited is typed again. */
internal fun TextFieldValue.keepingPicked(before: TextFieldValue): TextFieldValue {
    val old = before.picked
    if (old.isEmpty()) return this
    val change = TextChange(before.text, this)
    val moved = old.mapNotNull {
        when {
            it.end <= change.start -> it
            it.start >= change.oldEnd -> AnnotatedString.Range(it.item, it.start + change.newEnd - change.oldEnd, it.end + change.newEnd - change.oldEnd)
            else -> null
        }
    }
    return withPicked((picked + moved).distinctBy { it.start }.filter { isWholeWord(it) })
}

private fun TextFieldValue.isWholeWord(name: AnnotatedString.Range<String>): Boolean =
    text.startsWith(name.item, name.start) &&
        (name.start == 0 || text[name.start - 1].isWhitespace()) &&
        (name.end == text.length || text[name.end].isWhitespace())
