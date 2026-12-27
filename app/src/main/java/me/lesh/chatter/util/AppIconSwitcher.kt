package me.lesh.chatter.util

import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.lesh.chatter.settings.SettingsRepository
import java.time.LocalDate
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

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

    /**
     * Whether the app the user left can be closed by [set] without them noticing: not while a page or
     * file picker is open on top of it, and not while the phone is locked, which returns to the app.
     */
    fun canCloseApp(): Boolean

    companion object {
        fun of(context: Context) = object : LauncherIcon {
            override fun current() = AppIcon.current(context)
            override fun set(icon: AppIcon) = AppIcon.set(context, icon)

            override fun canCloseApp(): Boolean {
                if (!context.getSystemService(PowerManager::class.java).isInteractive) return false
                if (context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) return false
                return context.getSystemService(ActivityManager::class.java).appTasks.none { task ->
                    // Throws for a task that has just gone.
                    runCatching { (task.taskInfo?.numActivities ?: 0) > 1 }.getOrDefault(false)
                }
            }
        }
    }
}

/**
 * Sets the launcher icon: by hand from the picker, and by itself on special days while the user
 * lets it. Checked at start, every hour while the app runs, and when the switch changes.
 *
 * A chosen icon waits until the app was left, because Android closes the open app when its launcher
 * icon changes (see [AppIcon.set]).
 */
class AppIconSwitcher(
    private val launcher: LauncherIcon,
    private val settings: SettingsRepository,
    private val appVisible: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    /** Injected for tests. */
    private val today: () -> LocalDate = LocalDate::now,
    /** Injected for tests. */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _current = MutableStateFlow<AppIcon?>(null)
    /** The icon the launcher shows now; null until it is read right after the start. */
    val current: StateFlow<AppIcon?> = _current

    private val _chosen = MutableStateFlow<AppIcon?>(null)
    /** The icon picked last or set by a season, which [current] follows once the app was left. */
    val chosen: StateFlow<AppIcon?> = _chosen

    /** Keeps a pick from being undone by a season that was looked at just before. */
    private val changing = Mutex()

    fun start() {
        scope.launch(io) {
            changing.withLock {
                val shown = launcher.current()
                _current.value = shown
                _chosen.value = shown
                // Chosen before the process ended, which came before the app was left.
                val pending = settings.pendingAppIcon()
                AppIcon.entries.firstOrNull { it.name == pending }?.let { _chosen.value = it }
            }
            launch { switchOnceLeft() }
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
            choose(icon)
        }
    }

    private suspend fun choose(icon: AppIcon) {
        settings.setPendingAppIcon(icon.name.takeIf { icon != _current.value })
        _chosen.value = icon
    }

    private suspend fun switchOnceLeft() {
        var opened = false
        combine(_chosen, _current, appVisible, ::Triple).collectLatest { (chosen, current, visible) ->
            if (visible) opened = true
            if (visible || chosen == null || chosen == current) return@collectLatest
            delay(if (opened) AFTER_LEAVING else AFTER_START)
            while (!launcher.canCloseApp()) delay(1.minutes)
            // Coming back now must not leave the shortcuts and notifications with the old icon.
            withContext(NonCancellable) { switchTo(chosen) }
        }
    }

    private suspend fun switchTo(icon: AppIcon) = changing.withLock {
        if (_chosen.value != icon) return@withLock
        launcher.set(icon)
        settings.setPendingAppIcon(null)
        _current.value = icon
    }

    private suspend fun update(auto: Boolean) = changing.withLock {
        val chosen = _chosen.value ?: return@withLock
        // Picked before there was anything to give way to.
        if (chosen.season == null && settings.ownAppIcon() == null) settings.setOwnAppIcon(chosen.name)
        val change = iconChangeOn(today(), chosen, own(chosen), auto, settings.lastAutoAppIcon()) ?: return@withLock
        if (change.icon != chosen) choose(change.icon)
        change.autoWindow?.let { settings.setLastAutoAppIcon(it) }
    }

    /** Turning the switch off takes a seasonal icon away again. */
    private suspend fun giveSeasonWay() = changing.withLock {
        val chosen = _chosen.value ?: return@withLock
        if (chosen.season != null) choose(own(chosen))
    }

    private suspend fun own(chosen: AppIcon): AppIcon =
        settings.ownAppIcon()?.let { name -> AppIcon.entries.firstOrNull { it.name == name && it.season == null && it.listed } }
            ?: chosen.takeIf { it.season == null }
            ?: AppIcon.default

    private companion object {
        /** Coming straight back, as after a rotation, calls the change off. */
        val AFTER_LEAVING = 1.seconds

        /** The app may be on its way to the screen; Android would close it right after it opened. */
        val AFTER_START = 30.seconds
    }
}
