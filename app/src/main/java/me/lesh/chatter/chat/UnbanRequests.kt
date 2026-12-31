package me.lesh.chatter.chat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import me.lesh.chatter.auth.AuthRepository
import me.lesh.chatter.auth.TwitchScopes
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.eventsub.EventSubEvent
import me.lesh.chatter.eventsub.EventSubPlan
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.net.HelixBan
import me.lesh.chatter.net.HelixUnbanRequest
import java.time.Instant

/**
 * A banned chatter's request to be unbanned. [askedAt] and [bannedAt] are epoch millis; the ban's
 * time and [banReason] are only known to the broadcaster, as Twitch tells mods neither.
 */
@Serializable
data class UnbanRequest(
    val id: String,
    val userId: String,
    val login: String,
    val name: String,
    val text: String,
    val askedAt: Long,
    val bannedAt: Long? = null,
    val banReason: String? = null,
)

/**
 * The unban requests no mod answered yet in each channel the user moderates, oldest first. Loaded
 * from Helix once a channel is moderated and again when its list opens; EventSub adds new ones and
 * takes answered ones away meanwhile. In memory only: Twitch keeps them.
 */
class UnbanRequests(
    private val helix: HelixApi,
    private val auth: AuthRepository,
    private val rooms: Rooms,
) {
    private val _pending = MutableStateFlow<Map<String, List<UnbanRequest>>>(emptyMap())

    /** Per channel, oldest first. */
    val pending: StateFlow<Map<String, List<UnbanRequest>>> = _pending

    /**
     * Requests Twitch said are answered, and those the user is answering: a list Twitch put
     * together before must not bring them back.
     */
    private val answered = MutableStateFlow<Set<String>>(emptySet())
    private val answering = MutableStateFlow<Set<String>>(emptySet())

    /** Whether the login lets Chatter read and answer them; older logins do not. */
    val allowed: Boolean get() = TwitchScopes.allows(auth.account?.scopes, EventSubPlan.UNBAN_REQUESTS_SCOPE)

    /**
     * Asks Twitch for the open requests of [channel]; false when that failed. Of a list that broke off
     * or never ends, what came is shown next to the ones already known: those missing are not answered.
     */
    suspend fun load(channel: String): Boolean {
        val account = auth.account ?: return false
        val channelId = rooms.id(channel) ?: return false
        if (!allowed) return false
        val before = pending.value[channel].orEmpty().mapTo(HashSet()) { it.id }
        val pages = try {
            helix.pendingUnbanRequests(channelId, account.userId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.d(TAG, "No unban requests for ${AppLog.channel(channel)}: ${e.message}")
            return false
        }
        val requests = pages.entries
        val failed = pages.cutShort != null && !pages.isEndless
        if (failed) AppLog.d(TAG, "Not all unban requests for ${AppLog.channel(channel)}: ${pages.cutShort.message}")
        val bans = if (account.userId == channelId) bansOf(channelId, requests) else emptyMap()
        val loaded = requests.map { it.toRequest(bans[it.userId]) }
        _pending.update { all ->
            if (!isStillFor(account.userId, channel)) return@update all
            val closed = answered.value + answering.value
            val kept = all[channel].orEmpty().filter { pages.cutShort != null || it.id !in before }
            all + (channel to (loaded + kept).distinctBy { it.id }.filterNot { it.id in closed }.sortedBy { it.askedAt })
        }
        return !failed && auth.account?.userId == account.userId
    }

    fun onRequested(channel: String, event: EventSubEvent.UnbanRequested) {
        val request = UnbanRequest(event.requestId, event.userId, event.login, event.displayName, event.text, event.createdAt)
        _pending.update { all ->
            val earlier = all[channel].orEmpty()
            if (earlier.any { it.id == request.id }) all else all + (channel to earlier + request)
        }
    }

    fun onResolved(channel: String, requestId: String) {
        answered.update { (it + requestId).toList().takeLast(MAX_ANSWERED).toSet() }
        remove(channel, requestId)
    }

    /**
     * Approves or denies [request] with [answer] for the chatter. It leaves the list at once and
     * comes back if Twitch refuses; false then. Not if another mod was quicker: it is closed.
     * [asAccount] is the user id it was answered as; if another account is active by now, nothing
     * is sent.
     */
    suspend fun resolve(channel: String, request: UnbanRequest, approve: Boolean, answer: String?, asAccount: String?): Boolean {
        val account = auth.account?.takeIf { it.userId == asAccount } ?: return false
        val channelId = rooms.id(channel) ?: return false
        answering.update { it + request.id }
        remove(channel, request.id)
        return try {
            helix.resolveUnbanRequest(channelId, account.userId, request.id, approve, answer)
            onResolved(channel, request.id)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "Answering an unban request in ${AppLog.channel(channel)} failed: ${e.message}")
            if (request.id in answered.value) return true
            _pending.update { all ->
                if (!isStillFor(account.userId, channel)) return@update all
                val back = (all[channel].orEmpty() + request).distinctBy { it.id }.sortedBy { it.askedAt }
                all + (channel to back)
            }
            false
        } finally {
            answering.update { it - request.id }
        }
    }

    fun forget(channel: String) = _pending.update { it - channel }

    fun keepOnly(channels: Set<String>) =
        _pending.update { all -> if (all.keys.all { it in channels }) all else all.filterKeys { it in channels } }

    fun clear() {
        _pending.value = emptyMap()
    }

    /** False once another account took over or [channel] is no longer moderated, so a late answer changes nothing. */
    private fun isStillFor(userId: String, channel: String) =
        auth.account?.userId == userId && channel in rooms.moderated.value

    private fun remove(channel: String, requestId: String) = _pending.update { all ->
        val earlier = all[channel] ?: return@update all
        val rest = earlier.filterNot { it.id == requestId }
        if (rest.size == earlier.size) all else all + (channel to rest)
    }

    /** By user id. A failure only leaves the bans out. */
    private suspend fun bansOf(channelId: String, requests: List<HelixUnbanRequest>): Map<String, HelixBan> {
        if (requests.isEmpty()) return emptyMap()
        return try {
            helix.bans(channelId, requests.map { it.userId }.distinct()).associateBy { it.userId }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.d(TAG, "No bans for the unban requests: ${e.message}")
            emptyMap()
        }
    }

    private fun HelixUnbanRequest.toRequest(ban: HelixBan?) = UnbanRequest(
        id = id,
        userId = userId,
        login = userLogin,
        name = userName.ifEmpty { userLogin },
        text = text,
        askedAt = parseTime(createdAt) ?: System.currentTimeMillis(),
        bannedAt = parseTime(ban?.createdAt),
        banReason = ban?.reason?.ifBlank { null },
    )

    private fun parseTime(rfc3339: String?): Long? =
        rfc3339?.takeIf { it.isNotEmpty() }?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

    private companion object {
        const val TAG = "UnbanRequests"
        const val MAX_ANSWERED = 200
    }
}
