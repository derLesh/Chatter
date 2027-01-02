package me.lesh.chatter.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.lesh.chatter.chat.ArgumentHint
import me.lesh.chatter.chat.BotCommands
import me.lesh.chatter.chat.BotSuggestion
import me.lesh.chatter.chat.BotUsage
import me.lesh.chatter.chat.ChatRole
import me.lesh.chatter.chat.CommandParser
import me.lesh.chatter.chat.KnownChatter
import me.lesh.chatter.chat.TwitchCommand
import me.lesh.chatter.chat.TwitchCommands
import me.lesh.chatter.chat.TypedArguments
import me.lesh.chatter.chat.chatterName
import me.lesh.chatter.chat.nameInCommand
import me.lesh.chatter.emotes.Emoji
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.settings.NameStyle
import me.lesh.chatter.util.Autocomplete

sealed interface Suggestion {
    data class EmoteSuggestion(val emote: Emote) : Suggestion
    data class UserSuggestion(val name: String) : Suggestion
    /** One of Twitch's commands, like /ban. */
    data class CommandSuggestion(val command: TwitchCommand) : Suggestion
    data class BotCommandSuggestion(val command: BotSuggestion) : Suggestion
    /**
     * A word for a command's argument, like one of its choices or a login. [shown] also says whom a
     * login means when they have a nickname or their name is in another script. It replaces the last
     * [words] typed up to the cursor: a nickname can have several.
     */
    data class ArgumentSuggestion(val value: String, val shown: String = value, val words: Int = 1) : Suggestion
    /** [shortcode] is the one that matched what was typed. */
    data class EmojiSuggestion(val emoji: Emoji, val shortcode: String) : Suggestion
}

/**
 * What the chat's input and a picture's caption offer while the user types, one search at a time
 * per input.
 */
