package me.lesh.chatter.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import me.lesh.chatter.ui.SettingsPage
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** After this a category nobody opened is no longer news. */
private const val NEW_FOR_DAYS = 60L

/**
 * Whether a category that was [released] on that day carries the "New" badge. To somebody who
 * installed Chatter later everything is new, so nothing is marked for them.
 */
internal fun showsAsNew(released: LocalDate, installed: LocalDate, today: LocalDate, opened: Boolean): Boolean =
    !opened && installed < released && today < released.plusDays(NEW_FOR_DAYS)

/** The categories to mark as new; [opened] holds the names of those already opened, null until read. */
@Composable
internal fun rememberNewCategories(opened: Set<String>?): Set<SettingsPage> {
    val context = LocalContext.current
    return remember(opened) {
        if (opened == null) return@remember emptySet()
        val installedAt = context.packageManager.getPackageInfo(context.packageName, 0).firstInstallTime
        val installed = Instant.ofEpochMilli(installedAt).atZone(ZoneId.systemDefault()).toLocalDate()
        val today = LocalDate.now()
        SettingsPage.entries.filterTo(HashSet()) { page ->
            page.released != null && showsAsNew(page.released, installed, today, page.name in opened)
        }
    }
}
