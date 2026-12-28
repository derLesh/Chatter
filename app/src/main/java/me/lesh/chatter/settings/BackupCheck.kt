package me.lesh.chatter.settings

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import me.lesh.chatter.badges.HiddenBadge
import me.lesh.chatter.badges.HiddenBadgeRepository
import me.lesh.chatter.channels.ChannelGroup
import me.lesh.chatter.channels.ChannelRepository
import me.lesh.chatter.chat.ImageLinks
import me.lesh.chatter.chat.NicknameRepository
import me.lesh.chatter.chat.NoteRepository
import me.lesh.chatter.chat.RuleRepository
import me.lesh.chatter.chat.SavedMessage
import me.lesh.chatter.chat.SavedMessages
import me.lesh.chatter.chat.SendLimits
import me.lesh.chatter.emotes.HiddenEmote
import me.lesh.chatter.emotes.HiddenEmoteRepository
import me.lesh.chatter.net.TrustedImages
import java.io.InputStream

/** What a backup is made of, for telling the user which of it was not restored. */
enum class BackupPart {
    Settings, MentionKeywords, MuteKeywords, ImageHosts, Rules, Nicknames, Notes, Channels, SavedMessages, Snippets,
    HiddenEmotes, HiddenBadges, RecentEmotes,
}

/**
 * A [backup] ready to restore. [leftOut] counts the entries of its file that are not in it, and
 * [tooLong] the texts that were cut.
 */
data class CheckedBackup(val backup: SettingsBackup, val leftOut: Map<BackupPart, Int> = emptyMap(), val tooLong: Int = 0)

/**
 * Limits for what a backup may bring in. Backups get passed around, so they are untrusted input and
 * held to what the settings screen allows: an image host list of just "com" would load every linked
 * picture and reveal the user's IP address to whoever posted it.
 */
object BackupCheck {
    /** The font size slider's range. */
    val FONT_SIZES = 10f..24f

    /** The message limit slider's range. */
    val MESSAGE_LIMITS = 100..2000

    // Lists the user fills have their limit where they are kept, and it holds for adding as well:
    // a backup Chatter wrote comes back complete.

    const val MAX_RECENT_EMOTES = 50
    private const val MAX_DISPLAY_NAME = 50

    /** More than a message of 500 characters can hold. */
    const val MAX_SAVED_EMOTES = 250

    /** Longer than any emote name or id the providers hand out. */
    const val MAX_EMOTE_TEXT = 100

    /** Live alerts also cover followed channels. Twitch lets an account follow 2,000. */
    const val MAX_LIVE_ALERTS = 5000

    /**
     * Well above a backup at all limits, with notes and saved messages full of emoji. Reading a
     * large file into memory just to reject it could run out of memory.
     */
    const val MAX_FILE_BYTES = 16 * 1024 * 1024

    /** The text of a backup file, or null if it is too large to be one. */
    fun readLimited(input: InputStream): String? {
        val bytes = input.readNBytes(MAX_FILE_BYTES + 1)
        return if (bytes.size > MAX_FILE_BYTES) null else bytes.decodeToString()
    }

    private val LOGIN = Regex("^[a-z0-9_]{1,25}$")
    private val TWITCH_EMOTE_ID = Regex("^[A-Za-z0-9_]{1,100}$")

    /**
     * [backup], read from [file], as it can be restored, and what of the file that leaves out: too
     * much for a list, not allowed there, or unknown to this version of the app.
     */
    fun check(file: JsonObject, backup: SettingsBackup): CheckedBackup {
        val cleaned = clean(backup)
        val restored = mapOf(
            BackupPart.Rules to cleaned.rules,
            BackupPart.Nicknames to cleaned.nicknames?.entries,
            BackupPart.Notes to cleaned.notes?.entries,
            BackupPart.Channels to cleaned.channels?.logins,
            BackupPart.SavedMessages to cleaned.savedMessages,
            BackupPart.Snippets to cleaned.snippets,
            BackupPart.HiddenEmotes to cleaned.hiddenEmotes,
            BackupPart.HiddenBadges to cleaned.hiddenBadges,
            BackupPart.MentionKeywords to cleaned.settings?.mentionKeywords,
            BackupPart.MuteKeywords to cleaned.settings?.muteKeywords,
        )
        // Hosts are counted one by one: one the app came with since may have joined the list.
        val keptHosts = cleaned.settings?.imageHosts.orEmpty()
        val droppedHosts = backup.settings?.imageHosts.orEmpty().count { hosts(listOf(it)).none(keptHosts::contains) }
        val leftOut = restored.mapValues { (part, kept) -> file.entriesOf(part) - (kept?.size ?: 0) } + (BackupPart.ImageHosts to droppedHosts)
        val tooLong = backup.nicknames.orEmpty().values.count { it.trim().length > NicknameRepository.MAX_LENGTH } +
            backup.notes.orEmpty().values.count { it.trim().length > NoteRepository.MAX_LENGTH } +
            backup.snippets.orEmpty().count { SendLimits.length(it.text.trim()) > SendLimits.MAX_LENGTH } +
            backup.savedMessages.orEmpty().count { SendLimits.length(it.text) > SendLimits.MAX_LENGTH }
        return CheckedBackup(cleaned, leftOut.filterValues { it > 0 }, tooLong)
    }

