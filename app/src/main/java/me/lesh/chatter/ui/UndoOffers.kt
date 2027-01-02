package me.lesh.chatter.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalResources
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import me.lesh.chatter.R
import me.lesh.chatter.ui.pill.PillContent
import me.lesh.chatter.ui.pill.PillTone
import me.lesh.chatter.ui.pill.showPill

/**
 * Offers undo through [snackbar] for everything [MainViewModel.undoOffers] brings while this screen
 * is up: a removed channel or combined chat, a ban or timeout from the user card. The chat and the
 * channel settings can both remove, and only one is on screen. A second offer replaces the first
 * snackbar, since cancelling [SnackbarHostState.showSnackbar] dismisses it. Not while the screen
 * slides away: the one coming in offers it; see [LocalScreenLeaving].
 */
@Composable
fun OfferUndo(vm: MainViewModel, snackbar: SnackbarHostState) {
    // Not context.resources, which does not follow a language change.
    val resources = LocalResources.current
    val leaving = LocalScreenLeaving.current
    LaunchedEffect(vm, resources, leaving) {
        if (leaving) return@LaunchedEffect
        vm.undoOffers.collectLatest { offer ->
            val (name, format) = when (offer) {
                is Removal -> offer.name to R.string.page_removed
                is ModerationOffer -> offer.undo.name to if (offer.undo.timeout) R.string.card_timed_out else R.string.card_banned
            }
            val result = offer.whileOffered {
                snackbar.showPill(
                    PillContent.filled(name, PillTone.Plain) { resources.getString(format, it) },
                    actionLabel = resources.getString(R.string.undo),
                )
            }
            if (result == SnackbarResult.ActionPerformed) vm.undo(offer)
        }
    }
}

/** What [show] gives, or null if the offer is withdrawn first, which cancels [show]. */
internal suspend fun <T : Any> UndoOffer.whileOffered(show: suspend () -> T): T? =
    merge(withdrawn.map { null }, flow<T?> { emit(show()) }).first()
