package me.lesh.chatter.update

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.settings.MobileData
import me.lesh.chatter.settings.SettingsRepository
import me.lesh.chatter.util.runCatchingCancellable
import java.io.IOException

/** An update waiting on Google Play. [hiddenInChat]: the user closed the hint over the chat for this version. */
data class PlayUpdate(val versionCode: Int, val hiddenInChat: Boolean)

/**
 * Checks Google Play for an update, for the Play build. Play installs updates by itself, but only on an
 * idle, charging phone and while the app is not in the foreground, so it can take days.
 */
class PlayUpdateRepository(
    /** See [newerVersionOnPlay]; null in a build that does not come from Play. */
    private val newerVersion: (suspend () -> Int?)?,
    private val settings: SettingsRepository,
    installed: Int,
    savesData: (MobileData) -> Boolean,
    private val scope: CoroutineScope,
    clock: () -> Long = System::currentTimeMillis,
) {
    private val daily = DailyUpdateCheck(settings, savesData, scope, clock)

    val available: StateFlow<PlayUpdate?> = if (newerVersion == null) {
        MutableStateFlow(null)
    } else {
        // After installing it, the stored version is no longer newer.
        settings.playUpdate.map { update -> update?.takeIf { it.versionCode > installed } }
            .stateIn(scope, SharingStarted.Eagerly, null)
    }

    fun checkIfDue() {
        val ask = newerVersion ?: return
        // Asking may start the Play Store's process, which would slow down the start of the chat.
        daily.runIfDue(waitMs = START_SETTLED_MS) { now ->
            val answer = withTimeoutOrNull(ANSWER_LIMIT_MS) { runCatchingCancellable { ask() } }
                ?: Result.failure(IOException("No answer"))
            answer
                .onSuccess { settings.setPlayUpdate(it, now) }
                .onFailure { AppLog.i(TAG, "Could not ask Google Play for an update", it) }
        }
    }

    fun hideInChat() {
        val update = available.value ?: return
        scope.launch { settings.hidePlayUpdate(update.versionCode) }
    }

    private companion object {
        const val TAG = "PlayUpdateRepository"
        const val START_SETTLED_MS = 5_000L

        /** The Play Store may update itself meanwhile and never answer; Chatter's process lives for weeks. */
        const val ANSWER_LIMIT_MS = 30_000L
    }
}
