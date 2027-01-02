package me.lesh.chatter.chat

/**
 * Part of a gift of subs to a whole channel. Twitch sends one line saying who gifts how many, then one
 * for each person who got a sub, all with the same [id]. A gift to one chosen person has no id.
 */
data class CommunityGift(
    val id: String,
    /** The login of the person who got this sub; null for the line about the whole gift. */
    val recipient: String?,
)

/**
 * Remembers the gifts whose first line the chat got, so the line of each person can be left out. One
 * whose first line is missing, as after a reconnect, keeps them all. Used on the chat worker only.
 */
class CommunityGifts {
    /** Per channel, as Shared Chat brings the same gift to several, and not necessarily all of it. */
    private val announced = LinkedHashSet<Pair<String, String>>()

    /**
     * Whether [item] says no more than the line about the whole gift, for someone chatting as [login].
     * A gift to them does, and in their own channel they may want to thank everyone by name.
     */
    fun isCovered(item: ChatItem, login: String): Boolean {
        val gift = item.communityGift ?: return false
        val key = item.channel to gift.id
        if (gift.recipient == null) {
            announced += key
            if (announced.size > REMEMBERED) announced.remove(announced.first())
            return false
        }
        return key in announced && !gift.recipient.equals(login, ignoreCase = true) && !item.channel.equals(login, ignoreCase = true)
    }

    /** For a [channel] that was closed: opened again, its history may lack the first line. */
    fun forget(channel: String) {
        announced.removeAll { it.first == channel }
    }

    fun clear() = announced.clear()

    private companion object {
        /** The lines of a gift arrive within moments, so this only has to outlast the gifts of all channels at once. */
        const val REMEMBERED = 200
    }
}
