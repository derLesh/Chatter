package me.lesh.chatter.emotes

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import me.lesh.chatter.chat.AssetChanges
import me.lesh.chatter.chat.EmoteSource
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.net.BttvEmote
import me.lesh.chatter.net.FfzEmote
import me.lesh.chatter.net.FfzRoomInfo
import me.lesh.chatter.net.HttpException
import me.lesh.chatter.net.ServiceTrouble
import me.lesh.chatter.net.SevenTvActiveEmote
import me.lesh.chatter.net.SevenTvSetApi
import me.lesh.chatter.net.SevenTvSetState
import me.lesh.chatter.net.ThirdPartyEmoteApi
import me.lesh.chatter.net.TrustedImages
import me.lesh.chatter.net.TwitchEmoteApi
import me.lesh.chatter.net.retryTransient
import java.time.OffsetDateTime
import java.util.concurrent.ConcurrentHashMap

/**
 * All emotes the app knows, keyed by the exact word that triggers them. Lookups are plain map gets,
 * so parsing a message is O(words).
 */
class EmoteRepository(
    private val helix: TwitchEmoteApi,
    private val thirdParty: ThirdPartyEmoteApi,
    private val trouble: ServiceTrouble = ServiceTrouble(),
    /** The providers the user has switched on; the others are never asked. */
    private val providersOn: () -> Set<EmoteProvider> = { EmoteProvider.entries.toSet() },
    /** Returns once [providersOn] is what the user chose: right after the start it still holds every provider. */
    private val awaitSettings: suspend () -> Unit = {},
    /** The lists of the last start; none in tests. */
    private val files: EmoteListFiles? = null,
    /** The Twitch emotes each account may use, as last loaded; none in tests. */
    private val twitchFiles: TwitchEmoteFiles? = null,
    /** Tells whether 7TV sets changed; null in tests that do not need it. */
    private val sevenTvSetApi: SevenTvSetApi? = null,
    /** Gets each channel's FFZ room as it arrives, for the mod and VIP pictures in it. */
    private val onFfzRoom: (channelId: String, room: FfzRoomInfo?) -> Unit = { _, _ -> },
    /** Injected for tests. */
    private val now: () -> Long = System::currentTimeMillis,
) : EmoteSource {
    @Volatile private var global: ProviderEmotes = ProviderEmotes()
    @Volatile private var twitchUser: Map<String, Emote> = emptyMap()

    /** Whose emotes [twitchUser] holds, and when Twitch listed them, epoch ms; see [loadTwitchUserEmotes]. */
    @Volatile private var twitchUserOf: String? = null
    @Volatile private var twitchUserLoadedAt = 0L

    /** Whose [loadTwitchUserEmotes] is through, with emotes or without; until then [refreshTwitchUserEmotes] stays out of its way. */
    @Volatile private var twitchUserFirstLoadOf: String? = null
    /** The last load of the emotes or of their channels' names, if it failed. */
    @Volatile private var twitchUserFailure: TwitchUserFailure? = null

    /** One load of the account's emotes at a time: each takes twenty requests and more. */
    private val twitchUserLock = Mutex()

    /** Guards the account files, [twitchUserForgotten] and [twitchUsersForgotten]. */
    private val twitchFileLock = Any()

    /** Goes up whenever the account emotes are forgotten, so a load still on its way keeps nothing. */
    @Volatile private var twitchUserForgotten = 0

    /** The same for one account taken off the phone, by user id: the next one's load goes on. */
    private val twitchUsersForgotten = ConcurrentHashMap<String, Int>()
    private val channels = ConcurrentHashMap<String, ProviderEmotes>()
    private val channelLock = Any()

    /** One channel list is written at a time; taken before [channelLock], never within it. */
    private val fileLock = Any()
    private val channelLifetimes = HashMap<String, Any>()
    /** Twitch follower emotes the user may use, by channel id. */
    private val channelTwitch = ConcurrentHashMap<String, Map<String, Emote>>()

    /** User ids by the channel whose follower emotes Twitch still owes them. Changed under [channelLock]. */
    private val followerEmotesMissing = ConcurrentHashMap<String, String>()

    /**
     * Goes up whenever another account may take over, so follower emotes still on their way for the
     * previous one are dropped. Written under [channelLock].
     */
    @Volatile var accountChanges = 0
        private set

    /** Names and avatars of the channels the Twitch emotes belong to, by id; see [loadOwners]. */
    private val ownerProfiles = ConcurrentHashMap<String, EmoteOwner>()

    /** Channels Twitch answered without, such as suspended ones; asked for again with the next list only. */
    private val ownersNotFound = ConcurrentHashMap.newKeySet<String>()

    /** Channels the user has sub emotes of, by id. */
    @Volatile private var subscribedChannels: Set<String> = emptySet()

    /** The channels the Twitch emotes belong to, by channel id, marked where the user is subscribed. */
    val twitchOwners: Map<String, EmoteOwner>
        get() = ownerProfiles.mapValues { (id, owner) -> if (id in subscribedChannels) owner.copy(subscribed = true) else owner }

    /** When FFZ and BTTV, as far as switched on, last answered for a channel in one load; see [refreshChannel]. */
    private val lastFullLoad = ConcurrentHashMap<String, Long>()

    /** 7TV ids per Twitch channel id, for EventAPI live updates. */
    private val sevenTvSets = ConcurrentHashMap<String, String>()
    private val sevenTvUsers = ConcurrentHashMap<String, String>()

    /** The state of each channel's 7TV set when its emotes were loaded, where 7TV told; see [outdatedSevenTv]. */
    private val sevenTvStates = ConcurrentHashMap<String, SevenTvSetState>()

    /**
     * The set each channel's 7TV emotes were last loaded from in full, for its file: the one read from
     * there until 7TV answers, see [unchangedSinceLastStart]. Changed under [channelLock].
     */
    private val sevenTvKept = ConcurrentHashMap<String, KeptSevenTv>()

    /** Channels of a start waiting for the state of their 7TV set; see [stateOfKeptSet]. Guarded by [channelLock]. */
    private val setStateAsks = ArrayList<SetStateAsk>()

    /** One request for them at a time; those that come meanwhile share the next. */
    private val setStateLock = Mutex()

    /**
     * Per channel the newest load that asked 7TV and has not finished. Loads overlap, e.g. a full one
     * still waiting for BTTV while a set switch is fetched, and only the newest may set the 7TV
     * emotes. Guarded by [channelLock].
     */
    private val sevenTvLoads = HashMap<String, SevenTvLoad>()
    private val globalLock = Mutex()

    /**
     * What is being asked right now, by the lifetime of a channel or [globalLock], so that
     * [retryMissing] does not ask it a second time meanwhile.
     */
    private val asking = ConcurrentHashMap.newKeySet<Pair<Any, EmoteProvider>>()

    /**
     * Providers whose global emotes are missing: all of them before the first load, afterwards the
     * ones that did not answer or are switched off. [retryMissing] asks those switched on.
     */
    @Volatile private var globalMissing: Set<EmoteProvider> = THIRD_PARTY

    /**
     * False until global emotes were requested at all, so an app that has not started loading does
     * not count as waiting for a provider.
     */
    @Volatile private var globalAsked = false

    /** The same per channel. */
    private val channelMissing = ConcurrentHashMap<String, Set<EmoteProvider>>()

    /**
     * Channels whose first load has finished. Until then a channel owes every provider, so a message
     * built meanwhile stays rebuildable.
     */
    private val answered = ConcurrentHashMap.newKeySet<String>()

    /** Increments on every change, so the picker and autocomplete can refresh. */
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    private val _globalVersion = MutableStateFlow(0)
    /**
     * Increments when the emotes outside any channel change: the global ones and the account's
     * Twitch emotes. Whispers show only these, so a channel's change need not draw them again.
     */
    val globalVersion: StateFlow<Int> = _globalVersion

    private val _waitingForProvider = MutableStateFlow(false)
    /** True while a provider still owes emotes, or Twitch a channel's follower emotes. */
    val waitingForProvider: StateFlow<Boolean> = _waitingForProvider

    private val changes = AssetChanges()
    /** Latest arrivals by Twitch channel id; null means global emotes. */
    val arrived = changes.arrived

    override fun revision(channelId: String?): Long = changes.revision(channelId)

    /** Third-party emote for a word, channel before global. */
    override fun lookup(channelId: String?, word: String): Emote? =
        providersOn().let { on -> channelId?.let { channels[it]?.find(word, on) } ?: global.find(word, on) }

    /** Twitch emote the logged-in user owns, for rendering their own echoed messages. */
    override fun lookupOwnTwitch(channelId: String?, word: String): Emote? =
        twitchUser[word] ?: channelId?.let { channelTwitch[it]?.get(word) }
            ?: TwitchSmileys.typedBy(word)?.let { twitchUser[it] }

    /** All providers have answered for [channelId], so a message built now will not change. */
    override fun complete(channelId: String?): Boolean =
        globalMissing.thatAreOn().isEmpty() &&
            (channelId == null || (channelId in answered && channelMissing[channelId].orEmpty().thatAreOn().isEmpty()))

    /**
     * Everything the user can type in a channel, for autocomplete and the picker. Weaker sources go
     * in first and are overwritten (global before channel, third party before Twitch), the same
     * order a message is rendered in.
     */
    fun available(channelId: String?): List<Emote> {
        val result = LinkedHashMap<String, Emote>()
        val on = providersOn()
        result.putAll(global.byName(on))
        channelId?.let { channels[it] }?.let { result.putAll(it.byName(on)) }
        twitchUser.values.forEach { result[it.name] = it }
        channelId?.let { channelTwitch[it] }?.values?.forEach { result[it.name] = it }
        return result.values.toList()
    }

    /** The names the 7TV emote [emoteId] has in the emote set loaded for [channelId]; empty if it is not in it. */
    fun sevenTvNames(channelId: String, emoteId: String): List<String> =
        channels[channelId]?.sevenTv?.values?.filter { it.id == emoteId }?.map { it.name }.orEmpty()

    /** Every emote held in memory, counted once per channel it is loaded for. */
    fun loadedCount(): Int =
        global.byName.size + twitchUser.size +
            channels.values.sumOf { it.byName.size } + channelTwitch.values.sumOf { it.size }

    /** Asks the providers that still owe global emotes; no request once all are loaded. */
    suspend fun loadGlobal() {
        loadGlobal(wanted = null)
    }

    /**
     * Asks [wanted] for their global emotes, those switched on, or without it the ones still missing
     * once an earlier load is done. Returns the ones that did not answer.
     */
    private suspend fun loadGlobal(wanted: Set<EmoteProvider>?): Set<EmoteProvider> = globalLock.withLock {
        globalAsked = true
        val candidates = wanted ?: globalMissing
        // Before the settings are waited for, as messages may already show them.
        if (global.byName.isEmpty() && candidates.thatAreOn().isNotEmpty()) restoreGlobal()
        awaitSettings()
        val asked = candidates.thatAreOn()
        if (asked.isEmpty()) return@withLock emptySet()
        val answers = ask(globalLock, asked, showEarly = ::showGlobalEarly) { fetchGlobal(it) }
        val before = global
        val loaded = before.merge(answers)
        val changed = before.byName != loaded.emotes.byName
        global = loaded.emotes
        if (changed || before.early) files?.write(EmoteListFiles.GLOBAL, KeptEmotes(loaded.emotes))
        AppLog.d(TAG, "Global emotes: ${loaded.emotes.counts()}${failedText(loaded.failed)}")
        if (changed) changes.changed()
        globalMissing = globalMissing - asked + loaded.failed
        updateWaiting()
        globalChanged()
        loaded.failed
    }

    private fun showGlobalEarly(answers: Map<EmoteProvider, List<Emote>?>): Unit = synchronized(channelLock) {
        global = global.withEarly(answers, providersOn()) ?: return
        changes.changed()
        globalChanged()
    }

    /** Until the providers answer, the global emotes of the last start. */
    private fun restoreGlobal() {
        val kept = files?.read(EmoteListFiles.GLOBAL) ?: return
        global = kept.emotes
        changes.changed()
        globalChanged()
    }

    /**
     * Puts the channel's emotes of the last start in place until the providers answer, so its
     * messages get their emotes right away. True if there are any, kept or loaded.
     */
    fun restoreChannel(channelId: String): Boolean {
        if (channels.containsKey(channelId)) return true
        val kept = files?.read(channelId) ?: return false
        synchronized(channelLock) {
            channelLifetimes.getOrPut(channelId) { Any() }
            if (channels.putIfAbsent(channelId, kept.emotes) == null) {
                kept.sevenTv?.let { sevenTvKept[channelId] = it }
                changes.changed(channelId)
                _version.update { it + 1 }
            }
        }
        return true
    }

    /**
     * Asks every provider switched on again, whatever was loaded: the global emotes, those of
     * [channelIds] and the Twitch emotes of [userId]. Returns the providers that did not answer.
     */
    suspend fun reload(channelIds: Collection<String>, userId: String?): Set<EmoteProvider> = coroutineScope {
        // Whoever asks for this wants the 7TV sets themselves, not to hear that they did not change.
        synchronized(channelLock) { channelIds.forEach(sevenTvKept::remove) }
        val twitch = async { userId == null || reloadTwitchUserEmotes(userId) }
        val global = async { loadGlobal(THIRD_PARTY) }
        val channels = channelIds.map { id ->
            async {
                loadChannel(id, userId)
                loadFollowerEmoteOwner(id)
                channelMissing[id].orEmpty().thatAreOn()
            }
        }
        val failed = global.await() + channels.awaitAll().flatten()
        if (twitch.await()) failed else failed + EmoteProvider.Twitch
    }

    /**
     * The Twitch emotes [userId] may use. Those of the last load show at once, and while they are
     * fresh Twitch is not asked: it lists them in pages, twenty requests and more, right when the
     * channels load. Older ones are asked for once the channels had their turn.
     */
    suspend fun loadTwitchUserEmotes(userId: String) {
        val forgotten = timesForgotten(userId)
        val loadedAt = twitchUserLock.withLock { restoreTwitchUser(userId) }
        when {
            loadedAt == null -> fetchTwitchUserEmotes(userId, unlessFresh = false)
            twitchFresh(loadedAt) -> Unit
            else -> {
                delay(TWITCH_USER_REFRESH_DELAY_MS)
                fetchTwitchUserEmotes(userId, unlessFresh = true)
            }
        }
        synchronized(twitchFileLock) { if (forgotten == timesForgotten(userId)) twitchUserFirstLoadOf = userId }
    }

    /**
     * Asks Twitch again if the emotes of [userId] are missing or no longer fresh, or for the names of
     * their channels if only those are missing. Meant for every return to the app: while Twitch keeps
     * failing it asks with growing pauses only.
     */
    suspend fun refreshTwitchUserEmotes(userId: String) {
        if (!twitchUserLock.tryLock()) return
        try {
            // Read before the check, so a switch to another account right after it drops the answer.
            val forgotten = timesForgotten(userId)
            if (twitchUserFirstLoadOf != userId || twitchUserPaused()) return
            when {
                twitchUserOf != userId || !twitchFresh(twitchUserLoadedAt) -> askForTwitchUserEmotes(userId, forgotten)
                unnamed(twitchUserOwners()).isNotEmpty() -> if (nameTwitchUserOwners(userId, forgotten)) {
                    twitchUserFailure = null
                    keepTwitchUser(userId, forgotten)
                }
            }
        } finally {
            twitchUserLock.unlock()
        }
    }

    private fun twitchUserPaused(): Boolean = twitchUserFailure?.let { now() - it.at in 0 until it.pauseMs } == true

    /** Twitch can be reached again, so a pause of [refreshTwitchUserEmotes] that only came from a lost network ends. */
    fun networkIsBack() {
        if (twitchUserFailure?.answered == false) twitchUserFailure = null
    }

    /** Asks Twitch for the emotes [userId] may use, whatever is kept; for a reload the user asked for. False if it did not answer. */
    suspend fun reloadTwitchUserEmotes(userId: String): Boolean = fetchTwitchUserEmotes(userId, unlessFresh = false)

    /** False if Twitch did not answer. */
    private suspend fun fetchTwitchUserEmotes(userId: String, unlessFresh: Boolean): Boolean = twitchUserLock.withLock {
        if (unlessFresh && twitchUserOf == userId && twitchFresh(twitchUserLoadedAt)) true
        else askForTwitchUserEmotes(userId, timesForgotten(userId))
    }

    /** Called with [twitchUserLock] held. False if Twitch did not answer. */
    private suspend fun askForTwitchUserEmotes(userId: String, forgotten: Int): Boolean {
        val list = try {
            helix.userEmotes(userId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpException) {
            noteTwitchUserFailure(userId, forgotten, e, answered = true)
            return false
        } catch (e: Exception) {
            noteTwitchUserFailure(userId, forgotten, e, answered = false)
            return false
        }
        val emotes = list.associate {
            val owner = twitchOwnerId(it.ownerId)
            val name = TwitchSmileys.nameOf(it.name)
            name to Emote(name, it.id, twitchEmoteUrl(it.id), EmoteProvider.Twitch, isChannel = owner != null, ownerId = owner)
        }
        // Follower and bits emotes come from channels too, but only sub emotes mean a sub.
        val subscribed = list.filter { it.emoteType == "subscriptions" }.mapNotNullTo(HashSet()) { twitchOwnerId(it.ownerId) }
        synchronized(twitchFileLock) {
            if (forgotten != timesForgotten(userId)) return true
            twitchUserFailure = null
            twitchUser = emotes
            subscribedChannels = subscribed
            twitchUserOf = userId
            twitchUserLoadedAt = now()
        }
        AppLog.d(TAG, "Twitch emotes the account may use: ${twitchUser.size}, subs in ${subscribedChannels.size} channel(s)")
        globalChanged()
        ownersNotFound.clear()
        nameTwitchUserOwners(userId, forgotten)
        keepTwitchUser(userId, forgotten)
        return true
    }

    private fun twitchUserOwners(): Set<String> = twitchUser.values.mapNotNullTo(HashSet()) { it.ownerId }

    /** False if Twitch did not answer. */
    private suspend fun nameTwitchUserOwners(userId: String, forgotten: Int): Boolean = try {
        askForOwners(twitchUserOwners())
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: HttpException) {
        noteTwitchUserFailure(userId, forgotten, e, answered = true)
        false
    } catch (e: Exception) {
        noteTwitchUserFailure(userId, forgotten, e, answered = false)
        false
    }

    private fun noteTwitchUserFailure(userId: String, forgotten: Int, e: Exception, answered: Boolean) {
        AppLog.w(TAG, "Loading Twitch user emotes or their channels failed: ${e.message}")
        synchronized(twitchFileLock) {
            if (forgotten == timesForgotten(userId)) {
                twitchUserFailure = TwitchUserFailure(now(), (twitchUserFailure?.inARow ?: 0) + 1, answered)
            }
        }
    }

    private class TwitchUserFailure(
        val at: Long,
        val inARow: Int,
        /** False without a network, for example. */
        val answered: Boolean,
    ) {
        /** None after the first: it is often only one request that went wrong. */
        val pauseMs = if (inARow == 1) 0L
        else (TWITCH_USER_FIRST_PAUSE_MS shl (inARow - 2).coerceAtMost(10)).coerceAtMost(TWITCH_USER_LONGEST_PAUSE_MS)
    }

    /** Puts the emotes of [userId]'s last load in place, unless they are there. Returns when Twitch listed them. */
    private fun restoreTwitchUser(userId: String): Long? {
        if (twitchUserOf == userId) return twitchUserLoadedAt
        val forgotten = timesForgotten(userId)
        val kept = twitchFiles?.read(userId) ?: return null
        synchronized(twitchFileLock) {
            if (forgotten != timesForgotten(userId)) return null
            twitchUser = kept.emotes.associateBy { it.name }
            subscribedChannels = kept.subscribed
            kept.owners.associateByTo(ownerProfiles) { it.id }
            twitchUserOf = userId
            twitchUserLoadedAt = kept.loadedAt
        }
        AppLog.d(TAG, "Twitch emotes the account may use, kept: ${twitchUser.size}")
        globalChanged()
        return kept.loadedAt
    }

    private fun keepTwitchUser(userId: String, forgotten: Int) {
        val files = twitchFiles ?: return
        val kept = KeptTwitchEmotes(
            emotes = twitchUser.values.toList(),
            subscribed = subscribedChannels,
            owners = twitchUserOwners().mapNotNull { ownerProfiles[it] },
            loadedAt = twitchUserLoadedAt,
        )
        synchronized(twitchFileLock) { if (forgotten == timesForgotten(userId)) files.write(userId, kept) }
    }

    /** Deletes the kept Twitch emotes of [userIds], or of every account for null. Those in memory stay. */
    fun forgetTwitchUserEmotes(userIds: Set<String>?) = synchronized(twitchFileLock) {
        if (userIds == null) {
            twitchUserForgotten++
            twitchFiles?.clear()
        } else {
            userIds.forEach {
                twitchUsersForgotten.merge(it, 1, Int::plus)
                twitchFiles?.delete(it)
            }
        }
    }

    private fun timesForgotten(userId: String) = twitchUserForgotten + (twitchUsersForgotten[userId] ?: 0)

    /** Whether the account's emotes listed at [loadedAt] are recent enough not to ask again. */
    private fun twitchFresh(loadedAt: Long) = now() - loadedAt in 0 until TWITCH_USER_FRESH_MS

    /** Asks Twitch for the channels in [ids] not known yet, for the picker's channel groups. */
    private suspend fun loadOwners(ids: Set<String>) {
        safe("emote channels") { askForOwners(ids) }
    }

    private suspend fun askForOwners(ids: Set<String>) {
        val missing = unnamed(ids)
        if (missing.isEmpty()) return
        val users = helix.usersById(missing.toList())
        ownersNotFound += missing - users.mapTo(HashSet()) { it.id }
        users.associateTo(ownerProfiles) { it.id to EmoteOwner(it.id, it.displayName.ifEmpty { it.login }, it.profileImageUrl.ifEmpty { null }) }
        _version.update { it + 1 }
    }

    private fun unnamed(ids: Set<String>): Set<String> = ids - ownerProfiles.keys - ownersNotFound

    /**
     * Third-party channel emotes, plus the channel's Twitch follower emotes if [userId] follows,
     * whose owner [loadFollowerEmoteOwner] looks up. [wanted] limits the load to some providers;
     * [retryMissing] uses it to ask only the silent ones.
     */
    suspend fun loadChannel(
        channelId: String,
        userId: String?,
        wanted: Set<EmoteProvider> = THIRD_PARTY,
    ) = loadChannel(channelId, userId, wanted, expectedLifetime = null)

    private suspend fun loadChannel(
        channelId: String,
        userId: String?,
        wanted: Set<EmoteProvider>,
        expectedLifetime: Any?,
        sevenTvState: SevenTvSetState? = null,
    ): Unit = coroutineScope {
        val account = accountChanges
        if (expectedLifetime == null) restoreChannel(channelId)
        val lifetime = synchronized(channelLock) {
            if (expectedLifetime != null && channelLifetimes[channelId] !== expectedLifetime) return@coroutineScope
            channelLifetimes.getOrPut(channelId) { Any() }
        }
        val follower = launch { if (userId != null) loadFollowerEmotes(channelId, userId, account, lifetime) }
        awaitSettings()
        val asked = wanted.thatAreOn()
        var sevenTvLoad: SevenTvLoad? = null
        // Registered with the lifetime check, so a load of a channel removed meanwhile cannot outrank
        // the load of its rejoin.
        synchronized(channelLock) {
            if (channelLifetimes[channelId] !== lifetime) return@coroutineScope
            if (EmoteProvider.SevenTv in asked) sevenTvLoad = SevenTvLoad(sevenTvState).also { sevenTvLoads[channelId] = it }
        }
        try {
            loadChannelFrom(channelId, follower, asked, lifetime, sevenTvLoad)
        } finally {
            synchronized(channelLock) { if (sevenTvLoad != null && sevenTvLoads[channelId] === sevenTvLoad) sevenTvLoads.remove(channelId) }
        }
    }

    private suspend fun loadChannelFrom(
        channelId: String,
        follower: Job,
        asked: Set<EmoteProvider>,
        lifetime: Any,
        sevenTvLoad: SevenTvLoad?,
    ) = coroutineScope {
        // Taken over with the emotes, so a load cancelled in between leaves both as they were.
        var sevenTvIds: SevenTvIds? = null
        val answers = ask(lifetime, asked, alongside = follower, showEarly = { showEarly(channelId, it, lifetime, sevenTvLoad) }) {
            fetchChannel(channelId, it, lifetime, sevenTvLoad?.state) { ids -> sevenTvIds = ids }
        }
        // Merged into the current emotes once the answers are in, not into a snapshot from before
        // the request. Otherwise a 7TV change or another provider's retry finishing in between is
        // lost.
        val toKeep = synchronized(channelLock) {
            if (channelLifetimes[channelId] !== lifetime) return@coroutineScope
            // A refresh replaced by a newer one is cancelled; it may have got here after its last await.
            ensureActive()
            // A newer load asked 7TV too; it decides 7TV's emotes and whether 7TV still owes them.
            val outdated = sevenTvLoad != null && sevenTvLoads[channelId] !== sevenTvLoad
            val taken = if (outdated) answers - EmoteProvider.SevenTv else answers
            val takenFrom = if (outdated) asked - EmoteProvider.SevenTv else asked
            // 7TV's answer may be from before pushes that came while it was on its way; they are
            // applied again on top of it, in order, which ends the same whether it was or not.
            val missedPushes = if (taken[EmoteProvider.SevenTv] == null) emptyList() else
                sevenTvLoad?.pushes.orEmpty().filter { it.setId == sevenTvIds?.set }
            var changed = false
            var shownEarly = false
            var failed = emptySet<EmoteProvider>()
            val merged = channels.compute(channelId) { _, current ->
                shownEarly = current?.early == true
                val result = (current ?: ProviderEmotes()).merge(taken)
                failed = result.failed
                val known = if (missedPushes.isEmpty()) emptyMap() else
                    (current?.sevenTv.orEmpty().values + result.emotes.sevenTv.values).associateBy { it.id }
                missedPushes.fold(result.emotes) { emotes, push -> emotes.withPush(push, known) }
                    .also { changed = current?.byName != it.byName }
            }
            AppLog.d(TAG, "Emotes of ${AppLog.hidden("channel id $channelId", "a channel")}: ${merged?.counts()}${failedText(failed)}")
            if (changed) changes.changed(channelId)
            // Providers not asked this time keep their previous state; before the first load that is
            // missing, so one switched on later is loaded then.
            var owed = emptySet<EmoteProvider>()
            val missing = channelMissing.compute(channelId) { _, before ->
                owed = before ?: THIRD_PARTY
                owed - takenFrom + failed
            }.orEmpty()
            val keptBefore = sevenTvKept[channelId]
            if (!outdated) sevenTvIds?.let { (set, user, state, kept) ->
                if (kept != null) sevenTvKept[channelId] = kept else sevenTvKept.remove(channelId)
                if (state != null) sevenTvStates[channelId] = state else sevenTvStates.remove(channelId)
                if (set != null) sevenTvSets[channelId] = set else sevenTvSets.remove(channelId)
                if (user != null) sevenTvUsers[channelId] = user else sevenTvUsers.remove(channelId)
            }
            // A load of some providers does not make the others current.
            if (missing.thatAreOn().isEmpty() && takenFrom.containsAll(WITHOUT_PUSHES.thatAreOn())) lastFullLoad[channelId] = now()
            answered.add(channelId)
            updateWaiting()
            _version.update { it + 1 }
            // The set's new state too, with the same emotes: the next start compares it.
            changed || shownEarly || sevenTvKept[channelId] != keptBefore
        }
        // Outside the lock: a pushed 7TV change must not wait for the disk.
        if (toKeep && files != null) synchronized(fileLock) {
            // Not from a load of before the channel was removed and joined again.
            val current = synchronized(channelLock) {
                channels[channelId]?.takeIf { channelLifetimes[channelId] === lifetime }?.let { KeptEmotes(it, sevenTvKept[channelId]) }
            }
            current?.let { files.write(channelId, it) }
        }
    }

    private fun showEarly(
        channelId: String,
        answers: Map<EmoteProvider, List<Emote>?>,
        lifetime: Any,
        sevenTvLoad: SevenTvLoad?,
    ): Unit = synchronized(channelLock) {
        if (channelLifetimes[channelId] !== lifetime) return
        val taken = if (sevenTvLoads[channelId] === sevenTvLoad) answers else answers - EmoteProvider.SevenTv
        channels[channelId] = (channels[channelId] ?: ProviderEmotes()).withEarly(taken, providersOn()) ?: return
        changes.changed(channelId)
        _version.update { it + 1 }
    }

    /**
     * Asks only the providers that did not answer, and those just switched on. Returns true if one
     * of them is back; [arrived] tells the chat too. Twitch is asked for a channel's follower emotes
     * only where it did not answer. What another load is asking already is left to it.
     */
    suspend fun retryMissing(): Boolean {
        // A provider switched off since is no longer waited for.
        updateWaiting()
        var recovered = false
        coroutineScope {
            if (globalAsked) launch {
                unlessAsked(globalLock, globalMissing.thatAreOn()) {
                    val before = globalMissing
                    loadGlobal()
                    if (globalMissing != before) recovered = true
                }
            }
            // Over a copy: loading writes into this map.
            val pending = synchronized(channelLock) {
                channelMissing.keys.mapNotNull { id -> channelLifetimes[id]?.let { id to it } }
            }
            pending.forEach { (channelId, lifetime) ->
                // Read when it is the channel's turn: another load may have brought them meanwhile.
                unlessAsked(lifetime, channelMissing[channelId].orEmpty().thatAreOn()) { missing ->
                    loadChannel(channelId, userId = null, wanted = missing, expectedLifetime = lifetime)
                    if (!channelMissing[channelId].orEmpty().containsAll(missing)) recovered = true
                }
            }
        }
        val account = accountChanges
        coroutineScope {
            followerEmotesMissing.forEach { (channelId, userId) ->
                launch {
                    unlessAsked(channelId to userId, setOf(EmoteProvider.Twitch)) { loadFollowerEmotes(channelId, userId, account) }
                }
            }
        }
        return recovered
    }

    /** Runs [load] with those of [providers] nobody is asking in [scope] yet, if there are any. */
    private inline fun unlessAsked(scope: Any, providers: Set<EmoteProvider>, load: (Set<EmoteProvider>) -> Unit) {
        val mine = providers.filterTo(HashSet()) { asking.add(scope to it) }
        try {
            if (mine.isNotEmpty()) load(mine)
        } finally {
            mine.forEach { asking.remove(scope to it) }
        }
    }

    /**
     * Updates a channel's FFZ and BTTV emotes after the app was away, unless they were loaded
     * recently: they rarely change, so asking for every channel on each return would be a lot of
     * requests for nothing. 7TV has [outdatedSevenTv]. A failed load is retried at once, 7TV's too.
     * While the first load still runs there is nothing to update.
     */
    suspend fun refreshChannel(channelId: String) {
        val lifetime = synchronized(channelLock) { channelLifetimes[channelId].takeIf { channelId in answered } } ?: return
        val last = lastFullLoad[channelId]
        val owed = channelMissing[channelId].orEmpty().thatAreOn()
        if (owed.isEmpty() && last != null && now() - last < RELOAD_AFTER_MS) return
        loadChannel(channelId, null, WITHOUT_PUSHES + owed, expectedLifetime = lifetime)
    }

    /**
     * The channels whose 7TV set is not the one loaded any more, or was changed since: while there was
     * no connection to push it. One small request for all channels, where the sets themselves are up
     * to 300 kB each and 7TV sends them again in full. A change that was pushed counts too, so one
     * lost on the way is made up for. Each with its state now, for [refreshSevenTv]; null if 7TV does
     * not answer.
     */
    suspend fun outdatedSevenTv(): Map<String, SevenTvSetState?>? {
        if (sevenTvSetApi == null || EmoteProvider.SevenTv !in providersOn()) return emptyMap()
        // The others still wait for their first answer, or owe one and are asked again anyway.
        val loaded = synchronized(channelLock) {
            channelLifetimes.filterKeys { it in answered && EmoteProvider.SevenTv !in channelMissing[it].orEmpty() }
        }
        if (loaded.isEmpty()) return emptyMap()
        val states = querySevenTvSets(loaded) ?: return null
        if (EmoteProvider.SevenTv !in providersOn()) return emptyMap()
        return synchronized(channelLock) {
            loaded.filter { (id, lifetime) -> channelLifetimes[id] === lifetime && sevenTvStates[id] != states[id] }
                .keys.associateWith { states[it] }
        }.also { AppLog.d(TAG, "7TV sets changed in ${it.size} of ${loaded.size} channel(s)") }
    }

    /**
     * Asks 7TV alone for a channel's emote set, whenever it was loaded: after the EventAPI was
     * away, or when the channel switched sets. The other providers are not affected by either.
     * [state] is the set's if it was just asked for.
     */
    suspend fun refreshSevenTv(channelId: String, state: SevenTvSetState? = null) {
        if (EmoteProvider.SevenTv !in providersOn()) return
        val lifetime = synchronized(channelLock) { channelLifetimes[channelId] } ?: return
        loadChannel(channelId, null, setOf(EmoteProvider.SevenTv), expectedLifetime = lifetime, sevenTvState = state)
    }

    /**
     * The follower emotes [userId] may use in an open channel, asked for alone after an account
     * switch. [account] is [accountChanges] from before [userId] was read, so nothing is loaded for
     * an account that was left since.
     */
    suspend fun loadFollowerEmotes(channelId: String, userId: String, account: Int) {
        val lifetime = synchronized(channelLock) { channelLifetimes[channelId] } ?: return
        if (loadFollowerEmotes(channelId, userId, account, lifetime)) _version.update { it + 1 }
        loadFollowerEmoteOwner(channelId)
    }

    /**
     * The channel's name and picture above its follower emotes in the picker, if there are any. On
     * its own, as the chat waits for the emotes but not for this.
     */
    suspend fun loadFollowerEmoteOwner(channelId: String) {
        if (channelTwitch.containsKey(channelId)) loadOwners(setOf(channelId))
    }

    /** Returns whether the channel's follower emotes changed. */
    private suspend fun loadFollowerEmotes(channelId: String, userId: String, account: Int, lifetime: Any): Boolean {
        if (accountChanges != account) return false
        val (emotes, usable) = try {
            val emotes = helix.channelEmotes(channelId).filter { it.emoteType == "follower" }
            // The broadcaster can always use their own emotes.
            emotes to (emotes.isNotEmpty() && (userId == channelId || helix.isFollowing(userId, channelId)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "Loading Twitch follower emotes failed: ${e.message}")
            // Without an answer what is there stays.
            synchronized(channelLock) {
                if (channelLifetimes[channelId] !== lifetime || accountChanges != account) return false
                if (mayAnswerLater(e)) followerEmotesMissing[channelId] = userId else followerEmotesMissing.remove(channelId)
                updateWaiting()
            }
            return false
        }
        return synchronized(channelLock) {
            if (channelLifetimes[channelId] !== lifetime || accountChanges != account) return false
            if (followerEmotesMissing.remove(channelId) != null) updateWaiting()
            if (usable) {
                val now = emotes.associate { it.name to Emote(it.name, it.id, twitchEmoteUrl(it.id), EmoteProvider.Twitch, isChannel = true, ownerId = channelId) }
                channelTwitch.put(channelId, now) != now
            } else {
                channelTwitch.remove(channelId) != null
            }
        }
    }

    /** Not when Twitch refuses, as for a login without the permission: it would each time. */
    private fun mayAnswerLater(e: Exception): Boolean =
        e !is HttpException || e.code == 401 && !e.missesScope || e.code == 429 || e.code >= 500

    /** EventAPI subscriptions: set changes and set switches of every channel. */
    fun sevenTvSubscriptions(): Set<SevenTvSubscription> {
        if (EmoteProvider.SevenTv !in providersOn()) return emptySet()
        return sevenTvSets.values.mapTo(HashSet()) { SevenTvSubscription.ofObject("emote_set.update", it) } +
            sevenTvUsers.values.map { SevenTvSubscription.ofObject("user.update", it) }
    }

    fun channelsForSevenTvSet(setId: String): List<String> = sevenTvSets.entries.filter { it.value == setId }.map { it.key }
    fun channelsForSevenTvUser(userId: String): List<String> = sevenTvUsers.entries.filter { it.value == userId }.map { it.key }

    /** Applies a pushed 7TV set change. Returns the added emotes. */
    fun applySevenTvUpdate(channelId: String, event: SevenTvEvent.EmoteSetUpdate): SevenTvUpdate = synchronized(channelLock) {
        // The set may have been switched since the event was routed here.
        if (channelId !in channelLifetimes || sevenTvSets[channelId] != event.setId) return SevenTvUpdate(emptyList(), needsReload = false)
        var lost = false
        // Atomic with other changes to the channel's emotes; see loadChannel.
        channels.compute(channelId) { _, existing -> (existing ?: ProviderEmotes()).withPush(event) { lost = true } }
        _version.update { it + 1 }
        return SevenTvUpdate(event.added.mapNotNull { it.toEmote(true) }, needsReload = lost)
    }

    /**
     * Keeps a pushed 7TV change for every 7TV load still on its way, before it is routed to the
     * channels by their current sets: a channel switching to a set another channel already uses
     * gets that set's changes only from here.
     */
    fun noteSevenTvPush(event: SevenTvEvent.EmoteSetUpdate) = synchronized(channelLock) {
        sevenTvLoads.values.forEach { it.pushes += event }
    }

    /**
     * Only the 7TV map changes, so a name another provider owns keeps resolving to it. Removing and
     * renaming check the emote's id: applied again over a newer answer, the name may already belong
     * to another emote. A rename without the picture then finds its emote in [known], by id, or
     * calls [lost] when it cannot.
     */
    private fun ProviderEmotes.withPush(
        event: SevenTvEvent.EmoteSetUpdate,
        known: Map<String, Emote> = emptyMap(),
        lost: () -> Unit = {},
    ): ProviderEmotes {
        val stv = HashMap(sevenTv)
        event.removed.forEach { if (stv[it.name]?.id == it.id) stv.remove(it.name) }
        event.renamed.forEach { (old, new) ->
            val before = stv[old.name]?.takeIf { it.id == old.id }
            if (before != null) stv.remove(old.name)
            // Under the new name already, from a newer answer, it keeps what that answer says about it.
            val renamed = new.toEmote(true)
                ?: (before ?: stv[new.name]?.takeIf { it.id == old.id } ?: known[old.id])?.copy(name = new.name)
            if (renamed != null) stv[new.name] = renamed else lost()
        }
        event.added.forEach { added -> added.toEmote(true)?.let { stv[it.name] = it } }
        return withSevenTv(stv)
    }

    /** Explicit removal also invalidates requests still on their way back. Its file goes once nobody writes it. */
    fun removeChannel(channelId: String) = synchronized(fileLock) {
        files?.delete(channelId)
        synchronized(channelLock) { forgetChannel(channelId) }
    }

    /** Only under [channelLock]. */
    private fun forgetChannel(channelId: String) {
        channelLifetimes.remove(channelId)
        channels.remove(channelId)
        channelTwitch.remove(channelId)
        followerEmotesMissing.remove(channelId)
        channelMissing.remove(channelId)
        changes.forget(channelId)
        answered.remove(channelId)
        lastFullLoad.remove(channelId)
        sevenTvSets.remove(channelId)
        sevenTvUsers.remove(channelId)
        sevenTvStates.remove(channelId)
        sevenTvKept.remove(channelId)
        sevenTvLoads.remove(channelId)
        updateWaiting()
        _version.update { it + 1 }
    }

    fun clear() = synchronized(channelLock) {
        channelLifetimes.clear()
        channels.clear()
        channelMissing.clear()
        answered.clear()
        updateWaiting()
        lastFullLoad.clear()
        sevenTvSets.clear()
        sevenTvUsers.clear()
        sevenTvStates.clear()
        sevenTvKept.clear()
        sevenTvLoads.clear()
        ownerProfiles.clear()
        ownersNotFound.clear()
        clearAccountEmotes()
    }

    /**
     * Takes away the emotes only the account that was reading may use, when another takes over: its
     * own and those it may use as a follower. The channels' emotes stay, and so does the file of its
     * own, for when it comes back.
     */
    fun clearAccountEmotes() = synchronized(channelLock) {
        accountChanges++
        channelTwitch.clear()
        followerEmotesMissing.clear()
        updateWaiting()
        synchronized(twitchFileLock) {
            twitchUserForgotten++
            twitchUser = emptyMap()
            twitchUserOf = null
            twitchUserLoadedAt = 0L
            twitchUserFirstLoadOf = null
            twitchUserFailure = null
            subscribedChannels = emptySet()
        }
        globalChanged()
    }

    private fun globalChanged() {
        _version.update { it + 1 }
        _globalVersion.update { it + 1 }
    }

    /**
     * Asks [wanted] concurrently and waits for [alongside] too; null for a provider that did not
     * answer. One that hangs takes half a minute to give up, so after [SHOWN_EARLY_AFTER_MS] the
     * answers that are in go to [showEarly], and later ones as they come.
     */
    private suspend fun ask(
        scope: Any,
        wanted: Set<EmoteProvider>,
        alongside: Job? = null,
        showEarly: (Map<EmoteProvider, List<Emote>?>) -> Unit,
        fetch: suspend (EmoteProvider) -> List<Emote>?,
    ): Map<EmoteProvider, List<Emote>?> = coroutineScope {
        val keys = wanted.mapTo(HashSet()) { scope to it }
        asking += keys
        try {
            val answers = wanted.associateWith { async { fetch(it) } }
            suspend fun show(some: Map<EmoteProvider, Deferred<List<Emote>?>>) {
                val emotes = some.mapValues { it.value.await() }
                // After the last answer the caller shows them all.
                if (alongside?.isActive == true || answers.values.any { it.isActive }) showEarly(emotes)
            }
            val early = launch {
                delay(SHOWN_EARLY_AFTER_MS)
                val (there, late) = answers.entries.partition { it.value.isCompleted }
                show(there.associate { it.toPair() })
                late.forEach { launch { show(mapOf(it.toPair())) } }
            }
            alongside?.join()
            answers.mapValues { it.value.await() }.also { early.cancelAndJoin() }
        } finally {
            asking -= keys
        }
    }

    private suspend fun fetchGlobal(provider: EmoteProvider): List<Emote>? = when (provider) {
        EmoteProvider.Ffz -> answer(provider) {
            thirdParty.ffzGlobal()
                .let { g -> g.defaultSets.flatMap { g.sets[it.toString()]?.emoticons.orEmpty() } }
                .mapNotNull { it.toEmote(false) }
        }
        EmoteProvider.Bttv -> answer(provider) { thirdParty.bttvGlobal().map { it.toEmote(false) } }
        EmoteProvider.SevenTv -> answer(provider) {
            thirdParty.sevenTvGlobal().emotes.orEmpty().mapNotNull { it.toEmote(false) }
        }
        // Twitch emotes come from Helix and belong to the account.
        EmoteProvider.Twitch -> null
    }

    private suspend fun fetchChannel(
        channelId: String,
        provider: EmoteProvider,
        lifetime: Any,
        knownState: SevenTvSetState?,
        onSevenTvIds: (SevenTvIds) -> Unit,
    ): List<Emote>? = when (provider) {
        EmoteProvider.Ffz -> answer(provider) {
            val room = thirdParty.ffzChannel(channelId)
            if (synchronized(channelLock) { channelLifetimes[channelId] === lifetime }) onFfzRoom(channelId, room?.room)
            room?.sets?.values?.flatMap { it.emoticons }?.mapNotNull { it.toEmote(true) }.orEmpty()
        }
        EmoteProvider.Bttv -> answer(provider) {
            thirdParty.bttvChannel(channelId)?.let { it.channelEmotes + it.sharedEmotes }?.map { it.toEmote(true) }.orEmpty()
        }
        EmoteProvider.SevenTv -> answer(provider) {
            suspend fun stateOfSet() = withTimeoutOrNull(SET_STATE_WAIT_MS) { querySevenTvSets(mapOf(channelId to lifetime))?.get(channelId) }
            val new = !channels.containsKey(channelId)
            // Before the emotes, not alongside: read after them, it could hide a change they lack.
            val stateBefore = knownState ?: when {
                sevenTvKept.containsKey(channelId) -> withTimeoutOrNull(KEPT_SET_STATE_WAIT_MS) { stateOfKeptSet(channelId, lifetime) }
                new -> null
                else -> stateOfSet()
            }
            if (provider !in providersOn() || synchronized(channelLock) { channelLifetimes[channelId] !== lifetime }) {
                return@answer null
            }
            unchangedSinceLastStart(channelId, stateBefore)?.let { (kept, emotes) ->
                onSevenTvIds(SevenTvIds(kept.set.setId, kept.userId, stateBefore, kept))
                return@answer emotes
            }
            val loadedAt = now()
            // Alongside for a new channel, whose messages wait for the emotes. A set that just changed
            // does not count then, as its state could be from after them.
            val (user, state) = if (!new || knownState != null) thirdParty.sevenTvChannel(channelId) to stateBefore else coroutineScope {
                val asked = async { stateOfSet() }
                thirdParty.sevenTvChannel(channelId) to asked.await()?.takeIf { it.updatedAt == null || settled(it, loadedAt) }
            }
            val set = user?.emoteSet?.id?.takeIf { it.isNotEmpty() }
            val userId = user?.user?.id?.takeIf { it.isNotEmpty() }
            val listed = user?.emoteSet?.emotes.orEmpty()
            val emotes = listed.mapNotNull { it.toEmote(true) }
            val stateOfLoaded = state?.takeIf { it.setId == set }
            // An answer with gaps, or from before a change, is not relied on for the next starts. An emote
            // deleted from 7TV is no gap: it can stay listed and counted for years, without a picture.
            val whole = emotes.isNotEmpty() && listed.all { it.data != null } && listed.size == stateOfLoaded?.emoteCount
            val kept = if (whole && stateOfLoaded != null && userId != null && settled(stateOfLoaded, loadedAt)) KeptSevenTv(stateOfLoaded, userId, loadedAt) else null
            onSevenTvIds(SevenTvIds(set, userId, stateOfLoaded, kept))
            emotes
        }
        EmoteProvider.Twitch -> null
    }

    /**
     * Whether a set was left alone long enough before [loadedAt]. 7TV may already tell of a change and
     * still send the emotes from before it, which would then pass as current.
     */
    private fun settled(set: SevenTvSetState, loadedAt: Long): Boolean {
        val changedAt = runCatching { OffsetDateTime.parse(set.updatedAt).toInstant().toEpochMilli() }.getOrNull() ?: return false
        return loadedAt - changedAt >= SET_SETTLED_AFTER_MS
    }

    /**
     * The emotes the last start left in the channel's file and their set, if 7TV says with [state] that it
     * is still that one. Only until 7TV has answered once: from then on pushes change the emotes, and
     * whoever asks again does so for a reason.
     */
    private fun unchangedSinceLastStart(channelId: String, state: SevenTvSetState?): Pair<KeptSevenTv, List<Emote>>? = synchronized(channelLock) {
        val emotes = channels[channelId]?.sevenTv?.values?.toList()
        val kept = sevenTvKept[channelId]?.takeIf { it.set == state }
        val recent = kept != null && now() - kept.loadedAt in 0 until FULL_SEVEN_TV_LOAD_EVERY_MS
        if (kept == null || emotes == null || !recent || sevenTvStates.containsKey(channelId)) null else kept to emotes
    }

    /**
     * The state of the set of a channel with kept 7TV emotes. A start asks for many at once; all that
     * come while a request runs go into the next one together.
     */
    private suspend fun stateOfKeptSet(channelId: String, lifetime: Any): SevenTvSetState? {
        val ask = SetStateAsk(channelId, lifetime)
        synchronized(channelLock) { setStateAsks += ask }
        try {
            return setStateLock.withLock {
                if (!ask.answered) {
                    val asks = synchronized(channelLock) { setStateAsks.filter { !it.answered } }
                    val states = querySevenTvSets(asks.associate { it.channelId to it.lifetime })
                    asks.forEach {
                        it.state = states?.get(it.channelId)
                        it.answered = true
                    }
                }
                ask.state
            }
        } finally {
            synchronized(channelLock) { setStateAsks -= ask }
        }
    }

    /** A previous batch or a retry delay can outlive a channel or the provider setting. */
    private suspend fun querySevenTvSets(loaded: Map<String, Any>): Map<String, SevenTvSetState>? {
        val api = sevenTvSetApi ?: return null
        val states = mutableMapOf<String, SevenTvSetState>()
        for (batch in loaded.keys.chunked(SETS_PER_QUERY)) {
            states += safe("7TV set states") {
                retryTransient("7TV set states") {
                    if (EmoteProvider.SevenTv !in providersOn()) return@retryTransient emptyMap()
                    val ids = synchronized(channelLock) { batch.filter { channelLifetimes[it] === loaded[it] } }
                    if (ids.isEmpty()) emptyMap() else api.activeSets(ids)
                }
            } ?: return null
        }
        return states
    }

    /** One provider's answer, or null. [ServiceTrouble] reports the outage once per run. */
    private suspend fun <T> answer(provider: EmoteProvider, block: suspend () -> T): T? = try {
        block().also { trouble.reachable(provider.label) }
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        AppLog.w(TAG, "Loading ${provider.label} failed: ${e.message}")
        trouble.report(provider.label)
        null
    }

    private fun updateWaiting() {
        _waitingForProvider.value = (globalAsked && globalMissing.thatAreOn().isNotEmpty()) ||
            channelMissing.values.any { it.thatAreOn().isNotEmpty() } || followerEmotesMissing.isNotEmpty()
    }

    private fun Set<EmoteProvider>.thatAreOn(): Set<EmoteProvider> = this intersect providersOn()

    private suspend fun <T> safe(what: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        AppLog.w(TAG, "Loading $what failed: ${e.message}")
        null
    }

    private fun BttvEmote.toEmote(channel: Boolean) = Emote(
        name = code, id = id,
        url = "https://cdn.betterttv.net/emote/$id/2x.webp",
        provider = EmoteProvider.Bttv,
        aspectRatio = if (width != null && height != null && height > 0) width.toFloat() / height else 1f,
        sizeKnown = width != null && height != null && height > 0,
        zeroWidth = !channel && code in BTTV_ZERO_WIDTH,
        isChannel = channel,
        author = user?.displayName?.ifEmpty { null },
        animated = animated,
    )

    /** Null if the picture is not on FFZ's own hosts; see [TrustedImages]. */
    private fun FfzEmote.toEmote(channel: Boolean): Emote? {
        val raw = animated?.let { it["2"] ?: it["1"] } ?: urls["2"] ?: urls["1"] ?: ""
        return Emote(
            name = name,
            id = id.toString(),
            url = TrustedImages.url(raw) ?: return null,
            provider = EmoteProvider.Ffz,
            aspectRatio = if (height > 0) width.toFloat() / height else 1f,
            isChannel = channel,
            author = owner?.displayName?.ifEmpty { null },
            modifier = if (modifier) modifierFlags else 0,
        )
    }

    private fun SevenTvActiveEmote.toEmote(channel: Boolean): Emote? {
        val host = data?.host ?: return null
        val file = host.files.firstOrNull { it.name.startsWith("1x") }
        // The host comes from 7TV; see [TrustedImages].
        val url = TrustedImages.url("${host.url}/2x.webp") ?: return null
        return Emote(
            name = name, id = id,
            url = url,
            provider = EmoteProvider.SevenTv,
            aspectRatio = if (file != null && file.height > 0) file.width.toFloat() / file.height else 1f,
            // Flag 1 on the active emote or 256 on the emote marks it zero-width.
            zeroWidth = (flags and 1) != 0 || (data.flags and 256) != 0,
            isChannel = channel,
            unlisted = !data.listed,
            author = data.owner?.displayName?.ifEmpty { null },
            animated = data.animated,
        )
    }

    private companion object {
        const val TAG = "EmoteRepository"

        /** 7TV refuses a query from 58 channels on. */
        const val SETS_PER_QUERY = 50

        /** The providers asked for emotes. Twitch is not one of them. */
        val THIRD_PARTY = setOf(EmoteProvider.Ffz, EmoteProvider.Bttv, EmoteProvider.SevenTv)

        /** Those that do not push their changes. */
        val WITHOUT_PUSHES = THIRD_PARTY - EmoteProvider.SevenTv

        /** Just before a new channel's messages show, which wait up to three seconds for the emotes. */
        const val SHOWN_EARLY_AFTER_MS = 2_500L

        const val SET_STATE_WAIT_MS = 2_000L

        /** Longer, as the kept emotes show meanwhile and the set would take a slow connection longer still. */
        const val KEPT_SET_STATE_WAIT_MS = 5_000L

        const val SET_SETTLED_AFTER_MS = 10 * 60_000L

        /** A change to an emote itself, such as a new owner or picture, does not show in the state of a set. */
        const val FULL_SEVEN_TV_LOAD_EVERY_MS = 7 * 24 * 60 * 60_000L

        /** How long a load of a channel's FFZ and BTTV emotes counts as current. */
        const val RELOAD_AFTER_MS = 15 * 60_000L

        /**
         * How long the account's Twitch emotes count as current. New ones, from a sub on another
         * device, come when the app is opened after that or with a reload by hand.
         */
        const val TWITCH_USER_FRESH_MS = 6 * 60 * 60_000L

        /** Older ones are asked for this long after the start, once the channels have loaded. */
        const val TWITCH_USER_REFRESH_DELAY_MS = 20_000L

        const val TWITCH_USER_FIRST_PAUSE_MS = 60_000L
        const val TWITCH_USER_LONGEST_PAUSE_MS = 30 * 60_000L

        val BTTV_ZERO_WIDTH = setOf(
            "SoSnowy",
            "IceCold",
            "SantaHat",
            "TopHat",
            "ReinDeer",
            "CandyCane",
            "cvMask",
            "cvHazmat",
        )
    }
}

/**
 * A pushed 7TV change as applied to one channel: the emotes it added, and whether the channel's set
 * should be asked again because a rename without the picture found nothing to rename.
 */
class SevenTvUpdate(val added: List<Emote>, val needsReload: Boolean)

/** A load of a channel that asked 7TV, its set's [state] if known before, and the 7TV pushes of any set that came while it ran. */
private class SevenTvLoad(val state: SevenTvSetState?) {
    val pushes = ArrayList<SevenTvEvent.EmoteSetUpdate>()
}

/**
 * A channel's active 7TV emote set and its 7TV account, as the EventAPI is subscribed to them; [state] for
 * [EmoteRepository.outdatedSevenTv], [kept] for the channel's file.
 */
private data class SevenTvIds(val set: String?, val user: String?, val state: SevenTvSetState?, val kept: KeptSevenTv?)

/** Its fields change only under [EmoteRepository]'s lock for these requests. */
private class SetStateAsk(val channelId: String, val lifetime: Any) {
    var state: SevenTvSetState? = null

    @Volatile var answered = false
}

private fun ProviderEmotes.counts() = "7TV ${sevenTv.size}, BTTV ${bttv.size}, FFZ ${ffz.size}"

private fun failedText(failed: Set<EmoteProvider>) =
    if (failed.isEmpty()) "" else ", no answer from ${failed.joinToString { it.label }}"

/**
 * The emotes of one scope (global or a channel), one map per provider.
 *
 * Providers can use the same name for different pictures, e.g. `susge` on BTTV and a Christmas
 * `susge` on 7TV. Like Chatterino and DankChat, FFZ wins over BTTV over 7TV. Keeping the maps apart
 * lets a pushed 7TV change be applied without taking over another provider's name.
 */
internal class ProviderEmotes(
    val ffz: Map<String, Emote> = emptyMap(),
    val bttv: Map<String, Emote> = emptyMap(),
    val sevenTv: Map<String, Emote> = emptyMap(),
    /** Holds emotes from [withEarly], which the file of the kept lists lacks. */
    val early: Boolean = false,
) {
    /** What each name resolves to with every provider on: weaker providers first, overwritten by stronger ones. */
    val byName: Map<String, Emote> = byName(ffz, bttv, sevenTv)

    /** The same with only the providers in [on]: one switched off must not hide another's emote of that name. */
    fun byName(on: Set<EmoteProvider>): Map<String, Emote> =
        if (on.containsAll(ALL)) byName
        else byName(ffz.takeIf { EmoteProvider.Ffz in on }, bttv.takeIf { EmoteProvider.Bttv in on }, sevenTv.takeIf { EmoteProvider.SevenTv in on })

    fun find(name: String, on: Set<EmoteProvider>): Emote? {
        val winner = byName[name] ?: return null
        if (winner.provider in on) return winner
        return bttv[name]?.takeIf { EmoteProvider.Bttv in on } ?: sevenTv[name]?.takeIf { EmoteProvider.SevenTv in on }
    }

    private fun byName(ffz: Map<String, Emote>?, bttv: Map<String, Emote>?, sevenTv: Map<String, Emote>?): Map<String, Emote> =
        HashMap<String, Emote>((sevenTv?.size ?: 0) + (bttv?.size ?: 0) + (ffz?.size ?: 0)).apply {
            sevenTv?.let(::putAll)
            bttv?.let(::putAll)
            ffz?.let(::putAll)
        }

    fun withSevenTv(emotes: Map<String, Emote>) = ProviderEmotes(ffz, bttv, emotes, early)

    /**
     * With the [answers] of a load that still waits for others, from providers without emotes here;
     * null if they add nothing. A name that shows an emote already keeps it: the answers still to
     * come may decide it, and it should not change twice.
     */
    fun withEarly(answers: Map<EmoteProvider, List<Emote>?>, on: Set<EmoteProvider>): ProviderEmotes? {
        val new = answers.filterKeys { of(it).isEmpty() }
            .mapValues { (_, emotes) -> emotes?.filter { find(it.name, on) == null } }
            .filterValues { !it.isNullOrEmpty() }
        if (new.isEmpty()) return null
        return merge(new).emotes.run { ProviderEmotes(ffz, bttv, sevenTv, early = true) }
    }

    private fun of(provider: EmoteProvider): Map<String, Emote> = when (provider) {
        EmoteProvider.Ffz -> ffz
        EmoteProvider.Bttv -> bttv
        EmoteProvider.SevenTv -> sevenTv
        EmoteProvider.Twitch -> emptyMap()
    }

    /**
     * Takes over a load's results: per asked provider its emotes, or null if it did not answer.
     *
     * A provider that did not answer (null, unlike an empty list) keeps its previous emotes, so an
     * outage does not turn them into plain text. Providers that were not asked keep theirs too.
     */
    fun merge(results: Map<EmoteProvider, List<Emote>?>) = Merged(
        emotes = ProviderEmotes(
            ffz = results[EmoteProvider.Ffz]?.byName() ?: this.ffz,
            bttv = results[EmoteProvider.Bttv]?.byName() ?: this.bttv,
            sevenTv = results[EmoteProvider.SevenTv]?.byName() ?: this.sevenTv,
        ),
        failed = results.filterValues { it == null }.keys,
    )

    /** The emotes to keep, and the providers that were asked and did not answer. */
    class Merged(val emotes: ProviderEmotes, val failed: Set<EmoteProvider>)

    private fun List<Emote>.byName(): Map<String, Emote> = associateBy { it.name }

    private companion object {
        val ALL = setOf(EmoteProvider.Ffz, EmoteProvider.Bttv, EmoteProvider.SevenTv)
    }
}
