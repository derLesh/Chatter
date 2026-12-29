package me.lesh.chatter.ui

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.retain.LocalRetainedValuesStoreProvider
import androidx.compose.runtime.retain.ManagedRetainedValuesStore
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import kotlinx.coroutines.Dispatchers
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What an open sheet and the text in it come back as when Android recreates the screen. */
class SavedFormsTest {
    /** What Compose keeps in memory while the phone turns; a new process starts with none of it. */
    private var kept = ManagedRetainedValuesStore()

    /** What Android keeps for the screen, also after it ended the process. */
    private var saved: Map<String, List<Any?>> = emptyMap()

    @Test
    fun textComesBackToTheFormItWasTypedInto() {
        onScreen(noteOn("alice")) { it.value = "owes me a game" }
        onScreen(noteOn("alice")) { assertEquals("owes me a game", it.value) }
    }

    @Test
    fun textOfAFormThatDidNotComeBackIsNotGivenToTheNextPerson() {
        onScreen(noteOn("alice")) { it.value = "owes me a game" }
        onScreen(noteOn("bob")) { assertEquals("", it.value) }
    }

    @Test
    fun everySheetStaysOpenWhenThePhoneTurns() {
        onScreen(chat) {
            it.actionItem = message
            it.noteTarget = "alice"
        }
        onScreen(chat) {
            assertEquals(message, it.actionItem)
            assertEquals("alice", it.noteTarget)
        }
    }

    @Test
    fun aSheetClosedAfterTurningStaysClosedWhenThePhoneTurnsBack() {
        onScreen(chat) { it.noteTarget = "alice" }
        onScreen(chat) { it.noteTarget = null }
        onScreen(chat) { assertNull(it.noteTarget) }
    }

    @Test
    fun formsComeBackAfterAndroidEndedTheProcessAndSheetsOverAMessageDoNot() {
        onScreen(chat) {
            it.actionItem = message
            it.showAdd = true
            it.renameTarget = "first"
            it.startCombined("second")
            it.nicknameTarget = NicknameTarget("alice", "Alice")
            it.noteTarget = "bob"
        }
        kept = ManagedRetainedValuesStore()
        onScreen(chat) {
            assertNull(it.actionItem)
            assertEquals(true, it.showAdd)
            assertEquals("first", it.renameTarget)
            assertEquals("", it.combineTarget)
            assertEquals("second", it.combineWith)
            assertEquals(NicknameTarget("alice", "Alice"), it.nicknameTarget)
            assertEquals("bob", it.noteTarget)
        }
    }

    private val message = ChatItem(id = "1", channel = "first", kind = MessageKind.Chat, timestamp = 0, text = "hi")

    // Each written once: saved state goes by the place in the code, which has to be the same on every screen.
    private val chat = @Composable { rememberChatSheetState() }
    private fun noteOn(login: String): @Composable () -> MutableState<String> = { rememberSaveableFor(login) { mutableStateOf("") } }

    /** Shows [content], lets the user [use] it, and has Android take the screen away again. */
    private fun <T> onScreen(content: @Composable () -> T, use: (T) -> Unit) {
        val registry = SaveableStateRegistry(saved) { true }
        val recomposer = Recomposer(Dispatchers.Unconfined)
        val composition = Composition(NoNodes(), recomposer)
        var shown: Result<T>? = null
        composition.setContent {
            CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                LocalRetainedValuesStoreProvider(kept) { shown = Result.success(content()) }
            }
        }
        use(shown!!.getOrThrow())
        saved = registry.performSave()
        composition.dispose()
        recomposer.cancel()
    }

    private class NoNodes : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) = Unit
        override fun insertBottomUp(index: Int, instance: Unit) = Unit
        override fun remove(index: Int, count: Int) = Unit
        override fun move(from: Int, to: Int, count: Int) = Unit
        override fun onClear() = Unit
    }
}
