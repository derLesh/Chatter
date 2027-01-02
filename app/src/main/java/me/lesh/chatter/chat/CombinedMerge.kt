package me.lesh.chatter.chat

/**
 * The newest [limit] messages of a combined chat, oldest first: [buffers], one per channel, merged
 * by time. Each buffer keeps its own order even where its times are out of order; merging only
 * picks which one comes next, ties go to the first.
 *
 * Deleted messages count only in the channels [showingDeleted]. A Shared Chat message arrives in
 * every channel of the session under different ids; only the shared id links them. It is shown once,
 * as the copy from the channel it was written in if that channel is part of the combined chat.
 *
 * Messages AutoMod holds stay on top of the list, as [nextToTrim] leaves them in a channel.
 *
 * It merges from the newest message back, so it can stop once the list is full.
 */
internal fun newestMerged(buffers: List<List<ChatItem>>, showingDeleted: List<String>, limit: Int): List<ChatItem> {
    fun isShown(item: ChatItem) = !item.deleted || item.channel in showingDeleted

    // An original can be anywhere in its buffer, so this looks through all of them, but only once a
    // copy turns up.
    val writtenHere by lazy(LazyThreadSafetyMode.NONE) {
        buffers.flatMapTo(HashSet()) { buffer ->
            buffer.mapNotNull { item -> item.sharedId.takeIf { item.sourceRoomId == null && isShown(item) } }
        }
    }
    val newestFirst = ArrayList<ChatItem>()
    val seen = HashSet<String>()
    val merge = BackwardMerge(buffers)
    var holdsLeft = buffers.sumOf { buffer -> buffer.count { it.awaitsDecision && isShown(it) } }
    while (newestFirst.size < limit) {
        val item = merge.next() ?: break
        if (!isShown(item)) continue
        val full = newestFirst.size + minOf(holdsLeft, MAX_HOLDS_KEPT) >= limit
        if (item.awaitsDecision) holdsLeft-- else if (full) continue
        val shared = item.sharedId
        if (shared != null && item.sourceRoomId != null && shared in writtenHere) continue
        if (seen.add(shared ?: item.id)) newestFirst += item
    }
    return newestFirst.asReversed()
}

/**
 * Hands out a merge by time from its end. Merging from the start, a message older than the one
 * before it in its buffer follows that one at once, so its turn comes at the latest time up to it.
 * By these turns every buffer is sorted, which is what makes the way back give the same order.
 */
private class BackwardMerge(private val buffers: List<List<ChatItem>>) {
    /** The turn of each message, for the buffers whose own times are out of order. */
    private val turns = buffers.map(::turnsIfOutOfOrder)
    private val at = IntArray(buffers.size) { buffers[it].lastIndex }
    private val turnAt = LongArray(buffers.size) { turn(it) }

    fun next(): ChatItem? {
        var latest = -1
        for (i in at.indices) {
            if (at[i] < 0) continue
            // The first buffer wins ties from the start, so from the end it is the last.
            if (latest < 0 || turnAt[i] >= turnAt[latest]) latest = i
        }
        if (latest < 0) return null
        val item = buffers[latest][at[latest]--]
        turnAt[latest] = turn(latest)
        return item
    }

    private fun turn(buffer: Int): Long {
        val index = at[buffer]
        if (index < 0) return Long.MIN_VALUE
        return turns[buffer]?.get(index) ?: buffers[buffer][index].timestamp
    }

    private fun turnsIfOutOfOrder(buffer: List<ChatItem>): LongArray? {
        if ((1..buffer.lastIndex).none { buffer[it].timestamp < buffer[it - 1].timestamp }) return null
        var latest = Long.MIN_VALUE
        return LongArray(buffer.size) { index ->
            latest = maxOf(latest, buffer[index].timestamp)
            latest
        }
    }
}
