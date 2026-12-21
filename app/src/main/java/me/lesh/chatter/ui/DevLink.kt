package me.lesh.chatter.ui

import me.lesh.chatter.util.INBOX_TAB_MENTIONS
import me.lesh.chatter.util.INBOX_TAB_SAVED
import me.lesh.chatter.util.INBOX_TAB_WHISPERS

/**
 * A screen of the debug build that a link opens straight away, so an agent or a person at the
 * computer skips the taps on the way there:
 *
 * ```sh
 * adb shell am start -n me.lesh.chatter.dev/me.lesh.chatter.MainActivity -d chatter-dev://settings/storage
 * ```
 *
 * Only the debug build listens (see `src/debug/AndroidManifest.xml`), and a link only moves
 * between screens: it never adds a channel or changes a setting. The links:
 *
 * - `chat`, `chat/<channel>`: the chat, on one of the open channels
 * - `channel/<channel>`: a channel's page
 * - `mod-activity/<channel>`: what mods did in a channel you moderate
 * - `chatters/<channel>`: who is in the chat of a channel you moderate
 * - `unban-requests/<channel>`: the open unban requests of a channel you moderate
 * - `search/<channel>`: the search of a channel's chat
 * - `inbox`, `inbox/whispers`, `inbox/saved`
 * - `inbox/whispers/<login>`: the whisper conversation with that person
 * - `settings`, `settings/<page>`, `settings/<page>/<sub-page>`: names from [SettingsPage] and
 *   [SettingsSubPage], in any case, e.g. `settings/filters/mute-keywords`
 */
internal sealed interface DevLink {
    /** The chat, switched to [channel] when it is one of the open ones. */
    data class Chat(val channel: String?) : DevLink

    /** The page of a channel or combined chat, over the chat. */
    data class ChannelPage(val channel: String) : DevLink

    /** What mods did in [channel], over the chat. */
    data class ModActivity(val channel: String) : DevLink

    /** Who is in [channel]'s chat, over the chat. */
    data class Chatters(val channel: String) : DevLink

    /** The search of the chat [page], a channel or a combined chat's key. */
    data class Search(val page: String) : DevLink

    /** The open unban requests of [channel], over the chat. */
    data class UnbanRequests(val channel: String) : DevLink

    data class Inbox(val tab: Int) : DevLink

    /** The whisper conversation with [login], in the inbox. */
    data class Whisper(val login: String) : DevLink

    /** The settings home without [page] or [subPage]; a [subPage] alone goes back to the home. */
    data class Settings(val page: SettingsPage?, val subPage: SettingsSubPage?) : DevLink

    companion object {
        const val SCHEME = "chatter-dev"

        /** The link's screen, or null when it is not a dev link or names no screen there is. */
        fun parse(link: String): DevLink? {
            val rest = link.takeIf { it.startsWith("$SCHEME://") }?.removePrefix("$SCHEME://") ?: return null
            val parts = rest.substringBefore('?').substringBefore('#').split('/').filter { it.isNotEmpty() }
            val arguments = parts.drop(1)
            return when (parts.firstOrNull()?.let(::plain)) {
                "chat" -> when (arguments.size) {
                    0 -> Chat(null)
                    1 -> Chat(arguments[0].lowercase())
                    else -> null
                }
                "channel" -> arguments.singleOrNull()?.let { ChannelPage(it.lowercase()) }
                "modactivity" -> arguments.singleOrNull()?.let { ModActivity(it.lowercase()) }
                "chatters" -> arguments.singleOrNull()?.let { Chatters(it.lowercase()) }
                "unbanrequests" -> arguments.singleOrNull()?.let { UnbanRequests(it.lowercase()) }
                "search" -> arguments.singleOrNull()?.let { Search(it.lowercase()) }
                "inbox" -> when (arguments.map(::plain)) {
                    emptyList<String>(), listOf("mentions") -> Inbox(INBOX_TAB_MENTIONS)
                    listOf("whispers") -> Inbox(INBOX_TAB_WHISPERS)
                    listOf("saved") -> Inbox(INBOX_TAB_SAVED)
                    else -> arguments.takeIf { it.size == 2 && plain(it[0]) == "whispers" }
                        ?.let { Whisper(it[1].lowercase()) }
                }
                "settings" -> settings(arguments.map(::plain))
                else -> null
            }
        }

        private fun settings(names: List<String>): Settings? {
            val page = names.firstOrNull()?.let { name ->
                SettingsPage.entries.firstOrNull { it.inThisBuild && plain(it.name) == name }
            }
            val subName = if (page == null) names.firstOrNull() else names.getOrNull(1)
            val subPage = subName?.let { name -> SettingsSubPage.entries.firstOrNull { plain(it.name) == name } }
            val known = listOfNotNull(page, subPage).size
            return Settings(page, subPage).takeIf { known == names.size }
        }

        /** Lets `blocked-users`, `blocked_users` and `BlockedUsers` all name the same page. */
        private fun plain(name: String): String = name.filter { it.isLetterOrDigit() }.lowercase()
    }
}
