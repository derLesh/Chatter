package me.lesh.chatter.chat

import androidx.annotation.StringRes
import me.lesh.chatter.R

/** Who can run one of Twitch's commands in a channel, as far as the badges tell. */
enum class CommandAccess {
    Anyone, Moderator, Broadcaster;

    fun allows(role: ChatRole): Boolean = when (this) {
        Anyone -> true
        Moderator -> role == ChatRole.Moderator || role == ChatRole.Broadcaster
        Broadcaster -> role == ChatRole.Broadcaster
    }
}

/** One of Twitch's chat commands that Chatter runs: how it is written and, in [about], what it does. */
data class TwitchCommand(
    val name: String,
    val arguments: List<BotArgument>,
    @StringRes val about: Int,
    val access: CommandAccess = CommandAccess.Anyone,
) {
    /** Like "/timeout <user> [duration] [reason]". */
    val usage: String get() = (listOf("/$name") + arguments.map { it.shown }).joinToString(" ")
}

/**
 * Twitch's commands in the input: which to offer in a channel, and the hint while their arguments
 * are typed. [describe] gives the text of a command's [TwitchCommand.about].
 */
class TwitchCommands(private val describe: (Int) -> String) {
    /** The commands [role] can run whose name starts like [typed], e.g. "/ti" or "／ti" for /timeout. */
    fun suggest(typed: String, role: ChatRole): List<TwitchCommand> {
        if (!typed.startsWith('/') && !typed.startsWith('／')) return emptyList()
        val start = typed.substring(1)
        return ALL.filter { it.name.startsWith(start, ignoreCase = true) && it.access.allows(role) }
    }

    /** Null for a command without arguments, one [role] cannot run, or one Chatter does not know. */
    fun hint(typed: TypedArguments, role: ChatRole): ArgumentHint? {
        val command = named(typed.command.removePrefix("/"))?.takeIf { it.access.allows(role) } ?: return null
        if (command.arguments.isEmpty()) return null
        val hint = BotUsage.hint(listOf(command.arguments), describe(command.about), typed) ?: return null
        // Twitch acts on the first one only, so a second name would leave a wrong first one standing.
        return if (typed.before.isEmpty()) hint else hint.copy(namesSomeone = false)
    }

