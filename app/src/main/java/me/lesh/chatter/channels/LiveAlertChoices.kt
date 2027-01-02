package me.lesh.chatter.channels

/**
 * Which channels notify when they go live. The channels in the list do unless turned [off]; other
 * followed channels only when turned [on].
 */
data class LiveAlertChoices(val on: Set<String> = emptySet(), val off: Set<String> = emptySet()) {
    fun wanted(login: String, inList: Boolean): Boolean = if (inList) login !in off else login in on

    /** The choices after turning [login]'s notification [enabled]. */
    fun with(login: String, inList: Boolean, enabled: Boolean): LiveAlertChoices =
        if (inList) copy(off = if (enabled) off - login else off + login)
        else copy(on = if (enabled) on + login else on - login)

    /** The choices once [login] left the list. Turned off there, it stays off, whatever was chosen before it was added. */
    fun removed(login: String): LiveAlertChoices = if (login in off) LiveAlertChoices(on - login, off - login) else this

    /** Undoes [removed] with what was set before, unless [login] was turned on since. */
    fun putBack(login: String, wasOn: Boolean, wasOff: Boolean): LiveAlertChoices =
        if (!wasOff || login in on) this else LiveAlertChoices(on = if (wasOn) on + login else on, off = off + login)
}
