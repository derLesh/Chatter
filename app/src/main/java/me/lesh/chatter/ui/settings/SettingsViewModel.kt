package me.lesh.chatter.ui.settings

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.ImageLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.lesh.chatter.R
import me.lesh.chatter.ai.ModelState
import me.lesh.chatter.crash.DeviceInfo
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.settings.SettingsRepository
import me.lesh.chatter.ui.UiMessage
import me.lesh.chatter.ui.chat.GlideWatch
import me.lesh.chatter.ui.launchOnMain
import me.lesh.chatter.ui.screenViewModel
import me.lesh.chatter.util.AppIcon

/**
 * The settings, for every page that only shows and changes them, and for the onboarding. Pages with
 * more to do have a view model of their own beside it. The setters are in `SettingSetters.kt`.
 */
internal class SettingsViewModel(
    private val repository: SettingsRepository,
    private val images: () -> ImageLoader,
    /** Null for the moment until it is read. */
    val appIcon: StateFlow<AppIcon?>,
    private val changeAppIcon: suspend (AppIcon) -> Unit,
    /** Whether Gemini Nano can write catch-up summaries on this phone. */
    val onDeviceModel: StateFlow<ModelState>,
    private val prepareModel: suspend () -> Unit,
    /** Looks for an update, unless that happened lately. */
    val checkForUpdate: suspend () -> Unit,
    /** App and device details for bug reports. */
    val device: DeviceInfo,
    /** Says what was refused, such as a word for a list that is full. */
    val tell: suspend (UiMessage) -> Unit,
    /** Outlives the settings, which are often left right after changing something. */
    private val lastingScope: CoroutineScope,
    private val glideWatch: GlideWatch,
) : ViewModel() {
    val settings: StateFlow<Settings> = repository.settings
    val imageLoader: ImageLoader get() = images()

    /** Smooth scrolling is on, but stuttered here. */
    val smoothScrollingPaused: StateFlow<Boolean> get() = glideWatch.paused

    /** Null until read, so a mark that is gone does not flash up. */
    val openedNewCategories: StateFlow<Set<String>?> = repository.openedNewCategories
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun markNewCategoryOpened(name: String) = save { addOpenedNewCategory(name) }

    /** Says that a list takes no more when what was just added found no [room] in it. */
    suspend fun tellIfFull(room: Boolean) {
        if (!room) tell(UiMessage(R.string.list_full))
    }

    /** Writes a setting; the pages follow through [settings]. */
    fun save(write: suspend SettingsRepository.() -> Unit) {
        lastingScope.launchOnMain { repository.write() }
    }

    /** Either way it is tried again: turning it off and on is how a pause ends. */
    fun setSmoothScrolling(v: Boolean) {
        glideWatch.tryAgain()
        save { setSmoothScrolling(v) }
    }

    fun pickAppIcon(icon: AppIcon) {
        lastingScope.launchOnMain { changeAppIcon(icon) }
    }

    /** Checks the model again, and downloads it if the phone can run it but does not have it. */
    fun prepareOnDeviceModel() {
        // Not on the main thread, which starting ML Kit would hold up.
        lastingScope.launch { prepareModel() }
    }
}

@Composable
internal fun settingsViewModel(tell: suspend (UiMessage) -> Unit): SettingsViewModel = screenViewModel { c ->
    SettingsViewModel(
        repository = c.settings,
        images = { c.imageLoader },
        appIcon = c.appIcons.current,
        changeAppIcon = c.appIcons::pick,
        onDeviceModel = c.onDeviceModel.state,
        prepareModel = c.onDeviceModel::prepare,
        checkForUpdate = c.updates::checkIfDue,
        device = c.crashLog.device,
        tell = tell,
        lastingScope = c.scope,
        glideWatch = c.glideWatch,
    )
}
