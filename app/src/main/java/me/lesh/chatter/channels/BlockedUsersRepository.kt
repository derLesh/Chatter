package me.lesh.chatter.channels

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.net.HelixBlockedUser
import me.lesh.chatter.net.HttpException
import me.lesh.chatter.util.runCatchingCancellable

/**
 * Whom the account [owner] blocks. [owner] is null until the list kept of an account was read, which
 * [BlockedUsersRepository.load] ends within a time limit, also without a file.
 */
data class BlockList(val owner: String? = null, val users: List<HelixBlockedUser> = emptyList()) {
    /** In lowercase, for filtering messages. */
    val logins: Set<String> by lazy { users.mapTo(HashSet()) { it.userLogin.lowercase() } }
}

/** Whether an empty block list means that nobody is blocked. */
enum class BlockListState {
    Loading,

    /** Twitch did not send it, for now or because the login lacks the permission, and none is kept. */
    Missing,

    /** The one Twitch sent or the one kept from the last time. Also for a guest, who has none. */
    Known,
}

/**
 * The user's block list on Twitch, so blocking here and on twitch.tv is the same thing. Loaded
 * after login and updated as the user blocks and unblocks. Until Twitch has sent it, the one kept
 * from the last time counts.
 */
class BlockedUsersRepository(
    private val helix: HelixApi,
    private val scope: CoroutineScope,
    /** Null where nothing is kept between starts. */
    private val files: BlockListFiles? = null,
    /** False once an account is on its way off the phone: a late write would bring its file back. */
    private val mayKeep: (userId: String) -> Boolean = { true },
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private class Change(val user: HelixBlockedUser, val blocked: Boolean) {
        fun on(list: List<HelixBlockedUser>): List<HelixBlockedUser> =
            if (blocked) (list + user).distinctBy { it.userId }.sortedBy { it.userLogin }
            else list.filterNot { it.userId == user.userId }
    }

    private val _list = MutableStateFlow(BlockList())
    val list: StateFlow<BlockList> = _list

    private val _state = MutableStateFlow(BlockListState.Known)
    val state: StateFlow<BlockListState> = _state

    val blocked: StateFlow<List<HelixBlockedUser>> =
        _list.map { it.users }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** See [BlockList.logins]. */
    val logins: StateFlow<Set<String>> =
        _list.map { it.logins }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    /**
     * The account being loaded. An answer that arrives after an account switch is for the previous
     * account and must not replace the new one's list.
     */
    @Volatile private var owner: String? = null

    /**
     * What the user changed since the load began, by user id. Twitch sends the list in pages, and
     * one sent before the change would undo it here.
     */
    private val changes = LinkedHashMap<String, Change>()

    /** What the file of the account read or written last has in it. Guarded by [files]. */
    private var onDisk: BlockList? = null

    /**
     * Loads the list of [userId]: the kept one first, then Twitch's. Without it blocked users are
     * shown, so a failure is tried again with growing waits, until it worked, another account took
     * over or the caller is cancelled. Not for a login without the permission: asking again changes
     * nothing there.
     */
    suspend fun load(userId: String) {
        begin(userId)
        val kept = readKept(userId).orEmpty()
        // No list is kept of an account that blocked nobody.
        show(userId, kept, if (kept.isEmpty()) BlockListState.Loading else BlockListState.Known)
        var wait = RETRY_FIRST_MS
        while (owner == userId) {
            val failure = runCatchingCancellable { helix.blockedUsers(userId) }
                .onSuccess { users ->
                    show(userId, users.sortedBy { it.userLogin }, BlockListState.Known)
                    keep(userId)
                }
                .exceptionOrNull() ?: return
            AppLog.w(TAG, "Block list failed: ${failure.message}")
            if (failure is HttpException && failure.missesScope) {
                // Nothing would ever correct the kept list.
                show(userId, emptyList(), BlockListState.Missing)
                keep(userId)
                return
            }
            notLoaded(userId)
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
        if (record(Change(user, blocked), asOwner) && asOwner != null) keep(asOwner)
    }

    fun isBlocked(login: String): Boolean = login.lowercase() in logins.value

    @Synchronized
    fun clear() {
        owner = null
        changes.clear()
        _list.value = BlockList()
        _state.value = BlockListState.Known
    }

    /** Deletes the lists kept of [userIds]. */
    suspend fun forget(userIds: Set<String>) {
        val files = files ?: return
        withContext(io) {
            synchronized(files) {
                userIds.forEach(files::delete)
                if (onDisk?.owner in userIds) onDisk = null
            }
        }
    }

    @Synchronized
    private fun begin(userId: String) {
        owner = userId
        _state.value = BlockListState.Loading
        changes.clear()
    }

    @Synchronized
    private fun show(userId: String, users: List<HelixBlockedUser>, state: BlockListState) {
        if (owner != userId) return
        _list.value = BlockList(userId, changes.values.fold(users) { list, change -> change.on(list) })
        _state.value = state
    }

    @Synchronized
    private fun notLoaded(userId: String) {
        if (owner == userId && _state.value == BlockListState.Loading) _state.value = BlockListState.Missing
    }

    /** False when another account took over since the user asked for [change]. */
    @Synchronized
    private fun record(change: Change, asOwner: String?): Boolean {
        if (owner != asOwner) return false
        changes[change.user.userId] = change
        val shown = _list.value
        // Until the kept list is read, [show] adds the change.
        if (shown.owner == owner) _list.value = shown.copy(users = change.on(shown.users))
        return true
    }

    /**
     * Takes milliseconds. The chat waits for it, so a read that hangs is given up on. It cannot be
     * cancelled, only left behind, which is why it runs in [scope] and without the lock.
     */
    private suspend fun readKept(userId: String): List<HelixBlockedUser>? {
        val files = files ?: return null
        val read = scope.async(io) { files.read(userId).orEmpty() }
        val kept = withTimeoutOrNull(READ_LIMIT_MS) { read.await() }
        if (kept == null) AppLog.w(TAG, "The kept block list could not be read in time")
        else if (kept.isNotEmpty()) synchronized(files) { onDisk = BlockList(userId, kept) }
        return kept
    }

    /** Writes the list as it is by then, so of two writes the later one always has the newer list. */
    private suspend fun keep(userId: String) {
        val files = files ?: return
        withContext(io) {
            synchronized(files) {
                val current = _list.value
                if (current.owner != userId || current == onDisk || !mayKeep(userId)) return@withContext
                if (files.write(userId, current.users)) onDisk = current
            }
        }
    }

    private companion object {
        const val TAG = "BlockedUsers"
        const val RETRY_FIRST_MS = 5_000L
        const val RETRY_MAX_MS = 5 * 60_000L
        const val READ_LIMIT_MS = 2_000L
    }
}
