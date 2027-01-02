package me.lesh.chatter.update

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import me.lesh.chatter.net.DataSaving
import me.lesh.chatter.settings.MobileData
import me.lesh.chatter.settings.SettingsRepository

/** Decides whether to look for an update now: at most once a day, and only if the user wants it. */
class DailyUpdateCheck(
    private val settings: SettingsRepository,
    /** Whether to save data under that setting, and so not check; see [DataSaving]. */
    private val savesData: (MobileData) -> Boolean,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var checking: Job? = null
    private var lastTry: Long? = null

    /**
     * Calls [ask] if it is time, [waitMs] from now. It stores the time it gets with the answer;
     * without an answer a later call asks again, but not each time the chat comes on screen.
     */
    fun runIfDue(waitMs: Long = 0, ask: suspend (now: Long) -> Unit) {
        if (checking?.isActive == true) return
        checking = scope.launch {
            delay(waitMs)
            val chosen = settings.stored()
            if (!chosen.updateCheck || savesData(chosen.mobileData)) return@launch
            val now = clock()
            if (!UpdateCheck.isDue(settings.updateCheckedAt.first(), now) || !UpdateCheck.isDue(lastTry, now, RETRY_MS)) return@launch
            lastTry = now
            ask(now)
        }
    }

    private companion object {
        const val RETRY_MS = 60 * 60 * 1000L
    }
}
