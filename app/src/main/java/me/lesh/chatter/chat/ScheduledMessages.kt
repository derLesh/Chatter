package me.lesh.chatter.chat

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.net.decodeStored
import me.lesh.chatter.storage.KeepingStore
import java.io.IOException
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

/** A message written now to go out in [channel] at [sendAt] (epoch ms), as [account] (a user id). */
@Serializable
data class ScheduledMessage(
    val id: String,
    val account: String,
    val channel: String,
    val text: String,
    val sendAt: Long,
    val reply: SavedReply? = null,
    /** It did not go out, and waits for the user to take it back or drop it. */
    val failed: Boolean = false,
    /**
     * It is going out right now. Found so at the start, the process ended mid-send, and whether
     * Twitch got it is unknown: it becomes [failed] for the user to look at, never sent again.
     */
    val sending: Boolean = false,
)

/** Where [ScheduledMessages] keeps its list, so it outlives the process. */
interface ScheduledStore {
    val messages: Flow<List<ScheduledMessage>>

    /** Saves [change], or keeps it in memory until it can be saved; see [KeepingStore]. */
    suspend fun update(change: (List<ScheduledMessage>) -> List<ScheduledMessage>)

    /** Saves [change] or throws [IOException], without keeping it in memory; see [KeepingStore.updateSaved]. */
    suspend fun updateSaved(change: (List<ScheduledMessage>) -> List<ScheduledMessage>)
}

class PreferencesScheduledStore(private val store: KeepingStore) : ScheduledStore {
    override val messages: Flow<List<ScheduledMessage>> = store.data.map { decode(it[KEY]).orEmpty() }

    override suspend fun update(change: (List<ScheduledMessage>) -> List<ScheduledMessage>) {
        store.updateData { changed(it, change) }
    }

    override suspend fun updateSaved(change: (List<ScheduledMessage>) -> List<ScheduledMessage>) {
        store.updateSaved { changed(it, change) }
    }

    private fun changed(stored: Preferences, change: (List<ScheduledMessage>) -> List<ScheduledMessage>): Preferences {
        // Never writes over a list it cannot read; see decodeStored.
        val all = decode(stored[KEY]) ?: return stored
        return stored.toMutablePreferences().apply { this[KEY] = AppJson.encodeToString(change(all)) }.toPreferences()
    }

    private companion object {
        val KEY = stringPreferencesKey("scheduled_messages")

        fun decode(raw: String?): List<ScheduledMessage>? = decodeStored(raw, emptyList(), "scheduled messages")
    }
}

/**
 * Messages the user planned to send later, and the clock that sends them.
 *
 * The wait runs on a clock that stops while the phone sleeps, so it is exact to the millisecond
 * only while the phone is awake, as it is with Chatter open. For the background [alarm] is asked
 * to wake the phone ([wakeAt] says when), and its wake-up calls [wakeUp] and [sendDue].
 *
 * A message is marked as sending before it goes out and taken off the list once it went, so it is
 * never sent twice and never lost to the process ending in between. One that cannot go out is
 * marked as failed, and one Twitch refuses right after ([onRefused]) comes back as failed.
 *
 * The sending mark has to be on the phone before the message goes out: kept in memory only, e.g.
 * with the storage full, a restart would send the message again. When it cannot be saved the
 * message stays planned and is tried again a minute later, until it is too late to go out
 * ([MISSED_AFTER_MS]). Only then is it marked as failed, as a restart would not send it either.
 */
