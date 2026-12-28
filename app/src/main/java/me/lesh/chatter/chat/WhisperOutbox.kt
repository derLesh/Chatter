package me.lesh.chatter.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A whisper written in a conversation that Twitch has not accepted yet, or refused for [refusal].
 * [owner] is the account it was written as.
 */
data class OutgoingWhisper(
    val id: String,
    val owner: String,
    val login: String,
    val userId: String?,
    val text: String,
    val timestamp: Long,
    val refusal: String? = null,
) {
    val sending: Boolean get() = refusal == null

    fun isTo(partner: WhisperPartner): Boolean =
        if (userId != null && partner.userId != null) userId == partner.userId else login.equals(partner.login, ignoreCase = true)

    /** As its conversation shows it, with the id it keeps once Twitch accepts it. */
    fun asInboxWhisper() = InboxWhisper(
        id = id, login = login, userId = userId, displayName = login, text = text, timestamp = timestamp,
        read = true, owner = owner, outgoing = true,
    )
}

/**
 * The whispers written in conversations, shown there from the tap on, until Twitch accepts them
 * and the inbox keeps them under the same id. They go out one at a time, in the order written.
 * Kept in memory only: one Twitch refused is gone after a restart.
 */
class WhisperOutbox(
    private val scope: CoroutineScope,
    private val deliver: suspend (OutgoingWhisper) -> WhisperResult,
) {
    private val _whispers = MutableStateFlow(emptyList<OutgoingWhisper>())
    /** Oldest first. */
    val whispers: StateFlow<List<OutgoingWhisper>> = _whispers
    private val oneAtATime = Mutex()

    fun send(owner: String, login: String, userId: String?, text: String) {
        val whisper = OutgoingWhisper(WhisperSender.newId(), owner, login.lowercase(), userId, text, System.currentTimeMillis())
        _whispers.update { it + whisper }
        deliver(whisper)
    }

    /** Sends a refused whisper again, under its id and time. */
    fun retry(id: String) {
        val whisper = _whispers.value.firstOrNull { it.id == id && !it.sending }?.copy(refusal = null) ?: return
        _whispers.update { list -> list.map { if (it.id == id) whisper else it } }
        deliver(whisper)
    }

    /** Drops a refused whisper; one still being sent stays. */
    fun delete(id: String) = _whispers.update { list -> list.filterNot { it.id == id && !it.sending } }

    /** Drops the whispers of [accounts], those being sent too: refused, they would be back with the account. */
    fun forget(accounts: Collection<String>) = _whispers.update { list -> list.filterNot { it.owner in accounts } }

    private fun deliver(whisper: OutgoingWhisper) {
        scope.launch {
            oneAtATime.withLock {
                val result = deliver.invoke(whisper)
                _whispers.update { list ->
                    if (result.sent) list.filterNot { it.id == whisper.id }
                    else list.map { if (it.id == whisper.id) it.copy(refusal = result.message) else it }
                }
            }
        }
    }
}
