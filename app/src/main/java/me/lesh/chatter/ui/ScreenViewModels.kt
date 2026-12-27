package me.lesh.chatter.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.retain.RetainObserver
import androidx.compose.runtime.retain.retain
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.lesh.chatter.AppContainer
import me.lesh.chatter.ChatterApp

/**
 * The view model [create] makes, for as long as the screen asking for it is open; see
 * [ScreenViewModels]. A screen that can show another channel in place of the first passes it as [key].
 *
 * [create] takes out of the container what the view model needs, so its constructor names what it
 * depends on and a test can fake it.
 */
@Composable
internal inline fun <reified VM : ViewModel> screenViewModel(key: String? = null, crossinline create: (AppContainer) -> VM): VM {
    val app = LocalContext.current.applicationContext as ChatterApp
    return viewModel(key = key) { create(app.container) }
}

/**
 * Keeps the view models [content] asks for while it is on screen. They outlive turning the phone and
 * are cleared with their coroutines once [content] is gone; without this they would live as long as
 * the activity. So what has to finish after the user left, such as an answer on its way to Twitch,
 * runs in [AppContainer.scope] instead of the view model's own.
 */
@Composable
internal fun ScreenViewModels(content: @Composable () -> Unit) {
    val owner = retain { ScreenViewModelOwner() }
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner, content = content)
}

/** Counts the screen as unfinished while it is open; see [me.lesh.chatter.chat.ChatWindows.watchUnfinished]. */
@Composable
internal fun KeepAppWhileOpen() {
    // Not there in previews.
    val windows = (LocalContext.current.applicationContext as? ChatterApp)?.container?.chat?.windows ?: return
    DisposableEffect(windows) {
        val screen = Any()
        windows.watchUnfinished(screen) { true }
        onDispose { windows.forgetUnfinished(screen) }
    }
}

/**
 * Runs in this lasting scope, but on the main thread like `viewModelScope`, so that two quick changes
 * of one thing are written in the order they were made.
 */
internal fun CoroutineScope.launchOnMain(block: suspend CoroutineScope.() -> Unit): Job =
    launch(Dispatchers.Main.immediate, block = block)

/** What [pick] takes out of [state], such as one channel's entry, for as long as somebody collects it. */
internal fun <T, R> CoroutineScope.partOf(state: StateFlow<T>, pick: (T) -> R): StateFlow<R> =
    state.map(pick).stateIn(this, SharingStarted.WhileSubscribed(), pick(state.value))

private class ScreenViewModelOwner : ViewModelStoreOwner, RetainObserver {
    override val viewModelStore = ViewModelStore()

    override fun onRetained() = Unit
    override fun onEnteredComposition() = Unit
    override fun onExitedComposition() = Unit

    override fun onRetired() = viewModelStore.clear()

    /** The first composition was given up halfway and may have made view models already. */
    override fun onUnused() = viewModelStore.clear()
}
