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
 * between screens: it never adds a channel or changes a setting. AGENTS.md lists the links.
 */
internal sealed interface DevLink {
    /** The chat, switched to [channel] when it is one of the open ones. */
    data class Chat(val channel: String?) : DevLink

    /** The page of a channel or combined chat, over the chat. */
    data class ChannelPage(val channel: String) : DevLink

    data class Inbox(val tab: Int) : DevLink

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
                "inbox" -> when (arguments.map(::plain)) {
                    emptyList<String>(), listOf("mentions") -> Inbox(INBOX_TAB_MENTIONS)
                    listOf("whispers") -> Inbox(INBOX_TAB_WHISPERS)
                    listOf("saved") -> Inbox(INBOX_TAB_SAVED)
                    else -> null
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