    /** How many different entries this file has for [part]. */
    private fun JsonObject.entriesOf(part: BackupPart): Int {
        fun of(parent: String, name: String) = (this[parent] as? JsonObject)?.get(name)
        val entries = when (part) {
            BackupPart.Rules -> this["rules"]
            BackupPart.Nicknames -> this["nicknames"]
            BackupPart.Notes -> this["notes"]
            BackupPart.Channels -> of("channels", "logins")
            BackupPart.SavedMessages -> this["savedMessages"]
            BackupPart.Snippets -> this["snippets"]
            BackupPart.HiddenEmotes -> this["hiddenEmotes"]
            BackupPart.HiddenBadges -> this["hiddenBadges"]
            BackupPart.MentionKeywords -> of("settings", "mentionKeywords")
            BackupPart.MuteKeywords -> of("settings", "muteKeywords")
            BackupPart.ImageHosts -> of("settings", "imageHosts")
            BackupPart.Settings, BackupPart.RecentEmotes -> null
        }
        return when (entries) {
            is JsonArray -> entries.toSet().size
            is JsonObject -> entries.size
            else -> 0
        }
    }

    /** [backup] with everything out of bounds dropped or clamped. */
    fun clean(backup: SettingsBackup): SettingsBackup = backup.copy(
        settings = backup.settings?.let(::clean),
        // Stored space-separated.
        recentEmotes = backup.recentEmotes?.filter { it.isNotBlank() && ' ' !in it }?.distinct()?.take(MAX_RECENT_EMOTES),
        rules = backup.rules
            ?.filter { it.isComplete && it.pattern.length <= RuleRepository.MAX_PATTERN }
            ?.distinctBy { it.id }
            ?.take(RuleRepository.MAX_RULES),
        nicknames = backup.nicknames?.let { byLogin(it, NicknameRepository.MAX_LENGTH, NicknameRepository.MAX_NICKNAMES) },
        notes = backup.notes?.let { byLogin(it, NoteRepository.MAX_LENGTH, NoteRepository.MAX_NOTES) },
        savedMessages = backup.savedMessages?.mapNotNull(::savedMessage)?.distinctBy { it.id }?.take(SavedMessages.MAX_MESSAGES),
        // A repeated id would make deleting one snippet delete both.
        snippets = backup.snippets
            ?.map { it.copy(text = SendLimits.cut(it.text.trim())) }
            ?.filter { it.id.isNotBlank() && it.id.length <= MAX_EMOTE_TEXT && it.text.isNotEmpty() }
            ?.distinctBy { it.id }
            ?.take(SavedMessages.MAX_SNIPPETS),
        hiddenEmotes = backup.hiddenEmotes?.mapNotNull(::hiddenEmote)?.distinctBy { it.key }?.take(HiddenEmoteRepository.MAX_HIDDEN),
        hiddenBadges = backup.hiddenBadges?.mapNotNull(::hiddenBadge)?.distinctBy { it.kind }?.take(HiddenBadgeRepository.MAX_HIDDEN),
        channels = backup.channels?.let { c ->
            // Group ids end up in the comma-separated page list; see ChannelGroup.isValidId.
            // Invalid ones are dropped together with their place in the list.
            val groups = c.groups.filter { ChannelGroup.isValidId(it.id) }
            val keys = groups.map { it.key }.toSet()
            val pages = c.logins
                .mapNotNull { if (ChannelGroup.isKey(it)) it.takeIf(keys::contains) else ChannelRepository.normalize(it) }
                .distinct()
            val tooMany = pages.drop(ChannelRepository.MAX_PAGES).toSet()
            c.copy(
                logins = pages - tooMany,
                // Restoring puts one without a place in the list at its end.
                groups = groups.filter { it.key !in tooMany },
                liveAlertsOn = c.liveAlertsOn?.let(::liveAlertLogins),
                liveAlertsOff = c.liveAlertsOff?.let(::liveAlertLogins),
            )
        },
    )

