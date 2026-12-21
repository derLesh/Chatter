package me.lesh.chatter.ui

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch

// Guest mode and logins that ended, outside the login screen and the account page.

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
        channelActions.add(channel)
    }
}

/** Opens the login for an account whose login ended. */
fun MainViewModel.logInAgain() {
    requestedLogin.value = true
}

fun MainViewModel.markEndedSeen(userId: String) {
    viewModelScope.launch { c.auth.markEndedSeen(userId) }
}
