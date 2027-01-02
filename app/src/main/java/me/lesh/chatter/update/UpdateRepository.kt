package me.lesh.chatter.update

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import me.lesh.chatter.changelog.Version
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.net.fetch
import me.lesh.chatter.settings.MobileData
import me.lesh.chatter.settings.SettingsRepository
import me.lesh.chatter.util.runCatchingCancellable
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Checks for a newer release, for the APK installed from GitHub. Play updates its own installs and
 * forbids pointing elsewhere, so Play builds have [enabled] false.
 *
 * Asks at most once a day while the app is open and stores the answer. After a failed check
 * the next start tries again.
 */
class UpdateRepository(
    private val http: OkHttpClient,
    private val settings: SettingsRepository,
    versionName: String,
    private val enabled: Boolean,
    savesData: (MobileData) -> Boolean,
    scope: CoroutineScope,
) {
    private val installed = Version.parse(versionName)
    private val daily = DailyUpdateCheck(settings, savesData, scope)

    /** The newer release if the user wants to hear about it, otherwise null. */
    val available: StateFlow<AvailableUpdate?> = combine(
        settings.settings.map { it.updateCheck },
        settings.availableUpdate,
    ) { on, stored ->
        val update = stored?.let { runCatching { AppJson.decodeFromString<AvailableUpdate>(it) }.getOrNull() }
        // After installing it, the stored release is no longer newer.
        update?.takeIf { enabled && on && UpdateCheck.isNewer(it, installed) }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    /** Asks GitHub unless that was done less than a day ago. */
    fun checkIfDue() {
        if (!enabled) return
        daily.runIfDue { now ->
            val request = Request.Builder()
                .url(UpdateCheck.LATEST_URL)
                .header("Accept", "application/vnd.github+json")
                .build()
            val json = runCatchingCancellable { http.fetch(request) }.getOrElse {
                // The user did not ask for this, so nothing goes on screen.
                AppLog.i(TAG, "Could not ask GitHub for the latest release", it)
                return@runIfDue
            }
            val update = UpdateCheck.parse(json) ?: return@runIfDue
            settings.setAvailableUpdate(AppJson.encodeToString(AvailableUpdate.serializer(), update), now)
        }
    }

    private companion object {
        const val TAG = "UpdateRepository"
    }
}
