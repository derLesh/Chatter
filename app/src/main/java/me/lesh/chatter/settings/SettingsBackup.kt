package me.lesh.chatter.settings

import me.lesh.chatter.badges.HiddenBadge
import me.lesh.chatter.badges.HiddenBadgeRepository
import me.lesh.chatter.channels.ChannelGroup
import me.lesh.chatter.channels.ChannelRepository
import me.lesh.chatter.chat.ChatRule
import me.lesh.chatter.chat.ImageLinks
import me.lesh.chatter.chat.NicknameRepository
import me.lesh.chatter.chat.NoteRepository
import me.lesh.chatter.chat.RuleRepository
import me.lesh.chatter.chat.SavedMessage
import me.lesh.chatter.chat.SavedMessages
import me.lesh.chatter.chat.Snippet
import me.lesh.chatter.emotes.HiddenEmote
import me.lesh.chatter.emotes.HiddenEmoteRepository
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.util.runCatchingCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/**
 * All user settings in one file, Chatter's own format, for moving to a new phone or keeping a copy.
 * Every part is optional; an older or hand-written backup restores what it has.
 */
@Serializable
data class SettingsBackup(
    val app: String = APP,
    val version: Int = VERSION,
    val createdAt: Long = 0,
    val settings: Settings? = null,
    val rules: List<ChatRule>? = null,
    /** Nickname by lowercase login. */
    val nicknames: Map<String, String>? = null,
    /** Private note by lowercase login. */
    val notes: Map<String, String>? = null,
    /** Newest first. */
    val savedMessages: List<SavedMessage>? = null,
    val snippets: List<Snippet>? = null,
    val channels: ChannelBackup? = null,
    /** Names of the most recently used emotes, newest first. */
    val recentEmotes: List<String>? = null,
    val hiddenEmotes: List<HiddenEmote>? = null,
    val hiddenBadges: List<HiddenBadge>? = null,
    /**
     * The image hosts Chatter came with when this was written. One it comes with since then joins
     * the list in [settings], like after an update; see [ImageLinks.withNewDefaults].
     */
    val defaultImageHosts: List<String>? = null,
) {
    companion object {
        const val APP = "Chatter"

        /**
         * 2 since FFZ badges, 3 since the user's own 7TV style, 4 since lists name what is off; see
         * [upgraded].
         */
        const val VERSION = 4

        // Readable, users may edit backups by hand.
        val json = Json {
            prettyPrint = true
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        /**
         * The backup in [text] as the current [VERSION] reads it, on a phone with the settings
         * [onPhone]. What the app does not know is skipped; see [readableAs]. Throws if this is no
         * Chatter backup.
         */
        fun decode(text: String, onPhone: Settings = Settings()): SettingsBackup =
            decode(json.parseToJsonElement(text).jsonObject, onPhone)

        fun decode(written: JsonObject, onPhone: Settings): SettingsBackup {
            var file = written
            require(file["app"].let { it == null || it == JsonPrimitive(APP) }) { "from another app" }
            val version = (file["version"] as? JsonPrimitive)?.intOrNull ?: VERSION
            (file["settings"] as? JsonObject)?.let { file = JsonObject(file + ("settings" to upgraded(it, version, onPhone))) }
            val backup = json.decodeFromJsonElement<SettingsBackup>(file.readableAs(serializer().descriptor)!!)
            return backup.copy(
                settings = backup.settings?.let {
                    it.copy(imageHosts = ImageLinks.withNewDefaults(it.imageHosts, backup.defaultImageHosts ?: IMAGE_HOSTS_BEFORE_VERSION_4))
                },
            )
        }

        /** The [settings] of a backup from [version] under the names and in the form they have now. */
        private fun upgraded(settings: JsonObject, version: Int, onPhone: Settings): JsonObject {
            val upgraded = settings.toMutableMap()
            // Not chosen yet in such a backup, and its default would tell 7TV again what the user turned off.
            if (version < 3) upgraded["ownSevenTvStyleForOthers"] = JsonPrimitive(onPhone.ownSevenTvStyleForOthers)
            for ((name, known) in if (version < 2) KNOWN_IN_VERSION_1 else KNOWN_IN_VERSION_3) {
                val on = settings[name] as? JsonArray ?: continue
                if ("${name}Off" !in settings) upgraded["${name}Off"] = names(known.filter { JsonPrimitive(it) !in on })
            }
            // First messages had a switch of their own before they were one of the special messages.
            settings.flag("highlightFirstMessages")?.let { shown ->
                val off = (upgraded["specialMessagesOff"] as? JsonArray).orEmpty() - JsonPrimitive(FIRST_MESSAGE)
                upgraded["specialMessagesOff"] = JsonArray(if (shown) off else off + JsonPrimitive(FIRST_MESSAGE))
            }
            // Deleted messages had an on/off switch; off hid them.
            if ("deletedMessages" !in settings && settings.flag("showDeleted") == false) {
                upgraded["deletedMessages"] = JsonPrimitive(DeletedMessages.Hidden.name)
            }
            return JsonObject(upgraded)
        }

        private fun JsonObject.flag(name: String): Boolean? = (this[name] as? JsonPrimitive)?.booleanOrNull

        private fun names(list: List<String>) = JsonArray(list.map(::JsonPrimitive))

        private const val FIRST_MESSAGE = "FirstMessage"

        /**
         * What versions up to 3 could name in their lists of what is on; what is missing there was
         * turned off. Fixed, as anything added to the app since is not in such a list either way.
         */
        private val KNOWN_IN_VERSION_3 = mapOf(
            "botCommands" to listOf(
                "Supibot", "PotatBot", "ChronophylosBot", "Fossabot", "Moobot", "Nightbot", "StreamElements", "Streamlabs",
            ),
            "badgeProviders" to listOf("Twitch", "SevenTv", "Ffz", "Chatterino", "Chatter"),
            "emoteProviders" to listOf("Twitch", "SevenTv", "Bttv", "Ffz"),
            "specialMessages" to listOf("GiantEmote", "Highlighted", "Effect", "Reward", "WatchStreak", FIRST_MESSAGE),
        )

        private val KNOWN_IN_VERSION_1 = KNOWN_IN_VERSION_3 + mapOf(
            "botCommands" to KNOWN_IN_VERSION_3.getValue("botCommands") - "ChronophylosBot",
            "badgeProviders" to KNOWN_IN_VERSION_3.getValue("badgeProviders") - "Ffz",
        )

        private val IMAGE_HOSTS_BEFORE_VERSION_4 = ImageLinks.FIRST_DEFAULT_HOSTS + "kappa.lol"

        private val compactJson = Json(json) { prettyPrint = false }

        /**
         * [backup] as a file, readable while it fits [limit] bytes and compact beyond, where the
         * indentation alone could push a backup at all limits past what [BackupCheck] reads back.
         */
        fun encode(backup: SettingsBackup, limit: Int = BackupCheck.MAX_FILE_BYTES): String {
            val readable = json.encodeToString(backup)
            return if (readable.toByteArray().size <= limit) readable else compactJson.encodeToString(backup)
        }
    }
}

@Serializable
data class ChannelBackup(
    /**
     * Channels in the user's order, with combined chats as their key ("+" and id) in their place.
     * Versions without combined chats drop those keys as invalid logins.
     */
    val logins: List<String> = emptyList(),
    /** Names the user gave channels, by login. */
    val names: Map<String, String> = emptyMap(),
    val notificationsOff: List<String> = emptyList(),
    val hiddenUnread: List<String> = emptyList(),
    val groups: List<ChannelGroup> = emptyList(),
    /**
     * Channels outside the list that notify when they go live, and channels in the list that do
     * not. Null in a backup from before these were saved; the phone's own choices then stay.
     */
    val liveAlertsOn: List<String>? = null,
    val liveAlertsOff: List<String>? = null,
)

/** Writes and reads [SettingsBackup] files. */
class BackupManager(
    private val settings: SettingsRepository,
    private val rules: RuleRepository,
    private val nicknames: NicknameRepository,
    private val notes: NoteRepository,
    private val saved: SavedMessages,
    private val hiddenEmotes: HiddenEmoteRepository,
    private val hiddenBadges: HiddenBadgeRepository,
    private val channels: ChannelRepository,
    /** Outlives every screen: a restore that stops halfway leaves a mix of old and new. */
    private val scope: CoroutineScope,
) {
    private val _restoring = MutableStateFlow<RestoreState?>(null)
    val restoring: StateFlow<RestoreState?> = _restoring.asStateFlow()

    fun export(): String = SettingsBackup.encode(
        SettingsBackup(
            createdAt = System.currentTimeMillis(),
            settings = settings.settings.value,
            rules = rules.rules.value,
            nicknames = nicknames.nicknames.value,
            notes = notes.notes.value,
            savedMessages = saved.messages.value,
            snippets = saved.snippets.value,
            channels = ChannelBackup(
                logins = channels.pages.value,
                names = channels.customNames.value,
                notificationsOff = channels.mutedChannels.value.toList(),
                hiddenUnread = channels.hiddenUnread.value.toList(),
                groups = channels.groups.value.values.toList(),
                liveAlertsOn = channels.liveAlerts.value.on.toList(),
                liveAlertsOff = channels.liveAlerts.value.off.toList(),
            ),
            recentEmotes = settings.recentEmotes.value,
            hiddenEmotes = hiddenEmotes.hidden.value.list,
            hiddenBadges = hiddenBadges.hidden.value,
            defaultImageHosts = ImageLinks.DEFAULT_HOSTS,
        )
    )

    /**
     * The backup in [text] after [BackupCheck], or null if it is not a Chatter backup. Nothing is
     * written; [restore] does that once the user has seen the changes.
     */
    fun read(text: String): CheckedBackup? = runCatching {
        val file = SettingsBackup.json.parseToJsonElement(text).jsonObject
        BackupCheck.check(file, SettingsBackup.decode(file, onPhone = settings.settings.value))
    }.getOrNull()

    /** Restores [backup] as [read] returned it, unless one is being restored; see [restoring]. */
    fun restore(backup: SettingsBackup) {
        val before = _restoring.value
        if (before == RestoreState.Running || !_restoring.compareAndSet(before, RestoreState.Running)) return
        scope.launch { _restoring.value = RestoreState.Done(notWritten = apply(backup)) }
    }

    /** Forgets how the last restore went. One still running goes on. */
    fun dismissResult() = _restoring.update { state -> state.takeIf { it == RestoreState.Running } }

    /** Writes every part of [backup], and returns those that failed; the others are restored. */
    private suspend fun apply(backup: SettingsBackup): Set<BackupPart> {
        val failed = LinkedHashSet<BackupPart>()
        suspend fun <T : Any> write(part: BackupPart, value: T?, write: suspend (T) -> Unit) {
            if (value == null) return
            runCatchingCancellable { write(value) }.onFailure {
                AppLog.e(TAG, "Could not restore $part (${it.javaClass.simpleName})")
                failed += part
            }
        }
        write(BackupPart.Settings, backup.settings) { settings.replaceAll(it) }
        write(BackupPart.RecentEmotes, backup.recentEmotes) { settings.setRecentEmotes(it) }
        write(BackupPart.Rules, backup.rules) { rules.replaceAll(it) }
        write(BackupPart.Nicknames, backup.nicknames) { nicknames.replaceAll(it) }
        write(BackupPart.Notes, backup.notes) { notes.replaceAll(it) }
        write(BackupPart.SavedMessages, backup.savedMessages) { saved.replaceAll(it, snippets = null) }
        write(BackupPart.Snippets, backup.snippets) { saved.replaceAll(messages = null, it) }
        write(BackupPart.HiddenEmotes, backup.hiddenEmotes) { hiddenEmotes.replaceAll(it) }
        write(BackupPart.HiddenBadges, backup.hiddenBadges) { hiddenBadges.replaceAll(it) }
        write(BackupPart.Channels, backup.channels) {
            if (it.liveAlertsOn != null || it.liveAlertsOff != null) {
                channels.restoreLiveAlerts(it.liveAlertsOn.orEmpty(), it.liveAlertsOff.orEmpty())
            }
            // Last, as it also asks Twitch for the names and pictures.
            channels.restore(it.logins, it.names, it.notificationsOff.toSet(), it.hiddenUnread.toSet(), it.groups)
        }
        return failed
    }

    private companion object {
        const val TAG = "Backup"
    }
}

sealed interface RestoreState {
    data object Running : RestoreState

    /** [notWritten] are the parts that are still as before the restore. */
    data class Done(val notWritten: Set<BackupPart>) : RestoreState
}
