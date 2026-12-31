package me.lesh.chatter.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import me.lesh.chatter.R
import me.lesh.chatter.ui.SettingsSubPage
import java.time.LocalDate

/** What only a developer needs: screens that otherwise show once, and the app's figures. Only in debug builds. */
@Composable
internal fun DeveloperPage(vm: DeveloperViewModel, openRecap: (year: Int) -> Unit, open: (SettingsSubPage) -> Unit) {
    SettingsGroup {
        item(R.string.debug_stats) { NavItem(R.string.debug_stats, stringResource(R.string.debug_stats_hint)) { open(SettingsSubPage.DebugStats) } }
        item(R.string.settings_show_onboarding) {
            NavItem(R.string.settings_show_onboarding, stringResource(R.string.settings_show_onboarding_hint), onClick = vm::showOnboardingAgain)
        }
        item(R.string.settings_show_recap) {
            NavItem(R.string.settings_show_recap, stringResource(R.string.settings_show_recap_hint)) { openRecap(LocalDate.now().year) }
        }
    }
}
