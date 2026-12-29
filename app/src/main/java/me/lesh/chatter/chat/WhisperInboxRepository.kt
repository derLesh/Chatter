package me.lesh.chatter.chat

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.eventsub.EventSubEvent
import me.lesh.chatter.irc.IrcMessage
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.net.decodeStored
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.coroutines.CoroutineContext

/**
 * A whisper the user received or sent, kept like a mention. For a sent one, [login],
 * [displayName] and [userId] are the recipient's.
 */
@Serializable
data class InboxWhisper(
    val id: String,
    val login: String,
    /** The sender's Twitch id, needed to answer. Null for older whispers. */
    val userId: String? = null,
    val displayName: String,
    val text: String,
    val timestamp: Long,
    /** ARGB color from the `color` tag, or null if the sender never picked one. */
    val color: Int? = null,
    val read: Boolean = false,
    /** The receiving account's user id; null for rows from before owners were stored. */
    val owner: String? = null,
    /** Sent by the user. Twitch keeps no history to read, so this is the only record of it. */
    val outgoing: Boolean = false,
    /**
     * Twitch's emote positions, as IRC's `emotes` tag. Only IRC sends them: a sent whisper and one
     * from EventSub have none, and older rows neither.
     */
    val emotes: String? = null,
) {
    companion object {
        /**
         * Reads a `WHISPER` line; EventSub sends the same whisper again, see [WhisperCopies]. Twitch
         * numbers whispers per thread, so thread and number together identify one.
         */
        fun from(msg: IrcMessage): InboxWhisper? {
            val login = msg.nick ?: return null
            val text = msg.trailing ?: return null
            val thread = msg.tag("thread-id") ?: login
            val number = msg.tag("message-id") ?: msg.tag("tmi-sent-ts") ?: System.nanoTime().toString()
            return InboxWhisper(
                id = "$thread-$number",
                login = login,
                userId = msg.tag("user-id"),
                displayName = msg.tag("display-name") ?: login,
                text = text,
                // Whispers carry no send time; they arrive as they are written.
                timestamp = System.currentTimeMillis(),
                color = MessageBuilder.parseColor(msg.tag("color")),
                emotes = msg.tag("emotes")?.ifEmpty { null },
            )
        }

        /** [displayName] is the recipient's, as far as it is known. */
        fun from(sent: SentWhisper, displayName: String) = InboxWhisper(
            id = sent.id,
            login = sent.login,
            userId = sent.userId,
            displayName = displayName,
            text = sent.text,
            timestamp = sent.timestamp,
            read = true,
            owner = sent.owner,
            outgoing = true,
        )

        /** EventSub sends no color; [color] is the one the sender has in the chat, if known. */
        fun from(event: EventSubEvent.Whispered, color: Int?) = InboxWhisper(
            id = event.whisperId,
            login = event.fromLogin,
            userId = event.fromUserId,
            displayName = event.fromDisplayName,
            text = event.text,
            // Arrival time on the phone, like a sent one, so the order holds with a clock that is off.
            timestamp = System.currentTimeMillis(),
            color = color,
        )
    }
}

/**
 * What the chat hands the inbox: a whisper to keep, or with [emotesOnly] the emotes of one it keeps.
 * With [announce] the whisper gets a notification once it is kept.
 */
data class WhisperForInbox(val whisper: InboxWhisper, val emotesOnly: Boolean = false, val announce: Boolean = false)

/**
 * Every whisper received and sent, newest first, kept across restarts in [WhisperFiles]. Each
 * account's whispers are read once, when it is first needed, and held in memory from then on;
 * a change writes the files of the people it touches a moment later, see [saveNow].
 */
