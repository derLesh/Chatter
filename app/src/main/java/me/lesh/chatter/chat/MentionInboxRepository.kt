package me.lesh.chatter.chat

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.net.decodeStored
import me.lesh.chatter.storage.waitToSave

/** One mention, kept after the message has left the buffer. */
@Serializable
data class InboxMention(
    val id: String,
    val channel: String,
    val login: String,
    val displayName: String,
    val text: String,
    val timestamp: Long,
    val read: Boolean = false,
    /** The mentioned account's user id; null for rows from before owners were stored. */
    val owner: String? = null,
    /** See [ChatItem.sharedId]. */
    val sharedId: String? = null,
    /** The other channels its Shared Chat copies came to. Empty for rows from before these were stored. */
    val alsoIn: Set<String> = emptySet(),
) {
    /** See [ChatItem.mentionKey]. */
    val mentionKey: String get() = sharedId ?: id

    /** Whether [ids] name this mention or one of its Shared Chat copies. */
    fun isAmong(ids: Set<String>): Boolean = id in ids || mentionKey in ids

    fun isIn(channel: String): Boolean = channel == this.channel || channel in alsoIn
}

/**
 * Every mention received, across channels, kept across restarts.
 *
 * The list lives in memory and is written on a timer: a mention can arrive many times a minute all
 * night, and each write rewrites the whole list. On screen it is saved within seconds. In the
 * background a new mention is saved soon too, see [saveArrivals], and other changes once a minute.
 * [saveNow] saves at once when the process may end.
 */
