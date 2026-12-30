package me.lesh.chatter.channels

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import me.lesh.chatter.chat.TwitchPosts
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.net.HelixChannelSearch
import me.lesh.chatter.net.HelixStream
import me.lesh.chatter.net.decodeStored
import me.lesh.chatter.settings.ChannelBackup
import me.lesh.chatter.util.runCatchingCancellable
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException

@Serializable
data class ChannelInfo(
    val login: String,
    val id: String? = null,
    val displayName: String = login,
    val avatarUrl: String? = null,
    val isLive: Boolean = false,
    val viewers: Int = 0,
    val title: String = "",
    val game: String = "",
)

/**
 * What icons and shortcuts are built from. The live status is left out; it changes every two
 * minutes and would rebuild them each time.
 */
data class ChannelIdentity(val login: String, val name: String, val avatarUrl: String?)

/** The user's channel list (persisted, ordered), profile info, live status and combined chats. */
class ChannelRepository(
    private val store: DataStore<Preferences>,
    private val helix: HelixApi,
    private val scope: CoroutineScope,
) {
    /**
     * All chat pages in the user's order: channel logins and combined chat keys, in one list so a
     * combined chat can sit between channels and be moved like them.
     */
    val pages: StateFlow<List<String>> = store.data
        .map(::pagesIn)
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    private fun pagesIn(p: Preferences): List<String> = split(p[CHANNELS]).filter(::isPage)

    /** Whether the list has [page]. Reads the store, as [pages] is empty at the start and a moment late after a change. */
    suspend fun has(page: String): Boolean = page in pagesIn(store.data.first())

    /** Returns once [page] is not in the list, at once if it never was; see [has]. */
    suspend fun awaitRemoved(page: String) {
        store.data.first { page !in pagesIn(it) }
    }

    /**
     * The channels only: what is joined, notified and given a shortcut. Valid logins only, since
     * these names go into IRC commands.
     */
    val channels: StateFlow<List<String>> = store.data
        .map(::channelsIn)
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /**
     * [channels], but null until the store has been read. For a decision an empty list must not
     * trigger before then, such as the background service stopping after Android restarted it.
     */
    val savedChannels: StateFlow<List<String>?> = store.data
        .map(::channelsIn)
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, null)

    private fun channelsIn(p: Preferences): List<String> =
        split(p[CHANNELS]).filterNot(ChannelGroup::isKey).filter { VALID.matches(it) }

    /** Whether [channels] has been read; before that its empty list says nothing. */
    val loaded: StateFlow<Boolean> = store.data
        .map { true }
        .stateIn(scope, SharingStarted.Eagerly, false)

    /** Combined chats by their key in [pages]. */
    val groups: StateFlow<Map<String, ChannelGroup>> = store.data
        .map(::groupsIn)
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    private fun groupsIn(p: Preferences): Map<String, ChannelGroup> = decodeGroups(p[GROUPS]).orEmpty().associateBy { it.key }

    private val _info = MutableStateFlow<Map<String, ChannelInfo>>(emptyMap())

    /** Custom channel names by login. */
    val customNames: StateFlow<Map<String, String>> = store.data
        .map(::customNamesIn)
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    private fun customNamesIn(p: Preferences): Map<String, String> = decodeNames(p[CUSTOM_NAMES]).orEmpty()

    /** Profile info with custom names applied. */
    val info: StateFlow<Map<String, ChannelInfo>> = combine(_info, customNames) { info, names ->
        // A channel Twitch has not told about yet has its custom name already.
        if (names.isEmpty()) info
        else info + names.mapValues { (login, name) -> (info[login] ?: ChannelInfo(login)).copy(displayName = name) }
    }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /**
     * The channels in order with their name and picture. Shortcuts and notification channels are
     * built from this, so they only update when something visible changed. Nothing comes before
     * [savedChannels] is read: an empty list deletes every channel's shortcut and notification
     * channel, along with what the user set on them in Android.
     */
    val identities: Flow<List<ChannelIdentity>> = combine(savedChannels.filterNotNull(), info) { list, info ->
        list.map { login ->
            val i = info[login]
            ChannelIdentity(login, i?.displayName ?: login, i?.avatarUrl)
        }
    }.distinctUntilChanged().shareIn(scope, SharingStarted.Eagerly, replay = 1)

    /** The channel last read, stored so the chat screen can return to it after process death. */
    val lastChannel: StateFlow<String?> = store.data
        .map { p -> p[LAST_CHANNEL] }
        .stateIn(scope, SharingStarted.Eagerly, null)

    suspend fun setLastChannel(login: String) = store.edit { it[LAST_CHANNEL] = login }

    /** Channels with notifications off. */
    val mutedChannels: StateFlow<Set<String>> = store.data
        .map { p -> split(p[MUTED]).toSet() }
        .stateIn(scope, SharingStarted.Eagerly, emptySet())

    /** Which channels notify when they go live; see [LiveAlertChoices]. */
    val liveAlerts: StateFlow<LiveAlertChoices> = store.data
        .map(::liveAlertsIn)
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, LiveAlertChoices())

    private fun liveAlertsIn(p: Preferences) = LiveAlertChoices(on = split(p[LIVE_ON]).toSet(), off = split(p[LIVE_OFF]).toSet())

    /** Read from the store, since [liveAlerts] can still be empty when a tap starts the app. */
    suspend fun liveAlertTurnedOn(login: String): Boolean = login in split(store.data.first()[LIVE_ON])

    suspend fun setLiveAlert(login: String, enabled: Boolean) {
        store.edit { p ->
            val inList = login in split(p[CHANNELS])
            val choices = LiveAlertChoices(on = split(p[LIVE_ON]).toSet(), off = split(p[LIVE_OFF]).toSet())
                .with(login, inList, enabled)
            p[LIVE_ON] = choices.on.joinToString(",")
            p[LIVE_OFF] = choices.off.joinToString(",")
        }
    }

    /** Channels hidden from the unread strip in the title bar. */
    val hiddenUnread: StateFlow<Set<String>> = store.data
        .map { p -> split(p[NO_TITLE_BAR]).toSet() }
        .stateIn(scope, SharingStarted.Eagerly, emptySet())

    suspend fun setUnreadVisible(login: String, visible: Boolean) {
        store.edit { p ->
            val hidden = p[NO_TITLE_BAR].orEmpty().split(',').filter { it.isNotEmpty() }.toMutableSet()
            if (visible) hidden -= login else hidden += login
            p[NO_TITLE_BAR] = hidden.joinToString(",")
        }
    }

    suspend fun setNotify(login: String, enabled: Boolean) {
        store.edit { p ->
            val muted = p[MUTED].orEmpty().split(',').filter { it.isNotEmpty() }.toMutableSet()
            if (enabled) muted -= login else muted += login
            p[MUTED] = muted.joinToString(",")
        }
    }

    /** Channels Twitch did not answer for when asked for their name and picture. */
    private val unanswered = ConcurrentHashMap.newKeySet<String>()

    private val cacheLock = Mutex()
    private var cacheRead = false

    /**
     * Loads cached profile info so avatars show right away; returns once [idOf] knows it. Read once:
     * a caller during the read waits for it, so the channels' ids are not asked from Twitch again.
     */
    suspend fun loadCache() = cacheLock.withLock {
        if (cacheRead) return@withLock
        readCache()
        cacheRead = true
    }

    private suspend fun readCache() {
        val raw = runCatchingCancellable { store.data.first()[INFO_CACHE] }
            .onFailure { AppLog.w(TAG, "Channel info cache not read: ${it.message}") }
            .getOrNull() ?: return
        val cached = runCatching { AppJson.decodeFromString<List<ChannelInfo>>(raw) }.getOrNull() ?: return
        _info.update { current ->
            current + cached.associateBy { it.login }.mapValues { (login, old) ->
                val now = current[login] ?: return@mapValues old
                // Live status can arrive before the cache is read; it keeps its place, the profile fills in.
                if (now.id != null) now else now.copy(id = old.id, displayName = old.displayName, avatarUrl = old.avatarUrl)
            }
        }
    }

    suspend fun currentChannels(): List<String> = split(store.data.first()[CHANNELS]).filterNot(ChannelGroup::isKey)

    /** What [add] did with a name. */
    sealed interface Added {
        /** In the list now, or already before. */
        data class Channel(val login: String) : Added
        data object NotAChannel : Added
        data object NoRoom : Added
    }

    /**
     * [found] is what Twitch's search told about the channel, if it was picked there: its chat then
     * need not wait until the id is looked up, and its name and picture are there at once.
     */
    suspend fun add(input: String, found: HelixChannelSearch? = null): Added {
        val login = normalize(input) ?: return Added.NotAChannel
        var room = true
        store.edit { p ->
            val list = split(p[CHANNELS])
            if (login in list) return@edit
            room = list.size < MAX_PAGES
            if (!room) return@edit
            // Before the channel shows up in [channels], where its chat starts loading at once.
            if (found != null) _info.update {
                val old = it[login] ?: ChannelInfo(login)
                it + (login to old.copy(id = found.id, displayName = found.displayName, avatarUrl = found.thumbnailUrl.ifEmpty { old.avatarUrl }))
            }
            // Offered without its picture, which [retryMissing] then gets.
            if (found?.thumbnailUrl?.isEmpty() == true) unanswered += login
            p[CHANNELS] = (list + login).joinToString(",")
        }
        if (!room) return Added.NoRoom
        // Not waited for, so that the channel opens right after the tap.
        scope.launch { if (found != null) saveCache() else refreshUsers(listOf(login)) }
        return Added.Channel(login)
    }

    /**
     * Removes a channel or combined chat with everything set on it. Returns what was removed, for
     * [putBack]; null if it was not in the list.
     */
    suspend fun remove(page: String): RemovedPage? {
        var removed: RemovedPage? = null
        store.edit { p ->
            val (lists, what) = p.lists()?.remove(page) ?: return@edit
            p.write(lists)
            removed = what
        }
        return removed
    }

    /** Undoes a [remove]. */
    suspend fun putBack(removed: RemovedPage) {
        store.edit { p -> p.lists()?.let { p.write(it.putBack(removed)) } }
    }

    /**
     * Null while combined chats or names cannot be read; writing back would overwrite them. See
     * [decodeStored].
     */
    private fun Preferences.lists(): ChannelLists? = ChannelLists(
        pages = split(this[CHANNELS]),
        groups = decodeGroups(this[GROUPS]) ?: return null,
        names = decodeNames(this[CUSTOM_NAMES]) ?: return null,
        muted = split(this[MUTED]).toSet(),
        hiddenUnread = split(this[NO_TITLE_BAR]).toSet(),
        liveAlerts = LiveAlertChoices(on = split(this[LIVE_ON]).toSet(), off = split(this[LIVE_OFF]).toSet()),
    )

    private fun MutablePreferences.write(lists: ChannelLists) {
        this[CHANNELS] = lists.pages.joinToString(",")
        this[GROUPS] = AppJson.encodeToString(lists.groups)
        this[CUSTOM_NAMES] = AppJson.encodeToString(lists.names)
        this[MUTED] = lists.muted.joinToString(",")
        this[NO_TITLE_BAR] = lists.hiddenUnread.joinToString(",")
        this[LIVE_ON] = lists.liveAlerts.on.joinToString(",")
        this[LIVE_OFF] = lists.liveAlerts.off.joinToString(",")
    }

    /**
     * Creates a combined chat of [channels], or changes the one [key] names, and returns its key;
     * null when there is no room for another. The channels are kept in list order, not in the order
     * they were ticked.
     */
    suspend fun saveGroup(key: String?, name: String, channels: Collection<String>): String? {
        val id = key?.let(ChannelGroup::idOf) ?: UUID.randomUUID().toString().take(8)
        val group = ChannelGroup(id, name.trim())
        var room = true
        store.edit { p ->
            val list = split(p[CHANNELS])
            room = group.key in list || list.size < MAX_PAGES
            if (!room) return@edit
            val chosen = group.copy(channels = list.filter { it in channels && !ChannelGroup.isKey(it) })
            val groups = decodeGroups(p[GROUPS]) ?: return@edit
            p[GROUPS] = AppJson.encodeToString(
                if (groups.any { it.id == id }) groups.map { if (it.id == id) chosen else it } else groups + chosen,
            )
            if (group.key !in list) p[CHANNELS] = (list + group.key).joinToString(",")
        }
        return group.key.takeIf { room }
    }

    /** Sets a custom channel name; blank restores the Twitch name. */
    suspend fun rename(login: String, name: String) {
        val chosen = name.trim()
        store.edit { p ->
            val names = decodeNames(p[CUSTOM_NAMES]) ?: return@edit
            p[CUSTOM_NAMES] = AppJson.encodeToString(if (chosen.isEmpty()) names - login else names + (login to chosen))
        }
    }

    /**
     * The Twitch user id of [login], if known. Read from the source rather than [info], which follows
     * a change only once its collector has run.
     */
    fun idOf(login: String): String? = _info.value[login]?.id

    /** The Twitch name, ignoring custom names, to show what a reset restores. */
    fun twitchName(login: String): String = _info.value[login]?.displayName ?: login

    /** Moves a channel or a combined chat [delta] places along the list of pages. */
    suspend fun move(page: String, delta: Int) {
        store.edit { p ->
            val list = split(p[CHANNELS]).toMutableList()
            val from = list.indexOf(page)
            val to = (from + delta).coerceIn(0, list.lastIndex)
            if (from >= 0 && from != to) {
                list.add(to, list.removeAt(from))
                p[CHANNELS] = list.joinToString(",")
            }
        }
    }

    /** The channel list and everything set on it as stored, where the flows would still be empty right after the start. */
    suspend fun stored(): ChannelBackup {
        val p = store.data.first()
        val alerts = liveAlertsIn(p)
        return ChannelBackup(
            logins = pagesIn(p),
            names = customNamesIn(p),
            notificationsOff = split(p[MUTED]),
            hiddenUnread = split(p[NO_TITLE_BAR]),
            groups = groupsIn(p).values.toList(),
            liveAlertsOn = alerts.on.toList(),
            liveAlertsOff = alerts.off.toList(),
        )
    }

    /**
     * Replaces the channel list and everything set on it, for restoring a backup. Invalid logins
     * are dropped.
     *
     * [logins] may contain combined chat keys at their position; others go to the end. Channels of
     * a combined chat that are not in the list are dropped, and combined chats left empty are not
     * restored.
     */
    suspend fun restore(
        logins: List<String>,
        names: Map<String, String>,
        notificationsOff: Set<String>,
        hiddenUnread: Set<String>,
        groups: List<ChannelGroup> = emptyList(),
    ) {
        val valid = logins.filterNot(ChannelGroup::isKey).mapNotNull { normalize(it) }.distinct()
        val kept = groups.filter { ChannelGroup.isValidId(it.id) }.distinctBy { it.id }
            .map { g -> g.copy(channels = g.channels.mapNotNull { normalize(it) }.filter { it in valid }.distinct()) }
            .filter { it.channels.isNotEmpty() }
        val keys = kept.map { it.key }.toSet()
        val order = logins.mapNotNull { if (ChannelGroup.isKey(it)) it.takeIf { k -> k in keys } else normalize(it) }.distinct()
        store.edit { p ->
            p[CHANNELS] = (order + kept.map { it.key }.filter { it !in order }).joinToString(",")
            p[GROUPS] = AppJson.encodeToString(kept)
            p[CUSTOM_NAMES] = AppJson.encodeToString(names.filterKeys { it in valid })
            p[MUTED] = notificationsOff.filter { it in valid }.joinToString(",")
            p[NO_TITLE_BAR] = hiddenUnread.filter { it in valid }.joinToString(",")
        }
        refreshUsers(valid)
    }

    /** Replaces the live alert choices, for restoring a backup. Invalid logins are dropped. */
    suspend fun restoreLiveAlerts(on: Collection<String>, off: Collection<String>) {
        store.edit { p ->
            p[LIVE_ON] = on.mapNotNull { normalize(it) }.distinct().joinToString(",")
            p[LIVE_OFF] = off.mapNotNull { normalize(it) }.distinct().joinToString(",")
        }
    }

    /** Fetches id, display name and avatar. Returns the Twitch user id per login. */
    suspend fun refreshUsers(logins: List<String>): Map<String, String> {
        if (logins.isEmpty()) return emptyMap()
        val users = try {
            helix.users(logins)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "users failed: ${e.message}")
            unanswered += logins
            return emptyMap()
        }
        unanswered -= logins.toSet()
        _info.update { current ->
            current + users.associate { u ->
                val old = current[u.login] ?: ChannelInfo(u.login)
                u.login to old.copy(id = u.id, displayName = u.displayName, avatarUrl = u.profileImageUrl)
            }
        }
        saveCache()
        return users.associate { it.login to it.id }
    }

    /** Asks once more for the channels still without a picture because Twitch did not answer. */
    suspend fun retryMissing() {
        refreshUsers(channels.value.filter { it in unanswered && _info.value[it]?.avatarUrl == null })
    }

    /**
     * Keeps an id learned from chat, so the next start knows it without asking Twitch's API, which
     * does not answer without a login.
     */
    suspend fun rememberId(login: String, id: String) {
        if (_info.value[login]?.id == id) return
        setId(login, id)
        saveCache()
    }

    private fun setId(login: String, id: String) =
        _info.update { current -> current + (login to (current[login] ?: ChannelInfo(login)).copy(id = id)) }

    /** Asks Twitch at once, e.g. for a channel just added; [me.lesh.chatter.service.LiveAlerts] keeps
     * it current. */
    suspend fun refreshLive() {
        val logins = channels.value
        if (logins.isEmpty()) return
        val streams = try {
            helix.liveStreams(logins)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "streams failed: ${e.message}")
            return
        }
        applyLive(logins, streams)
    }

    /** Takes over the live [streams] of [logins]; a channel among them without one is offline. */
    fun applyLive(logins: List<String>, streams: List<HelixStream>) {
        val byLogin = streams.associateBy { it.userLogin }
        _info.update { current ->
            current + logins.associateWith { login ->
                val s = byLogin[login]
                (current[login] ?: ChannelInfo(login)).copy(
                    isLive = s != null,
                    viewers = s?.viewerCount ?: 0,
                    title = s?.title.orEmpty(),
                    game = s?.gameName.orEmpty(),
                )
            }
        }
    }

    /** Shows no channel as live any more, for when nobody can ask Twitch about them. */
    fun forgetLive() = applyLive(_info.value.keys.toList(), emptyList())

    /** Null when Twitch did not answer. */
    suspend fun search(query: String): List<HelixChannelSearch>? =
        if (query.isBlank()) emptyList() else runCatchingCancellable { helix.searchChannels(query.trim()) }.getOrNull()

    /**
     * The channels [userId] moderates, with picture and whether they are live; empty if Twitch
     * refuses, e.g. for a login without the scope.
     */
    suspend fun moderated(userId: String): List<HelixChannelSearch> = runCatchingCancellable {
        val channels = helix.moderatedChannels(userId)
        if (channels.isEmpty()) return@runCatchingCancellable emptyList()
        coroutineScope {
            val users = async { helix.usersById(channels.map { it.broadcasterId }).associateBy { it.id } }
            val live = async {
                runCatchingCancellable { helix.liveStreams(channels.map { it.broadcasterLogin }) }
                    .getOrDefault(emptyList()).mapTo(HashSet()) { it.userLogin.lowercase() }
            }
            channels.map { ch ->
                HelixChannelSearch(
                    id = ch.broadcasterId,
                    login = ch.broadcasterLogin,
                    displayName = ch.broadcasterName.ifEmpty { ch.broadcasterLogin },
                    isLive = ch.broadcasterLogin.lowercase() in live.await(),
                    thumbnailUrl = users.await()[ch.broadcasterId]?.profileImageUrl.orEmpty(),
                )
            }
        }
    }.onFailure { AppLog.w(TAG, "Moderated channels: ${it.message}") }.getOrDefault(emptyList())

    private suspend fun saveCache() {
        // Written before the read, the cache would lose every channel not known yet.
        loadCache()
        // A removed channel stays in memory, so undoing the removal keeps its picture, but not on disk.
        val kept = currentChannels().toSet()
        val list = _info.value.values.filter { it.login in kept }.map { it.copy(isLive = false, viewers = 0, title = "", game = "") }
        store.edit { it[INFO_CACHE] = AppJson.encodeToString(list) }
    }

    companion object {
        /** Channels and combined chats together. */
        const val MAX_PAGES = 500

        private const val TAG = "ChannelRepository"
        private val CHANNELS = stringPreferencesKey("channels")
        private val INFO_CACHE = stringPreferencesKey("channel_info")
        private val CUSTOM_NAMES = stringPreferencesKey("channel_names")
        private val MUTED = stringPreferencesKey("channels_muted")
        private val LIVE_ON = stringPreferencesKey("live_alerts_on")
        private val LIVE_OFF = stringPreferencesKey("live_alerts_off")
        private val NO_TITLE_BAR = stringPreferencesKey("channels_no_title_bar")
        private val LAST_CHANNEL = stringPreferencesKey("last_channel")
        private val GROUPS = stringPreferencesKey("channel_groups")

        private fun split(raw: String?): List<String> = raw.orEmpty().split(',').filter { it.isNotEmpty() }

        /** A login, or the key of a combined chat with a valid id. */
        private fun isPage(page: String): Boolean =
            if (ChannelGroup.isKey(page)) ChannelGroup.isValidId(ChannelGroup.idOf(page)) else VALID.matches(page)

        private fun decodeGroups(raw: String?): List<ChannelGroup>? =
            decodeStored<List<ChannelGroup>>(raw, emptyList(), "combined chats")?.filter { ChannelGroup.isValidId(it.id) }

        private fun decodeNames(raw: String?): Map<String, String>? = decodeStored(raw, emptyMap(), "channel names")

        private val VALID = Regex("^[a-z0-9_]{1,25}$")

        private val TWITCH_ADDRESS = Regex("(?:^|[^\\w.-])(?:([\\w-]+)\\.)?twitch\\.tv(?:/(\\S*))?$", RegexOption.IGNORE_CASE)

        /** Whose addresses are about a channel, unlike those of clips.twitch.tv. */
        private val CHANNEL_HOSTS = setOf("", "www", "m", "go", "player", "dashboard")

        /** In front of a channel's name in the address of its chat alone, its moderator view or its dashboard. */
        private val CHANNEL_VIEWS = setOf("popout", "moderator", "embed", "u")

        /** The login [input] names, typed or as the address of a page of the channel. */
        fun normalize(input: String): String? {
            val typed = input.trim()
            val address = TWITCH_ADDRESS.find(typed)
            val name = if (address == null) typed.removePrefix("#").removePrefix("@") else channelIn(address)
            return name?.lowercase()?.takeIf { VALID.matches(it) }
        }

        private fun channelIn(address: MatchResult): String? {
            val (host, rest) = address.destructured
            if (host.lowercase() !in CHANNEL_HOSTS) return null
            if (host.equals("player", ignoreCase = true)) return rest.substringAfter("channel=", "").substringBefore('&')
            return rest.substringBefore('?').substringBefore('#').split('/')
                .firstOrNull { it.isNotEmpty() && it.lowercase() !in CHANNEL_VIEWS }
                ?.takeUnless(TwitchPosts::isPageOfTwitch)
        }
    }
}
