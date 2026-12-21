package me.lesh.chatter.ui.settings

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import coil3.ImageLoader
import kotlinx.coroutines.CoroutineScope
import me.lesh.chatter.R
import me.lesh.chatter.badges.Badge
import me.lesh.chatter.badges.HiddenBadgeRepository
import me.lesh.chatter.emotes.HiddenEmote
import me.lesh.chatter.emotes.HiddenEmoteRepository
import me.lesh.chatter.ui.UiMessage
import me.lesh.chatter.ui.launchOnMain
import me.lesh.chatter.ui.screenViewModel

/** The emotes and badges the user does not want to see. */
internal class HiddenListsViewModel(
    private val emotes: HiddenEmoteRepository,
    private val badges: HiddenBadgeRepository,
    /** One badge of every kind loaded so far; see [me.lesh.chatter.badges.BadgeRepository.knownKinds]. */
    val knownBadgeKinds: () -> List<Badge>,
    private val images: () -> ImageLoader,
    private val tell: suspend (UiMessage) -> Unit,
    private val lastingScope: CoroutineScope,
) : ViewModel() {
    val hiddenEmotes = emotes.hidden
    val hiddenBadges = badges.hidden
    val hiddenBadgeKinds = badges.hiddenKinds
    val imageLoader: ImageLoader get() = images()

    fun showEmote(hidden: HiddenEmote) {
        lastingScope.launchOnMain { emotes.show(hidden) }
    }

    /** Leaves every badge of [badge]'s kind out, in every channel. */
    fun hideBadge(badge: Badge) {
        lastingScope.launchOnMain { if (!badges.hide(badge)) tell(UiMessage(R.string.list_full)) }
    }

    /** Shows the kind of badge [kind] names again; see [Badge.kind]. */
    fun showBadge(kind: String) {
        lastingScope.launchOnMain { badges.show(kind) }
    }
}

@Composable
internal fun hiddenListsViewModel(tell: suspend (UiMessage) -> Unit): HiddenListsViewModel = screenViewModel { c ->
    HiddenListsViewModel(
        emotes = c.hiddenEmotes,
        badges = c.hiddenBadges,
        knownBadgeKinds = c.badges::knownKinds,
        images = { c.imageLoader },
        tell = tell,
        lastingScope = c.scope,
    )
}
