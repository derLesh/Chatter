package me.lesh.chatter.badges

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.lesh.chatter.chat.AssetChanges
import me.lesh.chatter.chat.BadgeSource
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.net.ChatterBadge
import me.lesh.chatter.net.ChatterBadgeApi
import me.lesh.chatter.net.FfzRoomInfo
import me.lesh.chatter.net.HelixBadgeSet
import me.lesh.chatter.net.NotLoggedInException
import me.lesh.chatter.net.ServiceTrouble
import me.lesh.chatter.net.ThirdPartyBadgeApi
import me.lesh.chatter.net.TrustedImages
import me.lesh.chatter.net.TwitchBadgeApi
import me.lesh.chatter.util.runCatchingCancellable
import java.io.IOException
import java.util.Arrays
import java.util.concurrent.ConcurrentHashMap

/** Where a badge comes from. Each can be turned off in the settings. */
enum class BadgeProvider {
    Twitch, SevenTv, Ffz, Chatterino, Chatter;

    companion object {
        /** The providers there were before FFZ. A list of the ones turned on from then names only these. */
        val BEFORE_FFZ = setOf(Twitch, SevenTv, Chatterino, Chatter)
    }
}

/**
 * One badge picture. [set] names its kind within the provider, the same for every version of it:
 * Twitch's set id ("subscriber", "predictions"), 7TV's cosmetic id, FFZ's badge name, Chatterino's
 * tooltip.
 */
data class Badge(
    val url: String,
    val title: String,
    val provider: BadgeProvider = BadgeProvider.Twitch,
    val set: String = "",
    /** A picture for light themes, where the provider has one; [url] is then the dark one. */
    val urlOnLight: String? = null,
    /** Drawn behind the picture, as ARGB; FFZ's pictures are white symbols on nothing. */
    val background: Int? = null,
) {
    /** What hiding a kind of badge matches; see [HiddenBadge]. */
    val kind: String = kindOf(provider, set)

    companion object {
        fun kindOf(provider: BadgeProvider, set: String) = "${provider.name}/$set"
    }
}

/**
 * Resolves the `badges` IRC tag (e.g. "moderator/1,subscriber/12") to images, and adds badges from
 * other clients, which belong to a Twitch user id instead of a tag.
 */
