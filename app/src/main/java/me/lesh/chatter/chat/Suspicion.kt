package me.lesh.chatter.chat

/** How Twitch treats a chatter a mod or Twitch itself flagged, in one channel. */
enum class LowTrust {
    /** Their messages go out like anyone's. */
    Off,

    /** Their messages reach the chat, with a mark for the mods. */
    Monitored,

    /** Their messages reach the mods only. */
    Restricted,
}

/** How sure Twitch is that a chatter is someone banned on a new account. */
enum class BanEvasion { Possible, Likely }

/**
 * Why Twitch flags a chatter where the user moderates, as `channel.suspicious_user.message` says it
 * with each of their messages.
 */
data class Suspicion(
    val status: LowTrust,
    /** Null when Twitch does not suspect it. */
    val banEvasion: BanEvasion? = null,
    /** Channels that share their ban list with this one and banned the chatter for good. */
    val sharedBans: Int = 0,
    /** A mod set the status. */
    val markedByMod: Boolean = false,
)
