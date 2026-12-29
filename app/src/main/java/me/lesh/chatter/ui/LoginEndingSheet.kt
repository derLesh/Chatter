package me.lesh.chatter.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.lesh.chatter.R
import me.lesh.chatter.util.longDay

/**
 * Says about a week ahead that a login which cannot renew itself will end, once per login. After
 * that only the card on the account page says so.
 */
@Composable
fun LoginEndingSheet(vm: MainViewModel) {
    val endingLogins by vm.endingLogins.collectAsStateWithLifecycle()
    val endedLogins by vm.endedLogins.collectAsStateWithLifecycle()
    val releases by vm.unreadReleases.collectAsStateWithLifecycle()
    val crash by vm.crashOffer.toOffer.collectAsStateWithLifecycle()
    val loggingIn by vm.loginPageOpen.collectAsStateWithLifecycle()
    val requestedLogin by vm.requestedLogin.collectAsStateWithLifecycle()
    val shownCrash by vm.crashOffer.offeredShown.collectAsStateWithLifecycle()
    // Sheets would stack, and there are days left for this one.
    if (endedLogins.any { !it.seen } || releases.isNotEmpty() || crash != null || shownCrash != null) return
    if (loggingIn || requestedLogin != null) return
    val ending = endingLogins.firstOrNull { !it.endingSeen } ?: return

    key(ending.userId) {
        LoginEndingSheet(
            name = ending.name,
            endsAt = ending.expiresAt,
            onLogIn = { vm.logInAgain(ending.userId) },
            onDismiss = { vm.markEndingSeen(ending.userId) },
        )
    }
}

@Composable
internal fun LoginEndingSheet(name: String, endsAt: Long, onLogIn: () -> Unit, onDismiss: () -> Unit) {
    FormSheet(
        title = stringResource(R.string.login_ending_title, name),
        text = stringResource(R.string.login_ending_text, longDay(LocalContext.current, endsAt, LocalTimeZone.current)),
        confirmLabel = stringResource(R.string.account_reauthorize),
        cancelLabel = stringResource(R.string.login_ending_later),
        onConfirm = onLogIn,
        onDismiss = onDismiss,
    )
}
