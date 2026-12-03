package me.lesh.chatter.emotes

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.net.SevenTvPresenceApi
import me.lesh.chatter.util.runCatchingCancellable

/**
 * Tells 7TV in which channel the user writes. 7TV then sends their badge and paint to everyone who
 * has the channel open, which is the only way other chatters get to see them. Chatterino and the 7TV
 * extension do the same.
 *
 * Someone who wears neither is only looked up, and 7TV's answer counts for an hour.
 */
class SevenTvPresence(
    private val api: SevenTvPresenceApi,
    private val scope: CoroutineScope,
    /** The user's choice as stored on the phone. */
    private val allowed: suspend () -> Boolean,
    /** Injected for tests. */
    private val now: () -> Long = System::currentTimeMillis,
) {
    private data class Place(val twitchUserId: String, val channelId: String)

    /** [sevenTvId] is null for someone who wears nothing. */
    private class Answer(val sevenTvId: String?, val until: Long)

    /** One message at a time, so two close together ask and tell 7TV once. Guards the maps. */
    private val turn = Mutex()
    private val lastTold = HashMap<Place, Long>()
    private val answers = HashMap<String, Answer>()

    /** The user [twitchUserId] wrote in [channelId]. */
    fun wrote(twitchUserId: String, channelId: String) {
        scope.launch {
            runCatchingCancellable { turn.withLock { tell(Place(twitchUserId, channelId)) } }
                .onFailure { AppLog.w(TAG, "Could not tell 7TV about writing in a channel: ${it.message}") }
        }
    }

    private suspend fun tell(place: Place) {
        lastTold.values.removeIf { now() - it >= TELL_EVERY_MS }
        if (place in lastTold || !allowed()) return
        val sevenTvId = wearerId(place.twitchUserId) ?: return
        // Asking took a moment, in which it may have been switched off.
        if (!allowed()) return
        lastTold[place] = now()
        api.tellPresence(sevenTvId, place.channelId)
        AppLog.d(TAG, "Told 7TV about writing in a channel")
    }

    private suspend fun wearerId(twitchUserId: String): String? {
        answers[twitchUserId]?.takeIf { now() < it.until }?.let { return it.sevenTvId }
        // Stands if 7TV cannot be reached, so not every message asks again.
        answers[twitchUserId] = Answer(null, now() + RETRY_AFTER_MS)
        return api.wearerId(twitchUserId).also { answers[twitchUserId] = Answer(it, now() + KEEP_ANSWER_MS) }
    }

    private companion object {
        const val TAG = "SevenTvPresence"

        /** Per channel, as in Chatterino. */
        const val TELL_EVERY_MS = 60_000L

        const val KEEP_ANSWER_MS = 60 * 60_000L
        const val RETRY_AFTER_MS = 60_000L
    }
}
