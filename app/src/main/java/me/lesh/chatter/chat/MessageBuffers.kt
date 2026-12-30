package me.lesh.chatter.chat

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.lesh.chatter.badges.Badge
import me.lesh.chatter.badges.NamePaint
import me.lesh.chatter.settings.Settings
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * The messages of every joined channel on their way to the screen.
 *
 * One buffer per channel, trimmed to the configured limit, with the ids next to it so a message
 * that arrives twice (history and live) is kept once. A combined chat has no buffer; its list is
 * assembled from its channels' buffers (see [setGroups]).
 *
 * Everything runs on [worker], so no locks are needed, except [messages] and [unreadMessages],
 * which the UI reads from any thread, and the reading part of [search], which gets copies.
 */
class MessageBuffers(
    private val scope: CoroutineScope,
    private val worker: CoroutineDispatcher,
    private val settings: StateFlow<Settings>,
    /** Channels the user moderates; see [Rooms.moderated]. */
    private val moderated: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    /** Where [search] goes through the messages, away from [worker]. */
    private val searching: CoroutineDispatcher = Dispatchers.Default,
) {
    private val buffers = HashMap<String, ArrayDeque<ChatItem>>()
    /** The ids in each buffer; the UI uses them as keys, so they must be unique. */
    private val ids = HashMap<String, HashSet<String>>()
    private val dirty = HashSet<String>()
    /** The pages [publishAtOnce] took since the last bundled publish; a second time they wait for it. */
    private val publishedAtOnce = HashSet<String>()
    private var publishJob: Job? = null
    private var rebuildJob: Job? = null
    private val rebuildChannels = HashSet<String>()
    private var rebuildGlobal = false

    private val flows = ConcurrentHashMap<String, MutableStateFlow<List<ChatItem>>>()
    private val watchers = ConcurrentHashMap<String, Job>()
    private val preparationJobs = HashMap<String, Job>()

    /** The channels of each combined chat, by its key. */
    private var groups: Map<String, List<String>> = emptyMap()
    /** The combined chats each channel is part of. */
    private var groupsOf: Map<String, List<String>> = emptyMap()
    /** What each combined chat showed last; see [snapshotGroup]. */
    private val groupStates = HashMap<String, GroupState>()

    /**
     * Per channel: how many messages were appended and how often it changed otherwise, which a
     * combined chat compares with its last state to know whether it can just append; and the new
     * messages since the user last looked. Plain fields, since a map of boxed numbers would
     * allocate on every message.
     */
    private class Counts {
        var appended = 0L
        var reshaped = 0L
        var unread = 0
    }

    private val counts = HashMap<String, Counts>()

    private fun counts(channel: String) = counts.getOrPut(channel) { Counts() }

    private fun appended(channel: String) = counts[channel]?.appended ?: 0L
    private fun reshaped(channel: String) = counts[channel]?.reshaped ?: 0L

    // Unread counts are published together with the message lists instead of per message.
    private var unreadDirty = false
    private val _unreadMessages = MutableStateFlow<Map<String, Int>>(emptyMap())
    val unreadMessages: StateFlow<Map<String, Int>> = _unreadMessages

    private val _channelsWithNews = MutableStateFlow<Set<String>>(emptySet())
    /**
     * The channels with new messages, which only changes when one gets its first or is read. The
     * tabs need no more than this, and the counts change with every message.
     */
    val channelsWithNews: StateFlow<Set<String>> = _channelsWithNews

    /** The list a channel, or a combined chat by its key, is drawn from. */
    fun messages(channel: String): StateFlow<List<ChatItem>> = flows.computeIfAbsent(channel) { ch ->
        MutableStateFlow<List<ChatItem>>(emptyList()).also { flow ->
            // When the UI starts collecting again, push the current buffer. Not at once: building the
            // rows at the start of a swipe drops frames on a slow device.
            watchers[ch] = scope.launch(worker) { flow.subscriptionCount.filter { it > 0 }.collect { markDirty(ch) } }
        }
    }

    /** The channels that have a buffer. */
    fun channels(): List<String> = buffers.keys.toList()

    fun open(channel: String) {
        buffers.getOrPut(channel) { ArrayDeque() }
    }

    fun close(channel: String) {
        reshape(channel)
        buffers.remove(channel)
        ids.remove(channel)
        dirty.remove(channel)
        flows.remove(channel)
        watchers.remove(channel)?.cancel()
        preparationJobs.remove(channel)?.cancel()
        clearUnread(channel)
    }

    /**
     * Sets the combined chats and their channels. Changed ones are rebuilt, removed ones dropped.
     */
    fun setGroups(next: Map<String, List<String>>) {
        (groups.keys - next.keys).forEach { key ->
            flows.remove(key)
            watchers.remove(key)?.cancel()
            preparationJobs.remove(key)?.cancel()
            dirty.remove(key)
            groupStates.remove(key)
        }
        val changed = next.filter { (key, channels) -> groups[key] != channels }.keys
        groups = next
        groupsOf = next.flatMap { (key, channels) -> channels.map { it to key } }
            .groupBy({ it.first }, { it.second })
        changed.forEach { markDirty(it) }
    }

    /** Drops everything, e.g. after logout. */
    fun clearAll() {
        preparationJobs.values.forEach { it.cancel() }
        preparationJobs.clear()
        buffers.clear()
        ids.clear()
        dirty.clear()
        groupStates.clear()
        flows.values.forEach { it.value = emptyList() }
        counts.values.forEach { it.unread = 0 }
        unreadDirty = false
        publishUnread()
    }

    /** Adds a message to its channel unless it is already there. */
    fun add(item: ChatItem) {
        val buffer = buffers[item.channel] ?: return
        if (!ids.getOrPut(item.channel) { HashSet() }.add(item.id)) return
        val alternate = !(buffer.lastOrNull()?.alternate ?: true)
        val parent = item.reply?.parentId
        val parentDeleted = parent != null && buffer.any { it.deleted && it.id == parent }
        val added = if (parentDeleted) item.withParentDeleted() else item
        buffer.addLast(if (added.alternate == alternate) added else added.copy(alternate = alternate))
        // Trimming only removes messages older than the oldest a combined chat with the same limit
        // still shows, so this stays an append.
        trim(item.channel, buffer)
        counts(item.channel).appended++
        markDirty(item.channel)
        if (item.isOwn) pagesShowing(item.channel).forEach(::publishAtOnce)
    }

    /**
     * When the newest message in [channel] was written. Chatter's own lines, whispers and the user's
     * messages Twitch has not confirmed do not count: they also come while the connection is dead.
     */
    fun newestWritten(channel: String): Long? = buffers[channel]?.lastOrNull(::isFromTwitch)?.timestamp

    /** Whether a message in [channel] was written at [time] or before. */
    fun hasWrittenBefore(channel: String, time: Long): Boolean =
        buffers[channel]?.any { it.timestamp <= time && isFromTwitch(it) } == true

    private fun isFromTwitch(item: ChatItem) =
        item.kind != MessageKind.Notice && item.autoMod == null && item.whisper == null &&
            !item.id.startsWith(MessageBuilder.OWN_ID_PREFIX)

    /** When the oldest message in [channel] that Twitch sent was written; see [newestWritten]. */
    fun oldestWritten(channel: String): Long? = buffers[channel]?.firstOrNull(::isFromTwitch)?.timestamp

    /** The whispers shown in [channel]. */
    fun whispersIn(channel: String): List<ChatItem> = buffers[channel]?.filter { it.whisper != null }.orEmpty()

    /** What of [items] never was in [channel]. What is older than all it holds was there and got trimmed. */
    fun neverIn(channel: String, items: List<ChatItem>): List<ChatItem> {
        val oldest = buffers[channel]?.firstOrNull(::isFromTwitch)?.timestamp ?: return items
        val known = ids[channel].orEmpty()
        return items.filter { it.timestamp >= oldest && it.id !in known }
    }

    /**
     * Merges fetched history into a channel: what is new, in the order it was written. Returns the
     * messages that were not in the channel yet.
     */
    fun merge(channel: String, items: List<ChatItem>): List<ChatItem> {
        val buffer = buffers[channel] ?: return emptyList()
        val known = ids.getOrPut(channel) { HashSet() }
        val fresh = items.filter { known.add(it.id) }
        if (fresh.isEmpty()) return fresh
        // Stable sort, so live messages and history end up in chronological order.
        val merged = ArrayList<ChatItem>(buffer.size + fresh.size).apply {
            addAll(buffer)
            addAll(fresh)
            sortBy { it.timestamp }
        }
        buffer.clear()
        // Renumber the alternating backgrounds (only on join and reconnect).
        merged.forEachIndexed { i, m -> buffer.addLast(if (m.alternate == (i % 2 == 1)) m else m.copy(alternate = i % 2 == 1)) }
        markDeletedParents(buffer)
        trim(channel, buffer)
        reshape(channel)
        pagesShowing(channel).filter { flows[it]?.value.isNullOrEmpty() }.forEach(::publishAtOnce)
        return fresh
    }

    /**
     * Drops the user's unconfirmed local copies of messages that are among [items], which Twitch sent
     * back: it took them after all, and only the answer naming their id was lost with the connection.
     * Returns the ids of the copies. Has to run before [items] are added.
     */
    fun dropEchoesOf(channel: String, items: List<ChatItem>): Set<String> {
        val echoes = buffers[channel].orEmpty().filterTo(ArrayList()) { it.id.startsWith(MessageBuilder.OWN_ID_PREFIX) }
        if (echoes.isEmpty()) return emptySet()
        val known = ids[channel].orEmpty()
        val dropped = HashSet<String>()
        for (item in items) {
            // One the chat already has is another message with the same words.
            if (item.id in known) continue
            // Each stands for one copy only: the same words may have been sent again and lost.
            val echo = echoes.filter { isEcho(it, of = item) }.minByOrNull { abs(item.timestamp - it.timestamp) } ?: continue
            echoes.remove(echo)
            dropped += echo.id
        }
        dropped.forEach { remove(channel, it) }
        return dropped
    }

    /** By login, as after an account switch the message is no longer the user's own. */
    private fun isEcho(echo: ChatItem, of: ChatItem): Boolean =
        of.kind != MessageKind.UserNotice && of.sourceRoomId == null && of.login.equals(echo.login, ignoreCase = true) &&
            of.timestamp - echo.timestamp in -ECHO_EARLIER_MS..ECHO_MATCH_MS && sameWords(of.text, echo.text)

    /**
     * Whether the user's own [message] went out from this phone. Twitch can still send one back: when a
     * mod lets through what AutoMod held, however much later, or when the connection changed while it was
     * on its way. [refused] has the ids of the lines Twitch refused, and whether AutoMod holds them.
     */
    fun wasSentHere(message: ChatItem, refused: Map<String, Boolean>): Boolean = buffers[message.channel].orEmpty().any {
        it.isOwn && !it.historical &&
            (
                it.id == message.id || it.id.startsWith(MessageBuilder.OWN_ID_PREFIX) && sameWords(it.text, message.text) &&
                    (refused[it.id] ?: (abs(it.timestamp - message.timestamp) < ECHO_MATCH_MS))
                )
    }

    /** Equal but for spacing: a repeated line went out with an extra space; see [RepeatedMessages]. */
    fun sameWords(a: String, b: String): Boolean {
        fun String.words() = filterNot { it.isWhitespace() || it == RepeatedMessages.SUFFIX.last() }
        return a.words() == b.words()
    }

    /** Removes one message by the id it was added under. */
    fun remove(channel: String, id: String) {
        val buffer = buffers[channel] ?: return
        if (ids[channel]?.remove(id) != true) return
        buffer.removeAll { it.id == id }
        reshape(channel)
    }

    /**
     * Gives a message the id Twitch knows it by. Only needed for the user's own messages, which are
     * shown before Twitch confirms them.
     */
    fun rename(channel: String, from: String, to: String) {
        val buffer = buffers[channel] ?: return
        val known = ids[channel] ?: return
        val index = buffer.indexOfFirst { it.id == from }
        if (index < 0) return
        known.remove(from)
        // Already there under its real id, e.g. from a faster history load.
        if (!known.add(to)) buffer.removeAt(index) else buffer[index] = buffer[index].copy(id = to, sentAs = from)
        reshape(channel)
    }

    /** Coalesces nearby arrivals; null covers global tables, otherwise ids name Twitch channels. */
    fun rebuildAfterArrival(channelIds: Set<String>?) {
        if (channelIds == null) rebuildGlobal = true else rebuildChannels.addAll(channelIds)
        if (rebuildJob?.isActive == true) return
        rebuildJob = scope.launch(worker) {
            delay(PUBLISH_INTERVAL_MS)
            rebuildAll(if (rebuildGlobal) null else rebuildChannels.toSet())
            rebuildGlobal = false
            rebuildChannels.clear()
        }
    }

    /** Bodies are replaced so Compose redraws them; untouched channels keep their body objects. */
    fun rebuildAll(channelIds: Set<String>? = null) {
        buffers.forEach { (channel, buffer) ->
            var changed = false
            for (i in buffer.indices) {
                val item = buffer[i]
                val body = item.body.rebuilt(channelIds)
                if (body !== item.body) {
                    buffer[i] = item.copy(body = body)
                    changed = true
                }
            }
            if (changed) reshape(channel)
        }
    }

    /** Gives [login]'s messages the 7TV badge and paint they wear now. */
    fun restyle(login: String, badge: Badge?, paint: NamePaint?) {
        buffers.forEach { (channel, buffer) ->
            var changed = false
            for (i in buffer.indices) {
                val item = buffer[i]
                if (!login.equals(item.login, ignoreCase = true)) continue
                val body = item.body.withSevenTv(badge, paint)
                if (body !== item.body) {
                    buffer[i] = item.copy(body = body)
                    changed = true
                }
            }
            if (changed) reshape(channel)
        }
    }

    /** The newest message in [channel] that [predicate] accepts. On the worker, unlike [find]. */
    fun findLast(channel: String, predicate: (ChatItem) -> Boolean): ChatItem? = buffers[channel]?.lastOrNull(predicate)

    /**
     * Replaces the message added under [id], e.g. a line that has more to say now. False if [channel]
     * has no such message.
     */
    fun update(channel: String, id: String, transform: (ChatItem) -> ChatItem): Boolean {
        val buffer = buffers[channel] ?: return false
        val index = buffer.indexOfLast { it.id == id }
        if (index < 0) return false
        buffer[index] = transform(buffer[index])
        reshape(channel)
        return true
    }

    /** Strikes through messages a moderator deleted; [deletedBy] is the mod, if known. */
    fun markDeleted(channel: String, deletedBy: String? = null, predicate: (ChatItem) -> Boolean) {
        val buffer = buffers[channel] ?: return
        var changed = false
        for (i in buffer.indices) {
            val item = buffer[i]
            if (!item.deleted && predicate(item)) {
                buffer[i] = item.copy(deleted = true, deletedBy = deletedBy)
                changed = true
            }
        }
        if (!changed) return
        markDeletedParents(buffer)
        reshape(channel)
    }

    /** An answer quotes its parent, so it has to know when that is gone. */
    private fun markDeletedParents(buffer: ArrayDeque<ChatItem>) {
        val deleted = buffer.mapNotNullTo(HashSet()) { item -> item.id.takeIf { item.deleted } }
        if (deleted.isEmpty()) return
        for (i in buffer.indices) {
            val reply = buffer[i].reply ?: continue
            if (!reply.parentDeleted && reply.parentId in deleted) buffer[i] = buffer[i].withParentDeleted()
        }
    }

    private fun ChatItem.withParentDeleted() = copy(reply = reply?.copy(parentDeleted = true))

    /** A retained Shared Chat copy still needs badges from the channel it was written in. */
    fun usesBadgeChannel(channelId: String): Boolean =
        buffers.values.any { buffer -> buffer.any { it.sourceRoomId == channelId } }

    /** Drops what the mute list covers now, e.g. after a word was added. */
    fun dropMuted(muted: MuteFilter) {
        buffers.forEach { (channel, buffer) ->
            val known = ids[channel]
            val removed = buffer.removeAll { item ->
                muted.mutes(item).also { if (it) known?.remove(item.id) }
            }
            if (removed) reshape(channel)
        }
    }

    /** Drops every whisper shown in the chats, e.g. when another account becomes active. */
    fun dropWhispers() = changeAll { if (it.whisper != null) null else it }

    /**
     * Passes every message through [change]: null drops it, the same item leaves it as it is. For
     * what the user may no longer see, so the lists of pages nobody looks at change along: opened
     * again, they would show the old rows until the next publication.
     */
    fun changeAll(change: (ChatItem) -> ChatItem?) {
        for ((channel, buffer) in buffers) {
            if (buffer.none { change(it) !== it }) continue
            val changed = buffer.mapNotNull { item -> change(item).also { if (it == null) ids[channel]?.remove(item.id) } }
            buffer.clear()
            buffer.addAll(changed)
            // One still running would publish the rows as they were.
            pagesShowing(channel).forEach { preparationJobs.remove(it)?.cancel() }
            reshape(channel)
        }
        for (flow in flows.values) {
            if (flow.value.any { change(it) !== it }) flow.value = flow.value.mapNotNull(change)
        }
    }

    fun trimAll(limit: Int) {
        buffers.forEach { (channel, buffer) ->
            if (buffer.size > limit) {
                trim(channel, buffer, limit)
                reshape(channel)
            }
        }
    }

    /** Republishes every channel, for a change in how messages are drawn. */
    fun republishAll() = buffers.keys.forEach { markDirty(it) }

    /**
     * The latest messages of one user in a channel, oldest first, for the user card. Whispers shown
     * in the chat were not written there.
     */
    suspend fun from(channel: String, login: String, limit: Int): List<ChatItem> = withContext(worker) {
        buffers[channel]?.filter { it.whisper == null && it.login.equals(login, ignoreCase = true) }?.takeLast(limit).orEmpty()
            // The card draws these, so they are built here; see [snapshot].
            .onEach { it.body.prepare() }
    }

    /** One message, built for drawing; null once it is no longer in the channel. */
    suspend fun find(channel: String, id: String): ChatItem? = withContext(worker) {
        buffers[channel]?.lastOrNull { it.id == id }?.also { it.body.prepare() }
    }

    /**
     * The messages of [page] as its chat shows them, oldest first and built for drawing, for the
     * channel page to find links in. A combined chat gives the rows it last showed, so every item
     * found there is one its chat can jump to: trimmed and with each Shared Chat message once.
     * Whispers are left out; they are not the channel's.
     */
    suspend fun shownIn(page: String): List<ChatItem> = withContext(worker) {
        val shown = groupStates[page]?.published ?: if (page in groups) snapshot(page) else buffers[page]?.toList().orEmpty()
        shown.filter { it.whisper == null }.onEach { if (!it.deleted) it.body.prepare() }
    }

    /**
     * What [search] finds on [pages], each page as its chat shows it, newest first; see
     * [searchChat]. The worker only copies the lists and builds the hits for drawing, a few at a
     * time, so messages keep arriving while a long chat is searched.
     */
    suspend fun search(pages: List<String>, search: ChatSearch, nicknames: Map<String, String>): List<SearchHit> {
        val lists = withContext(worker) { pages.map { it to snapshot(it) } }
        val hits = withContext(searching) { searchChat(lists, search, nicknames, stillWanted = { ensureActive() }) }
        hits.chunked(PREPARATION_CHUNK_SIZE).forEach { some ->
            withContext(worker) { some.forEach { it.item.body.prepare() } }
        }
        return hits
    }

    suspend fun totalMessages(): Int = withContext(worker) { buffers.values.sumOf { it.size } }

    /**
     * The newest [limit] messages of all channels together, oldest first, without whispers, which
     * every channel holds a copy of. Not built for drawing.
     */
    suspend fun newest(limit: Int): List<ChatItem> = withContext(worker) {
        buffers.values.flatMap { buffer -> buffer.filter { it.whisper == null }.takeLast(limit) }.sortedBy { it.timestamp }.takeLast(limit)
    }

    fun countUnread(channel: String) {
        counts(channel).unread++
        unreadDirty = true
    }

    fun clearUnread(channel: String) {
        val channelCounts = counts[channel] ?: return
        if (channelCounts.unread == 0) return
        channelCounts.unread = 0
        publishUnread()
    }

    private fun trim(channel: String, buffer: ArrayDeque<ChatItem>, limit: Int = settings.value.messageLimit) {
        val known = ids[channel]
        while (buffer.size > limit) known?.remove(buffer.removeAt(buffer.nextToTrim { it }).id)
    }

    private fun snapshot(channel: String): List<ChatItem> {
        groups[channel]?.let { return snapshotGroup(channel, it) }
        val buffer = buffers[channel] ?: return emptyList()
        val out = if (showsDeleted(channel)) buffer.toList()
        else buffer.filterTo(ArrayList(buffer.size)) { !it.deleted }
        return out
    }

    private fun showsDeleted(channel: String): Boolean =
        settings.value.showDeleted || (settings.value.showDeletedWhereMod && channel in moderated.value)

    /** Any change to [channel] other than appending; see [snapshotGroup]. */
    private fun reshape(channel: String) {
        counts(channel).reshaped++
        markDirty(channel)
    }

    /**
     * The messages of several channels as one list, in the order they were written.
     *
     * Each channel's own order is kept; merging only picks which channel comes next. The list has
     * the same limit as a channel, or a combined chat of five would be five times as long.
     *
     * The combined chat assigns the alternating backgrounds itself, since the channels' own
     * patterns would clump when mixed. A row keeps its shade and its object while on screen, so
     * nothing flickers and unchanged messages stay the same object.
     *
     * A rebuild looks through every channel and would run ten times a second in a busy combined chat.
     * When only new messages arrived after everything shown, they are appended ([appendToGroup]);
     * anything else (a deletion, merged history, a Shared Chat copy) rebuilds. The result is the
     * same either way.
     */
    private fun snapshotGroup(key: String, channels: List<String>): List<ChatItem> =
        groupStates[key]?.let { appendToGroup(it, channels) } ?: rebuildGroup(key, channels)

    /** The whole combined chat, assembled from its channels. */
    private fun rebuildGroup(key: String, channels: List<String>): List<ChatItem> {
        val lists = channels.mapNotNull { buffers[it] }
        val showingDeleted = channels.filter(::showsDeleted)
        val unique = newestMerged(lists, showingDeleted, settings.value.messageLimit)

        val before = groupStates[key]?.byId.orEmpty()
        val state = GroupState(
            channels = channels,
            showingDeleted = showingDeleted,
            limit = settings.value.messageLimit,
            appended = channels.associateWith(::appended),
            reshaped = channels.associateWith(::reshaped),
        )
        state.latest = lists.mapNotNull { list -> list.maxOfOrNull { it.timestamp } }.maxOrNull()
        var alternate = true
        unique.forEach { item ->
            // A sent message Twitch just confirmed is still filed under its temporary id.
            val old = before[item.id] ?: item.sentAs?.let(before::get)
            alternate = old?.shown?.alternate ?: !alternate
            val shown = when {
                item.alternate == alternate -> item
                old?.source === item -> old.shown
                else -> item.copy(alternate = alternate)
            }
            state.add(GroupRow(item, shown))
        }
        groupStates[key] = state
        return state.publish()
    }

    /**
     * The combined chat plus what its channels appended since [state], or null if anything else
     * changed and it needs a rebuild. Checks everything before changing anything, so null leaves
     * [state] untouched.
     */
    private fun appendToGroup(state: GroupState, channels: List<String>): List<ChatItem>? {
        if (state.channels != channels || state.showingDeleted != channels.filter(::showsDeleted) ||
            state.limit != settings.value.messageLimit
        ) return null
        val fresh = ArrayList<List<ChatItem>>(channels.size)
        for (channel in channels) {
            if (reshaped(channel) != state.reshaped[channel]) return null
            val count = appended(channel) - (state.appended[channel] ?: 0)
            if (count == 0L) continue
            val buffer = buffers[channel] ?: return null
            if (count > buffer.size) return null
            fresh += buffer.subList(buffer.size - count.toInt(), buffer.size)
        }
        if (fresh.isEmpty()) return state.published
        val all = mergeByTime(fresh)
        val added = all.filter { !it.deleted || it.channel in state.showingDeleted }

        // Only messages written after everything so far can be appended; earlier ones belong in the
        // middle. Ties go to the first channel, which may not be the append position, so they
        // rebuild.
        val latest = state.latest
        if (latest != null && all.minOf { it.timestamp } <= latest) return null
        val sharedAdded = HashSet<String>()
        val idsAdded = HashSet<String>()
        for (item in added) {
            val shared = item.sharedId
            // A Shared Chat copy decides which copy is shown and where.
            if (shared != null && (shared in state.shared || !sharedAdded.add(shared))) return null
            if (shared == null && (item.id in state.byId || !idsAdded.add(item.id))) return null
        }

        channels.forEach { channel -> state.appended[channel] = appended(channel) }
        state.latest = maxOf(latest ?: Long.MIN_VALUE, all.maxOf { it.timestamp })
        // Same start as a rebuild: the first row of an empty list is unshaded.
        var alternate = state.lastShown?.alternate ?: true
        for (item in added) {
            alternate = !alternate
            state.add(GroupRow(item, if (item.alternate == alternate) item else item.copy(alternate = alternate)))
        }
        state.trimTo(state.limit)
        return state.publish()
    }

    /**
     * [lists] merged by time. Each list keeps its own order even where its times are out of order;
     * merging only picks which list comes next, ties go to the first.
     */
    private fun mergeByTime(lists: List<List<ChatItem>>): List<ChatItem> {
        val merged = ArrayList<ChatItem>(lists.sumOf { it.size })
        val at = IntArray(lists.size)
        while (true) {
            var next = -1
            for (i in lists.indices) {
                if (at[i] == lists[i].size) continue
                if (next < 0 || lists[i][at[i]].timestamp < lists[next][at[next]].timestamp) next = i
            }
            if (next < 0) break
            merged.add(lists[next][at[next]++])
        }
        return merged
    }

    /** A message as the combined chat shows it, and the channel message it came from. */
    private class GroupRow(val source: ChatItem, val shown: ChatItem)

    /**
     * A combined chat as last published and the state of its channels then; what [appendToGroup]
     * needs to decide whether it can append.
     */
    private class GroupState(
        val channels: List<String>,
        /** Those of [channels] whose deleted messages are shown. */
        val showingDeleted: List<String>,
        val limit: Int,
        appended: Map<String, Long>,
        val reshaped: Map<String, Long>,
    ) {
        val appended = HashMap(appended)
        private val rows = ArrayDeque<GroupRow>()
        val byId = HashMap<String, GroupRow>()
        /** Shared ids of the Shared Chat messages shown. */
        val shared = HashSet<String>()
        /** The list last published. */
        var published: List<ChatItem> = emptyList()
            private set

        /**
         * The latest message time seen across the channels, shown or not. Kept when old messages
         * go, which can only cause extra rebuilds, never wrong results.
         */
        var latest: Long? = null

        val lastShown: ChatItem? get() = rows.lastOrNull()?.shown

        fun add(row: GroupRow) {
            rows.addLast(row)
            byId[row.source.id] = row
            row.source.sharedId?.let { shared += it }
        }

        fun trimTo(limit: Int) {
            while (rows.size > limit) {
                val row = rows.removeAt(rows.nextToTrim { it.source })
                byId.remove(row.source.id)
                row.source.sharedId?.let { shared -= it }
            }
        }

        /** A new list in display order; preparation happens before publication. */
        fun publish(): List<ChatItem> {
            val out = rows.map { it.shown }
            published = out
            return out
        }
    }

    /** Only worker-built bodies reach the UI, with older rows filled in between incoming messages. */
    private fun publishSnapshot(channel: String, flow: MutableStateFlow<List<ChatItem>>, items: List<ChatItem>) {
        preparationJobs.remove(channel)?.cancel()
        items.takeLast(INITIAL_PREPARATION_COUNT).forEach { it.body.prepare() }
        if (publishPrepared(flow, items)) return
        preparationJobs[channel] = scope.launch(worker) {
            var remaining = PREPARATION_CHUNK_SIZE
            for (i in items.lastIndex downTo 0) {
                if (items[i].body.isPrepared) continue
                if (remaining == PREPARATION_CHUNK_SIZE) {
                    delay(1)
                    if (flow.subscriptionCount.value == 0) return@launch
                }
                items[i].body.prepare()
                remaining--
                if (remaining == 0) {
                    publishPrepared(flow, items)
                    remaining = PREPARATION_CHUNK_SIZE
                }
            }
            publishPrepared(flow, items)
        }
    }

    /** True when every body was built, so [items] itself went out. */
    private fun publishPrepared(flow: MutableStateFlow<List<ChatItem>>, items: List<ChatItem>): Boolean {
        // The usual case, up to ten times a second. Nothing changes a snapshot once it is taken, so it
        // can go out without a copy.
        if (items.all { it.body.isPrepared }) {
            flow.value = items
            return true
        }
        // Keep an already displayed body until its replacement is ready, preserving scroll anchors.
        val previous = flow.value.associateBy { it.id }
        flow.value = items.mapNotNull { item ->
            when {
                item.body.isPrepared -> item
                else -> previous[item.id]?.let { item.copy(body = it.body) }
            }
        }
        return false
    }

    private fun publishUnread() {
        val counts = counts.entries.filter { it.value.unread > 0 }.associate { it.key to it.value.unread }
        _unreadMessages.value = counts
        _channelsWithNews.value = counts.keys
    }

    /** The channel itself and the combined chats it is part of. */
    private fun pagesShowing(channel: String): List<String> = listOf(channel) + groupsOf[channel].orEmpty()

    private fun markDirty(channel: String) {
        dirty.add(channel)
        groupsOf[channel]?.let { dirty.addAll(it) }
        if (publishJob?.isActive == true) return
        // With no UI collecting there is nothing to publish; subscribing marks the channel dirty
        // again (see [messages]).
        if (flows.values.none { it.subscriptionCount.value > 0 }) return
        publishJob = scope.launch(worker) {
            delay(PUBLISH_INTERVAL_MS)
            publishedAtOnce.clear()
            dirty.removeAll(::publishIfWatched)
            if (unreadDirty) {
                unreadDirty = false
                publishUnread()
            }
        }
    }

    /**
     * Shows [page] without the wait of [markDirty], for what the user is waiting for: their own
     * message and the first history of the open chat. Once per [PUBLISH_INTERVAL_MS], so a burst
     * stays bundled. It runs after the worker's current task, so that task's other changes go out
     * with it.
     */
    private fun publishAtOnce(page: String) {
        if (flows[page].isWatched() && publishedAtOnce.add(page)) {
            scope.launch(worker) { if (page in dirty && publishIfWatched(page)) dirty.remove(page) }
        }
    }

    /** False when nobody collects [page]: it stays dirty and is published on subscription. */
    private fun publishIfWatched(page: String): Boolean {
        val flow = flows[page]?.takeIf { it.isWatched() } ?: return false
        publishSnapshot(page, flow, snapshot(page))
        return true
    }

    private fun MutableStateFlow<*>?.isWatched() = this != null && subscriptionCount.value > 0

    private companion object {
        const val INITIAL_PREPARATION_COUNT = 100
        const val PREPARATION_CHUNK_SIZE = 50

        /**
         * How often a channel's list is replaced. Each publish copies the whole buffer and gives
         * Compose a new list to diff; at every frame that was thirty lists of up to 500 messages a
         * second. Ten times a second still looks continuous.
         */
        const val PUBLISH_INTERVAL_MS = 100L

        /**
         * How much earlier than an echo Twitch's copy of it may be timed. Twitch cannot have it before
         * it was sent, but the echo's time is an estimate, and history has its service's clock.
         */
        const val ECHO_EARLIER_MS = 5_000L

        /** The same for later: a slow network can hold a message up. */
        const val ECHO_MATCH_MS = 30_000L
    }
}
