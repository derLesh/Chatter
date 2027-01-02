package me.lesh.chatter.chat

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A slash command typed into the input, executed through Helix (see CommandExecutor). */
sealed interface ChatCommand {
    // [userId] is only set for the author of a message, from that message. A typed name has none and
    // is looked up.
    data class Ban(val user: String, val reason: String?, val userId: String? = null) : ChatCommand
    /** Lifts a ban or timeout. [timeoutOnly] leaves a ban alone, [given] everything but that one. */
    data class Unban(
        val user: String,
        val userId: String? = null,
        val timeoutOnly: Boolean = false,
        val given: GivenPenalty? = null,
    ) : ChatCommand
    data class Timeout(val user: String, val seconds: Int, val reason: String?, val userId: String? = null) : ChatCommand
    /** [user] can write again once they confirm the warning. */
    data class Warn(val user: String, val reason: String) : ChatCommand
    /** Flags [user]'s messages for the mods or, [restricted], shows them to the mods alone. */
    data class Monitor(val user: String, val restricted: Boolean) : ChatCommand
    /** Lifts either mark, as Twitch keeps one per chatter; [restricted] only picks the line. */
    data class Unmonitor(val user: String, val restricted: Boolean) : ChatCommand
    data class Delete(val messageId: String) : ChatCommand
    /** [seconds] from 30 to 1800; null pins until the stream ends. */
    data class Pin(val messageId: String, val seconds: Int?) : ChatCommand
    data class Unpin(val messageId: String) : ChatCommand
    data object Clear : ChatCommand
    /** A chat settings change like slow mode; [settings] is the Helix PATCH body. */
    data class Settings(val settings: JsonObject) : ChatCommand
    data class Mod(val user: String, val add: Boolean) : ChatCommand
    data class Vip(val user: String, val add: Boolean) : ChatCommand
    data object Mods : ChatCommand
    data object Vips : ChatCommand
    /** [color] is Twitch's name for it: blue, green, orange or purple; null takes the channel's own. */
    data class Announce(val message: String, val color: String? = null) : ChatCommand
    data class ShieldMode(val on: Boolean) : ChatCommand
    data class Shoutout(val user: String) : ChatCommand
    data class Raid(val user: String) : ChatCommand
    data object Unraid : ChatCommand
    /** An ad break of 30 to 180 [seconds]. */
    data class Commercial(val seconds: Int) : ChatCommand
    data object Clip : ChatCommand
    data class Marker(val description: String?) : ChatCommand
    data class Color(val color: String) : ChatCommand
    /** Addressed to a person instead of a channel, like [Block]. */
    data class Whisper(val user: String, val message: String) : ChatCommand
    data class Block(val user: String, val block: Boolean) : ChatCommand

    /** A known command with wrong arguments; [usage] shows the syntax. */
    data class Usage(val usage: String) : ChatCommand
    data class Unknown(val name: String) : ChatCommand
}

/** A [name] the user gave the people with these [logins]. */
data class TypedNickname(val name: String, val logins: List<String>)

object CommandParser {
    /** Twitch's longest timeout, two weeks, in seconds. */
    const val MAX_TIMEOUT_SECONDS = 1_209_600

    private const val WIDE_SLASH = '／'
    private const val WIDE_SPACE = '\u3000'
    private val SPACES = Regex("[\\s$WIDE_SPACE]+")

    /**
     * [text] with "/" and a plain space around its command, which Japanese keyboards type in full
     * width: "／ban　name" would go out for everyone to read. A line break counts as that space
     * too. As long as before, so a cursor in it stays right. After "／" only a command that exists
     * counts, as messages start like "／(^o^)＼" too.
     */
    fun plain(text: String): String {
        val wide = text.startsWith(WIDE_SLASH)
        if (!wide && !text.startsWith('/')) return text
        val end = text.indexOfFirst { it.isWhitespace() }.let { if (it < 0) text.length else it }
        val name = text.substring(1, end)
        if (wide && TwitchCommands.named(name) == null) return text
        return "/" + name + if (end < text.length) " " + text.substring(end + 1) else ""
    }