internal class InputSuggestions(
    private val scope: CoroutineScope,
    private val composer: Composer,
    private val picture: PictureSender,
    private val words: WordSuggestions,
    private val chattersIn: suspend (channel: String) -> List<KnownChatter>,
    /** By lowercase login. */
    private val nicknames: () -> Map<String, String>,
    private val botCommands: BotCommands,
    private val twitchCommands: TwitchCommands,
    private val roleIn: (String) -> ChatRole,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
) {
    var suggestions by mutableStateOf<List<Suggestion>>(emptyList())
        private set

    var argumentHint by mutableStateOf<ArgumentHint?>(null)
        private set

    private val input get() = composer.input
    private val sendChannel get() = composer.sendChannel
    private val nameTyping = EmoteNameTyping(words)
    private val pictureNameTyping = EmoteNameTyping(words)
    private var suggestionJob: Job? = null
    private var pictureSuggestionJob: Job? = null

    fun onInputChange(value: TextFieldValue) {
        composer.input = nameTyping.changed(input, value, sendChannel)
        refresh()
    }

    /** Before the input goes out; see [EmoteNameTyping.finished]. */
    fun finishInput() {
        composer.input = nameTyping.finished(input, sendChannel)
    }

    fun emoteNamed(channel: String?, name: String): Emote? = words.emoteNamed(channel, name)

    /** Clear the previous draft's suggestions immediately when changing pages or accounts. */
    fun refresh(reset: Boolean = false) {
        suggestionJob?.cancel()
        val channel = sendChannel
        val word = words.wordIn(input)
        val arguments = BotUsage.typed(input.text, input.selection.start)
        if (channel == null || (word == null && arguments == null)) return clear()
        if (reset) clear()
        // Off the main thread: ranking runs per keystroke over every emote the account has, a few
        // thousand for a well subscribed one.
        val typed = input
        suggestionJob = scope.launch {
            suspend fun show(hint: ArgumentHint?) {
                val ranked = withContext(worker) {
                    val forArgument = if (hint == null || arguments == null) emptyList() else argumentSuggestions(channel, hint, arguments)
                    if (forArgument.isNotEmpty() || word == null) forArgument else rank(channel, word, inCommand(typed.text))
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
     * before anything is typed; an "@" the user typed stays. Someone is written by login: Twitch and
     * the bots find nobody by a nickname or a name in another script, which several people can share.
     */
    private suspend fun argumentSuggestions(channel: String, hint: ArgumentHint, typed: TypedArguments): List<Suggestion> {
        val nicknames = nicknames().mapValues { (_, nickname) -> CommandParser.plainNickname(nickname) }
        val people = if (!hint.namesSomeone) emptyList() else peopleFor(channel, listOf(typed.current), nicknames)
        // A chatter can be called like a choice, and the chip row takes each one once.
        return (byLongNickname(channel, hint, typed, nicknames) + hint.choices.map { Suggestion.ArgumentSuggestion(it) } + people + hint.parameters.map { Suggestion.ArgumentSuggestion(it) })
            .distinctBy { it.value.lowercase() }
    }

    /**
     * People whose nickname of several words is being typed, like "Anna M" for "Anna Maria". Each word
     * counts as an argument, so picking one only for the last word would leave "Anna" as the person.
     */
    private suspend fun byLongNickname(
        channel: String,
        hint: ArgumentHint,
        typed: TypedArguments,
        nicknames: Map<String, String>,
    ): List<Suggestion.ArgumentSuggestion> {
        val starts = typed.before.indices.filter { start -> hint.forms.any { it.arguments.getOrNull(start)?.namesSomeone == true } }
        return starts.flatMap { start ->
            val name = typed.before.drop(start) + typed.current
            val begun = name.joinToString(" ").removePrefix("@")
            peopleFor(channel, name, nicknames.filterValues { it.startsWith(begun, ignoreCase = true) })
        }
    }

    /**
     * Those the [name] typed so far fits. Once there is something of it, also people with a nickname
     * who are not in the chat, as for /unban or /w. [nicknames] are by login.
     */
    private suspend fun peopleFor(channel: String, name: List<String>, nicknames: Map<String, String>): List<Suggestion.ArgumentSuggestion> {
        val typed = name.joinToString(" ")
        val at = if (typed.startsWith("@")) "@" else ""
        val here = chattersIn(channel)
        val elsewhere = if (typed == at) emptySet() else nicknames.keys - here.mapTo(HashSet()) { it.login }
        return words.people(typed, here + elsewhere.map { KnownChatter(it, it, null) }, nicknames, limit = 15).map {
            Suggestion.ArgumentSuggestion(at + nameInCommand(it.displayName, it.login), at + nameToPick(it, nicknames[it.login]), name.size)
        }
    }

    private fun nameToPick(person: KnownChatter, nickname: String?): String =
        if (nickname.isNullOrEmpty() || nickname.equals(person.login, ignoreCase = true)) {
            chatterName(person.displayName, person.login, NameStyle.OtherScripts)
        } else {
            "$nickname (${nameInCommand(person.displayName, person.login)})"
        }

    private suspend fun rank(channel: String, word: Autocomplete.Word, inCommand: Boolean): List<Suggestion> {
        if (word.finished) return words.rank(channel, word)
        // A sign can also start a Twitch smiley like ">(", so without a command the emotes get it.
        if (word.start == 0 && BotCommands.startsLikeCommand(word.text)) {
            val commands = botCommands.suggest(channel, word.text)
            if (commands.isNotEmpty()) return commands.map { Suggestion.BotCommandSuggestion(it) }
        }
        if (word.start == 0) {
            val commands = twitchCommands.suggest(word.text, roleIn(channel))
            if (commands.isNotEmpty() || word.text.startsWith("/")) return commands.map { Suggestion.CommandSuggestion(it) }
        }
        return words.rank(channel, word, inCommand)
    }

    /**
     * Whether [text] goes to Twitch or a bot as a command, known here or not: any of them may act on
     * the person named in it. "<3" starts like one too, but has no letter.
     */
    private fun inCommand(text: String): Boolean {
        val sent = text.trimStart()
        val first = sent.substringBefore(' ')
        return Autocomplete.isCommand(sent) || (BotCommands.startsLikeCommand(first) && first.any { it.isLetter() })
    }

    fun applySuggestion(s: Suggestion) {
        composer.input = words.apply(input, s) ?: return
        // A command or an argument is followed by the hint for the next argument.
        refresh()
    }

    fun insertEmote(emote: Emote) = insert(emote.name)

    fun insertEmoji(emoji: Emoji) = insert(emoji.value)

    private fun insert(value: String) {
        composer.input = words.insert(input, value)
        refresh()
    }

    fun deleteBackward() = onInputChange(words.deleteBackward(input))

    /** Where a command wants a person, by [login] as in [argumentSuggestions]. */
    fun insertMention(displayName: String, login: String) {
        val name = if (argumentHint?.namesSomeone == true) nameInCommand(displayName, login) else displayName
        composer.input = words.insertMention(input, name)
        refresh()
    }

    /** Puts an emote or emoji into the message going with a picture. */
    fun insertIntoPicture(value: String) = onPictureTextChange(words.insert(picture.text, value))

    fun deleteBackwardInPicture() = onPictureTextChange(words.deleteBackward(picture.text))

    /** The message going with a picture was typed in. It offers what the chat does but commands: it never is one. */
    fun onPictureTextChange(changed: TextFieldValue) {
        val value = pictureNameTyping.changed(picture.text, changed, picture.channel)
        picture.text = value
        pictureSuggestionJob?.cancel()
        val channel = picture.channel
        val word = words.wordIn(value)
        if (channel == null || word == null) {
            picture.suggestions = emptyList()
            return
        }
        pictureSuggestionJob = scope.launch {
            val ranked = withContext(worker) { words.rank(channel, word, inCommand(value.text)) }
            if (picture.text == value && picture.channel == channel) picture.suggestions = ranked
        }
    }

    fun finishPictureText() {
        picture.text = pictureNameTyping.finished(picture.text, picture.channel)
    }

    fun applyPictureSuggestion(s: Suggestion) {
        onPictureTextChange(words.apply(picture.text, s) ?: return)
    }
}
