package me.lesh.chatter.chat

import android.content.Context
import kotlinx.coroutines.CancellationException
import me.lesh.chatter.R
import me.lesh.chatter.auth.Account
import me.lesh.chatter.auth.AuthRepository
import me.lesh.chatter.auth.TwitchScopes
import me.lesh.chatter.channels.BlockedUsersRepository
import me.lesh.chatter.eventsub.EventSubPlan
import me.lesh.chatter.net.AnswerLostException
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.net.HelixBlockedUser
import me.lesh.chatter.net.HelixRoleHolder
import me.lesh.chatter.net.HttpException
import me.lesh.chatter.net.NotLoggedInException
import me.lesh.chatter.util.durationText

/**
 * What running a command gave: the line to show in the chat, and whether it [worked]. [link] goes
 * after the line, like a new clip's. [given] is the ban or timeout it gave.
 */
data class CommandOutcome(val text: String, val worked: Boolean, val link: String? = null, val given: GivenPenalty? = null)

/** Runs [ChatCommand]s through Helix and returns a line to show in the chat. */
class CommandExecutor(
    private val context: Context,
    private val helix: HelixApi,
    private val auth: AuthRepository,
    private val whispers: WhisperSender,
    private val blocked: BlockedUsersRepository,
) {
    /**
     * Runs [command] as [account] only: after a switch it fails instead of running as the next one.
     * [isBanned] says whether someone is known to be banned in the channel.
     */
    suspend fun execute(command: ChatCommand, channelId: String?, account: Account?, isBanned: (login: String) -> Boolean): CommandOutcome {
        val me = account?.userId ?: return failed(R.string.error_not_connected)
        // Whispers and blocks need no channel; every other command does. Twitch tells the channel's
        // id right after joining it.
        if (channelId == null && command !is ChatCommand.Whisper && command !is ChatCommand.Block) {
            return failed(R.string.cmd_error_no_channel)
        }
        // Twitch would answer that the ids do not match, which says nothing to someone used to
        // Twitch's own chat, where both lists work everywhere.
        if ((command == ChatCommand.Mods || command == ChatCommand.Vips) && channelId != me) {
            return failed(R.string.cmd_error_own_channel)
        }
        // Without the scope Twitch would only answer 401; telling the user how to grant it helps
        // more.
        requiredScope(command)?.let { scope ->
            if (!TwitchScopes.allows(account.scopes, scope)) return failed(R.string.cmd_error_scope)
        }
        return try {
            run(command, channelId.orEmpty(), me, helix.onlyWhile { auth.account?.userId == me }, isBanned)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure(e)
        }
    }

    /** Why Twitch did not take a decision on a held message, and whether trying again may help. */
    data class HeldRefusal(val text: String, val worthRetrying: Boolean)

    /** Lets a message AutoMod held into the chat or denies it, as [account] only; null if Twitch took it. */
    suspend fun resolveHeld(messageId: String, allow: Boolean, account: Account): HeldRefusal? {
        val me = account.userId
        if (!TwitchScopes.allows(account.scopes, EventSubPlan.AUTOMOD_SCOPE)) return HeldRefusal(str(R.string.cmd_error_scope), false)
        return try {
            helix.onlyWhile { auth.account?.userId == me }.resolveHeldMessage(me, messageId, allow)
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Lost on the way, or Twitch busy. Anything else, like a message already decided or
            // expired, would only be refused again.
            val worthRetrying = when (e) {
                is HttpException -> e.code == 429 || e.code >= 500
                is NotLoggedInException -> false
                else -> true
            }
            HeldRefusal(failure(e).text, worthRetrying)
        }
    }

    private fun failure(e: Exception): CommandOutcome = when {
        e is NotLoggedInException -> failed(R.string.notif_reply_other_account)
        e is AnswerLostException -> failed(R.string.cmd_error_not_confirmed)
        e !is HttpException -> failed(R.string.cmd_error_generic, e.message ?: e.toString())
        else -> failed(refusalText(e), e.apiMessage ?: "HTTP ${e.code}")
    }

    private suspend fun run(
        command: ChatCommand,
        channel: String,
        me: String,
        helix: HelixApi,
        isBanned: (login: String) -> Boolean,
    ): CommandOutcome = when (command) {
        is ChatCommand.Ban -> {
            helix.ban(channel, me, command.userId ?: userId(command.user), null, command.reason)
            done(R.string.cmd_banned, command.user)
        }
        is ChatCommand.Timeout -> {
            helix.ban(channel, me, command.userId ?: userId(command.user), command.seconds, command.reason)
            done(R.string.cmd_timed_out, command.user, formatDuration(command.seconds))
        }
        is ChatCommand.Unban -> {
            val userId = command.userId ?: userId(command.user)
            // Checked last, as another mod can ban them during the lookup.
            val kept = keptText(command, isBanned(command.user))
            if (kept != null) {
                failed(kept, command.user)
            } else {
                helix.unban(channel, me, userId)
                done(R.string.cmd_unbanned, command.user)
            }
        }
        is ChatCommand.Warn -> {
            helix.warn(channel, me, userId(command.user), command.reason)
            done(R.string.cmd_warned, command.user)
        }
        is ChatCommand.Monitor -> {
            helix.markSuspicious(channel, me, userId(command.user), command.restricted)
            done(if (command.restricted) R.string.cmd_restricted else R.string.cmd_monitored, command.user)
        }
        is ChatCommand.Unmonitor -> {
            helix.unmarkSuspicious(channel, me, userId(command.user))
            done(if (command.restricted) R.string.cmd_unrestricted else R.string.cmd_unmonitored, command.user)
        }
        is ChatCommand.Delete -> {
            helix.deleteMessages(channel, me, command.messageId)
            done(R.string.cmd_deleted)
        }
        is ChatCommand.Pin -> {
            helix.pinMessage(channel, me, command.messageId, command.seconds)
            done(R.string.cmd_pinned)
        }
        is ChatCommand.Unpin -> {
            helix.unpinMessage(channel, me, command.messageId)
            done(R.string.cmd_unpinned)
        }
        ChatCommand.Clear -> {
            helix.deleteMessages(channel, me, null)
            done(R.string.cmd_cleared)
        }
        is ChatCommand.Settings -> {
            helix.updateChatSettings(channel, me, command.settings)
            done(R.string.cmd_settings_updated)
        }
        is ChatCommand.Mod -> {
            helix.setModerator(channel, userId(command.user), command.add)
            done(if (command.add) R.string.cmd_modded else R.string.cmd_unmodded, command.user)
        }
        is ChatCommand.Vip -> {
            helix.setVip(channel, userId(command.user), command.add)
            done(if (command.add) R.string.cmd_vipped else R.string.cmd_unvipped, command.user)
        }
        ChatCommand.Mods -> listed(helix.moderators(channel), R.string.cmd_mods, R.string.cmd_no_mods)
        ChatCommand.Vips -> listed(helix.vips(channel), R.string.cmd_vips, R.string.cmd_no_vips)
        is ChatCommand.Announce -> {
            helix.announce(channel, me, command.message, command.color)
            done(R.string.cmd_announced)
        }
        is ChatCommand.ShieldMode -> {
            helix.setShieldMode(channel, me, command.on)
            done(if (command.on) R.string.cmd_shield_on else R.string.cmd_shield_off)
        }
        is ChatCommand.Shoutout -> {
            helix.shoutout(channel, me, userId(command.user))
            done(R.string.cmd_shoutout, command.user)
        }
        is ChatCommand.Raid -> {
            helix.startRaid(channel, userId(command.user))
            done(R.string.cmd_raid, command.user)
        }
        ChatCommand.Unraid -> {
            helix.cancelRaid(channel)
            done(R.string.cmd_unraid)
        }
        is ChatCommand.Commercial -> {
            val ad = helix.startCommercial(channel, command.seconds)
            val length = ad?.length ?: command.seconds
            val started = plural(R.plurals.cmd_commercial, length, length)
            // Rounded up: a break started once that time is up is never refused.
            val nextInMinutes = ((ad?.retryAfter ?: 0) + 59) / 60
            val next = if (nextInMinutes > 0) " " + plural(R.plurals.cmd_commercial_next, nextInMinutes, nextInMinutes) else ""
            CommandOutcome(started + next, worked = true)
        }
        ChatCommand.Clip -> {
            val clip = helix.createClip(channel) ?: throw IllegalStateException(str(R.string.cmd_error_no_clip))
            CommandOutcome(str(R.string.cmd_clipped), worked = true, link = "https://clips.twitch.tv/${clip.id}")
        }
        is ChatCommand.Marker -> {
            val marker = helix.createMarker(channel, command.description)
            if (marker == null) done(R.string.cmd_marker_set) else done(R.string.cmd_marker_at, durationText(marker.positionSeconds.toLong()))
        }
        is ChatCommand.Color -> {
            helix.setChatColor(me, command.color)
            done(R.string.cmd_color, command.color)
        }
        is ChatCommand.Whisper -> whispers.send(command.user, userId = null, message = command.message, account = me).let { CommandOutcome(it.message, it.sent) }
        is ChatCommand.Block -> {
            val user = helix.users(listOf(command.user)).firstOrNull()
                ?: throw IllegalArgumentException(str(R.string.cmd_error_no_user, command.user))
            // Through the block list, so that it and the hidden messages follow at once.
            blocked.change(HelixBlockedUser(user.id, user.login, user.displayName), command.block, helix)
            done(if (command.block) R.string.cmd_blocked else R.string.cmd_unblocked, command.user)
        }
        is ChatCommand.Usage -> failed(R.string.cmd_usage, command.usage)
        is ChatCommand.Unknown -> failed(R.string.error_unsupported_command, command.name)
    }

    /** The scope [command] needs, or null if any account may run it. */
    private fun requiredScope(command: ChatCommand): String? = when (command) {
        is ChatCommand.Ban, is ChatCommand.Timeout, is ChatCommand.Unban -> "moderator:manage:banned_users"
        is ChatCommand.Warn -> "moderator:manage:warnings"
        is ChatCommand.Monitor, is ChatCommand.Unmonitor -> "moderator:manage:suspicious_users"
        is ChatCommand.Delete, ChatCommand.Clear, is ChatCommand.Pin, is ChatCommand.Unpin -> "moderator:manage:chat_messages"
        is ChatCommand.Settings -> "moderator:manage:chat_settings"
        is ChatCommand.Announce -> "moderator:manage:announcements"
        is ChatCommand.ShieldMode -> "moderator:manage:shield_mode"
        is ChatCommand.Shoutout -> "moderator:manage:shoutouts"
        is ChatCommand.Mod, ChatCommand.Mods -> "channel:manage:moderators"
        is ChatCommand.Vip, ChatCommand.Vips -> "channel:manage:vips"
        is ChatCommand.Raid, ChatCommand.Unraid -> "channel:manage:raids"
        is ChatCommand.Commercial -> "channel:edit:commercial"
        ChatCommand.Clip -> "clips:edit"
        is ChatCommand.Marker -> "channel:manage:broadcast"
        is ChatCommand.Block -> "user:manage:blocked_users"
        else -> null
    }

    private suspend fun userId(login: String): String =
        helix.users(listOf(login)).firstOrNull()?.id ?: throw IllegalArgumentException(str(R.string.cmd_error_no_user, login))

    /** [line] with everyone in [people] by name, in alphabetical order, or [nobody] for none. */
    private fun listed(people: List<HelixRoleHolder>, line: Int, nobody: Int): CommandOutcome {
        if (people.isEmpty()) return done(nobody)
        val names = people.map { it.userName.ifEmpty { it.userLogin } }.sortedBy { it.lowercase() }
        return done(line, names.joinToString(", "))
    }

    private fun formatDuration(seconds: Int): String = when {
        seconds % 86_400 == 0 -> "${seconds / 86_400}d"
        seconds % 3600 == 0 -> "${seconds / 3600}h"
        seconds % 60 == 0 -> "${seconds / 60}m"
        else -> "${seconds}s"
    }

    private fun done(res: Int, vararg args: Any) = CommandOutcome(str(res, *args), worked = true)

    private fun failed(res: Int, vararg args: Any) = CommandOutcome(str(res, *args), worked = false)

    private fun str(res: Int, vararg args: Any) = context.getString(res, *args)

    private fun plural(res: Int, count: Int, vararg args: Any) = context.resources.getQuantityString(res, count, *args)
}

/**
 * The string saying why [command] must not go out, or null if it may: Twitch has one call for bans
 * and timeouts, and it lifts whatever is in force.
 */
internal fun keptText(command: ChatCommand.Unban, isBanned: Boolean): Int? =
    command.given?.replacedBy?.value?.let(::replacedText) ?: R.string.cmd_error_banned.takeIf { command.timeoutOnly && isBanned }

/** The string for not taking back a ban or timeout that [penalty] replaced. */
internal fun replacedText(penalty: Penalty): Int = when (penalty) {
    Penalty.Banned -> R.string.undo_banned_since
    is Penalty.TimedOut -> R.string.undo_timed_out_since
}

/** The string for a command Twitch refused with [e]; those without a next step take Twitch's reason. */
internal fun refusalText(e: HttpException): Int = when {
    e.missesScope -> R.string.cmd_error_scope
    // Another 401 can be about a permission: "The ID in broadcaster_id must match the user ID found
    // in the request's OAuth token".
    e.code == 401 && e.apiMessage?.contains("invalid oauth token", ignoreCase = true) == true -> R.string.cmd_error_login
    e.code == 401 || e.code == 403 -> R.string.cmd_error_permission
    else -> R.string.cmd_error_generic
}
