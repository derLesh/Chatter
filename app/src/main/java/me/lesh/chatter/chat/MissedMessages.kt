package me.lesh.chatter.chat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.net.RecentMessages

/**
 * Fetches what was said while the connection was down, and puts a line into the chat where some of
 * it is missing. Runs on [worker], except for the request itself.
 *
 * Every time in here is Twitch's, from the messages, so a phone clock that is off moves nothing.
 */
class MissedMessages(
    private val buffers: MessageBuffers,
    private val notices: ChatNotices,
    private val worker: CoroutineDispatcher,
    private val messageLimit: () -> Int,
    private val lastLive: (channel: String) -> Long,
    /** The newest [limit] messages the history service received after a time, or at all for null. */
    private val fetch: suspend (channel: String, limit: Int, after: Long?) -> RecentMessages,
    /** Adds history lines to a channel and returns what was not there yet. */
    private val merge: (channel: String, lines: List<String>) -> List<ChatItem>,
) {
    /**
     * @param since the newest message before the drop; null if the channel had none.
     * @param droppedAt the newest message of any channel before the drop. In a combined chat the
     * line of a quiet channel would otherwise stand where everything still arrived.
     */
    private class Gap(val since: Long?, val droppedAt: Long)

    private val gaps = HashMap<String, Gap>()

    /**
     * Remembers how far each channel got. Has to run before the first message after the reconnect,
     * which would already be past the gap. A gap not filled yet stays as it is.
     */
    fun connectionLost() {
        val newest = buffers.channels().associateWith { channel ->
            listOfNotNull(lastLive(channel).takeIf { it > 0 }, buffers.newestWritten(channel)).maxOrNull()
        }
        val droppedAt = newest.values.filterNotNull().maxOrNull() ?: 0L
        newest.forEach { (channel, since) -> gaps.getOrPut(channel) { Gap(since, droppedAt) } }
    }

    fun channels(): List<String> = gaps.keys.toList()

    fun hadMessages(channel: String): Boolean = gaps[channel]?.since != null

    /**
     * From when on messages of [channel] were missed, on the history service's clock. Null without a
     * gap, and for a channel that had no messages before it: that one is loaded like the first time.
     */
    fun missedFrom(channel: String): Long? = gaps[channel]?.since?.minus(OVERLAP_MS)

    fun forget(channel: String) {
        gaps.remove(channel)
    }

    fun clear() = gaps.clear()

    /** Fills the gap of [channel] and returns the messages that were missed. */
    suspend fun fill(channel: String): List<ChatItem> {
        val gap = withContext(worker) { gaps[channel] } ?: return emptyList()
        val limit = if (gap.since == null) FIRST_LOAD else minOf(MOST_PER_REQUEST, messageLimit())
        val answer = try {
            fetch(channel, limit, gap.since?.minus(OVERLAP_MS))
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            AppLog.w(TAG, "Missed messages for ${AppLog.channel(channel)} failed: ${e.message}")
            null
        }
        return withContext(worker) {
            // The channel was closed or the chat reset meanwhile.
            if (gaps[channel] !== gap) return@withContext emptyList()
            // Before the gap is closed: merging asks [missedFrom].
            val fresh = answer?.let { merge(channel, it.messages) }.orEmpty()
            gaps.remove(channel)
            if (gap.since != null) mark(channel, gap.since, gap.droppedAt, answer, limit)
            fresh
        }
    }

    private fun mark(channel: String, since: Long, droppedAt: Long, answer: RecentMessages?, limit: Int) {
        // The same for every try at one gap, so a second drop before anyone wrote adds no second
        // line, and filling it then takes the first one away.
        val id = "missing-$channel-$since"
        val oldest = answer?.takeIf { it.messages.size >= limit }?.messages?.mapNotNull(::sentAt)?.minOrNull()
        when {
            oldest != null && oldest > since -> {
                AppLog.i(TAG, "${AppLog.channel(channel)} has a gap left: $limit messages were not enough")
                buffers.remove(channel, id)
                addLine(channel, id, minOf(droppedAt, oldest - 1), notices.messagesMissing())
            }
            answer == null || answer.errorCode == RecentMessages.NOT_LISTENING ->
                addLine(channel, id, droppedAt, notices.messagesMaybeMissing())
            else -> buffers.remove(channel, id)
        }
    }

    private fun addLine(channel: String, id: String, at: Long, text: String) {
        // At the top of the chat it would say nothing: what is above has been trimmed as well.
        if (!buffers.hasWrittenBefore(channel, at)) return
        buffers.merge(
            channel,
            listOf(ChatItem(id = id, channel = channel, kind = MessageKind.Notice, timestamp = at, systemText = text, text = text)),
        )
    }

    private fun sentAt(line: String): Long? = SENT_AT.find(line)?.groupValues?.get(1)?.toLongOrNull()

    companion object {
        private const val TAG = "MissedMessages"

        /** How many messages the first load of a channel asks for. */
        const val FIRST_LOAD = 100

        /** The service keeps no more per channel. */
        private const val MOST_PER_REQUEST = 800

        /**
         * The service goes by when it received a message, on its own clock, which was seen half a
         * second behind Twitch's.
         */
        private const val OVERLAP_MS = 5_000L

        private val SENT_AT = Regex("[@;]tmi-sent-ts=(\\d+)")
    }
}
