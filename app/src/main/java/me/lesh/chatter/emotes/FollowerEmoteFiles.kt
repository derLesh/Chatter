package me.lesh.chatter.emotes

import me.lesh.chatter.storage.GzipText
import me.lesh.chatter.storage.KeptLists
import java.io.File

/** Whether an account follows a channel, and when Twitch said so, epoch ms. */
internal data class FollowStatus(val follows: Boolean, val askedAt: Long)

/** A channel's follower emotes, and what is known about who may use them. */
internal data class KeptFollowerEmotes(
    /** By name; empty for a channel without any. */
    val emotes: Map<String, Emote>,
    /** When Twitch listed [emotes], epoch ms. */
    val loadedAt: Long,
    /** By Twitch user id, for the accounts on the phone. */
    val follows: Map<String, FollowStatus>,
) {
    /** The broadcaster of [channelId] can always use their own. */
    fun usableBy(userId: String, channelId: String): Boolean =
        emotes.isNotEmpty() && (userId == channelId || follows[userId]?.follows == true)
}

/**
 * The follower emotes of each channel and which of the accounts on the phone follow it, as Twitch
 * last said. It has no way to ask for several channels at once, which made two requests per channel
 * on every start.
 *
 * One small gzip file per Twitch channel id, under 1 kB with ten emotes. At most [MAX_CHANNELS]; those
 * written longest ago go first.
 */
class FollowerEmoteFiles(private val folder: File) : KeptLists {
    internal fun read(channelId: String): KeptFollowerEmotes? {
        val file = file(channelId) ?: return null
        return decode(GzipText.read(file) ?: return null, channelId)
    }

    internal fun write(channelId: String, kept: KeptFollowerEmotes) {
        val file = file(channelId) ?: return
        if (GzipText.write(file, encode(kept))) GzipText.trim(folder, SUFFIX, MAX_CHANNELS)
    }

    fun delete(channelId: String) {
        file(channelId)?.delete()
    }

    /** Takes [userIds] out of every file. One that cannot be written without them goes as a whole. */
    fun forgetAccounts(userIds: Set<String>) {
        folder.listFiles { f -> f.name.endsWith(SUFFIX) }.orEmpty().forEach { file ->
            val kept = GzipText.read(file)?.let { decode(it, file.name.removeSuffix(SUFFIX)) }
            if (kept != null && kept.follows.keys.none { it in userIds }) return@forEach
            if (kept == null || !GzipText.write(file, encode(kept.copy(follows = kept.follows - userIds)))) file.delete()
        }
    }

    override fun size(): Long = folder.listFiles()?.sumOf { it.length() } ?: 0L

    override fun clear() {
        folder.deleteRecursively()
    }

    private fun file(channelId: String): File? =
        if (TWITCH_ID.matches(channelId)) File(folder, "$channelId$SUFFIX") else null

    companion object {
        const val MAX_CHANNELS = 100

        /** Accounts per channel; those Twitch was asked about longest ago go first. */
        const val MAX_ACCOUNTS = 8

        /** Goes up when the format changes; a file in another format is ignored. */
        private const val FORMAT = "1"

        private const val SUFFIX = ".tsv.gz"
        private val TWITCH_ID = Regex("[0-9]{1,20}")

        private const val FOLLOW = "f"
        private const val EMOTE = "e"
        private const val YES = "1"
        private const val NO = "0"

        /**
         * The format, then when Twitch listed the emotes, then one entry per line, tab-separated,
         * marked by its first field: an account ("f", user id, whether it follows, when Twitch said
         * so) or an emote ("e", name, id).
         */
        internal fun encode(kept: KeptFollowerEmotes): String = buildString {
            append(FORMAT).append('\n').append(kept.loadedAt).append('\n')
            kept.follows.entries.sortedByDescending { it.value.askedAt }.take(MAX_ACCOUNTS).forEach { (userId, status) ->
                append(FOLLOW).append('\t').append(userId).append('\t')
                append(if (status.follows) YES else NO).append('\t').append(status.askedAt).append('\n')
            }
            kept.emotes.values.forEach { append(EMOTE).append('\t').append(it.name).append('\t').append(it.id).append('\n') }
        }

        internal fun decode(text: String, channelId: String): KeptFollowerEmotes? {
            val lines = text.lineSequence().iterator()
            if (!lines.hasNext() || lines.next() != FORMAT) return null
            val loadedAt = (if (lines.hasNext()) lines.next() else null)?.toLongOrNull() ?: return null
            val emotes = LinkedHashMap<String, Emote>()
            val follows = HashMap<String, FollowStatus>()
            for (line in lines) {
                val f = line.split('\t')
                when {
                    f[0] == FOLLOW && f.size == 4 && f[2] in setOf(YES, NO) ->
                        f[3].toLongOrNull()?.let { follows[f[1]] = FollowStatus(f[2] == YES, it) }
                    f[0] == EMOTE && f.size == 3 && f[1].isNotEmpty() && TwitchEmoteFiles.EMOTE_ID.matches(f[2]) ->
                        emotes[f[1]] = followerEmote(f[1], f[2], channelId)
                }
            }
            return KeptFollowerEmotes(emotes, loadedAt, follows)
        }
    }
}

internal fun followerEmote(name: String, id: String, channelId: String) =
    Emote(name, id, twitchEmoteUrl(id), EmoteProvider.Twitch, isChannel = true, ownerId = channelId)
