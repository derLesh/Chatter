package me.lesh.chatter.util

import android.content.Context
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.lesh.chatter.settings.SettingsRepository
import java.time.LocalDate
import kotlin.time.Duration.Companion.hours

/** A new launcher icon; [autoWindow] when a season set it by itself, so it does so only once. */
data class IconChange(val icon: AppIcon, val autoWindow: String? = null)

/**
 * What the launcher icon becomes on [today], or null when it stays. A seasonal icon gives way to
 * [own] once its days are over; with [auto] each season's icon is set once, on its first day the
 * app runs, so picking another one during the season sticks. [lastAutoWindow] is the
 * [IconChange.autoWindow] set last. A season never replaces the Nightly icon by itself, since that
 * icon is how Nightly is told apart from Chatter.
 */
fun iconChangeOn(today: LocalDate, current: AppIcon, own: AppIcon, auto: Boolean, lastAutoWindow: String?): IconChange? {
    if (auto && own != AppIcon.Nightly) {
        val due = AppIcon.entries.firstOrNull { it.season?.isOn(today) == true }
        val window = due?.season?.let { "${it.name} ${it.nextStart(today)}" }
        if (due != null && window != lastAutoWindow) return IconChange(due, window)
    }
    return if (current.season?.isOn(today) == false) IconChange(own) else null
}

/** Where Android keeps the launcher icon; each call asks the system several times. */
interface LauncherIcon {
    fun current(): AppIcon
    fun set(icon: AppIcon)

    companion object {
        /** [appVisible] is whether the app's own window is in front, which then stays open. */
        fun of(context: Context, appVisible: () -> Boolean) = object : LauncherIcon {
            override fun current() = AppIcon.current(context)
            override fun set(icon: AppIcon) = AppIcon.set(context, icon, appVisible())
        }
    }
}

/**
 * Sets the launcher icon: by hand from the picker, and by itself on special days while the user
 * lets it. Checked at start, every hour while the app runs, and when the switch changes.
 */
class AppIconSwitcher(
    private val launcher: LauncherIcon,
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
    /** Returns once the window of an app being opened is there, or none is to be expected. */
    private val awaitWindow: suspend () -> Unit,
    /** Injected for tests. */
    private val today: () -> LocalDate = LocalDate::now,
    /** Injected for tests. */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _current = MutableStateFlow<AppIcon?>(null)
    /** The icon the launcher shows now; null until it is read right after the start. */
    val current: StateFlow<AppIcon?> = _current

    /** Keeps a pick from being undone by a season that was looked at just before. */
    private val changing = Mutex()

    fun start() {
        scope.launch(io) {
            changing.withLock { _current.value = launcher.current() }
            // An icon changed before that would close the app that was just opened.
            awaitWindow()
            var wasAuto: Boolean? = null
            settings.seasonalAppIcons.collectLatest { auto ->
                if (wasAuto == true && !auto) giveSeasonWay()
                wasAuto = auto
                while (true) {
                    update(auto)
                    // Days change at midnight; an hour late is soon enough for an icon.
                    delay(1.hours)
                }
            }
        }
    }

    /** The user's own choice; a non-seasonal one is what a season gives way to again. */
    suspend fun pick(icon: AppIcon) = withContext(io) {
        changing.withLock {
            if (icon.season == null) settings.setOwnAppIcon(icon.name)
            set(icon)
        }
    }

    private fun set(icon: AppIcon) {
        launcher.set(icon)
        _current.value = icon
    }

    private suspend fun update(auto: Boolean) = changing.withLock {
        val current = launcher.current()
        // Picked before there was anything to give way to.
        if (current.season == null && settings.ownAppIcon() == null) settings.setOwnAppIcon(current.name)
        val change = iconChangeOn(today(), current, own(current), auto, settings.lastAutoAppIcon()) ?: return@withLock
        if (change.icon != current) set(change.icon)
        change.autoWindow?.let { settings.setLastAutoAppIcon(it) }
    }

    /** Turning the switch off takes a seasonal icon away again. */
    private suspend fun giveSeasonWay() = changing.withLock {
        val current = launcher.current()
        if (current.season != null) set(own(current))
    }

    private suspend fun own(current: AppIcon): AppIcon =
        settings.ownAppIcon()?.let { name -> AppIcon.entries.firstOrNull { it.name == name && it.season == null && it.listed } }
            ?: current.takeIf { it.season == null }
            ?: AppIcon.default
}
