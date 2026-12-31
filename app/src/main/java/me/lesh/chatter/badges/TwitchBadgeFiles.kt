package me.lesh.chatter.badges

import me.lesh.chatter.net.TrustedImages
import me.lesh.chatter.storage.GzipText
import me.lesh.chatter.storage.KeptLists
import java.io.File

/** A Twitch badge list as last loaded: badges by "set/version", and when Twitch sent them, epoch ms. */
internal class KeptTwitchBadges(val badges: Map<String, Badge>, val loadedAt: Long)

/**
 * Twitch's global badges and those of each channel, as last loaded. Twitch's API sends them in full
 * on every request and allows no caching, and the global list alone takes a second at the start.
 *
 * One small gzip file per scope, "global" or a Twitch channel id: the global list, over 600
 * badges, takes about 23 kB where Twitch sends 330 kB, a channel's 1–2 kB. At most [MAX_CHANNELS]
 * channel files; those written longest ago go first.
 */
class TwitchBadgeFiles(private val folder: File) : KeptLists {
    internal fun read(scope: String): KeptTwitchBadges? {
        val file = file(scope) ?: return null
        return decode(GzipText.read(file) ?: return null)
    }

    internal fun write(scope: String, badges: Map<String, Badge>, loadedAt: Long) {
        val file = file(scope) ?: return
        if (GzipText.write(file, encode(badges, loadedAt)) && scope != GLOBAL) {
            GzipText.trim(folder, SUFFIX, MAX_CHANNELS, spare = "$GLOBAL$SUFFIX")
        }
    }

    fun delete(scope: String) {
        file(scope)?.delete()
    }

    override fun size(): Long = folder.listFiles()?.sumOf { it.length() } ?: 0L

    override fun clear() {
        folder.deleteRecursively()
    }

    private fun file(scope: String): File? = if (SCOPE.matches(scope)) File(folder, "$scope$SUFFIX") else null

    companion object {
        const val GLOBAL = "global"

        /** Shared chat partners load badges too, so more than the open channels may come. */
        const val MAX_CHANNELS = 100

        /** Goes up when the format changes; a file in another format is ignored. */
        private const val FORMAT = "1"

        private const val SUFFIX = ".tsv.gz"
        private val SCOPE = Regex("global|[0-9]{1,20}")

        /** Where nearly every Twitch badge lives, in the size Chatter shows; only the id between is kept. */
        private const val CDN_PREFIX = "https://static-cdn.jtvnw.net/badges/v1/"
        private const val CDN_SUFFIX = "/2"
        private val CDN_ID = Regex("[0-9A-Za-z-]{1,64}")

        /**
         * The format, then when Twitch sent the list, then one badge per line, tab-separated: set,
         * version, title, picture. The picture is its id alone where it is on Twitch's CDN.
         */
        internal fun encode(badges: Map<String, Badge>, loadedAt: Long): String = buildString {
            append(FORMAT).append('\n').append(loadedAt).append('\n')
            for ((key, badge) in badges) {
                val version = key.substringAfter('/', missingDelimiterValue = "")
                if (version.isEmpty() || badge.set.isEmpty()) continue
                listOf(badge.set, version, badge.title, picture(badge.url)).joinTo(this, "\t") { it.replace('\t', ' ').replace('\n', ' ') }
                append('\n')
            }
        }

        internal fun decode(text: String): KeptTwitchBadges? {
            val lines = text.lineSequence().iterator()
            if (!lines.hasNext() || lines.next() != FORMAT) return null
            val loadedAt = (if (lines.hasNext()) lines.next() else null)?.toLongOrNull() ?: return null
            val badges = HashMap<String, Badge>()
            for (line in lines) {
                val f = line.split('\t')
                if (f.size != 4 || f[0].isEmpty() || f[1].isEmpty()) continue
                val url = url(f[3]) ?: continue
                badges["${f[0]}/${f[1]}"] = Badge(url, f[2], BadgeProvider.Twitch, f[0])
            }
            return KeptTwitchBadges(badges, loadedAt)
        }

        private fun picture(url: String): String = url.removeSurrounding(CDN_PREFIX, CDN_SUFFIX).takeIf(CDN_ID::matches) ?: url

        /** Only from Twitch's and the other trusted hosts, like a badge just loaded; see [TrustedImages]. */
        private fun url(picture: String): String? =
            if (CDN_ID.matches(picture)) "$CDN_PREFIX$picture$CDN_SUFFIX" else TrustedImages.url(picture)
    }
}