    private fun clean(s: Settings) = s.copy(
        fontSize = s.fontSize.takeIf { !it.isNaN() }?.coerceIn(FONT_SIZES) ?: Settings().fontSize,
        messageLimit = s.messageLimit.coerceIn(MESSAGE_LIMITS),
        postCards = s.postCards.mapValues { (_, card) -> card.copy(textLines = card.textLines.coerceIn(PostTextLines.RANGE)) },
        mentionKeywords = keywords(s.mentionKeywords),
        muteKeywords = keywords(s.muteKeywords),
        imageHosts = hosts(s.imageHosts),
    )

    /** The picture is shown in the settings, so it must come from an emote host like any emote's. */
    private fun hiddenEmote(e: HiddenEmote): HiddenEmote? {
        val id = e.id.trim()
        val name = e.name.trim()
        if (id.isEmpty() || name.isEmpty() || id.length > MAX_EMOTE_TEXT || name.length > MAX_EMOTE_TEXT) return null
        val channel = e.channel?.trim()?.lowercase()
        if (channel != null && !LOGIN.matches(channel)) return null
        return e.copy(id = id, name = name, url = e.url?.let(TrustedImages::url), channel = channel)
    }

    /**
     * The emote ids go into Twitch's picture links, so they are held to the letters Twitch uses;
     * the channel opens a chat, so it must be a real login.
     */
    private fun savedMessage(m: SavedMessage): SavedMessage? {
        val channel = m.channel.trim().lowercase()
        if (!LOGIN.matches(channel) || m.id.isBlank() || m.id.length > MAX_EMOTE_TEXT) return null
        val text = SendLimits.cut(m.text)
        if (text.isBlank()) return null
        val words = text.split(' ').toSet()
        return m.copy(
            channel = channel,
            login = m.login.trim().lowercase().takeIf(LOGIN::matches).orEmpty(),
            displayName = m.displayName.trim().take(MAX_DISPLAY_NAME),
            text = text,
            emotes = m.emotes
                .filter { (name, id) -> name in words && name.length <= MAX_EMOTE_TEXT && TWITCH_EMOTE_ID.matches(id) }
                .entries.take(MAX_SAVED_EMOTES).associate { it.key to it.value },
        )
    }

    /** Like [hiddenEmote]: the picture, either one of the two, is shown in the settings. */
    private fun hiddenBadge(b: HiddenBadge): HiddenBadge? {
        val set = b.set.trim()
        if (set.isEmpty() || set.length > MAX_EMOTE_TEXT) return null
        return b.copy(
            set = set,
            title = b.title.trim().take(MAX_EMOTE_TEXT),
            url = b.url?.let(TrustedImages::url),
            urlOnLight = b.urlOnLight?.let(TrustedImages::url),
        )
    }

    /** Texts keyed by real logins, trimmed and cut to [maxLength]; empty ones are dropped. */
    private fun byLogin(texts: Map<String, String>, maxLength: Int, maxCount: Int): Map<String, String> = texts
        .mapKeys { it.key.trim().lowercase() }
        .mapValues { it.value.trim().take(maxLength) }
        .filter { (login, text) -> LOGIN.matches(login) && text.isNotEmpty() }
        .entries.take(maxCount).associate { it.key to it.value }

    private fun liveAlertLogins(list: List<String>) =
        list.map { it.trim().lowercase() }.filter(LOGIN::matches).distinct().take(MAX_LIVE_ALERTS)

    /** Stored comma-separated. */
    private fun keywords(list: List<String>) =
        list.map { it.replace(",", "").trim() }.filter { it.isNotEmpty() }.distinct().take(SettingsRepository.MAX_KEYWORDS)

    /**
     * Hosts as the settings screen takes them ([ImageLinks.cleanHost]), and only real ones with a
     * dot. A bare top-level domain would match every site under it.
     */
    fun hosts(list: List<String>): List<String> = list
        .map(ImageLinks::cleanHost)
        .filter(ImageLinks::isPlainHost)
        .distinct()
        .take(SettingsRepository.MAX_IMAGE_HOSTS)
}
