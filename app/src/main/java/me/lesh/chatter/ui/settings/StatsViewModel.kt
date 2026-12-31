package me.lesh.chatter.ui.settings

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.ImageLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import me.lesh.chatter.channels.ChannelInfo
import me.lesh.chatter.chat.UserPictures
import me.lesh.chatter.stats.Stats
import me.lesh.chatter.stats.StatsRepository
import me.lesh.chatter.ui.launchOnMain
import me.lesh.chatter.ui.screenViewModel

/** What the user wrote, read and used. */
internal class StatsViewModel(
    private val repository: StatsRepository,
    /** In lowercase. */
    blockedLogins: StateFlow<Set<String>>,
    val channelInfo: StateFlow<Map<String, ChannelInfo>>,
    private val pictures: UserPictures,
    private val saveData: StateFlow<Boolean>,
    private val images: () -> ImageLoader,
    private val lastingScope: CoroutineScope,
) : ViewModel() {
    /** Computed only while shown; otherwise counting stays two additions per message. */
    val stats: StateFlow<Stats> = combine(repository.live(), blockedLogins, Stats::withoutMentionsBy)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), repository.stats.value.withoutMentionsBy(blockedLogins.value))
    val userPictures: StateFlow<Map<String, String?>> = pictures.urls
    val imageLoader: ImageLoader get() = images()

    /** Looks up the pictures of [logins], unless the data saver keeps images off. */
    fun requestPictures(logins: Collection<String>) {
        if (!saveData.value) pictures.request(logins)
    }

    fun reset() {
        lastingScope.launchOnMain { repository.reset() }
    }
}

@Composable
internal fun statsViewModel(): StatsViewModel = screenViewModel { c ->
    StatsViewModel(
        repository = c.stats,
        blockedLogins = c.blocked.logins,
        channelInfo = c.channels.info,
        pictures = c.userPictures,
        saveData = c.dataSaving.active,
        images = { c.imageLoader },
        lastingScope = c.scope,
    )
}
