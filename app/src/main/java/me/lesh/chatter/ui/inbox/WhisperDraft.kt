package me.lesh.chatter.ui.inbox

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.ui.EmoteNameTyping
import me.lesh.chatter.ui.Suggestion
import me.lesh.chatter.ui.WordSuggestions

/**
 * The whispers written and not sent yet, by account and person. The window keeps them, so they are
 * there again when their conversation opens the next time, as a channel's draft is.
 */
internal class WhisperDrafts {
    private val texts = HashMap<Pair<String?, String>, TextFieldValue>()

    val isEmpty: Boolean get() = texts.isEmpty()

    operator fun get(account: String?, login: String): TextFieldValue = texts[account to login.lowercase()] ?: TextFieldValue("")

    operator fun set(account: String?, login: String, text: TextFieldValue) {
        val key = account to login.lowercase()
        if (text.text.isBlank()) texts.remove(key) else texts[key] = text
    }
}

/**
 * The whisper being written in one conversation, with its suggestions: emotes it can show, emoji
 * and names, but no commands. [keep] gets every change of the text.
 */
internal class WhisperDraft(
    start: TextFieldValue,
    private val scope: CoroutineScope,
    private val words: WordSuggestions,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
    private val keep: (TextFieldValue) -> Unit,
) {
    var text by mutableStateOf(start)
        private set
    var suggestions by mutableStateOf<List<Suggestion>>(emptyList())
        private set
    private val nameTyping = EmoteNameTyping(words)
    private var suggestionJob: Job? = null

    fun onTextChange(changed: TextFieldValue) {
        val value = nameTyping.changed(text, changed, channel = null)
        text = value
        keep(value)
        suggestionJob?.cancel()
        val word = words.wordIn(value)
        if (word == null) {
            suggestions = emptyList()
            return
        }
        suggestionJob = scope.launch {
            val ranked = withContext(worker) { words.rank(channel = null, word) }
            if (text == value) suggestions = ranked
        }
    }

    fun applySuggestion(s: Suggestion) {
        onTextChange(words.apply(text, s) ?: return)
    }

    /** Before the whisper goes out; see [EmoteNameTyping.finished]. */
    fun finish() {
        text = nameTyping.finished(text, channel = null)
    }

    fun emoteNamed(name: String): Emote? = words.emoteNamed(channel = null, name)

    /** Puts an emote or emoji in at the cursor. */
    fun insert(value: String) = onTextChange(words.insert(text, value))

    /** Puts [sent] into the input to send it again, with the cursor at its end. */
    fun reuse(sent: String) = onTextChange(TextFieldValue(sent, TextRange(sent.length)))

    fun clear() = onTextChange(TextFieldValue(""))
}
