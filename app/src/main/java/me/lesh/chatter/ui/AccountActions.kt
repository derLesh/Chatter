package me.lesh.chatter.ui

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import me.lesh.chatter.auth.TokenOwner

// Logging in and out, guest mode and switching between accounts.

fun MainViewModel.loginUrl(): String = c.auth.authorizeUrl()

/** Twitch's login page for another account; it has to ask who logs in. */
fun MainViewModel.addAccountUrl(): String = c.auth.authorizeUrl(forceVerify = true)

/**
 * Twitch's login page to log the active account in again, for a login that lacks scopes. The
 * old token is revoked once the new one is in.
 */
fun MainViewModel.reauthorizeUrl(): String = c.auth.authorizeUrl(forceVerify = true)

suspend fun MainViewModel.handleRedirect(url: String, authorizeUrl: String): Result<Unit>? = c.auth.handleRedirect(url, authorizeUrl)

/** See AuthRepository.addPastedToken. */
suspend fun MainViewModel.logInWithPastedToken(text: String): Result<Unit>? = c.auth.addPastedToken(text)

/** See AuthRepository.ownerOfPasted. */
suspend fun MainViewModel.ownerOfPastedToken(text: String): Result<TokenOwner>? = c.auth.ownerOfPasted(text)

/** Reads chats without an account; see AuthState.Guest. */
fun MainViewModel.continueAsGuest() {
    viewModelScope.launch { c.auth.continueAsGuest() }
}

/** From guest mode back to the login screen. */
fun MainViewModel.leaveGuest() {
    viewModelScope.launch { c.auth.leaveGuest() }
}

/** Profiling builds' way past the login: reads [channel] as a guest. */
fun MainViewModel.readAsGuest(channel: String) {
    viewModelScope.launch {
        // The profile journeys need the chat right away, even on a fresh install.
        c.settings.setOnboardingSeen(true)
        if (c.auth.account == null) c.auth.continueAsGuest()
        addChannel(channel)
    }
}

fun MainViewModel.logout() {
    viewModelScope.launch { c.accountLifecycle.logout() }
}

/** Acts as another logged-in account from now on. */
fun MainViewModel.switchAccount(userId: String) {
    viewModelScope.launch { c.auth.switchTo(userId) }
}

/** Logs one account out, active or not, or removes one whose login ended. */
fun MainViewModel.removeAccount(userId: String) {
    viewModelScope.launch { c.accountLifecycle.remove(userId) }
}

/** Refreshes the stored profiles of all accounts, unless that happened within the last day. */
fun MainViewModel.refreshAccounts() {
    viewModelScope.launch { c.auth.refreshProfilesIfStale() }
}

/** Opens the login for an account whose login ended. */
fun MainViewModel.logInAgain() {
    requestedLogin.value = true
}

fun MainViewModel.markEndedSeen(userId: String) {
    viewModelScope.launch { c.auth.markEndedSeen(userId) }
}
