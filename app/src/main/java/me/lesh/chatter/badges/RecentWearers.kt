package me.lesh.chatter.badges

import kotlinx.serialization.Serializable

/** Someone's 7TV cosmetic and when 7TV last said they wear it, in epoch milliseconds. */
@Serializable
data class WornCosmetic(val userId: String, val cosmeticId: String, val toldAt: Long)

/**
 * Which 7TV cosmetic each Twitch user id wears, for the [max] users seen most recently. 7TV sends
 * this for everyone in the joined channels, so over a night in busy chats an unbounded map would
 * only grow; a lookup counts as seen, so whoever is chatting stays in.
 */
internal class RecentWearers(private val max: Int) {
    private val wearers = object : LinkedHashMap<String, WornCosmetic>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, WornCosmetic>?) = size > max
    }

    operator fun get(userId: String): WornCosmetic? = synchronized(wearers) { wearers[userId] }

    fun put(worn: WornCosmetic) {
        synchronized(wearers) { wearers[worn.userId] = worn }
    }

    /** Takes [userId] off only if they still wear [cosmeticId]; a newer one stays. */
    fun remove(userId: String, cosmeticId: String) {
        synchronized(wearers) { if (wearers[userId]?.cosmeticId == cosmeticId) wearers.remove(userId) }
    }

    /** The [count] users seen most recently, the latest last. */
    fun latest(count: Int): List<WornCosmetic> = synchronized(wearers) { wearers.values.toList() }.takeLast(count)

    /** Drops whom 7TV last told about at [time] or before; false if there was nobody. */
    fun dropToldUntil(time: Long): Boolean = synchronized(wearers) { wearers.values.removeIf { it.toldAt <= time } }

    fun clear() = synchronized(wearers) { wearers.clear() }

    fun cosmeticIds(): Set<String> = synchronized(wearers) { wearers.values.mapTo(HashSet()) { it.cosmeticId } }

    val size: Int get() = synchronized(wearers) { wearers.size }
}
