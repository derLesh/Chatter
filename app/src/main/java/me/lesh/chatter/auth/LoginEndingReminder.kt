package me.lesh.chatter.auth

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest

/** Notifies of logins that end soon while the app is not open; in it, LoginEndingSheet says so. */
internal class LoginEndingReminder(
    /** Takes away the notifications of all accounts but these. */
    private val keep: (userIds: Set<String>) -> Unit,
    /** False if it could not, as notifications are off. */
    private val notify: (Account) -> Boolean,
    private val markNotified: suspend (userId: String) -> Unit,
) {
    /** [ending] must hold the stored accounts from its first value on. */
    suspend fun watch(ending: Flow<List<Account>>, appVisible: Flow<Boolean>) {
        combine(ending, notOpen(appVisible), ::Pair).collect { (logins, notOpen) ->
            val unanswered = logins.filter { !it.endingSeen }
            keep(unanswered.mapTo(HashSet()) { it.userId })
            // One at a time: marking it brings this back for the next.
            val next = unanswered.firstOrNull { !it.endingNotified }.takeIf { notOpen } ?: return@collect
            // Left for the next time the app is closed, by when they may be on.
            if (notify(next)) markNotified(next.userId)
        }
    }

    /** Turning the phone or starting the app also leaves no window for a moment. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun notOpen(appVisible: Flow<Boolean>): Flow<Boolean> = appVisible.transformLatest { visible ->
        if (!visible) delay(CLOSED_FOR_MS)
        emit(!visible)
    }.onStart { emit(false) }.distinctUntilChanged()

    companion object {
        const val CLOSED_FOR_MS = 10_000L
    }
}
