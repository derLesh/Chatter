package me.lesh.chatter.emotes

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import me.lesh.chatter.chat.AssetChanges
import me.lesh.chatter.chat.EmoteSource
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.net.BttvEmote
import me.lesh.chatter.net.FfzEmote
import me.lesh.chatter.net.FfzRoomInfo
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
    /** The lists of the last start; none in tests. */
    private val files: EmoteListFiles? = null,
    /** The Twitch emotes each account may use, as last loaded; none in tests. */
    private val twitchFiles: TwitchEmoteFiles? = null,
    /** Tells whether 7TV sets changed; null in tests that do not need it. */
    private val sevenTvSetApi: SevenTvSetApi? = null,
    /** Gets each channel's FFZ room as it arrives, for the mod and VIP pictures in it. */
    private val onFfzRoom: (channelId: String, room: FfzRoomInfo?) -> Unit = { _, _ -> },
    /** Name and avatar of an open channel by its Twitch id, once they are known; saves asking Twitch. */
    private val openChannel: (channelId: String) -> EmoteOwner? = { null },
    /** Injected for tests. */
    private val now: () -> Long = System::currentTimeMillis,
) : EmoteSource {
    @Volatile private var global: ProviderEmotes = ProviderEmotes()
    @Volatile private var twitchUser: Map<String, Emote> = emptyMap()

    /** Whose emotes [twitchUser] holds, and when Twitch listed them, epoch ms; see [loadTwitchUserEmotes]. */
    @Volatile private var twitchUserOf: String? = null
    @Volatile private var twitchUserLoadedAt = 0L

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

    /** One channel file is read or written at a time; taken before [channelLock], never within it. */
    private val fileLock = Any()
    private val channelLifetimes = HashMap<String, Any>()
    /** Twitch follower emotes the user may use, by channel id. */
    private val channelTwitch = ConcurrentHashMap<String, Map<String, Emote>>()

    /** The follower emotes of each open channel and who follows it, for its file. Changed under [channelLock]. */
    private val followerKept = ConcurrentHashMap<String, KeptFollowerEmotes>()

    private val _unconfirmedFollows = MutableStateFlow<Set<UnconfirmedFollow>>(emptySet())
    /**
     * Channels with follower emotes where only an earlier start tells whether the account follows. To
     * be asked again with [confirmFollow] once the user can write there: Twitch sends a follower
     * emote as plain text after an unfollow.
     */
    val unconfirmedFollows: StateFlow<Set<UnconfirmedFollow>> = _unconfirmedFollows

    /**
     * Goes up whenever another account may take over, so follower emotes still on their way for the
     * previous one are dropped. Written under [channelLock].
     */
    @Volatile var accountChanges = 0
        private set

    /** When [accountChanges] last went up, or the app started, epoch ms. A follow known from before is asked about again. */
    @Volatile private var accountSince = now()

    /** Names and avatars of the channels the Twitch emotes belong to, by id; see [loadOwners]. */
    @Volatile private var ownerProfiles: Map<String, EmoteOwner> = emptyMap()
    private val ownerLock = Any()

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
    /** True while a provider still owes emotes. */
    val waitingForProvider: StateFlow<Boolean> = _waitingForProvider

    private val changes = AssetChanges()
    /** Latest arrivals by Twitch channel id; null means global emotes. */
    val arrived = changes.arrived

    override fun revision(channelId: String?): Long = changes.revision(channelId)

    /** Third-party emote for a word, channel before global. */
    override fun lookup(channelId: String?, word: String): Emote? =
        channelId?.let { channels[it]?.byName?.get(word) } ?: global.byName[word]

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
        global.byName.values.forEach { result[it.name] = it }
        channelId?.let { channels[it] }?.byName?.values?.forEach { result[it.name] = it }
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
        val asked = (wanted ?: globalMissing).thatAreOn()
        if (asked.isEmpty()) return@withLock emptySet()
        if (global.byName.isEmpty()) restoreGlobal()
        val loaded = global.merge(ask(asked) { fetchGlobal(it) })
        val changed = global.byName != loaded.emotes.byName
        global = loaded.emotes
        if (changed) files?.write(EmoteListFiles.GLOBAL, KeptEmotes(loaded.emotes))
        AppLog.d(TAG, "Global emotes: ${loaded.emotes.counts()}${failedText(loaded.failed)}")
        if (changed) changes.changed()
        globalMissing = globalMissing - asked + loaded.failed
        updateWaiting()
        globalChanged()
        loaded.failed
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
        val account = accountChanges
        val follower = channelIds.map { id ->
            async { if (userId != null) askFollowerEmotes(id, userId, account, askEmotes = true, askFollow = true) }
        }
        val twitch = async { if (userId != null) reloadTwitchUserEmotes(userId) }
        val global = async { loadGlobal(THIRD_PARTY) }
        val channels = channelIds.map { id ->
            async {
                loadChannel(id, userId)
                loadFollowerEmoteOwner(id)
                channelMissing[id].orEmpty().thatAreOn()
            }
        }
        twitch.await()
        follower.awaitAll()
        (global.await() + channels.awaitAll().flatten())
    }

    /**
     * The Twitch emotes [userId] may use. Those of the last load show at once, and while they are
     * fresh Twitch is not asked: it lists them in pages, twenty requests and more, right when the
     * channels load. Older ones are asked for once the channels had their turn.
     */
    suspend fun loadTwitchUserEmotes(userId: String) {
        val loadedAt = twitchUserLock.withLock { restoreTwitchUser(userId) }
        when {
            loadedAt == null -> fetchTwitchUserEmotes(userId, unlessFresh = false)
            twitchFresh(loadedAt) -> return
            else -> {
                delay(TWITCH_USER_REFRESH_DELAY_MS)
                fetchTwitchUserEmotes(userId, unlessFresh = true)
            }
        }
    }

    /** Asks Twitch for the emotes [userId] may use, whatever is kept; for a reload the user asked for. */
    suspend fun reloadTwitchUserEmotes(userId: String) = fetchTwitchUserEmotes(userId, unlessFresh = false)

    private suspend fun fetchTwitchUserEmotes(userId: String, unlessFresh: Boolean) = twitchUserLock.withLock {
        if (unlessFresh && twitchUserOf == userId && twitchFresh(twitchUserLoadedAt)) return@withLock
        val forgotten = timesForgotten(userId)
        val list = safe("Twitch user emotes") { helix.userEmotes(userId) } ?: return@withLock
        val emotes = list.associate {
            val owner = twitchOwnerId(it.ownerId)
            val name = TwitchSmileys.nameOf(it.name)
            name to Emote(name, it.id, twitchEmoteUrl(it.id), EmoteProvider.Twitch, isChannel = owner != null, ownerId = owner)
        }
        // Follower and bits emotes come from channels too, but only sub emotes mean a sub.
        val subscribed = list.filter { it.emoteType == "subscriptions" }.mapNotNullTo(HashSet()) { twitchOwnerId(it.ownerId) }
        synchronized(twitchFileLock) {
            if (forgotten != timesForgotten(userId)) return@withLock
            twitchUser = emotes
            subscribedChannels = subscribed
            twitchUserOf = userId
            twitchUserLoadedAt = now()
        }
        AppLog.d(TAG, "Twitch emotes the account may use: ${twitchUser.size}, subs in ${subscribedChannels.size} channel(s)")
        globalChanged()
        val owners = twitchUser.values.mapNotNullTo(HashSet()) { it.ownerId }
        loadOwners(owners)
        keepTwitchUser(userId, owners, forgotten)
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
            addOwners(kept.owners)
            twitchUserOf = userId
            twitchUserLoadedAt = kept.loadedAt
        }
        AppLog.d(TAG, "Twitch emotes the account may use, kept: ${twitchUser.size}")
        globalChanged()
        return kept.loadedAt
    }

    private fun keepTwitchUser(userId: String, owners: Set<String>, forgotten: Int) {
        val files = twitchFiles ?: return
        val kept = KeptTwitchEmotes(
            emotes = twitchUser.values.toList(),
            subscribed = subscribedChannels,
            owners = owners.mapNotNull { ownerProfiles[it] },
            loadedAt = twitchUserLoadedAt,
        )
        synchronized(twitchFileLock) { if (forgotten == timesForgotten(userId)) files.write(userId, kept) }
    }

    /**
     * Deletes the kept Twitch emotes of [userIds], or of every account for null, and which channels
     * they follow. The emotes in memory stay.
     */
    fun forgetTwitchUserEmotes(userIds: Set<String>?) {
        synchronized(twitchFileLock) {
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
        // After the counts above, so a follow still being asked for is not put back.
        synchronized(fileLock) {
            synchronized(channelLock) {
                followerKept.replaceAll { _, kept -> kept.copy(follows = if (userIds == null) emptyMap() else kept.follows - userIds) }
            }
            if (userIds == null) twitchFiles?.followers?.clear() else twitchFiles?.followers?.forgetAccounts(userIds)
        }
    }

    private fun timesForgotten(userId: String) = twitchUserForgotten + (twitchUsersForgotten[userId] ?: 0)

    /** Whether the account's emotes listed at [loadedAt] are recent enough not to ask again. */
    private fun twitchFresh(loadedAt: Long) = now() - loadedAt in 0 until TWITCH_USER_FRESH_MS

    /** Finds out names and avatars of the channels in [ids] not known yet, for the picker's channel groups. */
    private suspend fun loadOwners(ids: Set<String>) {
        val missing = ids - ownerProfiles.keys
        if (missing.isEmpty()) return
        val open = missing.mapNotNull(openChannel)
        addOwners(open)
        val unknown = missing - open.mapTo(HashSet()) { it.id }
        val users = if (unknown.isEmpty()) emptyList() else safe("emote channels") { helix.usersById(unknown.toList()) }.orEmpty()
        addOwners(users.map { EmoteOwner(it.id, it.displayName.ifEmpty { it.login }, it.profileImageUrl.ifEmpty { null }) })
        _version.update { it + 1 }
    }

    /** Channels load side by side, and none may drop what another just added. */
    private fun addOwners(owners: List<EmoteOwner>) = synchronized(ownerLock) {
        ownerProfiles = ownerProfiles + owners.associateBy { it.id }
    }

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
    ) {
        val account = accountChanges
        if (expectedLifetime == null) restoreChannel(channelId)
        val asked = wanted.thatAreOn()
        var sevenTvLoad: SevenTvLoad? = null
        // Registered with the lifetime check, so a load of a channel removed meanwhile cannot outrank
        // the load of its rejoin.
        val lifetime = synchronized(channelLock) {
            if (expectedLifetime != null && channelLifetimes[channelId] !== expectedLifetime) return
            if (EmoteProvider.SevenTv in asked) sevenTvLoad = SevenTvLoad(sevenTvState).also { sevenTvLoads[channelId] = it }
            channelLifetimes.getOrPut(channelId) { Any() }
        }
        try {
            loadChannelFrom(channelId, userId, account, asked, lifetime, sevenTvLoad)
        } finally {
            synchronized(channelLock) { if (sevenTvLoad != null && sevenTvLoads[channelId] === sevenTvLoad) sevenTvLoads.remove(channelId) }
        }
    }

    private suspend fun loadChannelFrom(
        channelId: String,
        userId: String?,
        /** [accountChanges] when the load began. */
        account: Int,
        asked: Set<EmoteProvider>,
        lifetime: Any,
        sevenTvLoad: SevenTvLoad?,
    ) = coroutineScope {
        val follower = async { if (userId != null) loadFollowerEmotes(channelId, userId, account, lifetime, askEmotes = false, askFollow = false) }
        // Taken over with the emotes, so a load cancelled in between leaves both as they were.
        var sevenTvIds: SevenTvIds? = null
        val answers = ask(asked) { fetchChannel(channelId, it, lifetime, sevenTvLoad?.state) { ids -> sevenTvIds = ids } }
        // Merged into the current emotes once the answers are in, not into a snapshot from before
        // the request. Otherwise a 7TV change or another provider's retry finishing in between is
        // lost.
        follower.await()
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
            var failed = emptySet<EmoteProvider>()
            val merged = channels.compute(channelId) { _, current ->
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
            changed || sevenTvKept[channelId] != keptBefore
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

    /**
     * Asks only the providers that did not answer, and those just switched on. Returns true if one
     * of them is back; [arrived] tells the chat too. The follower emotes are not asked again: they
     * were not what was missing.
     */
    suspend fun retryMissing(): Boolean {
        // A provider switched off since is no longer waited for.
        updateWaiting()
        var recovered = false
        if (globalAsked && globalMissing.thatAreOn().isNotEmpty()) {
            val before = globalMissing
            loadGlobal()
            if (globalMissing != before) recovered = true
        }
        // Over a copy: loading writes into this map.
        val pending = synchronized(channelLock) {
            channelMissing.mapNotNull { (id, missing) -> channelLifetimes[id]?.let { Triple(id, missing, it) } }
        }
        pending.forEach { (channelId, missing, lifetime) ->
            if (missing.thatAreOn().isEmpty()) return@forEach
            loadChannel(channelId, userId = null, wanted = missing, expectedLifetime = lifetime)
            if (channelMissing[channelId].orEmpty() != missing) recovered = true
        }
        return recovered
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
     * The follower emotes [userId] may use in an open channel, loaded alone after an account
     * switch. [account] is [accountChanges] from before [userId] was read, so nothing is loaded for
     * an account that was left since.
     */
    suspend fun loadFollowerEmotes(channelId: String, userId: String, account: Int) =
        askFollowerEmotes(channelId, userId, account, askEmotes = false, askFollow = false)

    /** Asks Twitch again about a follow only known from an earlier start. */
    suspend fun confirmFollow(follow: UnconfirmedFollow) =
        askFollowerEmotes(follow.channelId, follow.userId, follow.account, askEmotes = false, askFollow = true)

    /**
     * Asks Twitch again for the follower emotes kept for too long, and whether [userId] still
     * follows: once the channels had their turn after a start, and one after the other, so that what
     * the user does meanwhile never waits for it.
     */
    suspend fun refreshFollowerEmotes(userId: String) {
        val account = accountChanges
        delay(TWITCH_USER_REFRESH_DELAY_MS)
        // Over a copy: loading writes into this map.
        followerKept.toMap().forEach { (channelId, kept) ->
            val emotesOld = !followerFresh(kept.loadedAt)
            val followOld = kept.follows[userId]?.let { !followerFresh(it.askedAt) } == true
            if (emotesOld || followOld) askFollowerEmotes(channelId, userId, account, emotesOld, followOld)
        }
    }

    private fun followerFresh(askedAt: Long) = now() - askedAt in 0 until FOLLOWER_FRESH_MS

    private suspend fun askFollowerEmotes(channelId: String, userId: String, account: Int, askEmotes: Boolean, askFollow: Boolean) {
        val lifetime = synchronized(channelLock) { channelLifetimes[channelId] } ?: return
        if (loadFollowerEmotes(channelId, userId, account, lifetime, askEmotes, askFollow)) _version.update { it + 1 }
        loadFollowerEmoteOwner(channelId)
    }

    /**
     * The channel's name and picture above its follower emotes in the picker, if there are any. On
     * its own, as the chat waits for the emotes but not for this.
     */
    suspend fun loadFollowerEmoteOwner(channelId: String) {
        if (channelTwitch.containsKey(channelId)) loadOwners(setOf(channelId))
    }

    /**
     * Twitch is asked for what is not known, and for what [askEmotes] and [askFollow] want again.
     * Returns whether the emotes [userId] may use changed.
     */
    private suspend fun loadFollowerEmotes(
        channelId: String,
        userId: String,
        account: Int,
        lifetime: Any,
        askEmotes: Boolean,
        askFollow: Boolean,
    ): Boolean {
        if (accountChanges != account) return false
        val forgotten = timesForgotten(userId)
        val kept = followerKept[channelId] ?: restoreFollower(channelId, lifetime)
        val listed = if (kept == null || askEmotes) {
            // Without an answer what is there stays.
            safe("Twitch channel emotes") { helix.channelEmotes(channelId) }?.filter { it.emoteType == "follower" } ?: return false
        } else {
            null
        }
        val emotes = listed?.associate { it.name to followerEmote(it.name, it.id, channelId) } ?: kept?.emotes.orEmpty()
        // The broadcaster can always use their own emotes.
        val needsFollow = emotes.isNotEmpty() && userId != channelId
        val follows = if (needsFollow && (askFollow || kept?.follows?.get(userId) == null)) {
            safe("follow status") { helix.isFollowing(userId, channelId) } ?: return false
        } else {
            null
        }
        var usable = false
        val changed = synchronized(channelLock) {
            if (channelLifetimes[channelId] !== lifetime || accountChanges != account || forgotten != timesForgotten(userId)) return false
            // Another load of the channel may have finished meanwhile.
            var known = followerKept[channelId] ?: KeptFollowerEmotes(emotes, now(), emptyMap())
            if (listed != null) known = known.copy(emotes = emotes, loadedAt = now())
            if (follows != null) known = known.copy(follows = known.follows + (userId to FollowStatus(follows, now())))
            followerKept[channelId] = known
            usable = known.usableBy(userId, channelId)
            showFollower(UnconfirmedFollow(channelId, userId, account), known, usable, confirmed = follows != null || !needsFollow)
        }
        if (listed != null || follows != null) keepFollower(channelId, lifetime)
        return changed
    }

    /** Returns whether the channel's follower emotes changed. Only under [channelLock]. */
    private fun showFollower(follow: UnconfirmedFollow, known: KeptFollowerEmotes, usable: Boolean, confirmed: Boolean): Boolean {
        val fromEarlier = !confirmed && known.follows[follow.userId].let { it != null && it.askedAt <= accountSince }
        _unconfirmedFollows.update { if (fromEarlier) it + follow else it - follow }
        return if (usable) channelTwitch.put(follow.channelId, known.emotes) != known.emotes
        else channelTwitch.remove(follow.channelId) != null
    }

    /** What the last start knew about the channel, now in [followerKept]; null without a file. */
    private fun restoreFollower(channelId: String, lifetime: Any): KeptFollowerEmotes? = synchronized(fileLock) {
        val kept = twitchFiles?.followers?.read(channelId) ?: return null
        synchronized(channelLock) {
            if (channelLifetimes[channelId] !== lifetime) return null
            followerKept.putIfAbsent(channelId, kept) ?: kept
        }
    }

    private fun keepFollower(channelId: String, lifetime: Any) {
        val files = twitchFiles?.followers ?: return
        synchronized(fileLock) {
            // Not from a load of before the channel was removed and joined again.
            val current = synchronized(channelLock) { followerKept[channelId].takeIf { channelLifetimes[channelId] === lifetime } }
            current?.let { files.write(channelId, it) }
        }
    }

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
        twitchFiles?.followers?.delete(channelId)
        synchronized(channelLock) { forgetChannel(channelId) }
    }

    /** Only under [channelLock]. */
    private fun forgetChannel(channelId: String) {
        channelLifetimes.remove(channelId)
        channels.remove(channelId)
        channelTwitch.remove(channelId)
        followerKept.remove(channelId)
        _unconfirmedFollows.update { all -> all.filterTo(HashSet()) { it.channelId != channelId } }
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
        followerKept.clear()
        synchronized(ownerLock) { ownerProfiles = emptyMap() }
        clearAccountEmotes()
    }

    /**
     * Takes away the emotes only the account that was reading may use, when another takes over: its
     * own and those it may use as a follower. The channels' emotes stay, and so does the file of its
     * own, for when it comes back.
     */
    fun clearAccountEmotes() = synchronized(channelLock) {
        accountChanges++
        accountSince = now()
        channelTwitch.clear()
        _unconfirmedFollows.value = emptySet()
        synchronized(twitchFileLock) {
            twitchUserForgotten++
            twitchUser = emptyMap()
            twitchUserOf = null
            twitchUserLoadedAt = 0L
            subscribedChannels = emptySet()
        }
        globalChanged()
    }

    private fun globalChanged() {
        _version.update { it + 1 }
        _globalVersion.update { it + 1 }
    }

    /** Asks [wanted] concurrently; null for a provider that did not answer. */
    private suspend fun ask(
        wanted: Set<EmoteProvider>,
        fetch: suspend (EmoteProvider) -> List<Emote>?,
    ): Map<EmoteProvider, List<Emote>?> = coroutineScope {
        wanted.map { provider -> async { provider to fetch(provider) } }.awaitAll().toMap()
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
            // Before the emotes, not alongside: read after them, it could hide a change they lack.
            val state = knownState ?: if (sevenTvKept.containsKey(channelId)) {
                withTimeoutOrNull(KEPT_SET_STATE_WAIT_MS) { stateOfKeptSet(channelId, lifetime) }
            } else {
                withTimeoutOrNull(SET_STATE_WAIT_MS) { querySevenTvSets(mapOf(channelId to lifetime))?.get(channelId) }
            }
            if (provider !in providersOn() || synchronized(channelLock) { channelLifetimes[channelId] !== lifetime }) {
                return@answer null
            }
            unchangedSinceLastStart(channelId, state)?.let { (kept, emotes) ->
                onSevenTvIds(SevenTvIds(kept.set.setId, kept.userId, state, kept))
                return@answer emotes
            }
            val loadedAt = now()
            val user = thirdParty.sevenTvChannel(channelId)
            val set = user?.emoteSet?.id?.takeIf { it.isNotEmpty() }
            val userId = user?.user?.id?.takeIf { it.isNotEmpty() }
            val listed = user?.emoteSet?.emotes.orEmpty()
            val emotes = listed.mapNotNull { it.toEmote(true) }
            val stateOfSet = state?.takeIf { it.setId == set }
            // An answer with gaps, or from before a change, is not relied on for the next starts.
            val whole = emotes.isNotEmpty() && emotes.size == listed.size && emotes.size == stateOfSet?.emoteCount
            val kept = if (whole && stateOfSet != null && userId != null && settled(stateOfSet, loadedAt)) KeptSevenTv(stateOfSet, userId, loadedAt) else null
            onSevenTvIds(SevenTvIds(set, userId, stateOfSet, kept))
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
            channelMissing.values.any { it.thatAreOn().isNotEmpty() }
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
         * device, come after that or with a reload by hand.
         */
        const val TWITCH_USER_FRESH_MS = 6 * 60 * 60_000L

        /** Older ones are asked for this long after the start, once the channels have loaded. */
        const val TWITCH_USER_REFRESH_DELAY_MS = 20_000L

        /**
         * How long a channel's follower emotes and a follow count as current, like Twitch's badges. A
         * follow is asked about sooner where the user can write; see [unconfirmedFollows].
         */
        const val FOLLOWER_FRESH_MS = 12 * 60 * 60_000L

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

/** A channel [userId] follows or not as an earlier start was told; [account] is [EmoteRepository.accountChanges] of then. */
data class UnconfirmedFollow(val channelId: String, val userId: String, val account: Int)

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
) {
    /** What each name resolves to: weaker providers first, overwritten by stronger ones. */
    val byName: Map<String, Emote> = HashMap<String, Emote>(sevenTv.size + bttv.size + ffz.size).apply {
        putAll(sevenTv)
        putAll(bttv)
        putAll(ffz)
    }

    fun withSevenTv(emotes: Map<String, Emote>) = ProviderEmotes(ffz, bttv, emotes)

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
}