class BadgeRepository(
    private val helix: TwitchBadgeApi,
    private val thirdParty: ThirdPartyBadgeApi,
    private val chatter: ChatterBadgeApi,
    /** What the supporter badge says when touched, in the app's language. */
    private val supporterTitle: () -> String,
    /** What the contributor badge says when touched, in the app's language. */
    private val contributorTitle: () -> String,
    /** Where unreachable lists are reported. */
    private val trouble: ServiceTrouble = ServiceTrouble(),
    /** Whether channels' mod and VIP pictures from FFZ are wanted. As stored, like [switchedOn]. */
    private val ffzRoomsOn: suspend () -> Boolean = { true },
    /** True while the emote repository loads FFZ's rooms anyway and hands them over through [ffzRoom]. */
    private val ffzRoomFromEmotes: suspend () -> Boolean = { false },
    /** Keeps the 7TV badges and paints between starts; null keeps none. */
    private val cosmeticsFile: SevenTvCosmeticsFile? = null,
    /** Keeps Twitch's badge lists between starts; null keeps none. */
    private val twitchFiles: TwitchBadgeFiles? = null,
    /** Whether the phone reaches the internet. Without it a failed fetch says nothing about the provider. */
    private val online: () -> Boolean = { true },
    /** Whose lists to ask for. As stored, since [enabled] still holds every provider right after the start. */
    private val switchedOn: suspend () -> Set<BadgeProvider> = { BadgeProvider.entries.toSet() },
    /** Injected for tests. */
    private val now: () -> Long = System::currentTimeMillis,
) : BadgeSource {
    @Volatile private var global: Map<String, Badge> = emptyMap()
    private val channels = ConcurrentHashMap<String, Map<String, Badge>>()
    private val channelLock = Any()
    private val channelLifetimes = HashMap<String, Any>()

    /** When Twitch sent [global] and each of [channels], epoch ms, also in an earlier run; see [fresh]. */
    @Volatile private var globalLoadedAt: Long? = null
    private val channelLoadedAt = ConcurrentHashMap<String, Long>()

    /** Channels whose badges are being asked for, so a retry does not ask a second time. */
    private val fetchingChannels = ConcurrentHashMap.newKeySet<String>()

    /** One channel file is written at a time; taken before [channelLock], never within it. */
    private val twitchFileLock = Any()

    /** Third-party badges by Twitch user id; a user can have several. */
    @Volatile private var thirdPartyBadges: Map<String, List<Badge>> = emptyMap()

    /**
     * The lists behind [thirdPartyBadges], each null until fetched. Kept apart so one that failed
     * can be fetched alone later.
     */
    @Volatile private var chatterinoBadges: Map<String, List<Badge>>? = null
    @Volatile private var supporterBadges: Map<String, List<Badge>>? = null
    @Volatile private var contributorBadges: Map<String, List<Badge>>? = null

    /**
     * FFZ's badges, each with its wearers. Not in [thirdPartyBadges]: FFZ lists tens of thousands of
     * supporters, and an entry per person would take megabytes. Null until fetched.
     */
    @Volatile private var ffzBadges: List<WornBy>? = null

    /**
     * 7TV badges. There is no list to fetch since the cosmetics endpoint was retired; they arrive
     * over the EventAPI as a badge description ([sevenTvBadge]) and, separately, who wears it
     * ([sevenTvWearer]). Chatterino does the same.
     */
    private val sevenTvCosmetics = RecentDefinitions<Badge>(MAX_DEFINITIONS) { sevenTvWearers.cosmeticIds() }

    /** Twitch user id to the cosmetic they wear; 7TV shows one badge per person. */
    private val sevenTvWearers = RecentWearers(MAX_WEARERS)

    /** 7TV paints by id, and who wears which, arriving like the badges. */
    private val sevenTvPaints = RecentDefinitions<NamePaint>(MAX_DEFINITIONS) { sevenTvPaintWearers.cosmeticIds() }
    private val sevenTvPaintWearers = RecentWearers(MAX_WEARERS)

    /** Whether 7TV told something since the file was last written. */
    @Volatile private var cosmeticsChanged = false

    /** Until then a message may still get the badge and paint kept for its writer; see [complete]. */
    @Volatile private var cosmeticsRestored = cosmeticsFile == null
    private val cosmeticsFileLock = Any()

    /** Guarded by [cosmeticsFileLock], like the changes they allow: none may slip in after the forgetting. */
    private var rememberSevenTv = true
    private var rememberPaints = true

    /** The mod and VIP pictures channels picked on FFZ, by Twitch channel id; see [ffzRoom]. */
    private val ffzRoomBadges = ConcurrentHashMap<String, FfzRoomBadges>()

    /** Partners whose FFZ room was asked for; while Twitch does not describe one, each of its messages loads it again. */
    private val partnerRoomsAsked = ConcurrentHashMap.newKeySet<String>()

    /** Show [ffzRoomBadges] instead of Twitch's mod and VIP badges. Set from the settings. */
    @Volatile var ffzChannelBadges: Boolean = true

    /** Channels whose badges failed to load, retried when the app comes back. */
    private val failedChannels = ConcurrentHashMap.newKeySet<String>()

    /** Whether the global set and each channel's were asked for once, answered or not. */
    @Volatile private var globalAnswered = false
    private val answeredChannels = ConcurrentHashMap.newKeySet<String>()

    private val changes = AssetChanges()
    /** Latest arrivals by Twitch channel id; null means global badges. */
    val arrived = changes.arrived

    override fun revision(channelId: String?): Long = changes.revision(channelId)

    /** Apart, since a guest can ask the others but not Twitch. */
    private val twitchRetry = Retry()
    private val thirdPartyRetry = Retry()

    /**
     * One badge of every kind loaded so far, for the list in the settings: Twitch's global set and
     * those of the joined channels, Chatterino's and FFZ's lists, the 7TV badges described and
     * Chatter's own.
     */
    fun knownKinds(): List<Badge> {
        val byKind = LinkedHashMap<String, Badge>()
        // Sorted by key, so a set shows its first version ("subscriber/0") whatever the map order.
        val twitch = global.entries.sortedBy { it.key }.map { it.value } +
            channels.values.flatMap { set -> set.entries.sortedBy { it.key }.map { it.value } }
        val ffz = ffzBadges.orEmpty().map { it.badge }
        (twitch + thirdPartyBadges.values.flatten() + ffz + sevenTvCosmetics.values).forEach { byKind.putIfAbsent(it.kind, it) }
        return byKind.values.toList()
    }

    /** Providers whose badges are shown. Set from the settings, read for every message. */
    @Volatile var enabled: Set<BadgeProvider> = BadgeProvider.entries.toSet()

    override fun resolve(channelId: String?, badgesTag: String?, userId: String?): List<Badge> {
        val providers = enabled
        val twitch = if (badgesTag.isNullOrEmpty() || BadgeProvider.Twitch !in providers) emptyList() else {
            val channel = channelId?.let { channels[it] }
            val room = if (BadgeProvider.Ffz in providers && ffzChannelBadges) channelId?.let { ffzRoomBadges[it] } else null
            badgesTag.split(',').mapNotNull { key ->
                val badge = channel?.get(key) ?: global[key] ?: return@mapNotNull null
                room?.replacing(key, badge) ?: badge
            }
        }
        val extra = userId?.let { thirdPartyBadges[it] }?.filter { it.provider in providers }.orEmpty()
        val ffz = if (userId == null || BadgeProvider.Ffz !in providers) emptyList() else ffzBadgesOf(userId)
        val sevenTv = userId?.let(::sevenTvBadgeOf)
        if (extra.isEmpty() && ffz.isEmpty() && sevenTv == null) return twitch
        return twitch + extra + ffz + listOfNotNull(sevenTv)
    }

    private fun ffzBadgesOf(userId: String): List<Badge> {
        val worn = ffzBadges ?: return emptyList()
        val id = userId.toLongOrNull() ?: return emptyList()
        return worn.filter { Arrays.binarySearch(it.userIds, id) >= 0 }.map { it.badge }
    }

    override fun complete(channelId: String?): Boolean =
        globalAnswered && cosmeticsRestored && (channelId == null || channelId in answeredChannels)

    override fun paint(userId: String?): NamePaint? =
        if (userId == null || BadgeProvider.SevenTv !in enabled) null
        else sevenTvPaintWearers.lately(userId)?.let { sevenTvPaints[it] }

    /** What [userId] wears, unless 7TV last said so too long ago. */
    private fun RecentWearers.lately(userId: String): String? = this[userId]?.takeIf { it.toldAt > now() - KEEP_COSMETICS_MS }?.cosmeticId

    /** A paint 7TV described over the EventAPI. */
    fun sevenTvPaint(paint: NamePaint) {
        sevenTvPaints[paint.id] = paint
        cosmeticsChanged = true
    }

    /** Someone started or stopped wearing a paint, by Twitch user id. */
    fun sevenTvPaintWearer(userId: String, paintId: String, worn: Boolean): Unit = synchronized(cosmeticsFileLock) {
        if (!rememberSevenTv || !rememberPaints) return
        if (worn) sevenTvPaintWearers.put(WornCosmetic(userId, paintId, now()))
        else sevenTvPaintWearers.remove(userId, paintId)
        cosmeticsChanged = true
    }

    /** The 7TV badge [userId] wears, while 7TV badges are shown. */
    fun sevenTvBadgeOf(userId: String): Badge? =
        if (BadgeProvider.SevenTv !in enabled) null else sevenTvWearers.lately(userId)?.let { sevenTvCosmetics[it] }

    /** A badge 7TV described over the EventAPI. */
    fun sevenTvBadge(id: String, name: String, tooltip: String) {
        sevenTvCosmetics[id] = sevenTvBadge(id, title = tooltip.ifEmpty { name })
        cosmeticsChanged = true
    }

    private fun sevenTvBadge(id: String, title: String) =
        Badge(url = "https://cdn.7tv.app/badge/$id/2x.webp", title = title, provider = BadgeProvider.SevenTv, set = id)

    /** Someone started or stopped wearing a badge, by Twitch user id. */
    fun sevenTvWearer(userId: String, cosmeticId: String, worn: Boolean): Unit = synchronized(cosmeticsFileLock) {
        if (!rememberSevenTv) return
        if (worn) sevenTvWearers.put(WornCosmetic(userId, cosmeticId, now()))
        else sevenTvWearers.remove(userId, cosmeticId)
        cosmeticsChanged = true
    }

    /**
     * Brings back the 7TV badges and paints of the last start. Reads a file. To be done before 7TV
     * tells anything, which is newer.
     */
    fun restoreCosmetics(): Unit = synchronized(cosmeticsFileLock) {
        cosmeticsFile?.read()?.let { kept ->
            kept.badges.forEach { sevenTvCosmetics[it.id] = sevenTvBadge(it.id, it.title) }
            kept.paints.forEach { sevenTvPaints[it.id] = it }
            kept.badgeWearers.forEach(sevenTvWearers::put)
            kept.paintWearers.forEach(sevenTvPaintWearers::put)
            // Takes out who is too old by now.
            keepCosmetics()
            // For messages already there.
            changes.changed()
        }
        cosmeticsRestored = true
    }

    /** Writes the 7TV badges and paints to their file, if 7TV told anything new or something is too old. */
    fun keepCosmetics(): Unit = synchronized(cosmeticsFileLock) {
        if (cosmeticsFile == null || BadgeProvider.SevenTv !in enabled) return
        val tooOld = now() - KEEP_COSMETICS_MS
        if (sevenTvWearers.dropToldUntil(tooOld)) cosmeticsChanged = true
        if (sevenTvPaintWearers.dropToldUntil(tooOld)) cosmeticsChanged = true
        if (!cosmeticsChanged) return
        cosmeticsChanged = false
        val badgeWearers = sevenTvWearers.latest(KEEP_WEARERS)
        val paintWearers = sevenTvPaintWearers.latest(KEEP_WEARERS)
        val written = cosmeticsFile.write(
            KeptCosmetics(
                badges = badgeWearers.map { it.cosmeticId }.distinct().mapNotNull { id -> sevenTvCosmetics[id]?.let { KeptBadge(id, it.title) } },
                badgeWearers = badgeWearers,
                paints = paintWearers.map { it.cosmeticId }.distinct().mapNotNull { sevenTvPaints[it] },
                paintWearers = paintWearers,
            ),
        )
        if (!written) cosmeticsChanged = true
    }

    /**
     * Forgets who wears which 7TV badge and paint, on the phone too, until 7TV tells again. What they
     * look like stays in memory: 7TV describes each only once per connection.
     */
    fun forgetCosmetics(): Unit = synchronized(cosmeticsFileLock) {
        sevenTvWearers.clear()
        sevenTvPaintWearers.clear()
        cosmeticsChanged = false
        cosmeticsFile?.delete()
    }

    /** Whether to remember who wears which 7TV badge and paint. Switched off, it forgets them, and what still arrives. */
    fun rememberSevenTv(on: Boolean): Unit = synchronized(cosmeticsFileLock) {
        rememberSevenTv = on
        if (!on) forgetCosmetics()
    }

    /** The same for the paints alone. */
    fun rememberPaints(on: Boolean): Unit = synchronized(cosmeticsFileLock) {
        rememberPaints = on
        if (on || sevenTvPaintWearers.size == 0) return
        sevenTvPaintWearers.clear()
        cosmeticsChanged = true
        keepCosmetics()
    }

    fun keptCosmeticsSize(): Long = cosmeticsFile?.size() ?: 0L

    /**
     * False if Twitch was asked and did not answer. The list of the last start shows meanwhile, and
     * while it is [fresh] Twitch is not asked at all.
     */
    suspend fun loadGlobal(): Boolean {
        if (global.isEmpty()) restoreGlobal()
        if (global.isNotEmpty() && fresh(globalLoadedAt)) {
            globalAnswered = true
            return true
        }
        val result = runCatchingCancellable { helix.globalBadges() }
            .onSuccess {
                val loaded = it.toMap()
                val changed = global != loaded
                val at = now()
                global = loaded
                globalLoadedAt = at
                trouble.reachable(ServiceTrouble.TWITCH)
                if (changed) changes.changed()
                twitchFiles?.write(TwitchBadgeFiles.GLOBAL, loaded, at)
            }
            .onFailure {
                if (it !is NotLoggedInException) trouble.report(ServiceTrouble.TWITCH)
                AppLog.w(TAG, "Global badges failed: ${it.message}")
            }
        globalAnswered = true
        return result.answeredOrNotAsked()
    }

    /** Without a login Twitch is not even asked. */
    private fun Result<*>.answeredOrNotAsked() = isSuccess || exceptionOrNull() is NotLoggedInException

    private fun restoreGlobal() {
        val kept = twitchFiles?.read(TwitchBadgeFiles.GLOBAL) ?: return
        global = kept.badges
        globalLoadedAt = kept.loadedAt
        // For messages already there.
        changes.changed()
    }

    /**
     * Whether a list Twitch sent at [loadedAt] is recent enough not to ask again. Badges rarely
     * change; a channel's new sub badge shows within [TWITCH_FRESH_MS], or at once on a reload.
     */
    private fun fresh(loadedAt: Long?): Boolean = loadedAt != null && now() - loadedAt in 0 until TWITCH_FRESH_MS

    /** [partner]: a Shared Chat channel that is not open, so the emote repository does not load it. */
    suspend fun loadChannel(channelId: String, partner: Boolean = false) {
        loadChannel(channelId, expectedLifetime = null, partner)
    }

    /**
     * FFZ's room is mostly emotes, so it is asked here only while the emote repository does not: for a
     * partner, which that never loads, once.
     */
    private suspend fun asksFfzRoom(channelId: String, partner: Boolean): Boolean =
        if (partner) partnerRoomsAsked.add(channelId) else !ffzRoomFromEmotes()

    /** A channel's FFZ room, from the emote repository or asked here; null if it has none. */
    fun ffzRoom(channelId: String, room: FfzRoomInfo?) {
        val badges = FfzRoomBadges(room?.modUrls?.picture(), room?.vipBadge?.picture()).takeIf { it.mod != null || it.vip != null }
        val before = if (badges == null) ffzRoomBadges.remove(channelId) else ffzRoomBadges.put(channelId, badges)
        if (before != badges) changes.changed(channelId)
    }

    /** False if Twitch was asked and did not answer. */
    private suspend fun loadChannel(channelId: String, expectedLifetime: Any?, partner: Boolean = false): Boolean = coroutineScope {
        val lifetime = synchronized(channelLock) {
            if (expectedLifetime != null && channelLifetimes[channelId] !== expectedLifetime) return@coroutineScope true
            channelLifetimes.getOrPut(channelId) { Any() }
        }
        // Alongside: Twitch's badges do not hang on what it waits for.
        launch { loadFfzRoom(channelId, lifetime, partner) }
        loadTwitchChannel(channelId, lifetime)
    }

    private suspend fun loadFfzRoom(channelId: String, lifetime: Any, partner: Boolean) {
        // The settings come first, so a partner is not marked as asked while its room is not wanted.
        if (!ffzRoomsOn() || !asksFfzRoom(channelId, partner)) return
        runCatchingCancellable { thirdParty.ffzRoom(channelId) }
            .onSuccess { room -> if (synchronized(channelLock) { channelLifetimes[channelId] === lifetime }) ffzRoom(channelId, room?.room) }
            .onFailure { AppLog.w(TAG, "FFZ room failed: ${it.message}") }
    }

    /** False if Twitch was asked and did not answer. */
    private suspend fun loadTwitchChannel(channelId: String, lifetime: Any): Boolean {
        if (fresh(restoreChannel(channelId, lifetime))) {
            synchronized(channelLock) {
                if (channelLifetimes[channelId] !== lifetime) return true
                failedChannels.remove(channelId)
                answeredChannels.add(channelId)
            }
            return true
        }
        fetchingChannels.add(channelId)
        val result = try {
            runCatchingCancellable { helix.channelBadges(channelId) }
        } finally {
            fetchingChannels.remove(channelId)
        }
        val at = now()
        val loaded = synchronized(channelLock) {
            if (channelLifetimes[channelId] !== lifetime) return true
            answeredChannels.add(channelId)
            result.fold(
                onSuccess = {
                    val loaded = it.toMap()
                    val changed = channels.put(channelId, loaded) != loaded
                    channelLoadedAt[channelId] = at
                    failedChannels.remove(channelId)
                    if (changed) changes.changed(channelId)
                    loaded
                },
                onFailure = {
                    failedChannels.add(channelId)
                    if (it !is NotLoggedInException) trouble.report(ServiceTrouble.TWITCH)
                    AppLog.w(TAG, "Channel badges failed: ${it.message}")
                    null
                },
            )
        }
        // Outside the lock, so messages need not wait for the disk; not for a channel removed meanwhile.
        if (loaded != null && twitchFiles != null) synchronized(twitchFileLock) {
            if (synchronized(channelLock) { channelLifetimes[channelId] === lifetime }) twitchFiles.write(channelId, loaded, at)
        }
        return result.answeredOrNotAsked()
    }

    /**
     * Puts the channel's badges of the last start in place until Twitch answers, so its messages get
     * them right away. Returns when Twitch sent the ones there are, kept or loaded.
     */
    private fun restoreChannel(channelId: String, lifetime: Any): Long? {
        channelLoadedAt[channelId]?.let { return it }
        val kept = twitchFiles?.read(channelId) ?: return null
        synchronized(channelLock) {
            if (channelLifetimes[channelId] !== lifetime) return null
            if (channels.putIfAbsent(channelId, kept.badges) != null) return channelLoadedAt[channelId]
            channelLoadedAt[channelId] = kept.loadedAt
            changes.changed(channelId)
        }
        return kept.loadedAt
    }

    /** Asks Twitch again for the global badges and those of [channelIds], however fresh; for a reload the user asked for. */
    suspend fun reloadTwitch(channelIds: Collection<String>): Unit = coroutineScope {
        globalLoadedAt = null
        channelIds.forEach { channelLoadedAt.remove(it) }
        launch { loadGlobal() }
        channelIds.forEach { launch { loadChannel(it) } }
    }

    /** Its kept badge list goes too; once nobody writes it, so a load on its way cannot bring it back. */
    fun removeChannel(channelId: String) = synchronized(twitchFileLock) {
        twitchFiles?.delete(channelId)
        synchronized(channelLock) {
            channelLifetimes.remove(channelId)
            channels.remove(channelId)
            channelLoadedAt.remove(channelId)
            ffzRoomBadges.remove(channelId)
            partnerRoomsAsked.remove(channelId)
            changes.forget(channelId)
            failedChannels.remove(channelId)
            answeredChannels.remove(channelId)
        }
    }

    /**
     * Fetches what failed to load earlier: the global set, the other clients' lists and unreachable
     * channels, and Twitch's lists that are no longer [fresh]. Loaded data is left alone otherwise, so
     * the usual return to the app costs nothing.
     */
    suspend fun retryMissing(): Unit = coroutineScope {
        launch { twitchRetry.unlessDown(::loadMissingTwitch) }
        launch { thirdPartyRetry.unlessDown(::loadThirdParty) }
    }

    /** Fetches the list of a provider just switched on, also while another one is down. */
    suspend fun loadSwitchedOn(): Unit = thirdPartyRetry.evenIfDown(::loadThirdParty)

    private suspend fun loadMissingTwitch(): Boolean {
        var answered = loadGlobal()
        val pending = synchronized(channelLock) {
            channelLifetimes.filter { (id, _) ->
                id !in fetchingChannels && (id in failedChannels || channelLoadedAt[id]?.let { !fresh(it) } == true)
            }.toList()
        }
        pending.forEach { (id, lifetime) -> if (!loadChannel(id, expectedLifetime = lifetime)) answered = false }
        return answered
    }

    /**
     * A provider that is down stays down for a while, and the app is opened often, so it is left
     * alone after a try it did not answer. One try at a time: a login asks again moments later, when
     * the chat connects.
     */
    private inner class Retry {
        private val lock = Mutex()
        private var downAt = 0L

        /** [load] returns false if the provider did not answer. */
        suspend fun unlessDown(load: suspend () -> Boolean): Unit = lock.withLock {
            if (now() - downAt >= RETRY_AFTER_MS) attempt(load)
        }

        suspend fun evenIfDown(load: suspend () -> Boolean): Unit = lock.withLock { attempt(load) }

        private suspend fun attempt(load: suspend () -> Boolean) {
            val at = now()
            val onlineBefore = online()
            if (!load() && onlineBefore && online()) downAt = at
        }
    }

    /**
     * Chatterino's and FFZ's badge lists and Chatter's supporters and contributors. One request
     * each for all users, then looked up by user id. Only missing lists are fetched, so one that
     * failed at start is picked up later, and none whose badges are switched off. 7TV badges arrive
     * over the EventAPI. False if one did not answer.
     */
    suspend fun loadThirdParty(): Boolean {
        val wanted = switchedOn().filter(::isMissing)
        var changed = false

        if (BadgeProvider.Chatterino in wanted) {
            runCatchingCancellable { thirdParty.chatterinoBadges() }
                .onSuccess { list ->
                    val byUser = HashMap<String, MutableList<Badge>>()
                    for (badge in list.badges) {
                        // Only from Chatterino's own host; see TrustedImages.
                        val url = TrustedImages.url(badge.image2.ifEmpty { badge.image1 }.ifEmpty { badge.image3 }) ?: continue
                        val image = Badge(url, badge.tooltip, BadgeProvider.Chatterino, set = badge.tooltip)
                        badge.users.forEach { byUser.getOrPut(it) { ArrayList(1) } += image }
                    }
                    chatterinoBadges = byUser
                    trouble.reachable(ServiceTrouble.CHATTERINO)
                    changed = true
                }
                .onFailure {
                    trouble.report(ServiceTrouble.CHATTERINO)
                    AppLog.w(TAG, "Chatterino badges failed: ${it.message}")
                }
        }

        if (BadgeProvider.Ffz in wanted) {
            runCatchingCancellable { thirdParty.ffzBadges() }
                .onSuccess { list ->
                    ffzBadges = list.badges.mapNotNull { badge ->
                        val urls = badge.urls
                        // Only from FFZ's own host; see TrustedImages.
                        val url = (urls["2"] ?: urls["1"] ?: urls["4"])?.let(TrustedImages::url) ?: return@mapNotNull null
                        val userIds = list.users[badge.id.toString()]?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                        val image = Badge(
                            url,
                            badge.title.ifEmpty { badge.name },
                            BadgeProvider.Ffz,
                            set = badge.name.ifEmpty { badge.id.toString() },
                            background = cssColor(badge.color),
                        )
                        WornBy(image, userIds.also { it.sort() })
                    }
                    trouble.reachable(ServiceTrouble.FFZ)
                    changed = true
                }
                .onFailure {
                    trouble.report(ServiceTrouble.FFZ)
                    AppLog.w(TAG, "FFZ badges failed: ${it.message}")
                }
        }

        if (BadgeProvider.Chatter in wanted) {
            // Both lists need the badge pictures; asked for once between them.
            var chatterBadgeList: List<ChatterBadge>? = null
            suspend fun chatterBadges() = chatterBadgeList ?: chatter.badges().badges.also { chatterBadgeList = it }

            if (supporterBadges == null) {
                runCatchingCancellable {
                    wearing(chatterBadges(), SUPPORTER_BADGE_ID, SUPPORTER_SET, supporterTitle(), chatter.supporters().supporters)
                }
                    .onSuccess { supporterBadges = it; changed = true }
                    .onFailure { AppLog.w(TAG, "Supporter list failed: ${it.message}") }
            }
            if (contributorBadges == null) {
                runCatchingCancellable {
                    wearing(chatterBadges(), CONTRIBUTOR_BADGE_ID, CONTRIBUTOR_SET, contributorTitle(), chatter.contributors().contributors)
                }
                    .onSuccess { contributorBadges = it; changed = true }
                    .onFailure { AppLog.w(TAG, "Contributor list failed: ${it.message}") }
            }

            // Judged for the server as a whole: with one list failing and the other answering, a
            // report per list would bring the note back on every retry.
            if (supporterBadges != null && contributorBadges != null) {
                trouble.reachable(ServiceTrouble.CHATTER_API)
            } else {
                trouble.report(ServiceTrouble.CHATTER_API)
            }
        }

        if (changed) {
            thirdPartyBadges = mergeThirdParty()
            changes.changed()
        }
        return wanted.none(::isMissing)
    }

    private fun isMissing(provider: BadgeProvider): Boolean = when (provider) {
        BadgeProvider.Chatterino -> chatterinoBadges == null
        BadgeProvider.Ffz -> ffzBadges == null
        BadgeProvider.Chatter -> supporterBadges == null || contributorBadges == null
        BadgeProvider.Twitch, BadgeProvider.SevenTv -> false
    }

    /** [wearers] by Twitch user id, each wearing the badge [badgeId] from Chatter's [badges]. */
    private fun wearing(
        badges: List<ChatterBadge>,
        badgeId: String,
        set: String,
        title: String,
        wearers: List<String>,
    ): Map<String, List<Badge>> {
        val images = badges.firstOrNull { it.id == badgeId }?.images.orEmpty()
        fun picture(theme: String) = images[theme]?.let { it["2x"] ?: it["1x"] ?: it["4x"] }?.let(chatter::imageUrl)
        val onLight = picture("light")
        val onDark = picture("dark") ?: onLight ?: throw IOException("no $badgeId badge among Chatter's badges")
        val badge = listOf(Badge(onDark, title, BadgeProvider.Chatter, set, urlOnLight = onLight))
        return wearers.filter { it.isNotEmpty() }.associateWith { badge }
    }

    private fun mergeThirdParty(): Map<String, List<Badge>> {
        val merged = HashMap<String, MutableList<Badge>>()
        listOfNotNull(chatterinoBadges, contributorBadges, supporterBadges).forEach { source ->
            source.forEach { (user, badges) -> merged.getOrPut(user) { ArrayList(badges.size) } += badges }
        }
        return merged
    }

    private data class FfzRoomBadges(val mod: String?, val vip: String?) {
        /** [badge] with the channel's own picture, if it has one for that kind; Twitch's title stays. */
        fun replacing(key: String, badge: Badge): Badge? = when {
            key.startsWith("moderator/") && mod != null -> badge.copy(url = mod, background = FFZ_MOD_GREEN)
            key.startsWith("vip/") && vip != null -> badge.copy(url = vip)
            else -> null
        }
    }

    /** Only from FFZ's own host; see TrustedImages. */
    private fun Map<String, String?>.picture(): String? = (this["2"] ?: this["1"] ?: this["4"])?.let(TrustedImages::url)

    /** A badge and the sorted Twitch user ids of who wears it, searched instead of mapped. */
    private class WornBy(val badge: Badge, val userIds: LongArray)

    private fun List<HelixBadgeSet>.toMap(): Map<String, Badge> {
        val map = HashMap<String, Badge>()
        for (set in this) for (v in set.versions) {
            val url = TrustedImages.url(v.url2x.ifEmpty { v.url1x }) ?: continue
            map["${set.setId}/${v.id}"] = Badge(url, v.title, BadgeProvider.Twitch, set.setId)
        }
        return map
    }

    private companion object {
        const val TAG = "BadgeRepository"

        /** Wait after a provider did not answer before trying again. */
        const val RETRY_AFTER_MS = 5 * 60_000L

        /** How long Twitch's badge lists, global and per channel, count as current. */
        const val TWITCH_FRESH_MS = 12 * 60 * 60_000L

        /** Per map, a few hundred kilobytes; far more chatters than a busy evening shows. */
        const val MAX_WEARERS = 5_000

        /** Enough for every tracked wearer plus definitions awaiting their wearer event. */
        const val MAX_DEFINITIONS = MAX_WEARERS + 512

        /** Of the badges and of the paints each, kept between starts. */
        const val KEEP_WEARERS = 1_000

        /** 7TV does not tell who took something off while Chatter was closed, so what it told wears out. */
        const val KEEP_COSMETICS_MS = 7L * 24 * 60 * 60_000

        /** The supporter badge's id in Chatter's badge list. */
        const val SUPPORTER_BADGE_ID = "chatter"

        const val SUPPORTER_SET = "supporter"

        const val CONTRIBUTOR_BADGE_ID = "contributor"
        const val CONTRIBUTOR_SET = "contributor"

        /** FFZ's mod pictures are white symbols; FFZ draws them on Twitch's mod green. */
        const val FFZ_MOD_GREEN = 0xFF34AE0A.toInt()
    }
}

/** "#RRGGBB" as an opaque ARGB colour; anything else is no colour. */
internal fun cssColor(raw: String?): Int? {
    val hex = raw?.removePrefix("#")?.takeIf { it.length == 6 } ?: return null
    return hex.toLongOrNull(16)?.let { (0xFF000000L or it).toInt() }
}
