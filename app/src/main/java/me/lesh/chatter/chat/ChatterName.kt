package me.lesh.chatter.chat

import me.lesh.chatter.settings.NameStyle

/**
 * A chatter's name as [style] shows it, or the [nickname] the user gave them. Twitch display names
 * differ from the login only in case, unless written in another script: "다니엘" for "daniel".
 */
fun chatterName(displayName: String?, login: String?, style: NameStyle, nickname: String? = null): String {
    nickname?.let { return it }
    val display = displayName?.ifEmpty { null } ?: login ?: ""
    if (login.isNullOrEmpty()) return display
    return when (style) {
        NameStyle.DisplayName -> display
        NameStyle.Login -> login
        NameStyle.OtherScripts -> if (display.equals(login, ignoreCase = true)) display else "$display ($login)"
        NameStyle.Both -> if (display == login) display else "$display ($login)"
    }
}

/** How a command names someone: the display name where it is only the [login] in other capitals, else the login. */
fun nameInCommand(displayName: String, login: String): String =
    if (displayName.equals(login, ignoreCase = true)) displayName else login
