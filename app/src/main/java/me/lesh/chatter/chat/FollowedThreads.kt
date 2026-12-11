package me.lesh.chatter.chat

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Conversations the user follows, so a reply in one counts as a mention even when it does not
 * answer the user. Twitch threads are short: one without a new reply for [QUIET_MS] is let go.
 * Kept in memory only; a thread rarely outlives the app.
 *
 * They belong to the active [account], a user id: once another one is active, the previous one's
 * threads and unfollows are dropped, and what still arrives for it changes nothing. Each call
 * names the account it acts for, by default the active one; the chat passes the one a message
 * was read for, which may be gone by the time it gets here. Synchronized: the chat's worker and
 * the screen both call in.
 */
class FollowedThreads(
    private val account: () -> String? = { null },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _followed = MutableStateFlow<Map<String, Long>>(emptyMap())

    /** Thread id to the time of its newest reply, in ms. May still hold one gone quiet. */
    val followed: StateFlow<Map<String, Long>> = _followed

    /** Threads the user unfollowed; writing in them again does not follow them. */
    private val unfollowed = HashSet<String>()

    /** The account [followed] and [unfollowed] belong to. */
    private var owner: String? = null

    @Synchronized
    fun isFollowing(threadId: String, by: String? = account()): Boolean =
        isActive(by) && _followed.value[threadId]?.let { now() - it < QUIET_MS } == true

    /** [by] wrote in [threadId], or somebody answered them there. */
    @Synchronized
    fun wroteIn(threadId: String, by: String? = account()) {
        if (isActive(by) && threadId !in unfollowed) keep(threadId)
    }

    @Synchronized
    fun follow(threadId: String, by: String? = account()) {
        if (!isActive(by)) return
        unfollowed.remove(threadId)
        keep(threadId)
    }

    @Synchronized
    fun unfollow(threadId: String, by: String? = account()) {
        if (!isActive(by)) return
        unfollowed.add(threadId)
        _followed.update { it - threadId }
    }

    /**
     * A reply in [threadId] arrived, read for [by]. True if [by] follows the thread; the reply
     * keeps it so.
     */
    @Synchronized
    fun replied(threadId: String, by: String? = account()): Boolean {
        if (!isFollowing(threadId, by)) return false
        keep(threadId)
        return true
    }

    @Synchronized
    fun clear() {
        _followed.value = emptyMap()
        unfollowed.clear()
    }

    /** Drops the previous account's threads if another one is active now. */
    @Synchronized
    fun forgetOtherAccount() {
        val active = account()
        if (active == owner) return
        owner = active
        clear()
    }

    /** Whether [by] is the active account, after the threads went over to that one. */
    private fun isActive(by: String?): Boolean {
        forgetOtherAccount()
        return by == owner
    }

    private fun keep(threadId: String) {
        val at = now()
        _followed.update { threads -> threads.filterValues { at - it < QUIET_MS } + (threadId to at) }
    }

    companion object {
        const val QUIET_MS = 3 * 60 * 60 * 1000L
    }
}
