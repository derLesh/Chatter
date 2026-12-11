package me.lesh.chatter.ui

import kotlinx.coroutines.flow.StateFlow
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.emotes.HiddenEmotes
import me.lesh.chatter.settings.Settings

/** Shares one filtered emote list between autocomplete and the picker. */
internal class InputEmotes(
    private val settings: StateFlow<Settings>,
    private val emoteVersion: StateFlow<Int>,
    private val hiddenEmotes: StateFlow<HiddenEmotes>,
    private val available: (String?) -> List<Emote>,
) {
    /** What [forChannel] last returned and its inputs. */
    private class EmoteList(
        val channel: String?,
        val version: Int,
        val providers: Set<EmoteProvider>,
        val globalsOff: Set<EmoteProvider>,
        val unlisted: Boolean,
        val hidden: HiddenEmotes,
        val emotes: List<Emote>,
    )

    @Volatile private var lastEmoteList: EmoteList? = null

    /**
     * Emotes the user can type in [channel]; unlisted 7TV emotes only if enabled, hidden ones never.
     * Cached until an input changes, since building it walks every emote and autocomplete asks per
     * keystroke.
     */
    fun forChannel(channel: String?): List<Emote> {
        val s = settings.value
        val version = emoteVersion.value
        val hidden = hiddenEmotes.value
        lastEmoteList?.let {
            if (it.channel == channel && it.version == version &&
                it.providers == s.emoteProviders && it.globalsOff == s.globalEmotesOff &&
                it.unlisted == s.showUnlisted7tv && it.hidden == hidden
            ) return it.emotes
        }
        val emotes = available(channel)
            .filter { it.provider in s.emoteProviders }
            .filter { it.isChannel || it.provider !in s.globalEmotesOff }
            .filterNot { !s.showUnlisted7tv && it.unlisted }
            .filterNot { hidden.hides(it, channel) }
        lastEmoteList = EmoteList(channel, version, s.emoteProviders, s.globalEmotesOff, s.showUnlisted7tv, hidden, emotes)
        return emotes
    }
}
