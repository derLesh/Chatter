package me.lesh.chatter.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import me.lesh.chatter.R
import me.lesh.chatter.ui.pill.PillContent
import me.lesh.chatter.ui.pill.PillTone
import me.lesh.chatter.ui.pill.showPill

/**
 * Offers undo through [snackbar] for everything [MainViewModel.undoOffers] brings while this screen
 * is up: a removed channel or combined chat, a ban, timeout or block from the user card. The chat
 * and the channel settings can both remove, and only one is on screen. A second offer replaces the
 * first snackbar, since cancelling [SnackbarHostState.showSnackbar] dismisses it. Not while the
 * screen slides away: the one coming in offers it; see [LocalScreenLeaving].
 */
@Composable
fun OfferUndo(vm: MainViewModel, snackbar: SnackbarHostState) {
    // Not context.resources, which does not follow a language change.
    val resources = LocalResources.current
    val leaving = LocalScreenLeaving.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(vm, resources, leaving, lifecycle) {
        if (leaving) return@LaunchedEffect
        vm.undoOffers.collectLatest { offer ->
            val (name, format) = when (offer) {
                is Removal -> offer.name to R.string.page_removed
                is ModerationOffer -> offer.undo.name to if (offer.undo.timeout) R.string.card_timed_out else R.string.card_banned
                is BlockOffer -> offer.name to R.string.card_blocked
            }
            // A report opens Twitch over the chat, for longer than the pill stays up.
            val waitsForReturn = offer is BlockOffer && offer.block.reporting
            val resumed = lifecycle.currentStateFlow.map { it.isAtLeast(Lifecycle.State.RESUMED) }
            val result = offer.whileOffered(inReach = if (waitsForReturn) resumed else flowOf(true)) {
                snackbar.showPill(
                    PillContent.filled(name, PillTone.Plain) { resources.getString(format, it) },
                    actionLabel = resources.getString(R.string.undo),
                )
            }
            if (result == SnackbarResult.ActionPerformed) vm.undo(offer)
        }
    }
}

/**
 * What [show] gives, or null if the offer is withdrawn first, which cancels [show]. It runs only while
 * [inReach] and starts over each time that turns true again.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun <T : Any> UndoOffer.whileOffered(inReach: Flow<Boolean> = flowOf(true), show: suspend () -> T): T? =
    merge<T?>(
        withdrawn.map { null },
        inReach.distinctUntilChanged().mapLatest { if (it) show() else null }.filterNotNull(),
    ).first()
