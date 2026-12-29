package me.lesh.chatter.ui.channels

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import me.lesh.chatter.auth.AuthState
import me.lesh.chatter.auth.TwitchScopes
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.net.FollowsApi
import me.lesh.chatter.net.HelixChannelSearch
import me.lesh.chatter.net.HelixFollowedChannel
import me.lesh.chatter.net.HelixStream
import me.lesh.chatter.util.runCatchingCancellable

internal data class ChannelOffer(val channel: HelixChannelSearch, val category: String = "")

/**
 * The followed channels the chat window offers to add while no channel is open, and which of them
 * are ticked. It outlives that window, so a look at the settings neither unticks them nor asks again.
 */
internal class FollowedChannelOffers(
    private val auth: StateFlow<AuthState>,
    /** The channels in the list; null until it is read. */
    private val openChannels: StateFlow<List<String>?>,
    private val apiFor: (userId: String) -> FollowsApi,
    private val removedPages: () -> Set<String>,
    /** Milliseconds; not the phone's own clock, which can be set back. */
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    private val _offers = MutableStateFlow(if (followsReadableBy(auth.value) == null) emptyList<ChannelOffer>() else null)

    /** Null while Twitch is asked; empty when there is nothing to offer. */
    val offers: StateFlow<List<ChannelOffer>?> = _offers

    private val _selectedLogins = MutableStateFlow(emptySet<String>())
    val selectedLogins: StateFlow<Set<String>> = _selectedLogins

    private var askedFor: String? = null
    private var askedWithout = emptySet<String>()

    /** By [clock]; null until Twitch answered. */
    private var answeredAt: Long? = null

    fun toggle(login: String) = _selectedLogins.update { if (login in it) it - login else it + login }

    fun selectedChannels(): List<HelixChannelSearch> =
        _offers.value.orEmpty().map { it.channel }.filter { it.login in _selectedLogins.value }

    /** Looks for channels to offer; to be run while the empty window is on screen, and only then. */
    suspend fun keepOffering() {
        combine(auth.map(::followsReadableBy).distinctUntilChanged(), openChannels, ::Pair).collectLatest { (userId, open) ->
            if (open?.isEmpty() == true) offerTo(userId)
        }
    }

    private suspend fun offerTo(userId: String?) {
        val leftOut = removedPages()
        val fresh = answeredAt?.let { clock() - it < FRESH_MILLIS } == true
        if (userId == askedFor && leftOut == askedWithout && fresh) return
        askedFor = userId
        askedWithout = leftOut
        answeredAt = null
        // Taken away before asking, so no other channel takes a row's place under a finger.
        _offers.value = if (userId == null) emptyList() else null
        _selectedLogins.value = emptySet()
        if (userId == null) return
        val found = runCatchingCancellable { apiFor(userId).lookFor(userId, leftOut) }
            .onFailure { AppLog.w(TAG, "Followed channels: ${it.message}") }
            .getOrNull()
        if (found != null) answeredAt = clock()
        _offers.value = found.orEmpty()
    }

    private suspend fun FollowsApi.lookFor(userId: String, leftOut: Set<String>): List<ChannelOffer> {
        // More than needed, as just removed ones drop out again.
        val count = (MAX_OFFERS + leftOut.size).coerceAtMost(MAX_PER_REQUEST)
        val live = mostWatchedFollowed(userId, count)
        val liveOffers = channelsToOffer(live, emptyList(), leftOut)
        val recent = if (liveOffers.size == MAX_OFFERS) emptyList() else {
            runCatchingCancellable { lastFollowed(userId, count) }
                .getOrElse { if (liveOffers.isEmpty()) throw it else emptyList() }
        }
        val offers = channelsToOffer(live, recent, leftOut)
        if (offers.isEmpty()) return offers
        val pictures = runCatchingCancellable { usersById(offers.map { it.channel.id }) }
            .getOrDefault(emptyList()).associate { it.id to it.profileImageUrl }
        return offers.map { it.copy(channel = it.channel.copy(thumbnailUrl = pictures[it.channel.id].orEmpty())) }
    }

    companion object {
        const val MAX_OFFERS = 3
        private const val MAX_PER_REQUEST = 100
        private const val FRESH_MILLIS = 5 * 60_000L
        private const val TAG = "ChannelOffers"

        /** The user whose follows Twitch would list; null for a guest and a login without that permission. */
        private fun followsReadableBy(state: AuthState): String? =
            (state as? AuthState.LoggedIn)?.account?.takeIf { TwitchScopes.allows(it.scopes, "user:read:follows") }?.userId
    }
}

/**
 * The first [live] channels, the most watched first as Twitch sends them, filled up with the ones
 * followed last. Without pictures, which neither list has.
 */
internal fun channelsToOffer(live: List<HelixStream>, recent: List<HelixFollowedChannel>, leftOut: Set<String>): List<ChannelOffer> {
    val liveOffers = live.map { stream ->
        ChannelOffer(
            HelixChannelSearch(stream.userId, stream.userLogin, stream.userName.ifEmpty { stream.userLogin }, isLive = true),
            stream.gameName,
        )
    }
    val recentOffers = recent.map { ChannelOffer(HelixChannelSearch(it.id, it.login, it.displayName.ifEmpty { it.login })) }
    return (liveOffers + recentOffers)
        .filter { it.channel.login !in leftOut }
        .distinctBy { it.channel.login }
        .take(FollowedChannelOffers.MAX_OFFERS)
}
