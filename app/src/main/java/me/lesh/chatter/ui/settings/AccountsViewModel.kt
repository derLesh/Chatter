package me.lesh.chatter.ui.settings

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import coil3.ImageLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import me.lesh.chatter.auth.Account
import me.lesh.chatter.auth.AuthRepository
import me.lesh.chatter.ui.launchOnMain
import me.lesh.chatter.ui.screenViewModel

/** The accounts logged in on this phone. */
internal class AccountsViewModel(
    private val auth: AuthRepository,
    private val logOut: suspend (userId: String) -> Unit,
    /** Accounts whose login ends within a week and does not renew itself. */
    val endingLogins: StateFlow<List<Account>>,
    private val images: () -> ImageLoader,
    private val lastingScope: CoroutineScope,
) : ViewModel() {
    val authState = auth.state
    val accounts = auth.accounts

    /** Accounts whose login ended on its own; they can be logged in again or removed. */
    val endedLogins = auth.ended
    val imageLoader: ImageLoader get() = images()

    /** Acts as another logged-in account from now on. */
    fun switchTo(userId: String) {
        lastingScope.launchOnMain { auth.switchTo(userId) }
    }

    /** Logs one account out, active or not, or removes one whose login ended. */
    fun remove(userId: String) {
        lastingScope.launchOnMain { logOut(userId) }
    }

    /** From guest mode back to the login screen. */
    fun leaveGuest() {
        lastingScope.launchOnMain { auth.leaveGuest() }
    }

    /** Refreshes the stored profiles of all accounts, unless that happened within the last day. */
    fun refreshProfiles() {
        lastingScope.launchOnMain { auth.refreshProfilesIfStale() }
    }
}

@Composable
internal fun accountsViewModel(): AccountsViewModel = screenViewModel { c ->
    AccountsViewModel(
        auth = c.auth,
        logOut = c.accountLifecycle::remove,
        endingLogins = c.endingLogins,
        images = { c.imageLoader },
        lastingScope = c.scope,
    )
}
