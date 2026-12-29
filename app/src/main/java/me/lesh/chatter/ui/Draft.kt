package me.lesh.chatter.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.ui.chat.PlannedTime

/**
 * Unsent input on a page: the text, the message it answers and, while it is written for later,
 * when it goes out. A time picked before typing counts too, so it waits with its page.
 * [tuckedHint] is the bot command whose hint was pulled down, so coming back finds it as it was;
 * it is not saved, and after a restart the hint shows again. [channel] is where it goes: on a
 * combined chat the one picked for this draft, which another account may pick differently meanwhile.
 * [onItsWay] is the message sent from here that still stands at the start of [input] until it went
 * out; null once the user changed it.
 */
internal data class Draft(
    val input: TextFieldValue,
    val replyTo: ChatItem?,
    val plannedTime: PlannedTime? = null,
    val tuckedHint: String? = null,
    val channel: String? = null,
    val onItsWay: String? = null,
) {
    val isEmpty: Boolean get() = input.text.isBlank() && replyTo == null && plannedTime == null

    /**
     * This draft once [sent] went out. Sending takes a moment, so what the user wrote behind it or
     * answered since stays, and so does a text they changed.
     */
    fun afterSending(sent: Draft): Draft {
        val left = if (input.text == sent.input.text) copy(input = TextFieldValue(""), tuckedHint = null) else withoutSent()
        return left.copy(replyTo = replyTo.takeUnless { it == sent.replyTo }, onItsWay = null)
    }

    /** Only what was written behind [onItsWay]; a tucked hint was for the command that went out. */
    fun withoutSent(): Draft =
        if (onItsWay == null) this
        else copy(input = input.withoutStart(onItsWay.length), tuckedHint = null, onItsWay = null)
}

/** The spaces behind the first [length] characters go with them. */
private fun TextFieldValue.withoutStart(length: Int): TextFieldValue {
    val cut = text.length - text.drop(length).trimStart().length
    return TextFieldValue(
        annotatedString.subSequence(cut, text.length),
        TextRange((selection.start - cut).coerceAtLeast(0), (selection.end - cut).coerceAtLeast(0)),
    )
}

/**
 * Whether [sent], at the start of [before], is untouched in this text. The same letters are not
 * enough: a text pasted over it or a word completed from it can begin like it.
 */
internal fun TextFieldValue.leavesAlone(sent: String, before: TextFieldValue): Boolean {
    if (text == before.text) return true
    if (!before.selection.collapsed && before.selection.min < sent.length) return false
    val change = TextChange(before.text, this)
    if (change.start < sent.length) return false
    // Typing adds one letter at a time; several at once right behind a word are a suggestion for it.
    val completesWord = change.newEnd - change.start > 1 && text[change.start].isLetterOrDigit() &&
        text.substring(sent.length - 1, change.start).none { it.isWhitespace() }
    return !completesWord
}
