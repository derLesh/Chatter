package me.lesh.chatter.channels

import me.lesh.chatter.net.HelixBlockedUser
import me.lesh.chatter.storage.GzipText
import java.io.File

/**
 * The block list of each account on the phone, so blocked people stay hidden while Twitch sends it
 * again: 100 users per request, one request after the other.
 *
 * One gzip file per Twitch user id: 300 users take about 5 kB, 5,000 about 80 kB. Not in the cache
 * folder, as clearing the cache must not bring blocked people back.
 *
 * A read never sees half a file; [BlockedUsersRepository] has one change at a time made to it.
 */
class BlockListFiles(private val folder: File) {
    /** Null without a file, and for one that cannot be read. */
    fun read(userId: String): List<HelixBlockedUser>? = file(userId)?.let(GzipText::read)?.let(::decode)

    /** Whether the file now has [users]. */
    fun write(userId: String, users: List<HelixBlockedUser>): Boolean {
        val file = file(userId) ?: return false
        if (users.isEmpty()) return file.delete() || !file.exists()
        return GzipText.write(file, encode(users))
    }

    fun delete(userId: String) {
        file(userId)?.delete()
    }

    private fun file(userId: String): File? = if (USER_ID.matches(userId)) File(folder, "$userId.tsv.gz") else null

    internal companion object {
        /** Goes up when the format changes; a file in another format is ignored. */
        private const val FORMAT = "1"
        private val USER_ID = Regex("[0-9]{1,20}")

        /** The format, then one user per line: id, login and display name, tab-separated. */
        fun encode(users: List<HelixBlockedUser>): String = buildString {
            append(FORMAT).append('\n')
            users.forEach { user ->
                listOf(user.userId, user.userLogin, user.displayName)
                    .joinTo(this, "\t") { it.replace('\t', ' ').replace('\n', ' ') }
                append('\n')
            }
        }

        /** Null if any line is broken: half a list would pass for the whole one. */
        fun decode(text: String): List<HelixBlockedUser>? {
            val lines = text.removeSuffix("\n").split('\n')
            if (lines.first() != FORMAT) return null
            return lines.drop(1).map { line ->
                val fields = line.split('\t')
                if (fields.size != 3 || fields[0].isEmpty()) return null
                HelixBlockedUser(fields[0], fields[1], fields[2])
            }
        }
    }
}
