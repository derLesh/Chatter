package me.lesh.chatter.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * A login handed over by the Chatter website, from its link to the user's yes or no; the
 * [LinkedLoginSheet] asks. A newer link or a no replaces what an answer from Twitch was for, so
 * that answer is dropped when it comes.
 */
internal class LinkedLoginOffer(
    private val scope: CoroutineScope,
    /** Outlives the window, so a token turned down is revoked even when the app is left right after. */
    private val lastingScope: CoroutineScope,
    /** The login the token belongs to, asked of Twitch. */
    private val ownerOf: suspend (token: String) -> Result<String>,
    private val logIn: suspend (token: String) -> Result<Unit>,
    private val revoke: suspend (token: String) -> Unit,
) {
    private val _state = MutableStateFlow<LinkedLogin?>(null)

    /** Where the login stands; null while none is offered. */
    val state: StateFlow<LinkedLogin?> = _state

    fun offer(token: String) {
        _state.value = LinkedLogin.Checking(token)
        scope.launch {
            val owner = ownerOf(token)
            if (_state.value != LinkedLogin.Checking(token)) return@launch
            _state.value = owner.fold({ LinkedLogin.Ready(token, it) }, { LinkedLogin.Failed(token, it) })
        }
    }

    /** Logs in with [ready], the login the user was asked about, unless a newer link has replaced it. */
    fun accept(ready: LinkedLogin.Ready) {
        if (_state.value != ready) return
        val saving = LinkedLogin.Saving(ready.token, ready.login)
        _state.value = saving
        scope.launch {
            val result = logIn(ready.token)
            if (_state.value != saving) return@launch
            _state.value = result.exceptionOrNull()?.let { LinkedLogin.Failed(ready.token, it) }
        }
    }

    fun dismiss() {
        val token = _state.value?.token ?: return
        _state.value = null
        lastingScope.launch { revoke(token) }
    }
}
