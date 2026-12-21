package me.lesh.chatter.ui.settings

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.CoroutineScope
import me.lesh.chatter.debug.DebugStats
import me.lesh.chatter.settings.SettingsRepository
import me.lesh.chatter.ui.launchOnMain
import me.lesh.chatter.ui.screenViewModel

/** The developer page of debug builds and the debug stats. */
internal class DeveloperViewModel(
    private val debugStats: () -> DebugStats,
    private val settings: SettingsRepository,
    private val lastingScope: CoroutineScope,
) : ViewModel() {
    suspend fun measure() = debugStats().snapshot()

    suspend fun collectGarbage() = debugStats().collectGarbage()

    /** The onboarding comes up again as on a fresh install. */
    fun showOnboardingAgain() {
        lastingScope.launchOnMain { settings.setOnboardingSeen(false) }
    }
}

@Composable
internal fun developerViewModel(): DeveloperViewModel = screenViewModel { c -> DeveloperViewModel({ c.debugStats }, c.settings, c.scope) }