class ScheduledMessages(
    private val store: ScheduledStore,
    private val scope: CoroutineScope,
    /** Sends one message, waiting at most [maxWaitMs] for the login and the channel. */
    private val deliver: suspend (ScheduledMessage, maxWaitMs: Long) -> SendResult,
    private val alarm: (wakeAt: Long?) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    val messages: StateFlow<List<ScheduledMessage>> = store.messages.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val _failures = MutableSharedFlow<ScheduledMessage>(extraBufferCapacity = 8)
    /** Messages that did not go out, as they fail. */
    val failures: SharedFlow<ScheduledMessage> = _failures

    /** No try before this (epoch ms), after the sending mark could not be saved. */
    private val retryAt = MutableStateFlow(0L)

    private val nextDue: Flow<Long?> = combine(messages, retryAt) { all, retry ->
        all.filter { !it.failed && !it.sending }.minOfOrNull { it.sendAt }?.coerceAtLeast(retry)
    }.distinctUntilChanged()

    private val wakeUps = MutableStateFlow(0)
    private val sending = Mutex()

    /** [sentAt] is null while it goes out. */
    private class Outgoing(val message: ScheduledMessage, val sentAt: Long?)

    /** Messages going out or sent in the last moments by their id, in case Twitch refuses one. */
    private val refusable = HashMap<String, Outgoing>()

    fun start() {
        scope.launch {
            recoverInterrupted()
            combine(nextDue, wakeUps) { next, _ -> next }.collectLatest { next ->
                alarm(next?.let { wakeAt(it, now()) })
                if (next == null) return@collectLatest
                while (true) {
                    val left = next - now()
                    if (left <= 0) break
                    delay(left)
                }
                // Launched apart: sending changes the list, and that restarts this block.
                scope.launch { sendDue() }
            }
        }
    }

    /** Looks at the clock again, after the phone may have slept. */
    fun wakeUp() = wakeUps.update { it + 1 }

    suspend fun add(account: String, channel: String, text: String, replyTo: ChatItem?, sendAt: Long) {
        val message = ScheduledMessage(UUID.randomUUID().toString(), account, channel, text, sendAt, replyTo?.let(SavedReply::of))
        store.update { it + message }
    }

    /**
     * Takes [id] off the list; null if it is gone already, e.g. sent a moment ago, going out right
     * now, or if that cannot be saved.
     */
    suspend fun take(id: String): ScheduledMessage? {
        var taken: ScheduledMessage? = null
        try {
            store.updateSaved { all ->
                taken = all.firstOrNull { it.id == id && !it.sending }
                if (taken == null) all else all.filterNot { it.id == id }
            }
        } catch (e: IOException) {
            // Taken in memory only, it would still go out after a restart. It stays on the list
            // instead, and the store tells the user it cannot save.
            AppLog.w(TAG, "Could not save a planned message as taken back, it stays planned", e)
            return null
        }
        return taken
    }

    /** Plans [taken] again as it was, after [take]. */
    suspend fun putBack(taken: ScheduledMessage) = store.update { it + taken }

    /** Drops everything the accounts in [userIds] planned; nobody could send it any more. */
    suspend fun forget(userIds: Set<String>) {
        synchronized(refusable) { refusable.values.removeAll { it.message.account in userIds } }
        store.update { all -> all.filterNot { it.account in userIds } }
    }

    /** Sends every message whose time has come. */
    suspend fun sendDue() = sending.withLock {
        val at = now()
        var due = emptyList<ScheduledMessage>()
        try {
            store.updateSaved { all ->
                due = all.filter { !it.failed && !it.sending && it.sendAt <= at }
                val dueIds = due.mapTo(HashSet()) { it.id }
                all.map { if (it.id in dueIds) it.copy(sending = true) else it }
            }
        } catch (e: IOException) {
            val (late, onTime) = due.partition { at - it.sendAt > MISSED_AFTER_MS }
            AppLog.w(TAG, "Could not save ${due.size} planned messages as sending, ${onTime.size} wait for another try", e)
            failListed(late.mapTo(HashSet()) { it.id })
            if (onTime.isNotEmpty()) retryAt.value = at + RETRY_MS
            return@withLock
        }
        due.sortedBy { it.sendAt }.forEach { message ->
            // Hours late, e.g. after the phone was off, it would no longer fit the chat.
            if (at - message.sendAt > MISSED_AFTER_MS) return@forEach failListed(setOf(message.id))
            // Before it goes out: Twitch can refuse it while the list is still being written.
            synchronized(refusable) { refusable[message.id] = Outgoing(message, sentAt = null) }
            val waited = (now() - at).coerceAtLeast(0)
            if (deliver(message, (MAX_WAIT_MS - waited).coerceAtLeast(0)) == SendResult.Ok) {
                synchronized(refusable) {
                    val sentAt = now()
                    refusable.values.removeAll { it.sentAt != null && sentAt - it.sentAt > REFUSAL_WINDOW_MS }
                    refusable.computeIfPresent(message.id) { _, _ -> Outgoing(message, sentAt) }
                }
                // One refused already is no longer sending and stays, for the user to see.
                store.update { all -> all.filterNot { it.id == message.id && it.sending } }
            } else {
                synchronized(refusable) { refusable.remove(message.id) }
                failListed(setOf(message.id))
            }
        }
    }

    /** Twitch refused a message; if it was a planned one sent just now, it comes back as failed. */
    fun onRefused(refusal: Refusal) {
        val refused = synchronized(refusable) { refusable.remove(refusal.sendId) } ?: return
        if (refused.sentAt != null && now() - refused.sentAt > REFUSAL_WINDOW_MS) return
        scope.launch { fail(refused.message) }
    }

    /** Marks the messages a process ended in the middle of sending as failed; see [ScheduledMessage.sending]. */
    private suspend fun recoverInterrupted() = sending.withLock {
        var interrupted = emptyList<ScheduledMessage>()
        store.update { all ->
            interrupted = all.filter { it.sending }
            if (interrupted.isEmpty()) all else all.map { if (it.sending) it.copy(sending = false, failed = true) else it }
        }
        interrupted.forEach { _failures.tryEmit(it) }
    }

    /** Marks [ids] as failed in one write, where they are still on the list: one taken back or forgotten stays gone. */
    private suspend fun failListed(ids: Set<String>) {
        if (ids.isEmpty()) return
        var failed = emptyList<ScheduledMessage>()
        store.update { all ->
            failed = all.filter { it.id in ids }
            if (failed.isEmpty()) all else all.map { if (it.id in ids) it.copy(sending = false, failed = true) else it }
        }
        failed.forEach { _failures.tryEmit(it) }
    }

    /**
     * Marks [message] as failed where it is still on the list, or puts it back as failed after it
     * left the list as sent (Twitch refused it).
     */
    private suspend fun fail(message: ScheduledMessage) {
        store.update { all ->
            when {
                all.any { it.id == message.id } -> all.map { if (it.id == message.id) it.copy(sending = false, failed = true) else it }
                else -> all + message.copy(sending = false, failed = true)
            }
        }
        _failures.tryEmit(message)
    }

    companion object {
        private const val TAG = "ScheduledMessages"

        /** Later than this, a message is not sent but marked as failed. */
        const val MISSED_AFTER_MS = 15 * 60_000L

        /**
         * How long the messages due together wait for the connection, all in all. The alarm's
         * broadcast stays open meanwhile, and Android gives it 60 seconds.
         */
        const val MAX_WAIT_MS = 15_000L

        /** How long to wait before marking a message as sending again, after that could not be saved. */
        const val RETRY_MS = 60_000L

        /** Twitch answers within a second; the composer waits as long for its own messages. */
        private const val REFUSAL_WINDOW_MS = 10_000L

        /** Android sets an alarm this close to its time without moving it. */
        private const val UNMOVED_ALARM_MS = 10_000L

        /**
         * When to wake the phone for a message due at [next]. Android may move an alarm back by up
         * to three quarters of the time until it, so one far away is woken for early, at 4/7 of the
         * way: moved as far as it goes, it still comes in time, and the next one is set from there.
         */
        fun wakeAt(next: Long, now: Long): Long {
            val left = next - now
            return if (left <= UNMOVED_ALARM_MS) next else now + left * 4 / 7
        }

        /** The next time the clock in [zone] shows [hour]:[minute]:00, after [now]. */
        fun nextAt(hour: Int, minute: Int, now: Long, zone: ZoneId): Long {
            val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            val time = LocalTime.of(hour, minute)
            val atToday = today.atTime(time).atZone(zone)
            // When the clocks go back, the clock shows it twice.
            return listOf(atToday, atToday.withLaterOffsetAtOverlap(), today.plusDays(1).atTime(time).atZone(zone))
                .map { it.toInstant().toEpochMilli() }
                .first { it > now }
        }
    }
}
