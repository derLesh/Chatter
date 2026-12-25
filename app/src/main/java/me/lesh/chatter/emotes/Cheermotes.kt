package me.lesh.chatter.emotes

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.chat.CheerSource
import me.lesh.chatter.chat.MessageBuilder
import me.lesh.chatter.net.HelixCheermote
import me.lesh.chatter.net.NotLoggedInException
import me.lesh.chatter.net.ServiceTrouble
import me.lesh.chatter.net.TrustedImages
import me.lesh.chatter.util.runCatchingCancellable
import java.util.concurrent.ConcurrentHashMap

/** Twitch's cheermotes, as the cheermote repository needs them. */
fun interface TwitchCheermoteApi {
    /** The global cheermotes and those of [channelId]. */
    suspend fun cheermotes(channelId: String): List<HelixCheermote>
}

/** From [minBits] on, a cheermote has this picture and color. */
data class CheermoteTier(val minBits: Int, val color: Int, val darkUrl: String, val lightUrl: String)

/** A prefix like "Cheer" that stands for bits when an amount follows; [tiers] ascending. */
data class Cheermote(val prefix: String, val tiers: List<CheermoteTier>) {
    /** The highest tier [amount] reaches, or null below the first. */
    fun tierFor(amount: Int): CheermoteTier? = tiers.lastOrNull { amount >= it.minBits }

    companion object {
        /** Twitch's answer as a cheermote, without tiers whose picture is not on Twitch's hosts. */
        fun from(helix: HelixCheermote): Cheermote? {
            val tiers = helix.tiers.mapNotNull { tier ->
                fun animated(theme: String) = TrustedImages.url(tier.images[theme]?.get("animated")?.get("2").orEmpty())
                val dark = animated("dark") ?: return@mapNotNull null
                val color = MessageBuilder.parseColor(tier.color) ?: return@mapNotNull null
                CheermoteTier(tier.minBits, color, dark, animated("light") ?: dark)
            }.sortedBy { it.minBits }
            return if (helix.prefix.isEmpty() || tiers.isEmpty()) null else Cheermote(helix.prefix, tiers)
        }
    }
}

/**
 * The cheermotes of every joined channel, Twitch's global ones included, looked up by prefix while
 * messages with bits are built. Loaded on join like the badges, and kept like them.
 */
class CheermoteRepository(
    private val helix: TwitchCheermoteApi,
    private val trouble: ServiceTrouble = ServiceTrouble(),
    /** Keeps the cheermotes between starts; null keeps none. */
    private val files: CheermoteFiles? = null,
    /** Injected for tests. */
    private val now: () -> Long = System::currentTimeMillis,
) : CheerSource {
    /** One joined channel. Joining it again makes a new one, so a load on its way knows it is not wanted. */
    private class Channel {
        /** By lowercase prefix: Twitch matches "cheer100" as well as "Cheer100". */
        @Volatile var cheermotes: Map<String, Cheermote> = emptyMap()

        /** Whether [cheermotes] are current: Twitch sent them in this run or lately. */
        @Volatile var loaded = false
        @Volatile var failed = false
    }

    private val channels = ConcurrentHashMap<String, Channel>()

    /** Held to change a channel's cheermotes. */
    private val lock = Any()

    /** One file is written at a time; taken before [lock], never within it. */
    private val fileLock = Any()

    override fun lookup(channelId: String?, prefix: String): Cheermote? =
        channelId?.let { channels[it] }?.cheermotes?.get(prefix.lowercase())

    suspend fun loadChannel(channelId: String) = load(channelId, channels.computeIfAbsent(channelId) { Channel() })

    private suspend fun load(channelId: String, channel: Channel) {
        if (channel.loaded) return
        restore(channelId, channel)
        if (!channel.loaded) fetch(channelId, channel)
    }

    /** Puts the cheermotes of the last start in place; old ones too, until Twitch answers. */
    private fun restore(channelId: String, channel: Channel) {
        if (channel.cheermotes.isNotEmpty()) return
        val kept = files?.read(channelId) ?: return
        synchronized(lock) {
            if (channel.loaded) return
            channel.cheermotes = shared(kept.cheermotes)
            channel.loaded = now() - kept.loadedAt in 0 until FRESH_MS
            if (channel.loaded) channel.failed = false
        }
    }

    private suspend fun fetch(channelId: String, channel: Channel) {
        runCatchingCancellable { helix.cheermotes(channelId) }
            .onSuccess { answer ->
                val at = now()
                val loaded = synchronized(lock) {
                    shared(answer.mapNotNull(Cheermote::from)).also {
                        channel.cheermotes = it
                        channel.loaded = true
                        channel.failed = false
                    }
                }
                if (files != null && loaded.isNotEmpty()) synchronized(fileLock) {
                    if (channels[channelId] === channel) files.write(channelId, loaded.values, at)
                }
            }
            .onFailure {
                channel.failed = true
                if (it !is NotLoggedInException) trouble.report(ServiceTrouble.TWITCH)
                AppLog.w(TAG, "Cheermotes failed: ${it.message}")
            }
    }

    /**
     * [cheermotes] by prefix, with those another channel has too taken from there: most channels
     * have only Twitch's global ones, and then share the whole map.
     */
    private fun shared(cheermotes: List<Cheermote>): Map<String, Cheermote> {
        val byPrefix = cheermotes.associateByTo(LinkedHashMap()) { it.prefix.lowercase() }
        for (other in channels.values) {
            val known = other.cheermotes
            if (known == byPrefix) return known
            byPrefix.entries.forEach { entry -> known[entry.key]?.let { if (it == entry.value) entry.setValue(it) } }
        }
        return byPrefix
    }

    /** Asks Twitch again for the cheermotes of [channelIds], however fresh; for a reload the user asked for. */
    suspend fun reload(channelIds: Collection<String>): Unit = coroutineScope {
        channelIds.mapNotNull { id -> channels[id]?.let { id to it } }.forEach { (id, channel) ->
            // Or a failed reload would not be tried again.
            channel.loaded = false
            launch { fetch(id, channel) }
        }
    }

    /** Its file goes too; once nobody writes it, so a load on its way cannot bring it back. */
    fun removeChannel(channelId: String): Unit = synchronized(fileLock) {
        channels.remove(channelId)
        files?.delete(channelId)
    }

    /** Fetches again what failed to load; called when the app comes back. */
    suspend fun retryMissing() {
        channels.filterValues { it.failed }.forEach { (id, channel) -> if (channels[id] === channel) load(id, channel) }
    }

    private companion object {
        const val TAG = "CheermoteRepository"

        /** How long a channel's kept cheermotes count as current, like Twitch's badges. */
        const val FRESH_MS = 12 * 60 * 60_000L
    }
}