class WhisperInboxRepository(
    private val files: WhisperFiles,
    /** Where older versions kept every whisper as one list; moved into [files] once. */
    private val legacy: DataStore<Preferences>,
    /** The active account's user id; only its whispers are shown. */
    private val owner: StateFlow<String?>,
    /** Every account on the phone; see [me.lesh.chatter.auth.AuthRepository.knownUserIds]. */
    private val accounts: StateFlow<List<String>>,
    private val scope: CoroutineScope,
    private val io: CoroutineContext = Dispatchers.IO,
    private val perPerson: Int = PER_PERSON,
    private val perAccount: Int = PER_ACCOUNT,
) {
    /** One account's whispers, newest first, and the files of theirs that could not be read. */
    private class Account(val whispers: List<InboxWhisper>, val unreadable: Set<String>)

    /** Only touched under [changing]. */
    private val loaded = HashMap<String, Account>()
    private val changing = Mutex()
    private var legacyMoved = false

    /** The files changed in memory and not written yet, by account. Only under [changing]. */
    private val unwritten = HashMap<String, MutableSet<String>>()
    /** Writes [unwritten] after [WRITE_DELAY_MS]; null while none waits. Only under [changing]. */
    private var writing: Job? = null

    private val _whispers = MutableStateFlow(emptyList<InboxWhisper>())
    private val _conversations = MutableStateFlow(emptyList<WhisperConversation>())
    private val _activeConversations = MutableStateFlow<Pair<String?, List<WhisperConversation>>>(null to emptyList())
    private val _unreadCount = MutableStateFlow(0)

    /**
     * The active account's whispers, newest first; see [InboxOwners]. Set in the same step as the
     * change, so whoever waited for a change finds it here.
     */
    val whispers: StateFlow<List<InboxWhisper>> = _whispers

    /**
     * The active account with its conversations. The account comes along, so a list that lags
     * behind a switch is never taken for the next account's.
     */
    val activeConversations: StateFlow<Pair<String?, List<WhisperConversation>>> = _activeConversations

    /** One per person, the most recent first. */
    val conversations: StateFlow<List<WhisperConversation>> = _conversations

    val unreadCount: StateFlow<Int> = _unreadCount

    private val _arrivals = MutableSharedFlow<InboxWhisper>(extraBufferCapacity = 16)
    /**
     * Whispers to be announced, each once it is kept, so its notification can be built from the
     * inbox. A copy that came again is not announced twice.
     */
    val arrivals: SharedFlow<InboxWhisper> = _arrivals

    init {
        scope.launch(io) {
            owner.collect { me -> locked { if (me != null) account(me); publish() } }
        }
    }

    /**
     * Keeps [whisper] for its [InboxWhisper.owner], whichever account is active by now. Checked under
     * the same lock as [forget], so an account removed meanwhile gets nothing.
     */
    suspend fun add(whisper: InboxWhisper, announce: Boolean = false) {
        val account = whisper.owner ?: return
        val kept = locked {
            // Whisper ids are per thread, so the same id can occur for another account.
            account in accounts.value && change(account) { list ->
                if (list.any { it.id == whisper.id }) list else bounded(listOf(whisper) + list, WhisperFiles.fileOf(whisper))
            }
        }
        if (kept && announce) _arrivals.emit(whisper)
    }

    /** Everything [owner] exchanged with [partner], newest first. */
    suspend fun whispersWith(owner: String, partner: WhisperPartner): List<InboxWhisper> =
        locked { account(owner).whispers.filter(partner::isWith) }

    /**
     * Gives the whisper kept under [whisper]'s id and owner the emotes it lacked, which IRC's copy
     * brings when EventSub's came first. One muted or deleted meanwhile stays away.
     */
    suspend fun addEmotes(whisper: InboxWhisper) {
        val account = whisper.owner ?: return
        if (whisper.emotes == null) return
        locked {
            change(account) { list ->
                val kept = list.indexOfFirst { it.id == whisper.id }
                if (kept < 0 || list[kept].emotes != null) list
                else list.toMutableList().also { it[kept] = it[kept].copy(emotes = whisper.emotes) }
            }
        }
    }

    /**
     * Keeps a whisper the user sent. Without a display name it takes the one the recipient's own
     * whispers had, so a conversation keeps one spelling.
     */
    suspend fun addSent(sent: SentWhisper) {
        locked {
            if (sent.owner !in accounts.value) return@locked
            change(sent.owner) { list ->
                if (list.any { it.id == sent.id }) return@change list
                val name = sent.displayName
                    ?: list.firstOrNull { it.login.equals(sent.login, ignoreCase = true) && !it.outgoing }?.displayName
                    ?: sent.login
                val whisper = InboxWhisper.from(sent, name)
                // One sent again after Twitch refused it keeps its time, and newer ones can have come since.
                val (newer, older) = list.partition { it.timestamp > whisper.timestamp }
                bounded(newer + whisper + older, WhisperFiles.fileOf(whisper))
            }
        }
    }

    suspend fun markAllRead() = changeActive { list ->
        if (list.none { !it.read }) list else list.map { if (it.read) it else it.copy(read = true) }
    }

    /** Reads everything in [conversation] that the active account received. */
    suspend fun markConversationRead(conversation: WhisperConversation) = changeActive { list ->
        val ids = conversation.whispers.mapTo(HashSet()) { it.id }
        if (list.none { !it.read && it.id in ids }) list else list.map { if (!it.read && it.id in ids) it.copy(read = true) else it }
    }

    /** Reads everything [owner] received from [partner], whichever account is active. */
    suspend fun markReadWith(owner: String, partner: WhisperPartner) {
        locked {
            change(owner) { list ->
                if (list.none { !it.read && partner.isWith(it) }) list
                else list.map { if (!it.read && partner.isWith(it)) it.copy(read = true) else it }
            }
        }
    }

    /** Deletes the whispers of [conversation]; one that arrived after it was shown stays. */
    suspend fun clearConversation(conversation: WhisperConversation) = changeActive { list ->
        val ids = conversation.whispers.mapTo(HashSet()) { it.id }
        if (list.none { it.id in ids }) list else list.filterNot { it.id in ids }
    }

    /** Empties the active account's inbox; other accounts keep theirs, and a file that cannot be read stays. */
    suspend fun clear() = changeActive { emptyList() }

    /** Deletes the whispers of [accounts], with their files. */
    suspend fun forget(accounts: Collection<String>) = locked {
        for (account in accounts) {
            files.delete(account)
            loaded.remove(account)
            unwritten.remove(account)
        }
        // The old list stays while a file of it could not be written, and is moved in again later.
        val old = readLegacy().orEmpty()
        val rest = old.filterNot { it.owner in accounts }
        if (rest.size < old.size) legacy.edit { it[LEGACY] = AppJson.encodeToString(rest) }
        publish()
    }

    /** See [InboxOwners.adoptOwnerless]; only whispers from before owners were stored lack one. */
    suspend fun adoptOwnerless(accounts: Collection<String>) = locked {
        val ownerless = readLegacy() ?: return@locked
        if (ownerless.isEmpty()) return@locked
        val adopted = InboxOwners.adoptOwnerless(ownerless, accounts, { it.owner }) { row, id -> row.copy(owner = id) }
        if (adopted !== ownerless && moveIn(adopted.filter { it.owner != null })) {
            legacy.edit { it.remove(LEGACY) }
        }
        publish()
    }

    /** Bytes on disk, for the storage page. */
    fun size(): Long = files.size()

    /** Writes what changed now, for moments the process may end. */
    fun saveNow(): Job = scope.launch { locked { writeUnwritten() } }

    private suspend fun <T> locked(block: suspend () -> T): T = withContext(io) {
        changing.withLock {
            moveLegacy()
            block()
        }
    }

    private suspend fun changeActive(transform: (List<InboxWhisper>) -> List<InboxWhisper>) {
        locked { owner.value?.let { change(it, transform) } }
    }

    /**
     * Applies [transform] to [owner]'s whispers and writes the files whose whispers changed. A
     * whisper bound for a file that could not be read is dropped rather than written over it.
     * Returns whether anything changed. Only under [changing].
     */
    private fun change(owner: String, transform: (List<InboxWhisper>) -> List<InboxWhisper>): Boolean {
        val before = account(owner)
        val changed = transform(before.whispers)
        val after = if (before.unreadable.isEmpty()) changed else changed.filterNot { WhisperFiles.fileOf(it) in before.unreadable }
        if (after == before.whispers) return false
        loaded[owner] = Account(after, before.unreadable)
        unwritten.getOrPut(owner) { HashSet() } += changedFiles(before.whispers, after)
        writeSoon()
        if (owner == this.owner.value) publish()
        return true
    }

    /**
     * Writes [unwritten] a moment later, so changes in a row are one write: a whisper from EventSub
     * and its emotes from IRC, or several whispers at once. Only under [changing].
     */
    private fun writeSoon() {
        if (writing != null) return
        writing = scope.launch {
            delay(WRITE_DELAY_MS)
            locked { writeUnwritten() }
        }
    }

    /** Only under [changing]. */
    private fun writeUnwritten() {
        writing = null
        for ((owner, keys) in unwritten.toList()) write(owner, keys.toSet())
    }

    /** Writes the files [keys] of [owner] from memory. Returns whether all were written. Only under [changing]. */
    private fun write(owner: String, keys: Set<String>): Boolean {
        val whispers = loaded[owner]?.whispers.orEmpty()
        var allWritten = true
        for (key in keys.toList()) {
            val mine = whispers.filter { WhisperFiles.fileOf(it) == key }
            // One that failed stays [unsaved]'s to retry; it is not written again with every change.
            allWritten = files.write(owner, key, mine) { locked { write(owner, setOf(key)) } } && allWritten
        }
        unwritten[owner]?.let { it -= keys; if (it.isEmpty()) unwritten.remove(owner) }
        return allWritten
    }

    /**
     * The files of the whispers in only one of [before] and [after]. A change keeps the whispers it
     * does not touch as the same objects, so this goes by identity rather than comparing each.
     */
    private fun changedFiles(before: List<InboxWhisper>, after: List<InboxWhisper>): Set<String> {
        val old = Collections.newSetFromMap(IdentityHashMap<InboxWhisper, Boolean>(before.size)).apply { addAll(before) }
        val new = Collections.newSetFromMap(IdentityHashMap<InboxWhisper, Boolean>(after.size)).apply { addAll(after) }
        val changed = HashSet<String>()
        for (whisper in after) if (whisper !in old) changed += WhisperFiles.fileOf(whisper)
        for (whisper in before) if (whisper !in new) changed += WhisperFiles.fileOf(whisper)
        return changed
    }

    /** [owner]'s whispers, read from their files the first time. Only under [changing]. */
    private fun account(owner: String): Account = loaded.getOrPut(owner) {
        val stored = files.read(owner)
        Account(stored.whispers.values.flatten().sortedByDescending { it.timestamp }, stored.unreadable)
    }

    /** Hands the active account's whispers to the flows. Only under [changing]. */
    private fun publish() {
        val me = owner.value
        val list = me?.let { loaded[it]?.whispers }.orEmpty()
        val conversations = conversationsOf(list)
        _whispers.value = list
        _conversations.value = conversations
        _unreadCount.value = list.count { !it.read }
        _activeConversations.value = me to conversations
    }

    /**
     * Keeps [list], with a new whisper for [file] in it, within [perPerson] whispers in that file
     * and [perAccount] in all, dropping the oldest.
     */
    private fun bounded(list: List<InboxWhisper>, file: String): List<InboxWhisper> {
        var next = list
        if (next.count { WhisperFiles.fileOf(it) == file } > perPerson) {
            val oldest = next.indexOfLast { WhisperFiles.fileOf(it) == file }
            next = next.filterIndexed { i, _ -> i != oldest }
        }
        return if (next.size > perAccount) next.take(perAccount) else next
    }

    /**
     * Moves the list older versions kept into [files], once per start. Whispers without an owner
     * stay until [adoptOwnerless] settles them, and a list that cannot be read stays as it is; see
     * [decodeStored]. Only under [changing].
     */
    private suspend fun moveLegacy() {
        if (legacyMoved) return
        legacyMoved = true
        val stored = legacy.data.first()[LEGACY] ?: return
        val all = decodeStored<List<InboxWhisper>>(stored, emptyList(), "whispers") ?: return
        val ownerless = all.filter { it.owner == null }
        // Only once every file is written: the list stays, and is moved again on the next start.
        if (!moveIn(all.filter { it.owner != null })) return
        legacy.edit { if (ownerless.isEmpty()) it.remove(LEGACY) else it[LEGACY] = AppJson.encodeToString(ownerless) }
        AppLog.i(TAG, "Moved ${all.size - ownerless.size} whispers into files")
    }

    /** The whispers without an owner that wait in the old list, or null if it cannot be read. */
    private suspend fun readLegacy(): List<InboxWhisper>? =
        decodeStored(legacy.data.first()[LEGACY], emptyList(), "whispers")

    /**
     * Adds [whispers] from the old list to their accounts, without one already kept there, e.g. by a
     * move that was cut off. Older versions could give two sent whispers one id; the later ones get
     * a new one. Returns whether every file was written.
     */
    private fun moveIn(whispers: List<InboxWhisper>): Boolean {
        var allWritten = true
        for ((owner, rows) in whispers.groupBy { it.owner!! }) {
            val before = account(owner)
            val ids = before.whispers.mapTo(HashSet()) { it.id }
            val moved = before.whispers.filter { it.outgoing }.mapTo(HashSet()) { it.copy(id = "") }
            val added = rows.mapNotNull { row ->
                when {
                    row.outgoing && row.copy(id = "") in moved -> null
                    ids.add(row.id) -> row
                    row.outgoing -> generateSequence(2) { it + 1 }.map { "${row.id}-$it" }.first(ids::add).let { row.copy(id = it) }
                    else -> null
                }
            }.filterNot { WhisperFiles.fileOf(it) in before.unreadable }
            if (added.isEmpty()) continue
            val after = (before.whispers + added).sortedByDescending { it.timestamp }
            loaded[owner] = Account(after, before.unreadable)
            allWritten = write(owner, changedFiles(before.whispers, after)) && allWritten
        }
        return allWritten
    }

    companion object {
        private const val TAG = "WhisperInbox"
        private val LEGACY = stringPreferencesKey("inbox_whispers")

        /**
         * At about 300 bytes each, a person's file stays under 300 KB and an account's whispers
         * under 1.5 MB. Whispers are rare; this is years of most conversations.
         */
        const val PER_PERSON = 1_000
        const val PER_ACCOUNT = 5_000

        /**
         * How long a change waits to be written. Short, as the files are the only record of a
         * whisper; [saveNow] covers the moments the process may end.
         */
        const val WRITE_DELAY_MS = 1_000L
    }
}
