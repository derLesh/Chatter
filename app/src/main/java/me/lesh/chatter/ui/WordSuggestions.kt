package me.lesh.chatter.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.flow.StateFlow
import me.lesh.chatter.chat.KnownChatter
import me.lesh.chatter.emotes.Emoji
import me.lesh.chatter.emotes.EmojiCatalog
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.settings.TypedEmoteNames
import me.lesh.chatter.util.Autocomplete

/**
 * Ranks the emotes, emoji and names a typed word can become, and puts the picked one into the text.
 * Every input offers these; the chat's commands come on top in [InputSuggestions].
 */
internal class WordSuggestions(
    private val settings: StateFlow<Settings>,
    /** With a null channel the emotes a whisper can show; see [InputEmotes.forChannel]. */
    private val emotesFor: (channel: String?) -> List<Emote>,
    /** The names to complete in a channel; null is a whisper, which belongs to none. */
    private val namesIn: suspend (channel: String?) -> List<String>,
    private val emoji: suspend () -> List<Emoji>,
    private val rememberEmote: (String) -> Unit,
) {
    val typedNames: TypedEmoteNames get() = settings.value.shownTypedNames

    @Volatile private var byName = EmotesByName(emptyList())

    /** Built again only for another list, which [emotesFor] keeps while nothing changes. */
    private fun emotesByName(channel: String?): EmotesByName {
        val emotes = emotesFor(channel)
        return byName.takeIf { it.emotes === emotes } ?: EmotesByName(emotes).also { byName = it }
    }

    fun emoteNamed(channel: String?, name: String): Emote? = emotesByName(channel).exactly(name)

    /** The emotes the typed [word] can become, best first. A single letter is no name, as for the suggestions. */
    fun emotesInAnotherCase(channel: String?, word: String): List<Emote> =
        if (word.length < 2) emptyList() else emotesByName(channel).inAnotherCase(word)

    /**
     * The word to complete in [typed]. With [TypedEmoteNames.Confirm] also the one just finished,
     * unless it was picked: the keyboard adds a space after a word it completed.
     */
    fun wordIn(typed: TextFieldValue): Autocomplete.Word? {
        val cursor = typed.selection.start
        return Autocomplete.currentWord(typed.text, cursor)
            ?: Autocomplete.finishedWord(typed.text, cursor)
                ?.takeIf { typedNames == TypedEmoteNames.Confirm && typed.selection.collapsed && !Autocomplete.isCommand(typed.text) }
                ?.takeUnless { typed.isPicked(it.start, it.end) }
    }

    /** With [Settings.forgiveTypos] also what [word] misses by a letter, but never [inCommand]: that could hit the wrong person. */
    suspend fun rank(channel: String?, word: Autocomplete.Word, inCommand: Boolean = false): List<Suggestion> {
        if (word.finished) return emotesToConfirm(channel, word.text)
        return matching(channel, word).ifEmpty {
            if (inCommand || !settings.value.forgiveTypos) emptyList() else oneLetterOff(channel, word.text)
        }
    }

    private suspend fun oneLetterOff(channel: String?, typed: String): List<Suggestion> {
        val s = settings.value
        val emotes = if (!s.emoteSuggestions || typed.startsWith("@")) emptyList() else Autocomplete.emotesOneLetterOff(typed, emotesFor(channel))
        val names = if (!s.userSuggestions) emptyList() else Autocomplete.usersOneLetterOff(typed, namesIn(channel))
        return (emotes.map { Suggestion.EmoteSuggestion(it) } + names.map { Suggestion.UserSuggestion(it) }).take(MAX_ONE_LETTER_OFF)
    }

    private suspend fun matching(channel: String?, word: Autocomplete.Word): List<Suggestion> {
        val s = settings.value
        val shortcode = EmojiCatalog.typedShortcode(word.text)
        return if (shortcode != null) {
            if (!s.emoteSuggestions) emptyList()
            else EmojiCatalog.search(shortcode, emoji()).map { (emoji, code) -> Suggestion.EmojiSuggestion(emoji, code) }
        } else if (word.text.startsWith("@")) {
            names(channel, word.text).map { Suggestion.UserSuggestion(it) }
        } else if (word.text == ":" || word.text == ";") {
            // The Twitch smileys start here, so one character already offers them.
            emotes(channel, word.text)
        } else if (word.text.length >= 2) {
            // A plain word can be either: emotes first, since they are typed without "@", names
            // after.
            emotes(channel, word.text) + names(channel, word.text, limit = 15).map { Suggestion.UserSuggestion(it) }
        } else emptyList()
    }

    private fun emotesToConfirm(channel: String?, typed: String): List<Suggestion> =
        if (typedNames != TypedEmoteNames.Confirm || typed.length < 2) emptyList()
        else emotesByName(channel).inAnyCase(typed).map { Suggestion.EmoteSuggestion(it) }

    private fun emotes(channel: String?, typed: String): List<Suggestion> =
        if (!settings.value.emoteSuggestions) emotesToConfirm(channel, typed)
        else Autocomplete.rankEmotes(typed, emotesFor(channel)).map { Suggestion.EmoteSuggestion(it) }

    /** The names matching [typed], best first; none while the user has them turned off. */
    private suspend fun names(channel: String?, typed: String, limit: Int = 30): List<String> =
        if (!settings.value.userSuggestions) emptyList() else Autocomplete.rankUsers(typed, namesIn(channel), limit)

    /** Like [names], for those of [chatters] whose name, login or nickname matches [typed]. [nicknames] are by login. */
    fun people(typed: String, chatters: List<KnownChatter>, nicknames: Map<String, String>, limit: Int): List<KnownChatter> =
        if (!settings.value.userSuggestions) emptyList()
        else Autocomplete.rankUsers(typed, chatters, limit) { listOfNotNull(it.displayName, it.login, nicknames[it.login]) }

    /** [typed] with the word at the cursor replaced by [s]; null if there is no word to replace. */
    fun apply(typed: TextFieldValue, s: Suggestion): TextFieldValue? {
        val cursor = typed.selection.start
        // An argument can be offered between two words, before anything of it is typed.
        val atCursor = Autocomplete.currentWord(typed.text, cursor)
            ?: Autocomplete.Word(cursor, cursor, "").takeIf { s is Suggestion.ArgumentSuggestion }
            ?: wordIn(typed)
            ?: return null
        val word = if (s is Suggestion.ArgumentSuggestion) atCursor.copy(start = startOfWords(typed.text, atCursor.start, s.words)) else atCursor
        val value = when (s) {
            is Suggestion.EmoteSuggestion -> s.emote.name.also { rememberEmote(it) }
            // An "@" the user typed stays either way.
            is Suggestion.UserSuggestion ->
                if (settings.value.mentionWithAt || word.text.startsWith("@")) "@${s.name}" else s.name
            is Suggestion.CommandSuggestion -> "/${s.command.name}"
            is Suggestion.BotCommandSuggestion -> s.command.typed
            is Suggestion.ArgumentSuggestion -> s.value
            is Suggestion.EmojiSuggestion -> s.emoji.value.also { rememberEmote(it) }
        }
        // "format:" is followed by its value, not a space.
        val space = !(s is Suggestion.ArgumentSuggestion && value.endsWith(":"))
        val (text, newCursor) = Autocomplete.replace(typed.text, word, value, space)
        val applied = TextFieldValue(text, TextRange(newCursor)).keepingPicked(typed)
        return if (s is Suggestion.EmoteSuggestion) applied.withPicked(value, word.start) else applied
    }

    /** Where the last [count] words begin, the one starting at [lastStart] included. */
    private fun startOfWords(text: String, lastStart: Int, count: Int): Int {
        fun isSpace(at: Int) = text[at] == ' ' || text[at] == '\u3000'
        var start = lastStart
        repeat(count - 1) {
            while (start > 0 && isSpace(start - 1)) start--
            while (start > 0 && !isSpace(start - 1)) start--
        }
        return start
    }

    /** [typed] with an emote or emoji from the picker put in at the cursor or for the selected text. */
    fun insert(typed: TextFieldValue, value: String): TextFieldValue {
        val (text, cursor) = typed.replacingSelection(value)
        rememberEmote(value)
        // The cursor is behind the space after it.
        return TextFieldValue(text, TextRange(cursor)).keepingPicked(typed).withPicked(value, cursor - 1 - value.length)
    }

    /** [typed] without the selected text, or without the emote or word before the cursor. */
    fun deleteBackward(typed: TextFieldValue): TextFieldValue {
        val (text, cursor) = Autocomplete.deleteWordBackward(typed.text, typed.selection.start, typed.selection.end)
        return TextFieldValue(text, TextRange(cursor))
    }

    /** Like [insert], for @[name]. */
    fun insertMention(typed: TextFieldValue, name: String): TextFieldValue {
        val (text, cursor) = typed.replacingSelection("@$name")
        return TextFieldValue(text, TextRange(cursor)).keepingPicked(typed)
    }

    private fun TextFieldValue.replacingSelection(value: String): Pair<String, Int> =
        Autocomplete.insert(text.removeRange(selection.min, selection.max), selection.min, value)

    private companion object {
        /** Ordinary words are one letter from an emote too, so a wrong guess stays small. */
        const val MAX_ONE_LETTER_OFF = 3
    }
}