    companion object {
        private val USER = BotArgument("<user>", namesSomeone = true)
        private val MESSAGE = BotArgument("<message>")
        private val REASON = BotArgument("[reason]")
        private val MOD = CommandAccess.Moderator
        private val OWNER = CommandAccess.Broadcaster

        private val TIMEOUTS = listOf("1m", "10m", "1h", "1d", "1w")

        /** Twitch's choices from 10 minutes to 3 months; a month is written as 30 days. */
        private val FOLLOW_TIMES = ChatModes.FOLLOW_MINUTES.filter { it > 0 }.map { minutes ->
            when {
                minutes % 10_080 == 0 -> "${minutes / 10_080}w"
                minutes % 1440 == 0 -> "${minutes / 1440}d"
                minutes % 60 == 0 -> "${minutes / 60}h"
                else -> "${minutes}m"
            }
        }

        /** The names Twitch takes for everyone; a hex color needs Turbo or Prime. */
        private val COLORS = listOf(
            "Blue", "BlueViolet", "CadetBlue", "Chocolate", "Coral", "DodgerBlue", "Firebrick", "GoldenRod",
            "Green", "HotPink", "OrangeRed", "Red", "SeaGreen", "SpringGreen", "YellowGreen",
        )

        /** In the order they are offered. */
        val ALL: List<TwitchCommand> = listOf(
            TwitchCommand("me", listOf(MESSAGE), R.string.cmd_about_me),
            TwitchCommand("w", listOf(USER, MESSAGE), R.string.cmd_about_whisper),
            TwitchCommand("whisper", listOf(USER, MESSAGE), R.string.cmd_about_whisper),
            TwitchCommand("ban", listOf(USER, REASON), R.string.cmd_about_ban, MOD),
            TwitchCommand("unban", listOf(USER), R.string.cmd_about_unban, MOD),
            TwitchCommand("timeout", listOf(USER, BotArgument("[duration]", usual = TIMEOUTS), REASON), R.string.cmd_about_timeout, MOD),
            TwitchCommand("untimeout", listOf(USER), R.string.cmd_about_untimeout, MOD),
            TwitchCommand("warn", listOf(USER, BotArgument("<reason>")), R.string.cmd_about_warn, MOD),
            TwitchCommand("monitor", listOf(USER), R.string.cmd_about_monitor, MOD),
            TwitchCommand("unmonitor", listOf(USER), R.string.cmd_about_unmonitor, MOD),
            TwitchCommand("restrict", listOf(USER), R.string.cmd_about_restrict, MOD),
            TwitchCommand("unrestrict", listOf(USER), R.string.cmd_about_unrestrict, MOD),
            TwitchCommand("clear", emptyList(), R.string.cmd_about_clear, MOD),
            TwitchCommand("slow", listOf(BotArgument("[seconds]", usual = ChatModes.SLOW_SECONDS.map { "$it" })), R.string.cmd_about_slow, MOD),
            TwitchCommand("slowoff", emptyList(), R.string.cmd_about_slowoff, MOD),
            TwitchCommand("followers", listOf(BotArgument("[duration]", usual = FOLLOW_TIMES)), R.string.cmd_about_followers, MOD),
            TwitchCommand("followersoff", emptyList(), R.string.cmd_about_followersoff, MOD),
            TwitchCommand("subscribers", emptyList(), R.string.cmd_about_subscribers, MOD),
            TwitchCommand("subscribersoff", emptyList(), R.string.cmd_about_subscribersoff, MOD),
            TwitchCommand("emoteonly", emptyList(), R.string.cmd_about_emoteonly, MOD),
            TwitchCommand("emoteonlyoff", emptyList(), R.string.cmd_about_emoteonlyoff, MOD),
            TwitchCommand("uniquechat", emptyList(), R.string.cmd_about_uniquechat, MOD),
            TwitchCommand("uniquechatoff", emptyList(), R.string.cmd_about_uniquechatoff, MOD),
            TwitchCommand("shield", emptyList(), R.string.cmd_about_shield, MOD),
            TwitchCommand("shieldoff", emptyList(), R.string.cmd_about_shieldoff, MOD),
            TwitchCommand("announce", listOf(MESSAGE), R.string.cmd_about_announce, MOD),
            TwitchCommand("announceblue", listOf(MESSAGE), R.string.cmd_about_announceblue, MOD),
            TwitchCommand("announcegreen", listOf(MESSAGE), R.string.cmd_about_announcegreen, MOD),
            TwitchCommand("announceorange", listOf(MESSAGE), R.string.cmd_about_announceorange, MOD),
            TwitchCommand("announcepurple", listOf(MESSAGE), R.string.cmd_about_announcepurple, MOD),
            TwitchCommand("shoutout", listOf(USER), R.string.cmd_about_shoutout, MOD),
            TwitchCommand("mod", listOf(USER), R.string.cmd_about_mod, OWNER),
            TwitchCommand("unmod", listOf(USER), R.string.cmd_about_unmod, OWNER),
            TwitchCommand("vip", listOf(USER), R.string.cmd_about_vip, OWNER),
            TwitchCommand("unvip", listOf(USER), R.string.cmd_about_unvip, OWNER),
            TwitchCommand("mods", emptyList(), R.string.cmd_about_mods, OWNER),
            TwitchCommand("vips", emptyList(), R.string.cmd_about_vips, OWNER),
            TwitchCommand("raid", listOf(BotArgument("<channel>", namesSomeone = true)), R.string.cmd_about_raid, OWNER),
            TwitchCommand("unraid", emptyList(), R.string.cmd_about_unraid, OWNER),
            TwitchCommand(
                "commercial",
                listOf(BotArgument("[seconds]", usual = listOf("30", "60", "90", "120", "150", "180"))),
                R.string.cmd_about_commercial,
                OWNER,
            ),
            TwitchCommand("color", listOf(BotArgument("<color>", usual = COLORS)), R.string.cmd_about_color),
            TwitchCommand("clip", emptyList(), R.string.cmd_about_clip),
            // Editors can set markers too, and no badge tells who is one.
            TwitchCommand("marker", listOf(BotArgument("[description]")), R.string.cmd_about_marker),
            TwitchCommand("block", listOf(USER), R.string.cmd_about_block),
            TwitchCommand("unblock", listOf(USER), R.string.cmd_about_unblock),
        )

        private val BY_NAME = ALL.associateBy { it.name }

        fun named(name: String): TwitchCommand? = BY_NAME[name.lowercase()]
    }
}