    /** Whether [text] is a `/me` message, which goes out as a chat message. */
    fun isAction(text: String): Boolean = plain(text).startsWith("/me ", ignoreCase = true)

    /** Null for normal messages and `/me`; see [isAction]. */
    fun parse(input: String): ChatCommand? {
        val text = plain(input.trim())
        if (!text.startsWith("/") || isAction(text)) return null
        val parts = text.substring(1).split(SPACES, limit = 2)
        val name = parts[0].lowercase()
        val rest = parts.getOrNull(1)?.trim().orEmpty()
        val args = if (rest.isEmpty()) emptyList() else rest.split(SPACES)
        val user = args.firstOrNull()?.removePrefix("@")?.lowercase()
        fun usage() = ChatCommand.Usage(TwitchCommands.named(name)!!.usage)
        fun afterFirst(n: Int) = args.drop(n).joinToString(" ").ifBlank { null }

        return when (name) {
            "ban" -> user?.let { ChatCommand.Ban(it, afterFirst(1)) } ?: usage()
            "unban", "untimeout" -> user?.let { ChatCommand.Unban(it, timeoutOnly = name == "untimeout") } ?: usage()
            "timeout" -> {
                if (user == null) return usage()
                val seconds = args.getOrNull(1)?.let { parseDuration(it) }
                when {
                    args.size >= 2 && seconds == null -> usage()
                    else -> ChatCommand.Timeout(user, (seconds ?: 600).coerceIn(1, MAX_TIMEOUT_SECONDS), afterFirst(2))
                }
            }
            "warn" -> {
                val reason = afterFirst(1)
                if (user == null || reason == null) usage() else ChatCommand.Warn(user, reason)
            }
            "monitor", "restrict" -> user?.let { ChatCommand.Monitor(it, restricted = name == "restrict") } ?: usage()
            "unmonitor", "unrestrict" -> user?.let { ChatCommand.Unmonitor(it, restricted = name == "unrestrict") } ?: usage()
            "w", "whisper" -> {
                val message = afterFirst(1)
                if (user == null || message == null) usage() else ChatCommand.Whisper(user, message)
            }
            "clear" -> ChatCommand.Clear
            "slow" -> {
                val seconds = args.firstOrNull()?.let { parseDuration(it) ?: return usage() } ?: 30
                ChatCommand.Settings(
                    buildJsonObject {
                        put("slow_mode", true)
                        put("slow_mode_wait_time", seconds.coerceIn(3, 120))
                    },
                )
            }
            "slowoff" -> ChatCommand.Settings(buildJsonObject { put("slow_mode", false) })
            "followers" -> {
                val minutes = args.firstOrNull()?.let { parseDuration(it, defaultUnit = 60) ?: return usage() }?.div(60) ?: 0
                ChatCommand.Settings(
                    buildJsonObject {
                        put("follower_mode", true)
                        put("follower_mode_duration", minutes.coerceIn(0, 129_600))
                    },
                )
            }
            "followersoff" -> ChatCommand.Settings(buildJsonObject { put("follower_mode", false) })
            "subscribers" -> ChatCommand.Settings(buildJsonObject { put("subscriber_mode", true) })
            "subscribersoff" -> ChatCommand.Settings(buildJsonObject { put("subscriber_mode", false) })
            "emoteonly" -> ChatCommand.Settings(buildJsonObject { put("emote_mode", true) })
            "emoteonlyoff" -> ChatCommand.Settings(buildJsonObject { put("emote_mode", false) })
            "uniquechat" -> ChatCommand.Settings(buildJsonObject { put("unique_chat_mode", true) })
            "uniquechatoff" -> ChatCommand.Settings(buildJsonObject { put("unique_chat_mode", false) })
            "shield", "shieldoff" -> ChatCommand.ShieldMode(on = name == "shield")
            "mod", "unmod" -> user?.let { ChatCommand.Mod(it, name == "mod") } ?: usage()
            "vip", "unvip" -> user?.let { ChatCommand.Vip(it, name == "vip") } ?: usage()
            "mods" -> ChatCommand.Mods
            "vips" -> ChatCommand.Vips
            "announce", "announceblue", "announcegreen", "announceorange", "announcepurple" ->
                rest.ifBlank { null }?.let { ChatCommand.Announce(it, name.removePrefix("announce").ifEmpty { null }) } ?: usage()
            "shoutout" -> user?.let { ChatCommand.Shoutout(it) } ?: usage()
            "raid" -> user?.let { ChatCommand.Raid(it) } ?: usage()
            "unraid" -> ChatCommand.Unraid
            "commercial" -> {
                // 30 seconds without a length, as in Twitch's own chat; most channels get 180 at most.
                val seconds = args.firstOrNull()?.let { parseDuration(it) ?: return usage() } ?: 30
                if (seconds in 30..180) ChatCommand.Commercial(seconds) else usage()
            }
            "clip" -> ChatCommand.Clip
            "marker" -> ChatCommand.Marker(rest.ifBlank { null })
            "color" -> args.firstOrNull()?.let { ChatCommand.Color(normalizeColor(it)) } ?: usage()
            "block", "unblock" -> user?.let { ChatCommand.Block(it, block = name == "block") } ?: usage()
            else -> ChatCommand.Unknown(name)
        }
    }

