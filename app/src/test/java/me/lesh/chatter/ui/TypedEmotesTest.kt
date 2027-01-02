package me.lesh.chatter.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.settings.TypedEmoteNames
import me.lesh.chatter.ui.chat.emotesIn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TypedEmotesTest {
    private val emotes = listOf("LuL", "PausersHype", "Kappa", "LUL", "gg", "GG", "A").map { Emote(it, it, "https://$it", EmoteProvider.SevenTv) }
    private val settings = MutableStateFlow(Settings(typedEmoteNames = TypedEmoteNames.On))
    private val words = WordSuggestions(
        settings = settings,
        emotesFor = { emotes },
        namesIn = { emptyList() },
        emoji = { emptyList() },
        rememberEmote = {},
    )
    private val typing = EmoteNameTyping(words)

    /** "|" is the cursor. */
    private fun at(marked: String) = TextFieldValue(marked.replace("|", ""), TextRange(marked.indexOf('|')))
    private val TextFieldValue.marked get() = text.replaceRange(selection.start, selection.start, "|")
    private fun changed(before: String, after: String) = typing.changed(at(before), at(after), "room").marked

    @Test fun whatIsPickedReplacesTheSelectedText() {
        // Selected backwards too, as when dragging to the left.
        for (selection in listOf(TextRange(6, 10), TextRange(10, 6))) {
            assertEquals("hello Kappa |", words.insert(TextFieldValue("hello wrld", selection), "Kappa").marked)
            assertEquals("hello @Alice |", words.insertMention(TextFieldValue("hello wrld", selection), "Alice").marked)
        }
        assertEquals("a Kappa |b", words.insert(TextFieldValue("a wrld b", TextRange(2, 6)), "Kappa").marked)
        assertEquals("Kappa |", words.insert(TextFieldValue("everything", TextRange(0, 10)), "Kappa").marked)
        assertEquals("nothing selected", "hello wrld Kappa |", words.insert(at("hello wrld|"), "Kappa").marked)
    }

    @Test fun aSpaceAfterTheNameTurnsIt() {
        assertEquals("hi Kappa |", changed("hi kappa|", "hi kappa |"))
        assertEquals("the keyboard completed the word", "PausersHype |", changed("Paus|", "Pausershype |"))
        assertEquals("the next word was swiped", "PausersHype hello|", changed("pausershype|", "pausershype hello|"))
        assertEquals("in the middle", "Kappa | there", changed("kappa| there", "kappa | there"))
    }

    @Test fun otherWordsStay() {
        assertEquals("still typing", "kappa|", changed("kapp|", "kappa|"))
        assertEquals("kappas |", changed("kappas|", "kappas |"))
        assertEquals("a letter", "a |", changed("a|", "a |"))
        assertEquals("a command's name", "/ban kappa |", changed("/ban kappa|", "/ban kappa |"))
        assertEquals("/me Kappa |", changed("/me kappa|", "/me kappa |"))
        assertEquals("pasted", "kappa or kappa |", changed("|", "kappa or kappa |"))
        assertEquals("a deleted letter", "kappa | x", changed("kappa y| x", "kappa | x"))
    }

    @Test fun aNameInTheRightCaseStaysAndOfSeveralTheStrongestWins() {
        assertEquals("gg |", changed("gg|", "gg |"))
        assertEquals("LuL |", changed("LuL|", "LuL |"))
        assertEquals("LUL |", changed("lul|", "lul |"))
    }

    @Test fun deletingTheSpaceBringsTheWordBackForThisMessage() {
        assertEquals("Kappa |", changed("kappa|", "kappa |"))
        assertEquals("kappa|", changed("Kappa |", "Kappa|"))
        assertEquals("kappa |", changed("kappa|", "kappa |"))
        assertEquals("kappa", typing.finished(at("kappa|"), "room").text)
        changed("k|", "|")
        assertEquals("Kappa |", changed("kappa|", "kappa |"))
    }

    @Test fun aWordBroughtBackIsTurnedAgainInTheNextMessage() {
        changed("kappa|", "kappa |")
        changed("Kappa |", "Kappa|")
        // Sending empties the input without a change here.
        assertEquals("k|", changed("|", "k|"))
        assertEquals("Kappa |", changed("kappa|", "kappa |"))
    }

    @Test fun sendingTurnsTheLastWord() {
        assertEquals("hi Kappa", typing.finished(at("hi kappa|"), "room").text)
        assertEquals("hi Kappa ", typing.finished(at("hi kappa |"), "room").text)
        assertEquals("", typing.finished(at("|"), "room").text)
    }

    @Test fun onlyOnChangesTheText() {
        for (choice in listOf(TypedEmoteNames.Off, TypedEmoteNames.Confirm)) {
            settings.value = Settings(typedEmoteNames = choice)
            assertEquals("kappa |", changed("kappa|", "kappa |"))
            assertEquals("kappa", typing.finished(at("kappa|"), "room").text)
        }
        settings.value = Settings(typedEmoteNames = TypedEmoteNames.On, emotesEnabled = false)
        assertEquals("kappa |", changed("kappa|", "kappa |"))
    }

    @Test fun confirmOffersTheFinishedWordAndATapTurnsIt() = runTest {
        settings.value = Settings(typedEmoteNames = TypedEmoteNames.Confirm)
        val typed = at("hi lul |")
        val offered = words.rank("room", words.wordIn(typed)!!)
        assertEquals(listOf("LUL", "LuL"), offered.map { (it as Suggestion.EmoteSuggestion).emote.name })
        assertEquals("hi LUL |", words.apply(typed, offered.first())!!.marked)
        assertNull("not offered again", words.wordIn(words.apply(typed, offered.first())!!))
        assertEquals("the keyboard knows the name", listOf("LuL", "LUL"), words.rank("room", words.wordIn(at("LuL |"))!!).map { (it as Suggestion.EmoteSuggestion).emote.name })
        assertNull(words.wordIn(at("/ban lul |")))
        settings.value = Settings()
        assertNull(words.wordIn(typed))
    }

    @Test fun aNameWithATypoIsNeverTurned() = runTest {
        for (choice in TypedEmoteNames.entries) {
            settings.value = Settings(typedEmoteNames = choice, forgiveTypos = true)
            assertEquals("pausershyp |", changed("pausershyp|", "pausershyp |"))
            assertEquals("pausershyp", typing.finished(at("pausershyp|"), "room").text)
            words.wordIn(at("pausershyp |"))?.let { assertEquals(emptyList<Suggestion>(), words.rank("room", it)) }
        }
    }

    @Test fun confirmOffersNamesWithoutTheSuggestionsToo() = runTest {
        settings.value = Settings(typedEmoteNames = TypedEmoteNames.Confirm, emoteSuggestions = false)
        assertEquals(listOf(Suggestion.EmoteSuggestion(emotes[2])), words.rank("room", words.wordIn(at("kappa|"))!!))
        assertEquals(emptyList<Suggestion>(), words.rank("room", words.wordIn(at("kapp|"))!!))
    }

    private fun drawn(value: TextFieldValue, pickedOnly: Boolean) =
        emotesIn(value, DrawnEmotes(pickedOnly) { words.emoteNamed("room", it) }).map { it.start to it.end }

    private fun picked(marked: String) = words.apply(at(marked), Suggestion.EmoteSuggestion(emotes[0]))!!

    @Test fun withConfirmationOnlyPickedEmotesAreDrawn() {
        settings.value = Settings(typedEmoteNames = TypedEmoteNames.Confirm)
        assertEquals(emptyList<Pair<Int, Int>>(), drawn(at("LuL |"), pickedOnly = true))
        assertEquals(listOf(0 to 3), drawn(picked("lul |"), pickedOnly = true))
        assertEquals("from the picker", listOf(3 to 8), drawn(words.insert(at("hi|"), "Kappa"), pickedOnly = true))
    }

    @Test fun aPickedEmoteStaysOneWhileTheTextAroundItChanges() {
        settings.value = Settings(typedEmoteNames = TypedEmoteNames.Confirm)
        fun afterwards(marked: String) = drawn(typing.changed(picked("hi lul |"), at(marked), "room"), pickedOnly = true)
        assertEquals("typed behind it", listOf(3 to 6), afterwards("hi LuL LuL |"))
        assertEquals("typed before it", listOf(4 to 7), afterwards("hii| LuL "))
        assertEquals("its twin in front is typed", listOf(7 to 10), afterwards("hi LuL |LuL "))
        assertEquals("the cursor moved", listOf(3 to 6), afterwards("|hi LuL "))
        assertEquals("edited", emptyList<Pair<Int, Int>>(), afterwards("hi Lu| "))
        assertEquals("grown", emptyList<Pair<Int, Int>>(), afterwards("hi LuLs |"))
    }

    @Test fun deletingBackwardLeavesTheOtherPickedEmotesPicked() {
        settings.value = Settings(typedEmoteNames = TypedEmoteNames.Confirm)
        val two = words.insert(words.insert(at("hi|"), "Kappa"), "Kappa")
        fun deleted(from: TextFieldValue) = typing.changed(from, words.deleteBackward(from), "room")
        val one = deleted(two)
        assertEquals("hi Kappa |", one.marked)
        assertEquals(listOf(3 to 8), drawn(one, pickedOnly = true))
        val front = deleted(two.copy(selection = TextRange(9)))
        assertEquals("hi |Kappa ", front.marked)
        assertEquals("the one behind it moves up", listOf(3 to 8), drawn(front, pickedOnly = true))
        assertEquals("hi |", deleted(one).marked)
    }

    @Test fun drawnAreAllNamesButTheOneTheCursorIsIn() {
        fun drawn(marked: String) = drawn(at(marked), pickedOnly = false)
        assertEquals(listOf(0 to 5, 9 to 12), drawn("Kappa hi LUL |"))
        assertEquals(listOf(0 to 5), drawn("Kappa hi LUL|"))
        assertEquals(listOf(9 to 12), drawn("Ka|ppa hi LUL"))
        assertEquals(emptyList<Pair<Int, Int>>(), drawn("kappa |"))
        assertEquals(emptyList<Pair<Int, Int>>(), drawn("/ban Kappa |"))
    }
}
