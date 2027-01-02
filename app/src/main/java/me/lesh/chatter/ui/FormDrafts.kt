package me.lesh.chatter.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.autoSaver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.input.TextFieldValue

/** The forms something can be typed into. */
enum class Form {
    AddChannel, ChannelName, CombinedChat, Nickname, Note, Timeout, Ban, UnbanAnswer, Snippet, NewWhisper, ListEntry, BlockUser, UploaderKey, OwnUploader,
}

/**
 * What was typed into forms and neither confirmed nor cancelled. A form makes way for a chat or a
 * whisper asked for from outside, such as by a tapped notification, and has its text again when the
 * same account opens it for the same person or channel. Kept in memory only.
 */
@Stable
class FormDrafts(private val account: () -> String?, private val tellKept: () -> Unit) {
    /** What was typed, by field; the form changed last at the end. */
    private val typed = LinkedHashMap<Key, Map<String, Any>>()

    /** How often something was asked for from outside. A form opened before the last time closes. */
    internal var timesAsked by mutableIntStateOf(0)
        private set

    val isEmpty: Boolean get() = typed.isEmpty()

    /** Closes every open form and confirmation without doing what it asks about. */
    fun makeWay() {
        timesAsked++
    }

    fun keepAccounts(known: Collection<String>) {
        typed.keys.removeAll { it.account != null && it.account !in known }
    }

    /** Forgets what was typed about a channel or combined chat that is not among [pages]. */
    fun keepPages(pages: Collection<String>) {
        typed.keys.removeAll { it.page != null && it.page !in pages }
    }

    internal fun open(form: Form, about: String, page: String?) = FormDraft(this, Key(account(), form, about, page))

    internal fun valueOf(key: Key, field: String): Any? = typed[key]?.get(field)

    /** Null for a [value] that is as the form opened. */
    internal fun keep(key: Key, field: String, value: Any?) {
        val before = typed[key].orEmpty()
        if (before[field] == value) return
        val fields = if (value == null) before - field else before + (field to value)
        typed.remove(key)
        if (fields.isEmpty()) return
        typed[key] = fields
        if (typed.size > MAX_KEPT) typed.remove(typed.keys.first())
    }

    internal fun forget(key: Key) {
        typed.remove(key)
    }

    internal fun tellIfKept(key: Key) {
        if (key in typed) tellKept()
    }

    internal data class Key(val account: String?, val form: Form, val about: String, val page: String?)

    private companion object {
        const val MAX_KEPT = 20
    }
}

/** What is typed into one open form; null [drafts] where nothing from outside can cover it, as in a preview. */
@Stable
class FormDraft internal constructor(private val drafts: FormDrafts?, private val key: FormDrafts.Key) {
    private var finished = false

    /**
     * A field that starts with [current], or with what was typed the last time. It also survives
     * Android recreating the screen, see [rememberSaveableFor]; with [inMemoryOnly], as for a key,
     * until Android ends the app.
     */
    @Composable
    internal fun <T : Any> field(
        name: String,
        current: T,
        saver: Saver<T, out Any> = autoSaver(),
        inMemoryOnly: Boolean = false,
    ): MutableState<T> {
        // A string, as the hash of an enum differs from process to process.
        val place = "${key.form}/${key.about}"
        // Saved too: right after a restart [current] may not be read yet, and the text would count as typed.
        val start = if (inMemoryOnly) current else rememberSaveableFor(place, saver) { mutableStateOf(current) }.value
        val state = if (inMemoryOnly) remember(place, current) { firstState(name, current) }
        else rememberSaveableFor(place, saver) { firstState(name, current) }
        val value = state.value
        SideEffect {
            if (!finished) drafts?.keep(key, name, value.takeIf { textOf(it) != textOf(start) })
        }
        return state
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> firstState(name: String, current: T) = mutableStateOf(drafts?.valueOf(key, name) as T? ?: current)

    /** The user confirmed or cancelled the form. */
    internal fun forget() {
        finished = true
        drafts?.forget(key)
    }

    internal fun tellIfKept() {
        drafts?.tellIfKept(key)
    }

    /** Without the cursor, which moves without anything being typed. */
    private fun textOf(value: Any): Any = if (value is TextFieldValue) value.text else value
}

/** Null where no notification opens a chat, as in a bubble. */
val LocalFormDrafts = staticCompositionLocalOf<FormDrafts?> { null }

/** The draft of an open [form] about [about], such as a login; [page] is the channel or combined chat it ends with. */
@Composable
internal fun rememberFormDraft(form: Form, about: String = "", page: String? = null): FormDraft {
    val drafts = LocalFormDrafts.current
    val draft = remember(drafts, form, about, page) {
        drafts?.open(form, about, page) ?: FormDraft(null, FormDrafts.Key(null, form, about, page))
    }
    DisposableEffect(draft) {
        val openedAt = drafts?.timesAsked
        // Here rather than where the form is closed, as it also goes along with a page that closes.
        onDispose { if (drafts?.timesAsked != openedAt) draft.tellIfKept() }
    }
    return draft
}

/** Runs [close] once a chat or whisper is asked for from outside, which the caller would cover. */
@Composable
internal fun MakesWay(close: () -> Unit) {
    val timesAsked = LocalFormDrafts.current?.timesAsked ?: return
    val openedAt = remember { timesAsked }
    LaunchedEffect(timesAsked) { if (timesAsked != openedAt) close() }
}