    /** [nickname] as someone types it into a command: with single spaces and no "@" in front. */
    fun plainNickname(nickname: String): String = nickname.trim().replace(SPACES, " ").removePrefix("@")

    /**
     * The nickname that stands in [input] where its command wants a username; null without one. Of
     * "Anna" and "Anna Maria" the longer one that fits. [nicknames] are by login, and one that is
     * only its owner's username in other capitals does no harm.
     */
    fun nicknameIn(input: String, nicknames: Map<String, String>): TypedNickname? {
        val words = plain(input.trim()).split(SPACES)
        val command = words.first().takeIf { it.startsWith('/') }?.let { TwitchCommands.named(it.substring(1)) }
        if (command?.arguments?.firstOrNull()?.namesSomeone != true) return null
        val typed = words.drop(1).joinToString(" ").removePrefix("@") + " "
        val fitting = nicknames
            .map { (login, nickname) -> login to plainNickname(nickname) }
            .filter { (login, name) ->
                name.isNotEmpty() && !name.equals(login, ignoreCase = true) && typed.startsWith("$name ", ignoreCase = true)
            }
        val longest = fitting.maxByOrNull { (_, name) -> name.length }?.second ?: return null
        return TypedNickname(longest, fitting.filter { (_, name) -> name.equals(longest, ignoreCase = true) }.map { (login, _) -> login })
    }

    /**
     * "30", "30s", "10m", "2h", "1d", "1w" -> seconds. A bare number is multiplied by
     * [defaultUnit]. Null for invalid input.
     */
    fun parseDuration(text: String, defaultUnit: Int = 1): Int? {
        val match = Regex("^(\\d+)([smhdw]?)$").matchEntire(text.lowercase()) ?: return null
        val n = match.groupValues[1].toLongOrNull() ?: return null
        val factor = when (match.groupValues[2]) {
            "" -> defaultUnit
            "s" -> 1
            "m" -> 60
            "h" -> 3600
            "d" -> 86_400
            else -> 604_800
        }
        // Checked before multiplying: a long enough number would wrap around to a small one.
        if (n > Int.MAX_VALUE / factor) return null
        return (n * factor).toInt()
    }

    /**
     * A timeout length typed into the user card, in seconds: "30m", "2h", "3d", "1w", and a bare
     * number in minutes, since nobody there means seconds. Null for invalid input or zero; a length
     * over [MAX_TIMEOUT_SECONDS] comes back as it is, so the card can say it is too long.
     */
    fun parseTimeoutLength(text: String): Int? = parseDuration(text.trim(), defaultUnit = 60)?.takeIf { it > 0 }

    /** "BlueViolet" / "blue_violet" -> "blue_violet"; hex colors stay as they are. */
    private fun normalizeColor(color: String): String =
        if (color.startsWith("#")) color
        else color.replace(Regex("([a-z])([A-Z])"), "$1_$2").lowercase()
}
