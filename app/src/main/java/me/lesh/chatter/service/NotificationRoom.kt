package me.lesh.chatter.service

/**
 * Which notifications go so the next one gets through: Android drops an app's 51st without a word.
 * Live streams give way first, as many go live in a night. A mention or whisper removed here is
 * still in the inbox.
 */
internal object NotificationRoom {
    enum class Kind { Live, Conversation, Other }

    data class Shown(val id: Int, val tag: String?, val kind: Kind, val postedAt: Long)

    /** What to remove from [shown] before posting one of [kind] as [id] and [tag], which may be up already. */
    fun toRemove(shown: List<Shown>, kind: Kind, id: Int, tag: String?): List<Shown> {
        val others = shown.filterNot { it.id == id && it.tag == tag }.sortedByDescending { it.postedAt }
        val live = others.filter { it.kind == Kind.Live }
        val liveRoom = if (kind == Kind.Live) MAX_LIVE - 1 else MAX_LIVE
        val keptLive = live.take(liveRoom)
        val surplusLive = live.drop(liveRoom)
        val tooMany = others.size - surplusLive.size - (MAX_SHOWN - 1)
        // A stream going live is no reason to take away a mention.
        val conversations = if (kind == Kind.Live) emptyList() else others.filter { it.kind == Kind.Conversation }
        val oldestFirst = keptLive.asReversed() + conversations.asReversed()
        return surplusLive + oldestFirst.take(tooMany.coerceAtLeast(0))
    }

    const val MAX_LIVE = 20

    /**
     * Android's limit is 50. The rest is for its own group summaries, which count too, and for
     * removals it has not carried out yet when the next notification comes.
     */
    const val MAX_SHOWN = 40
}
