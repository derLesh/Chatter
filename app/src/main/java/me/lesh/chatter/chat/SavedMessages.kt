package me.lesh.chatter.chat

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.Serializable
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.net.decodeStored
import java.util.UUID

/** A chat message the user kept, as text; its emotes are drawn again from [emotes] when shown. */
@Serializable
data class SavedMessage(
    val id: String,
    val channel: String,
    val login: String,
    val displayName: String,
    val text: String,
    val timestamp: Long,
    val action: Boolean = false,
    /**
     * Twitch's own emotes in [text], id by name. They come with the message only, while 7TV, BTTV
     * and FFZ emotes are found by name in the channel's lists again.
     */
    val emotes: Map<String, String> = emptyMap(),
) {
    /**
     * [emotes] as an IRC `emotes` tag ("25:0-4/1902:6-10") over [text], so the builder draws them
     * like in a message just received. Positions count code points, as on IRC.
     */
    fun emotesTag(): String? {
        if (emotes.isEmpty()) return null
        val ranges = LinkedHashMap<String, MutableList<String>>()
        var position = 0
        for (word in text.split(' ')) {
            val length = word.codePointCount(0, word.length)
            emotes[word]?.let { id -> ranges.getOrPut(id) { ArrayList() } += "$position-${position + length - 1}" }
            position += length + 1
        }
        return ranges.entries.joinToString("/") { (id, at) -> "$id:${at.joinToString(",")}" }.ifEmpty { null }
    }

    /** What goes into the input to send it again; see [RecentlySent.typed]. */
    val typed: String get() = RecentlySent.typed(text, action)

    companion object {
        /** [item] as kept; its emotes are read only if it was drawn, as anything tapped on screen is. */
        fun of(item: ChatItem): SavedMessage {
            val emotes = if (!item.body.isPrepared) emptyMap() else item.body.segments
                .filterIsInstance<Segment.EmoteSeg>()
                .flatMap { it.all }
                .filter { it.provider == EmoteProvider.Twitch }
                .associate { it.name to it.id }
            return SavedMessage(
                id = item.id,
                channel = item.channel,
                login = item.login.orEmpty(),
                displayName = item.displayName ?: item.login.orEmpty(),
                text = item.text,
                timestamp = item.timestamp,
                action = item.kind == MessageKind.Action,
                emotes = emotes,
            )
        }
    }
}

/** A text of the user's own to send again, such as a greeting or a copypasta. */
@Serializable
data class Snippet(val id: String, val text: String)

/**
 * Messages the user saved from the chat and their snippets, newest first. Both are bounded and
 * never leave the phone except in a backup file or the move to a new phone.
 */
class SavedMessages(private val store: DataStore<Preferences>, scope: CoroutineScope) {
    private val storedMessages = store.data.map { decodeMessages(it[MESSAGES]).orEmpty() }

    private val storedSnippets = store.data.map { decodeSnippets(it[SNIPPETS]).orEmpty() }

    val messages: StateFlow<List<SavedMessage>> = storedMessages.stateIn(scope, SharingStarted.Eagerly, emptyList())

    val snippets: StateFlow<List<Snippet>> = storedSnippets.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** The messages as stored, where [messages] would still be empty right after the start. */
    suspend fun storedMessages(): List<SavedMessage> = storedMessages.first()

    /** Like [storedMessages], for the snippets. */
    suspend fun storedSnippets(): List<Snippet> = storedSnippets.first()

    /**
     * Keeps [message] at the top; false when [MAX_MESSAGES] are kept already. A message saved
     * twice stays once. The oldest are not dropped to make room, since each was saved on purpose.
     */
    suspend fun save(message: SavedMessage): Boolean {
        var saved = false
        store.edit { p ->
            // Never writes over a list it cannot read; see decodeStored.
            val all = decodeMessages(p[MESSAGES]) ?: return@edit
            if (all.any { it.id == message.id }) {
                saved = true
                return@edit
            }
            if (all.size >= MAX_MESSAGES) return@edit
            p[MESSAGES] = AppJson.encodeToString(listOf(message) + all)
            saved = true
        }
        return saved
    }

    suspend fun remove(id: String) = store.edit { p ->
        val all = decodeMessages(p[MESSAGES]) ?: return@edit
        p[MESSAGES] = AppJson.encodeToString(all.filterNot { it.id == id })
    }

    /**
     * Adds [text] as a snippet at the top, or edits the one with [id]; false when it is blank or
     * [MAX_SNIPPETS] are kept already. A new text kept already stays once; an edit that matches
     * another snippet keeps both, rather than quietly dropping one.
     */
    suspend fun putSnippet(text: String, id: String? = null): Boolean {
        val written = SendLimits.cut(text.trim())
        if (written.isEmpty()) return false
        var kept = false
        store.edit { p ->
            val all = decodeSnippets(p[SNIPPETS]) ?: return@edit
            val next = when {
                id != null && all.any { it.id == id } -> all.map { if (it.id == id) it.copy(text = written) else it }
                all.any { it.text == written } -> all
                all.size >= MAX_SNIPPETS -> return@edit
                else -> listOf(Snippet(UUID.randomUUID().toString(), written)) + all
            }
            p[SNIPPETS] = AppJson.encodeToString(next)
            kept = true
        }
        return kept
    }

    suspend fun removeSnippet(id: String) = store.edit { p ->
        val all = decodeSnippets(p[SNIPPETS]) ?: return@edit
        p[SNIPPETS] = AppJson.encodeToString(all.filterNot { it.id == id })
    }

    /** Replaces what a backup brings; a part it lacks stays as it is. */
    suspend fun replaceAll(messages: List<SavedMessage>?, snippets: List<Snippet>?) = store.edit { p ->
        messages?.let { p[MESSAGES] = AppJson.encodeToString(it.distinctBy(SavedMessage::id).take(MAX_MESSAGES)) }
        snippets?.let { p[SNIPPETS] = AppJson.encodeToString(it.distinctBy(Snippet::id).take(MAX_SNIPPETS)) }
    }

    companion object {
        /** About 400 KB when every one is a long message; see Settings → Storage. */
        const val MAX_MESSAGES = 500
        const val MAX_SNIPPETS = 100

        /** The store's file under `datastore/`, for its size under Settings → Storage. */
        const val STORE_NAME = "saved"

        private val MESSAGES = stringPreferencesKey("saved_messages")
        private val SNIPPETS = stringPreferencesKey("snippets")

        private fun decodeMessages(raw: String?): List<SavedMessage>? = decodeStored(raw, emptyList(), "saved messages")
        private fun decodeSnippets(raw: String?): List<Snippet>? = decodeStored(raw, emptyList(), "snippets")
    }
}
