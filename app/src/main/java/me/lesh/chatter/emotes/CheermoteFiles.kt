package me.lesh.chatter.emotes

import me.lesh.chatter.net.TrustedImages
import me.lesh.chatter.storage.GzipText
import me.lesh.chatter.storage.KeptLists
import java.io.File

/** A channel's cheermotes as last loaded, and when Twitch sent them, epoch ms. */
internal class KeptCheermotes(val cheermotes: List<Cheermote>, val loadedAt: Long)

/**
 * The cheermotes of each channel, as last loaded: one gzip file of 1–2 kB per Twitch channel id, at
 * most [MAX_CHANNELS]; those written longest ago go first.
 *
 * Twitch's global ones are in every file. A file takes a 4 kB block on the phone either way, and
 * this way no file depends on another.
 */
class CheermoteFiles(private val folder: File) : KeptLists {
    internal fun read(channelId: String): KeptCheermotes? {
        val file = file(channelId) ?: return null
        return decode(GzipText.read(file) ?: return null)
    }

    internal fun write(channelId: String, cheermotes: Collection<Cheermote>, loadedAt: Long) {
        val file = file(channelId) ?: return
        if (GzipText.write(file, encode(cheermotes, loadedAt))) GzipText.trim(folder, SUFFIX, MAX_CHANNELS)
    }

    fun delete(channelId: String) {
        file(channelId)?.delete()
    }

    override fun size(): Long = folder.listFiles()?.sumOf { it.length() } ?: 0L

    override fun clear() {
        folder.deleteRecursively()
    }

    private fun file(channelId: String): File? =
        if (CHANNEL_ID.matches(channelId)) File(folder, "$channelId$SUFFIX") else null

    companion object {
        const val MAX_CHANNELS = 100

        /** Goes up when the format changes; a file in another format is ignored. */
        private const val FORMAT = "1"

        private const val SUFFIX = ".tsv.gz"
        private val CHANNEL_ID = Regex("[0-9]{1,20}")
        private const val TIER_FIELDS = 4

        /**
         * The format, then when Twitch sent the list, then one cheermote per line, tab-separated: the
         * prefix, then for each tier its bits, color, dark and light picture.
         */
        internal fun encode(cheermotes: Collection<Cheermote>, loadedAt: Long): String = buildString {
            append(FORMAT).append('\n').append(loadedAt).append('\n')
            for (cheermote in cheermotes) {
                append(cheermote.prefix)
                for (tier in cheermote.tiers) {
                    append('\t').append(tier.minBits).append('\t').append(tier.color)
                    append('\t').append(tier.darkUrl).append('\t').append(tier.lightUrl)
                }
                append('\n')
            }
        }

        /** Null also without a single cheermote: every channel has Twitch's global ones. */
        internal fun decode(text: String): KeptCheermotes? {
            val lines = text.lineSequence().iterator()
            if (!lines.hasNext() || lines.next() != FORMAT) return null
            val loadedAt = (if (lines.hasNext()) lines.next() else null)?.toLongOrNull() ?: return null
            val cheermotes = lines.asSequence().mapNotNull(::cheermote).toList()
            return if (cheermotes.isEmpty()) null else KeptCheermotes(cheermotes, loadedAt)
        }

        private fun cheermote(line: String): Cheermote? {
            val fields = line.split('\t')
            if (fields[0].isEmpty() || fields.size == 1 || (fields.size - 1) % TIER_FIELDS != 0) return null
            val tiers = fields.drop(1).chunked(TIER_FIELDS).map { (minBits, color, dark, light) ->
                // Only from Twitch's and the other trusted hosts, like a cheermote just loaded.
                CheermoteTier(
                    minBits.toIntOrNull() ?: return null,
                    color.toIntOrNull() ?: return null,
                    TrustedImages.url(dark) ?: return null,
                    TrustedImages.url(light) ?: return null,
                )
            }
            return Cheermote(fields[0], tiers)
        }
    }
}
