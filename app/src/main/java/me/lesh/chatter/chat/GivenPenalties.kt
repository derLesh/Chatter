package me.lesh.chatter.chat

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.EnumSet
import kotlin.math.abs

/** Where Chatter hears of a ban or timeout, each telling of every one once. */
enum class PenaltySource { Irc, EventSub }

/** A ban, or a timeout of [seconds], that the user gave [login] in [channel]. */
class GivenPenalty internal constructor(
    internal val channel: String,
    internal val login: String,
    internal val seconds: Long?,
    internal val askedAt: Long,
) {
    private val _replacedBy = MutableStateFlow<Penalty?>(null)
    internal val reportedBy: MutableSet<PenaltySource> = EnumSet.noneOf(PenaltySource::class.java)

    /**
     * The ban or timeout [login] was given after this one, which Twitch would lift in its place;
     * null while this is the latest. Stays set, even once the later one is over.
     */
    val replacedBy: StateFlow<Penalty?> = _replacedBy

    internal fun replace(later: Penalty) {
        _replacedBy.value = later
    }
}

/**
 * Tells the bans and timeouts the user gave from those of others, so undo lifts only the user's own.
 * IRC does not say who gave one, so the first report of the same kind and length counts as the
 * user's and every other one as someone else's. Two alike from different mods come as two reports,
 * whichever is first. In doubt something counts as someone else's: a ban that stays can still be
 * lifted by hand, one lifted by mistake lets the person back in. Touched on the chat worker only.
 */
class GivenPenalties(private val now: () -> Long = System::currentTimeMillis) {
    private val latest = ArrayDeque<GivenPenalty>()

    /** To be called before Twitch is asked, as its reports can come before its answer. Null if [command] gives neither. */
    fun asking(channel: String, command: ChatCommand): GivenPenalty? {
        val given = when (command) {
            is ChatCommand.Ban -> GivenPenalty(channel, command.user.lowercase(), null, now())
            is ChatCommand.Timeout -> GivenPenalty(channel, command.user.lowercase(), command.seconds.toLong(), now())
            else -> return null
        }
        latest += given
        if (latest.size > KEPT) latest.removeFirst()
        return given
    }

    /** Twitch did not take [given], or its answer was lost. */
    fun refused(given: GivenPenalty) {
        // What was taken for its report is then another mod's, or it went through after all.
        if (given.reportedBy.isNotEmpty()) replaceEarlier(given)
        latest.remove(given)
    }

    /** Twitch took [given], which ends what the user gave the same person before. */
    fun worked(given: GivenPenalty) = replaceEarlier(given)

    private fun replaceEarlier(given: GivenPenalty) =
        to(given.channel, given.login).takeWhile { it !== given }.forEach { it.replace(penalty(given.seconds)) }

    /** [login] was banned, or timed out for [seconds]. [byUser] is false if [source] named another mod. */
    fun reported(channel: String, login: String, seconds: Long?, source: PenaltySource, byUser: Boolean) {
        val toThem = to(channel, login.lowercase())
        val own = if (byUser) toThem.lastOrNull { it.expects(source, seconds) } else null
        if (own != null) own.reportedBy += source else toThem.forEach { it.replace(penalty(seconds)) }
    }

    fun forget(channel: String) {
        latest.removeAll { it.channel == channel }
    }

    fun clear() = latest.clear()

    private fun to(channel: String, login: String) = latest.filter { it.channel == channel && it.login == login }

    /** IRC may have missed one that was replaced, and the next report is not for it. EventSub names the user, so a late one can be. */
    private fun GivenPenalty.expects(source: PenaltySource, length: Long?): Boolean =
        source !in reportedBy && (source == PenaltySource.EventSub || replacedBy.value == null) && now() - askedAt <= REPORTED_WITHIN_MS &&
            if (seconds == null || length == null) seconds == length else abs(seconds - length) <= LENGTH_SLACK_S

    private fun penalty(seconds: Long?) = if (seconds == null) Penalty.Banned else Penalty.TimedOut.startingAt(now(), seconds)

    private companion object {
        /** Far more than anyone gives while an undo is on offer. */
        const val KEPT = 64

        /** Both sources report within about a second; this leaves room for a slow network. */
        const val REPORTED_WITHIN_MS = 30_000L

        /** EventSub's length is worked out from two timestamps and can be a second or two off. */
        const val LENGTH_SLACK_S = 5
    }
}
