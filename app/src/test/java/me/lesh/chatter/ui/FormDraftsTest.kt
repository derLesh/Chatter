package me.lesh.chatter.ui

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What happens to an open form and its text when a tapped notification asks for a chat. */
class FormDraftsTest {
    private var account: String? = "me"
    private var told = 0
    private val drafts = FormDrafts({ account }, tellKept = { told++ })

    /** What Android keeps for the screen when it recreates it. */
    private var saved: Map<String, List<Any?>> = emptyMap()

    private var form by mutableStateOf<OpenForm?>(null)
    private var text: MutableState<String>? = null
    private var draft: FormDraft? = null
    private var screen = Screen()

    private data class OpenForm(val form: Form, val about: String, val current: String = "", val page: String? = null)

    @After
    fun closeScreen() = screen.close()

    @Test
    fun formMakesWayAndHasItsTextWhenItOpensAgain() {
        type(note("alice"), "owes me a game")
        drafts.makeWay()
        settle()
        assertEquals(null, form)
        assertEquals(1, told)

        open(note("alice"))
        assertEquals("owes me a game", text!!.value)
    }

    @Test
    fun formNobodyTypedInClosesWithoutAWord() {
        open(note("alice", current = "a friend"))
        drafts.makeWay()
        settle()
        assertEquals(null, form)
        assertEquals(0, told)
        assertTrue(drafts.isEmpty)
    }

    @Test
    fun textTypedAndTakenBackIsNotKept() {
        type(note("alice", current = "a friend"), "a friend of")
        type(note("alice", current = "a friend"), "a friend")
        drafts.makeWay()
        settle()
        assertEquals(0, told)
        assertTrue(drafts.isEmpty)
    }

    @Test
    fun textIsKeptWhenTheWholePageCloses() {
        type(note("alice"), "owes me a game")
        drafts.makeWay()
        screen.close()
        assertEquals(1, told)

        screen = Screen()
        open(note("alice"))
        assertEquals("owes me a game", text!!.value)
    }

    @Test
    fun textIsNotShownForAnotherPersonFormOrAccount() {
        type(note("alice"), "owes me a game")
        drafts.makeWay()
        settle()

        open(note("bob"))
        assertEquals("", text!!.value)
        open(OpenForm(Form.Nickname, "alice"))
        assertEquals("", text!!.value)
        open(null)
        account = "other"
        open(note("alice"))
        assertEquals("", text!!.value)
        open(null)
        account = "me"
        open(note("alice"))
        assertEquals("owes me a game", text!!.value)
    }

    @Test
    fun confirmedOrCancelledFormStartsAnew() {
        type(note("alice"), "owes me a game")
        draft!!.forget()
        open(null)
        open(note("alice", current = "saved"))
        assertEquals("saved", text!!.value)
        assertTrue(drafts.isEmpty)
    }

    @Test
    fun formStaysOpenWhenThePhoneTurns() {
        drafts.makeWay()
        type(note("alice"), "owes me a game")
        turnPhone()
        assertEquals(note("alice"), form)
        assertEquals("owes me a game", text!!.value)
        assertEquals(0, told)

        drafts.makeWay()
        settle()
        assertEquals(null, form)
        assertEquals(1, told)
    }

    @Test
    fun uploaderKeyStaysWhenThePhoneTurnsButIsNotSavedWithTheScreen() {
        val uploader = OpenForm(Form.UploaderKey, "site", current = "stored")
        type(uploader, "typed key")
        turnPhone()
        assertEquals("typed key", text!!.value)
        assertFalse(saved.toString().contains("typed key"))

        // Android ended the app: the drafts are empty, and the settings are read a moment later.
        drafts.keepAccounts(emptyList())
        form = uploader.copy(current = "")
        turnPhone()
        open(uploader)
        assertEquals("stored", text!!.value)
    }

    @Test
    fun textEndsWithItsChannelAndItsAccount() {
        type(OpenForm(Form.ChannelName, "first", page = "first"), "Best channel")
        type(note("alice"), "owes me a game")
        open(null)

        drafts.keepPages(listOf("second"))
        open(OpenForm(Form.ChannelName, "first", page = "first"))
        assertEquals("", text!!.value)
        open(null)
        assertFalse(drafts.isEmpty)
        drafts.keepAccounts(listOf("other"))
        assertTrue(drafts.isEmpty)
    }

    @Test
    fun onlyTheLastTwentyFormsAreKept() {
        repeat(21) { type(note("chatter$it"), "text $it") }
        open(note("chatter0"))
        assertEquals("", text!!.value)
        open(note("chatter1"))
        assertEquals("text 1", text!!.value)
    }

    @Test
    fun movingTheCursorIsNotTyping() {
        val key = FormDrafts.Key("me", Form.Note, "alice", null)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val recomposer = Recomposer(scope.coroutineContext)
        val composition = Composition(NoNodes(), recomposer)
        composition.setContent {
            FormDraft(drafts, key).field("note", TextFieldValue("hi", TextRange(2)), TextFieldValue.Saver).value = TextFieldValue("hi", TextRange(0))
        }
        assertTrue(drafts.isEmpty)
        composition.dispose()
        scope.cancel()
    }

    private fun note(login: String, current: String = "") = OpenForm(Form.Note, login, current)

    private fun open(opened: OpenForm?) {
        form = opened
        settle()
    }

    private fun type(into: OpenForm, typed: String) {
        open(into)
        text!!.value = typed
        settle()
    }

    private fun settle() = screen.settle()

    private fun turnPhone() {
        saved = screen.save()
        screen.close()
        screen = Screen()
    }

    @Composable
    private fun FormOnScreen(shown: OpenForm) {
        val opened = rememberFormDraft(shown.form, shown.about, shown.page)
        draft = opened
        text = opened.field("text", shown.current, inMemoryOnly = shown.form == Form.UploaderKey)
        MakesWay { form = null }
    }

    /** The screen the forms are on, drawn whenever a test asks for it. */
    private inner class Screen {
        private val clock = BroadcastFrameClock()
        private val scope = CoroutineScope(Dispatchers.Unconfined + clock)
        private val recomposer = Recomposer(scope.coroutineContext)
        private val registry = SaveableStateRegistry(saved) { true }
        private val composition = Composition(NoNodes(), recomposer)

        init {
            scope.launch(start = CoroutineStart.UNDISPATCHED) { recomposer.runRecomposeAndApplyChanges() }
            composition.setContent {
                CompositionLocalProvider(LocalSaveableStateRegistry provides registry, LocalFormDrafts provides drafts) {
                    form?.let { FormOnScreen(it) }
                }
            }
        }

        fun settle() = repeat(4) {
            Snapshot.sendApplyNotifications()
            clock.sendFrame(0)
        }

        fun save() = registry.performSave()

        fun close() {
            composition.dispose()
            scope.cancel()
        }
    }

    private class NoNodes : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) = Unit
        override fun insertBottomUp(index: Int, instance: Unit) = Unit
        override fun remove(index: Int, count: Int) = Unit
        override fun move(from: Int, to: Int, count: Int) = Unit
        override fun onClear() = Unit
    }
}