class MentionInboxRepository(
    private val store: DataStore<Preferences>,
    /** The active account's user id; only its mentions are shown. */
    private val owner: StateFlow<String?>,
    private val scope: CoroutineScope,
    /** Whether the app is on screen, which decides how soon a change is saved. */
    private val inFront: () -> StateFlow<Boolean> = { MutableStateFlow(true) },
) {
    /**
     * Every account's mentions, newest first. Null until read from the store, and for good if the
     * stored list cannot be read: then nothing is added, so nothing is written over it.
     */
    private val all = MutableStateFlow<List<InboxMention>?>(null)
    private val loaded = CompletableDeferred<Unit>()
    private val changing = Mutex()

    /** What is on disk, to skip writes that change nothing. */
    private var saved: List<InboxMention>? = null
    private val saving = Mutex()
    private val changed = Channel<Unit>(Channel.CONFLATED)
    private val arrivedInBackground = Channel<Unit>(Channel.CONFLATED)

    /** The active account's mentions, newest first. See [InboxOwners]. */
    val mentions: StateFlow<List<InboxMention>> = combine(all, owner) { list, me ->
        if (me == null) emptyList() else list.orEmpty().filter { it.owner == me }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    val unreadCount: StateFlow<Int> = mentions
        .map { list -> list.count { !it.read } }
        .stateIn(scope, SharingStarted.Eagerly, 0)

    /** [account] is the user id the mention was for. */
    suspend fun add(item: ChatItem, read: Boolean, account: String) {
        val mention = InboxMention(
            id = item.id,
            channel = item.channel,
            login = item.login.orEmpty(),
            displayName = item.displayName ?: item.login.orEmpty(),
            text = item.textOrNotice,
            timestamp = item.timestamp,
            read = read,
            owner = account,
            sharedId = item.sharedId,
        )
        update(arrival = true) { list ->
            if (list.any { it.id == mention.id }) return@update list
            // One missed while the connection was down can come after newer ones.
            val at = list.indexOfFirst { it.timestamp <= mention.timestamp }.takeIf { it >= 0 } ?: list.size
            newestOf(account, list.take(at) + mention + list.drop(at))
        }
    }

    /**
     * The Shared Chat message of a mention in the inbox came to another channel too. Changes nothing
     * once the mention was deleted from the inbox.
     */
    suspend fun addCopy(item: ChatItem, read: Boolean, account: String) = update { list ->
        val at = list.indexOfFirst { it.owner == account && it.mentionKey == item.mentionKey }
        val mention = list.getOrNull(at) ?: return@update list
        val merged = mention.copy(
            read = mention.read || read,
            alsoIn = if (mention.isIn(item.channel)) mention.alsoIn else mention.alsoIn + item.channel,
        )
        if (merged == mention) list else list.toMutableList().also { it[at] = merged }
    }

    /** [list] with at most [LIMIT] mentions of [account]. Each account has its own, or a busy one pushes out another's unread ones. */
    private fun newestOf(account: String, list: List<InboxMention>): List<InboxMention> {
        var kept = 0
        return list.filter { it.owner != account || ++kept <= LIMIT }
    }

    suspend fun markRead(id: String) = markRead(setOf(id))

    /** Reads the active account's mentions [ids] name. Leaves the store alone when all are already read, the usual case. */
    suspend fun markRead(ids: Set<String>) = update { list ->
        val me = owner.value
        if (list.none { it.owner == me && !it.read && it.isAmong(ids) }) list
        else list.map { if (it.owner == me && it.isAmong(ids)) it.copy(read = true) else it }
    }

    /**
     * The mentions of [channel] count as seen, for the active account unless another [account] is
     * named. Returns those unread until now.
     */
    suspend fun markChannelRead(channel: String, account: String? = null): List<InboxMention> {
        var unread = emptyList<InboxMention>()
        update { list ->
            val me = account ?: owner.value
            unread = list.filter { it.owner == me && it.isIn(channel) && !it.read }
            if (unread.isEmpty()) list
            else list.map { if (it.owner == me && it.isIn(channel)) it.copy(read = true) else it }
        }
        return unread
    }

    suspend fun markAllRead() = update { list ->
        val me = owner.value
        if (list.none { it.owner == me && !it.read }) list
        else list.map { if (it.owner == me) it.copy(read = true) else it }
    }

    suspend fun remove(id: String) = update { list -> list.filterNot { it.id == id } }

    /** Empties the active account's inbox; other accounts keep theirs. */
    suspend fun clear() = update { list ->
        val me = owner.value
        if (list.none { it.owner == me }) list else list.filterNot { it.owner == me }
    }

    /** Deletes the mentions of [accounts], done once this returns. */
    suspend fun forget(accounts: Collection<String>) {
        update { list -> InboxOwners.forget(list, accounts) { it.owner } }
        save()
    }

    /** See [InboxOwners.adoptOwnerless]. */
    suspend fun adoptOwnerless(accounts: Collection<String>) = update { list ->
        InboxOwners.adoptOwnerless(list, accounts, { it.owner }) { row, id -> row.copy(owner = id) }
    }

    init {
        scope.launch {
            val stored = decode(store.data.first()[MENTIONS])
            saved = stored
            all.value = stored
            loaded.complete(Unit)
            launch { saveArrivals() }
            while (isActive) {
                // Wait for a change, then let more pile up.
                changed.receive()
                waitToSave(inFront(), SAVE_DELAY_MS, BACKGROUND_SAVE_DELAY_MS)
                save()
            }
        }
    }

    /**
     * Android can end the process without a warning, for an update of the app too, and takes the
     * mention's notification away with it. So the first mention after a quiet minute is written
     * soon. While more keep coming, each write waits twice as long as the one before, up to a minute.
     */
    private suspend fun saveArrivals() {
        while (true) {
            arrivedInBackground.receive()
            var wait = SAVE_DELAY_MS
            do {
                delay(wait)
                save()
                wait = (wait * 2).coerceAtMost(BACKGROUND_SAVE_DELAY_MS)
            } while (withTimeoutOrNull(BACKGROUND_SAVE_DELAY_MS) { arrivedInBackground.receive() } != null)
            // A timeout can swallow the signal of a mention that came in the same moment.
            save()
        }
    }

    /** Writes what changed now, for moments the process may end. */
    fun saveNow() {
        scope.launch { save() }
    }

    /** Never changes an inbox it cannot read; see [decodeStored]. */
    private suspend fun update(arrival: Boolean = false, transform: (List<InboxMention>) -> List<InboxMention>) {
        loaded.await()
        changing.withLock {
            val current = all.value ?: return
            val next = transform(current)
            if (next === current) return
            all.value = next
        }
        (if (arrival && !inFront().value) arrivedInBackground else changed).trySend(Unit)
    }

    private suspend fun save() = saving.withLock {
        val current = all.value ?: return@withLock
        if (current === saved) return@withLock
        store.edit { it[MENTIONS] = AppJson.encodeToString(current) }
        saved = current
    }

    private companion object {
        val MENTIONS = stringPreferencesKey("inbox_mentions")
        /** Per account: a few days' worth without turning the store into a database. */
        const val LIMIT = 300

        const val SAVE_DELAY_MS = 2_000L
        const val BACKGROUND_SAVE_DELAY_MS = 60_000L

        fun decode(raw: String?): List<InboxMention>? = decodeStored(raw, emptyList(), "mentions")
    }
}
