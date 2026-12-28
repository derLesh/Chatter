package me.lesh.chatter.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.settings.TypedEmoteNames
import me.lesh.chatter.util.Autocomplete

/** Finds emotes by a typed name, whatever its case. Of the same name in several cases the last in [emotes] comes first. */
internal class EmotesByName(val emotes: List<Emote>) {
    private val exact = emotes.associateBy { it.name }
    private val anyCase = emotes.asReversed().groupBy { it.name.lowercase() }

    fun exactly(name: String): Emote? = exact[name]

    /** The emotes [name] can mean, the one called exactly that first. */
    fun inAnyCase(name: String): List<Emote> =
        (listOfNotNull(exact[name]) + anyCase[name.lowercase()].orEmpty()).distinct()

    /** The emotes [name] is another case of; none if one is called exactly that. */
    fun inAnotherCase(name: String): List<Emote> = if (name in exact) emptyList() else anyCase[name.lowercase()].orEmpty()
}

/**
 * Turns the names typed in one input into their emotes with [TypedEmoteNames.On]: "kappa" becomes
 * "Kappa" once a space follows it or the message goes out. Deleting that space right away brings the
 * typed word back, which then stays for the rest of the message, as with a keyboard's autocorrect.
 */
internal class EmoteNameTyping(private val words: WordSuggestions) {
    private class Turned(val into: TextFieldValue, val typed: Autocomplete.Word)

    private var lastTurned: Turned? = null
    private val keptAsTyped = HashSet<String>()

    /** What the input holds after the user changed [before] to [now]. */
    fun changed(before: TextFieldValue, now: TextFieldValue, channel: String?): TextFieldValue {
        val after = now.keepingPicked(before)
        if (before.text == after.text) return after
        // Sending empties the input past this class, so the next message starts from a blank one.
        if (before.text.isBlank() || after.text.isBlank()) keptAsTyped.clear()
        val undo = lastTurned
        lastTurned = null
        if (undo != null && before.text == undo.into.text && before.selection == undo.into.selection) {
            undo.typedAgain(after)?.let {
                keptAsTyped += undo.typed.text.lowercase()
                return it
            }
        }
        val space = onlyNewSpace(before.text, after) ?: return after
        val word = Autocomplete.currentWord(after.text, space) ?: return after
        val turned = turn(after, word, channel) ?: return after
        if (after.selection == TextRange(space + 1)) lastTurned = Turned(turned, word)
        return turned
    }

    /** [value] as it goes out: its last word has no space after it that would have turned it. */
    fun finished(value: TextFieldValue, channel: String?): TextFieldValue {
        lastTurned = null
        val word = Autocomplete.currentWord(value.text, value.text.trimEnd().length) ?: return value
        return turn(value, word, channel) ?: value
    }

    private fun turn(value: TextFieldValue, word: Autocomplete.Word, channel: String?): TextFieldValue? {
        if (words.typedNames != TypedEmoteNames.On || Autocomplete.isCommand(value.text)) return null
        if (word.text.lowercase() in keptAsTyped) return null
        val emote = words.emotesInAnotherCase(channel, word.text).firstOrNull() ?: return null
        // Only the case changes, so the cursor stays where it is.
        return TextFieldValue(value.text.replaceRange(word.start, word.end, emote.name), value.selection)
    }

    private fun Turned.typedAgain(after: TextFieldValue): TextFieldValue? {
        val space = into.selection.start - 1
        if (after.selection != TextRange(space) || after.text != into.text.removeRange(space, space + 1)) return null
        return TextFieldValue(after.text.replaceRange(typed.start, typed.end, typed.text), after.selection)
    }

    /**
     * Where the change put its only space. The keyboard adds one after a word it completed or in
     * front of the next one swiped; text with several was pasted and stays as it is.
     */
    private fun onlyNewSpace(before: String, after: TextFieldValue): Int? =
        TextChange(before, after).run { start until newEnd }.singleOrNull { after.text[it] == ' ' }
}

/**
 * The emotes an input draws in place of their names, looked up by [named]; [pickedOnly] leaves the
 * names typed by hand as text.
 */
internal class DrawnEmotes(val pickedOnly: Boolean, val named: (String) -> Emote?)

/**
 * What [me.lesh.chatter.ui.chat.InputBar] draws of the emotes in its text; null while they stay
 * text. Another one after each change of [emoteVersion], so the text is looked up again once emotes
 * have loaded.
 */
@Composable
internal fun drawnTypedEmotes(
    settings: Settings,
    emoteVersion: StateFlow<Int>,
    channel: String?,
    emoteNamed: (channel: String?, name: String) -> Emote?,
): DrawnEmotes? {
    val version by emoteVersion.collectAsStateWithLifecycle()
    val typedNames = settings.shownTypedNames
    return remember(typedNames, version, channel) {
        if (typedNames == TypedEmoteNames.Off) null
        else DrawnEmotes(pickedOnly = typedNames == TypedEmoteNames.Confirm) { name -> emoteNamed(channel, name) }
    }
}

/** What the user wants done with a typed emote name; nothing while emotes are off. */
internal val Settings.shownTypedNames: TypedEmoteNames
    get() = if (emotesEnabled) typedEmoteNames else TypedEmoteNames.Off
