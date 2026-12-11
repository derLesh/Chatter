package me.lesh.chatter.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.lesh.chatter.chat.ArgumentHint
import me.lesh.chatter.chat.BotCommands
import me.lesh.chatter.chat.BotSuggestion
import me.lesh.chatter.chat.BotUsage
import me.lesh.chatter.chat.ChatRole
import me.lesh.chatter.chat.TwitchCommand
import me.lesh.chatter.chat.TwitchCommands
import me.lesh.chatter.emotes.Emoji
import me.lesh.chatter.emotes.EmojiCatalog
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.util.Autocomplete

sealed interface Suggestion {
    data class EmoteSuggestion(val emote: Emote) : Suggestion
    data class UserSuggestion(val name: String) : Suggestion
    /** One of Twitch's commands, like /ban. */
    data class CommandSuggestion(val command: TwitchCommand) : Suggestion
    data class BotCommandSuggestion(val command: BotSuggestion) : Suggestion
    /** A word for a bot command's argument, like one of its choices or a name. */
    data class ArgumentSuggestion(val value: String) : Suggestion
    /** [shortcode] is the one that matched what was typed. */
    data class EmojiSuggestion(val emoji: Emoji, val shortcode: String) : Suggestion
}

/** Ranks and inserts suggestions for chat and picture captions, one search at a time per input. */
internal class InputSuggestions(
    private val scope: CoroutineScope,
    private val composer: Composer,
    private val picture: PictureSender,
    private val settings: StateFlow<Settings>,
    private val botCommands: BotCommands,
    private val twitchCommands: TwitchCommands,
    private val roleIn: (String) -> ChatRole,
    private val chatters: suspend (String) -> List<String>,
    private val emotesFor: (String) -> List<Emote>,
    private val emoji: suspend () -> List<Emoji>,
    private val rememberEmote: (String) -> Unit,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
) {
    var suggestions by mutableStateOf<List<Suggestion>>(emptyList())
        private set

    var argumentHint by mutableStateOf<ArgumentHint?>(null)
        private set

    private val input get() = composer.input
    private val sendChannel get() = composer.sendChannel
    private var suggestionJob: Job? = null
    private var pictureSuggestionJob: Job? = null

    fun onInputChange(value: TextFieldValue) {
        composer.input = value
        refresh()
    }

    /** Clear the previous draft's suggestions immediately when changing pages or accounts. */
    fun refresh(reset: Boolean = false) {
        suggestionJob?.cancel()
        val channel = sendChannel
        val word = Autocomplete.currentWord(input.text, input.selection.start)
        val arguments = BotUsage.typed(input.text, input.selection.start)
        if (channel == null || (word == null && arguments == null)) return clear()
        if (reset) clear()
        // Off the main thread: ranking runs per keystroke over every emote the account has, a few
        // thousand for a well subscribed one.
        val typed = input
        suggestionJob = scope.launch {
            suspend fun show(hint: ArgumentHint?) {
                val ranked = withContext(worker) {
                    val forArgument = if (hint == null || arguments == null) emptyList() else argumentSuggestions(channel, hint, arguments.current)
                    if (forArgument.isNotEmpty() || word == null) forArgument else rank(channel, word)
                }
                // Only for the input and channel they were made for.
                if (input != typed || sendChannel != channel) return
                argumentHint = hint
                suggestions = ranked
            }
            if (arguments == null) return@launch show(null)
            if (arguments.command.startsWith('/')) return@launch show(twitchCommands.hint(arguments, roleIn(channel)))
            // What is known now first: a bot's help for the command can take seconds the first time.
            val known = botCommands.hint(channel, arguments, askHelp = false)
            show(known)
            val withHelp = botCommands.hint(channel, arguments)
            if (withHelp != known) show(withHelp)
        }
    }

    private fun clear() {
        suggestions = emptyList()
        argumentHint = null
    }

    /**
     * The argument's choices, names where it wants someone, then the named parameters. Offered
     * before anything is typed; an "@" the user typed stays.
     */
    private suspend fun argumentSuggestions(channel: String, hint: ArgumentHint, typed: String): List<Suggestion> {
        val at = if (typed.startsWith("@")) "@" else ""
        val names = if (!hint.namesSomeone || !settings.value.userSuggestions) emptyList()
        else Autocomplete.rankUsers(typed, chatters(channel), limit = 15).map { at + it }
        // A chatter can be called like a choice, and the chip row takes each one once.
        return (hint.choices + names + hint.parameters).distinctBy { it.lowercase() }.map { Suggestion.ArgumentSuggestion(it) }
    }

    /** Without [commands] only emotes, emoji and names: a message going with a picture is never a command. */
    private suspend fun rank(channel: String, word: Autocomplete.Word, commands: Boolean = true): List<Suggestion> {
        // A sign can also start a Twitch smiley like ">(", so without a command the emotes get it.
        if (commands && word.start == 0 && BotCommands.startsLikeCommand(word.text)) {
            val commands = botCommands.suggest(channel, word.text)
            if (commands.isNotEmpty()) return commands.map { Suggestion.BotCommandSuggestion(it) }
        }
        val shortcode = EmojiCatalog.typedShortcode(word.text)
        return if (commands && word.start == 0 && word.text.startsWith("/")) {
            twitchCommands.suggest(word.text, roleIn(channel)).map { Suggestion.CommandSuggestion(it) }
        } else if (shortcode != null) {
            if (!settings.value.emoteSuggestions) emptyList()
            else EmojiCatalog.search(shortcode, emoji()).map { (emoji, code) -> Suggestion.EmojiSuggestion(emoji, code) }
        } else if (word.text.startsWith("@")) {
            if (!settings.value.userSuggestions) emptyList()
            else Autocomplete.rankUsers(word.text, chatters(channel)).map { Suggestion.UserSuggestion(it) }
        } else if (word.text == ":" || word.text == ";") {
            // The Twitch smileys start here, so one character already offers them.
            if (!settings.value.emoteSuggestions) emptyList()
            else Autocomplete.rankEmotes(word.text, emotesFor(channel)).map { Suggestion.EmoteSuggestion(it) }
        } else if (word.text.length >= 2) {
            val s = settings.value
            // A plain word can be either: emotes first, since they are typed without "@", names
            // after.
            val emotes = if (!s.emoteSuggestions) emptyList() else {
                Autocomplete.rankEmotes(word.text, emotesFor(channel)).map { Suggestion.EmoteSuggestion(it) }
            }
            val users = if (!s.userSuggestions) emptyList() else {
                Autocomplete.rankUsers(word.text, chatters(channel), limit = 15)
                    .map { Suggestion.UserSuggestion(it) }
            }
            emotes + users
        } else emptyList()
    }

    fun applySuggestion(s: Suggestion) {
        composer.input = withSuggestion(input, s) ?: return
        // A command or an argument is followed by the hint for the next argument.
        refresh()
    }

    /** [typed] with the word at the cursor replaced by [s]; null if there is no word to replace. */
    private fun withSuggestion(typed: TextFieldValue, s: Suggestion): TextFieldValue? {
        val cursor = typed.selection.start
        // An argument can be offered between two words, before anything of it is typed.
        val word = Autocomplete.currentWord(typed.text, cursor)
            ?: Autocomplete.Word(cursor, cursor, "").takeIf { s is Suggestion.ArgumentSuggestion }
            ?: return null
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
        return TextFieldValue(text, TextRange(newCursor))
    }

    fun insertEmote(emote: Emote) = insert(emote.name)

    fun insertEmoji(emoji: Emoji) = insert(emoji.value)

    private fun insert(value: String) {
        val (text, cursor) = Autocomplete.insert(input.text, input.selection.start, value)
        composer.input = TextFieldValue(text, TextRange(cursor))
        rememberEmote(value)
    }

    /** Puts an emote or emoji into the message going with a picture. */
    fun insertIntoPicture(value: String) {
        val (text, cursor) = Autocomplete.insert(picture.text.text, picture.text.selection.start, value)
        onPictureTextChange(TextFieldValue(text, TextRange(cursor)))
        rememberEmote(value)
    }

    /** The message going with a picture was typed in; offers emotes, emoji and names as the chat does. */
    fun onPictureTextChange(value: TextFieldValue) {
        picture.text = value
        pictureSuggestionJob?.cancel()
        val channel = picture.channel
        val word = Autocomplete.currentWord(value.text, value.selection.start)
        if (channel == null || word == null) {
            picture.suggestions = emptyList()
            return
        }
        pictureSuggestionJob = scope.launch {
            val ranked = withContext(worker) { rank(channel, word, commands = false) }
            if (picture.text == value && picture.channel == channel) picture.suggestions = ranked
        }
    }

    fun applyPictureSuggestion(s: Suggestion) {
        onPictureTextChange(withSuggestion(picture.text, s) ?: return)
    }
}
