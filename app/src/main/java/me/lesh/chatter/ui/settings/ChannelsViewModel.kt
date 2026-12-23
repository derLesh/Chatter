package me.lesh.chatter.ui.settings

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import coil3.ImageLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import me.lesh.chatter.channels.ChannelGroup
import me.lesh.chatter.channels.ChannelInfo
import me.lesh.chatter.channels.ChannelRepository
import me.lesh.chatter.channels.LiveAlertChoices
import me.lesh.chatter.net.HelixFollowedChannel
import me.lesh.chatter.ui.launchOnMain
import me.lesh.chatter.ui.screenViewModel
import me.lesh.chatter.util.runCatchingCancellable

/**
 * What is set on each channel: whether it notifies and whether it counts in the title bar. Changing
 * the list itself is up to [me.lesh.chatter.ui.ChannelActions], since the chat follows it.
 */
internal class ChannelsViewModel(
    private val repository: ChannelRepository,
    /** Every channel this Twitch user follows. */
    private val follows: suspend (userId: String) -> List<HelixFollowedChannel>,
    private val ownId: () -> String?,
    private val images: () -> ImageLoader,
    private val lastingScope: CoroutineScope,
) : ViewModel() {
    val channels: StateFlow<List<String>> = repository.channels

    /** Channels and combined chats in the user's own order. */
    val pages: StateFlow<List<String>> = repository.pages

    /** Combined chats by their key in [pages]. */
    val groups: StateFlow<Map<String, ChannelGroup>> = repository.groups
    val channelInfo: StateFlow<Map<String, ChannelInfo>> = repository.info
    val customNames: StateFlow<Map<String, String>> = repository.customNames
    val muted: StateFlow<Set<String>> = repository.mutedChannels
    val hiddenUnread: StateFlow<Set<String>> = repository.hiddenUnread
    val liveAlerts: StateFlow<LiveAlertChoices> = repository.liveAlerts
    val imageLoader: ImageLoader get() = images()

    fun setNotify(login: String, enabled: Boolean) {
        lastingScope.launchOnMain { repository.setNotify(login, enabled) }
    }

    fun setUnreadVisible(login: String, visible: Boolean) {
        lastingScope.launchOnMain { repository.setUnreadVisible(login, visible) }
    }

    fun setLiveAlert(login: String, enabled: Boolean) {
        lastingScope.launchOnMain { repository.setLiveAlert(login, enabled) }
    }

    /** Who the account follows, by name; empty for a guest and when Twitch does not answer. */
    suspend fun followed(): List<HelixFollowedChannel> {
        val userId = ownId() ?: return emptyList()
        return runCatchingCancellable { follows(userId) }.getOrDefault(emptyList())
            .sortedBy { it.displayName.lowercase() }
    }
}

@Composable
internal fun channelsViewModel(): ChannelsViewModel = screenViewModel { c ->
    ChannelsViewModel(
        repository = c.channels,
        follows = c.helix::followedChannels,
        ownId = { c.auth.account?.userId },
        images = { c.imageLoader },
        lastingScope = c.scope,
    )
}
