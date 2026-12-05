package me.lesh.chatter.chat

/**
 * Which account a mention or whisper row belongs to, and what happens to rows whose account is
 * gone. A whisper is private to one account, so every row carries the receiving account's user id
 * and leaves with it.
 *
 * Both functions return the list itself when nothing changes, so the stores can skip the write.
 */
object InboxOwners {
    /** [list] without the rows of the accounts in [gone]. */
    fun <T> forget(list: List<T>, gone: Collection<String>, owner: (T) -> String?): List<T> =
        if (list.none { owner(it) in gone }) list else list.filterNot { owner(it) in gone }

    /**
     * Settles the rows from before owners were stored. With exactly one account they become its
     * rows; with several nobody can tell and they are dropped. Without any they wait for a login.
     */
    fun <T> adoptOwnerless(
        list: List<T>,
        accounts: Collection<String>,
        owner: (T) -> String?,
        adopt: (T, String) -> T,
    ): List<T> {
        if (accounts.isEmpty() || list.all { owner(it) != null }) return list
        val only = accounts.singleOrNull()
        return list.mapNotNull { row -> if (owner(row) != null) row else only?.let { adopt(row, it) } }
    }
}
