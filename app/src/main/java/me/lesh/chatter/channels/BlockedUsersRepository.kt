package me.lesh.chatter.channels

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.net.HelixBlockedUser
import me.lesh.chatter.net.HttpException
import me.lesh.chatter.util.runCatchingCancellable

/**
 * The user's block list on Twitch, so blocking here and on twitch.tv is the same thing. Loaded
 * after login and updated as the user blocks and unblocks.
 */
class BlockedUsersRepository(private val helix: HelixApi, scope: CoroutineScope) {
    private val _blocked = MutableStateFlow<List<HelixBlockedUser>>(emptyList())
    val blocked: StateFlow<List<HelixBlockedUser>> = _blocked

    /** The logins in lowercase, for filtering messages. */
    val logins: StateFlow<Set<String>> = _blocked
        .map { list -> list.mapTo(HashSet()) { it.userLogin.lowercase() } }
        .stateIn(scope, SharingStarted.Eagerly, emptySet())

    /**
     * The user id [blocked] belongs to. An answer that arrives after an account switch is for the
     * previous account and must not replace the new one's list.
     */
    @Volatile private var owner: String? = null

    /**
     * Loads the list of [userId]. Without it blocked users are shown, so a failure is tried again
     * with growing waits, until it worked, another account took over or the caller is cancelled. Not
     * for a login without the permission: asking again changes nothing there.
     */
    suspend fun load(userId: String) {
        owner = userId
        var wait = RETRY_FIRST_MS
        while (owner == userId) {
            val failure = runCatchingCancellable { helix.blockedUsers(userId) }
                .onSuccess { list -> if (owner == userId) _blocked.value = list.sortedBy { it.userLogin } }
                .exceptionOrNull() ?: return
            AppLog.w(TAG, "Block list failed: ${failure.message}")
            if (failure is HttpException && failure.missesScope) return
            delay(wait)
            wait = (wait * 2).coerceAtMost(RETRY_MAX_MS)
        }
    }

    /** Blocks or unblocks on Twitch; the local list follows once Twitch confirmed. */
    suspend fun setBlocked(user: HelixBlockedUser, blocked: Boolean, api: HelixApi = helix): Boolean =
        runCatchingCancellable { change(user, blocked, api) }
            .onFailure { AppLog.w(TAG, "Blocking ${AppLog.user(user.userLogin)} failed: ${it.message}") }
            .isSuccess

    /**
     * Like [setBlocked], but throws what Twitch answered instead. [api] asks Twitch, e.g. one that
     * only works while the account that typed `/block` is logged in.
     */
    suspend fun change(user: HelixBlockedUser, blocked: Boolean, api: HelixApi = helix) {
        val asOwner = owner
        api.setBlocked(user.userId, blocked)
        if (owner != asOwner) return
        _blocked.update { list ->
            if (blocked) (list + user).distinctBy { it.userId }.sortedBy { it.userLogin }
            else list.filterNot { it.userId == user.userId }
        }
    }

    fun isBlocked(login: String): Boolean = login.lowercase() in logins.value

    fun clear() {
        owner = null
        _blocked.value = emptyList()
    }

    private companion object {
        const val TAG = "BlockedUsers"
        const val RETRY_FIRST_MS = 5_000L
        const val RETRY_MAX_MS = 5 * 60_000L
    }
}
