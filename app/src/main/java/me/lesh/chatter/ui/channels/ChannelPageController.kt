package me.lesh.chatter.ui.channels

import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.lesh.chatter.R
import me.lesh.chatter.channels.ChannelAbout
import me.lesh.chatter.channels.ChannelAboutSource
import me.lesh.chatter.channels.ChannelGroup
import me.lesh.chatter.channels.ChannelSettings
import me.lesh.chatter.channels.ChannelSettingsChange
import me.lesh.chatter.channels.ChannelSettingsForm
import me.lesh.chatter.channels.SettingsPart
import me.lesh.chatter.channels.StreamCategory
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.SharedItems
import me.lesh.chatter.chat.SharedItemsFinder
import me.lesh.chatter.emotes.EmoteEditOutcome
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.PendingEmoteEdit
import me.lesh.chatter.ui.SevenTvEdits
import me.lesh.chatter.ui.UiMessage
import me.lesh.chatter.ui.pill.PillTone
import me.lesh.chatter.util.runCatchingCancellable

/** Loads a channel page and keeps its cached details in sync with edits. */
internal class ChannelPageController(
    private val scope: CoroutineScope,
    private val activeAccountId: StateFlow<String?>,
    channelAbout: ChannelAboutSource,
    private val channelSettings: ChannelSettings,
    private val sevenTv: SevenTvEdits,
    private val settings: StateFlow<Settings>,
    private val shownIn: suspend (String) -> List<ChatItem>,
    private val previewsAllowed: () -> Boolean,
    private val tell: suspend (UiMessage) -> Unit,
) {
    private val cache = ChannelPageCache(scope, activeAccountId, channelAbout::load, { page ->
        if (channelSettings.mayChange(page)) channelSettings.load(page) else null
    })

    init {
        scope.launch { sevenTv.switchedSets.collect { cache.invalidate(it.channel) } }
    }

    fun prepare(page: String) = cache.prepare(page)

    suspend fun load(page: String) = cache.load(page)

    suspend fun searchCategories(query: String): List<StreamCategory> = channelSettings.searchCategories(query)

    /**
     * Saves [change] and returns the part of it that went through: the title, category, tags and
     * language if Twitch took them, the 7TV set if it is switched. A switch that first needs a 7TV
     * login is not, yet. Each part brings its own message.
     */
    fun save(channel: String, change: ChannelSettingsChange): Deferred<ChannelSettingsChange> {
        val account = activeAccountId.value
        return scope.async {
            val streamSaved = change.changesStream && channelSettings.saveStream(channel, change, account)
            if (change.changesStream) {
                tell(
                    if (streamSaved) UiMessage(R.string.channel_settings_saved, tone = PillTone.Success) else UiMessage(R.string.channel_settings_save_failed),
                )
            }
            val switched = change.emoteSet?.takeIf { sevenTv.edit(PendingEmoteEdit.SwitchSet(channel, it, account)) == EmoteEditOutcome.Done }
            val applied = (if (streamSaved) change else ChannelSettingsChange()).copy(emoteSet = switched)
            // Even a refused change may mean the page is out of date.
            cache.invalidate(channel)
            applied
        }
    }

    /**
     * The media and links in the messages of [page], a channel or a combined chat, as its chat
     * shows them. What counts as media is what the chat shows as a picture, GIF or video card right
     * now; with Battery Saver or data saving on, that is nothing, so nothing is fetched for it.
     */
    suspend fun sharedIn(page: String): SharedItems {
        val messages = shownIn(page)
        val s = settings.value
        val previews = previewsAllowed()
        return withContext(Dispatchers.Default) {
            SharedItemsFinder.find(
                messages,
                imageHosts = if (s.inlineImages && previews) s.imageHosts else emptyList(),
                postSites = if (previews) s.postSites else emptySet(),
                gifs = s.showGifs && previews,
            )
        }
    }
}

/** Shares in-flight requests between the channel menu and page, separately for each account. */
internal class ChannelPageCache(
    private val scope: CoroutineScope,
    private val activeAccountId: StateFlow<String?>,
    private val loadAbout: suspend (String) -> ChannelAbout?,
    private val loadSettings: suspend (String) -> ChannelSettingsForm?,
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
) {
    fun invalidate(channel: String) {
        pageLoads.keys.removeAll { it.first == channel }
    }

    /**
     * What a channel page asks Twitch and 7TV, started as soon as the page may be opened and kept
     * a few minutes, so the page shows complete at once. [settings] holds null where the user may
     * change nothing, and fails where that could not be found out. Touched on the main thread only.
     */
    private class PageLoad(val at: Long, val about: Deferred<ChannelAbout?>, val settings: Deferred<Result<ChannelSettingsForm?>>) {
        suspend fun failed(): Boolean {
            val form = settings.await().getOrElse { return true }
            return about.await() == null || form != null && (form.stream == SettingsPart.Failed || form.emoteSets == SettingsPart.Failed)
        }
    }

    /** By page and the account it was loaded for; holds only the last pages held or opened. */
    private val pageLoads = LinkedHashMap<Pair<String, String?>, PageLoad>()

    /** Starts loading [page]'s channel page, as its menu opens; opening it then waits less or not at all. */
    fun prepare(page: String) {
        if (!ChannelGroup.isKey(page)) pageLoad(page)
    }

    private fun pageLoad(page: String): PageLoad {
        val now = elapsed()
        pageLoads.entries.removeAll { now - it.value.at > PAGE_FRESH_MS }
        val key = page to activeAccountId.value
        pageLoads[key]?.let { return it }
        while (pageLoads.size >= PAGES_KEPT) pageLoads.remove(pageLoads.keys.first())
        return PageLoad(
            at = now,
            about = scope.async { runCatchingCancellable { loadAbout(page) }.getOrNull() },
            settings = scope.async {
                runCatchingCancellable { loadSettings(page) }
            },
        ).also { load ->
            pageLoads[key] = load
            // Not kept, so opening the page after its menu tries again, as does the next visit.
            scope.launch { if (load.failed()) pageLoads.values.remove(load) }
        }
    }

    /** What Twitch says about [page] and, where the user may change it, its settings. */
    suspend fun load(page: String): Pair<ChannelAbout?, ChannelSettingsForm?> {
        val load = pageLoad(page)
        return load.about.await() to load.settings.await().getOrNull()
    }

    private companion object {
        /** How long a channel page's answers from Twitch and 7TV are shown again without asking. */
        const val PAGE_FRESH_MS = 5 * 60_000L

        /** Channel pages whose answers are kept at once; a handful is all one sitting opens. */
        const val PAGES_KEPT = 16
    }
}
