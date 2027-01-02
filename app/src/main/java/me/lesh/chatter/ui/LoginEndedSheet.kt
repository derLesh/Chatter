package me.lesh.chatter.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.lesh.chatter.R
import me.lesh.chatter.auth.AuthState

/**
 * Says that the login of an account ended and which one is active now, once per ended login. A
 * sheet, not a note that goes by: the next message would go out under the other name.
 */
@Composable
fun LoginEndedSheet(vm: MainViewModel) {
    val auth by vm.authState.collectAsStateWithLifecycle()
    val endedLogins by vm.endedLogins.collectAsStateWithLifecycle()
    val loggingIn by vm.loginPageOpen.collectAsStateWithLifecycle()
    val requestedLogin by vm.requestedLogin.collectAsStateWithLifecycle()
    if (loggingIn || requestedLogin != null) return
    val active = (auth as? AuthState.LoggedIn)?.account ?: return
    val ended = endedLogins.firstOrNull { !it.seen } ?: return

    // A second ended login needs a sheet of its own; the first one's has slid away.
    key(ended.userId) {
        LoginEndedSheet(
            ended = ended.name,
            active = active.name,
            onLogIn = { vm.logInEnded(ended) },
            onDismiss = { vm.markEndedSeen(ended.userId) },
        )
    }
}

@Composable
internal fun LoginEndedSheet(ended: String, active: String, onLogIn: () -> Unit, onDismiss: () -> Unit) {
    FormSheet(
        title = stringResource(R.string.login_ended_title, ended),
        text = stringResource(R.string.login_ended_text, active),
        confirmLabel = stringResource(R.string.account_reauthorize),
        cancelLabel = stringResource(R.string.ok),
        onConfirm = onLogIn,
        onDismiss = onDismiss,
    )
}
