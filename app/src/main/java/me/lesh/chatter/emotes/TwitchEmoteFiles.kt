package me.lesh.chatter.emotes

import me.lesh.chatter.storage.GzipText
import me.lesh.chatter.storage.KeptLists
import java.io.File

/** The Twitch emotes an account may use as last loaded, and when Twitch listed them, epoch ms. */
internal class KeptTwitchEmotes(
    val emotes: List<Emote>,
    /** Channels the account has sub emotes of, by id. */
    val subscribed: Set<String>,
    /** The channels the emotes belong to, as far as their names were loaded. */
    val owners: List<EmoteOwner>,
    val loadedAt: Long,
)

/**
 * The Twitch emotes of each account on the phone, so the picker and the account's own messages have
 * them at the start. Twitch lists them in pages of a few dozen, which made twenty requests and more
 * on every start, right when the channels load.
 *
 * One gzip file per Twitch user id: 2,000 emotes take about 40 kB, mostly their ids. At most [MAX_ACCOUNTS] files;
 * an account taken off the phone takes its file along.
 */
class TwitchEmoteFiles(private val folder: File) : KeptLists {
    /** The emotes that come with a follow instead, per channel; counted and cleared with these. */
    val followers = FollowerEmoteFiles(folder.resolve("follower"))

    internal fun read(userId: String): KeptTwitchEmotes? {
        val file = file(userId) ?: return null
        return decode(GzipText.read(file) ?: return null)
    }

    internal fun write(userId: String, kept: KeptTwitchEmotes) {
        val file = file(userId) ?: return
        if (GzipText.write(file, encode(kept))) GzipText.trim(folder, SUFFIX, MAX_ACCOUNTS)
    }

    fun delete(userId: String) {
        file(userId)?.delete()
    }

    override fun size(): Long = followers.size() + (folder.listFiles { f -> f.isFile }?.sumOf { it.length() } ?: 0L)

    override fun clear() {
        folder.deleteRecursively()
    }

    private fun file(userId: String): File? = if (USER_ID.matches(userId)) File(folder, "$userId$SUFFIX") else null

    companion object {
        const val MAX_ACCOUNTS = 8

        /** Goes up when the format changes; a file in another format is ignored. */
        private const val FORMAT = "1"

        private const val SUFFIX = ".tsv.gz"
        private val USER_ID = Regex("[0-9]{1,20}")

        /** Twitch's emote ids, numbers or "emotesv2_" and hex; they go into the picture's address. */
        internal val EMOTE_ID = Regex("[0-9A-Za-z_-]{1,80}")

        /** Where Twitch keeps profile pictures; only the rest of the address is kept. */
        private const val AVATAR_PREFIX = "https://static-cdn.jtvnw.net/jtv_user_pictures/"

        private const val OWNER = "o"
        private const val SUBSCRIBED = "s"
        private const val EMOTE = "e"

        /**
         * The format, then when Twitch listed them, then one entry per line, tab-separated, marked by
         * its first field: a channel ("o", id, name, picture), a subscription ("s", channel id) or an
         * emote ("e", name, id, channel id). The picture is its path alone where it is on Twitch's
         * CDN; an emote's picture follows from its id.
         */
        internal fun encode(kept: KeptTwitchEmotes): String = buildString {
            append(FORMAT).append('\n').append(kept.loadedAt).append('\n')
            fun line(vararg fields: String) {
                fields.asList().joinTo(this, "\t") { it.replace('\t', ' ').replace('\n', ' ') }
                append('\n')
            }
            kept.owners.forEach { line(OWNER, it.id, it.name, it.avatarUrl?.removePrefix(AVATAR_PREFIX).orEmpty()) }
            kept.subscribed.forEach { line(SUBSCRIBED, it) }
            kept.emotes.forEach { line(EMOTE, it.name, it.id, it.ownerId.orEmpty()) }
        }

        internal fun decode(text: String): KeptTwitchEmotes? {
            val lines = text.lineSequence().iterator()
            if (!lines.hasNext() || lines.next() != FORMAT) return null
            val loadedAt = (if (lines.hasNext()) lines.next() else null)?.toLongOrNull() ?: return null
            val emotes = ArrayList<Emote>()
            val subscribed = HashSet<String>()
            val owners = ArrayList<EmoteOwner>()
            for (line in lines) {
                val f = line.split('\t')
                when {
                    f[0] == OWNER && f.size == 4 -> owners += EmoteOwner(f[1], f[2], avatar(f[3]))
                    f[0] == SUBSCRIBED && f.size == 2 -> subscribed += f[1]
                    f[0] == EMOTE && f.size == 4 && f[1].isNotEmpty() && EMOTE_ID.matches(f[2]) -> {
                        val owner = f[3].ifEmpty { null }
                        emotes += Emote(f[1], f[2], twitchEmoteUrl(f[2]), EmoteProvider.Twitch, isChannel = owner != null, ownerId = owner)
                    }
                }
            }
            return KeptTwitchEmotes(emotes, subscribed, owners, loadedAt)
        }

        private fun avatar(kept: String): String? = when {
            kept.isEmpty() -> null
            "://" in kept -> kept
            else -> "$AVATAR_PREFIX$kept"
        }
    }
}
