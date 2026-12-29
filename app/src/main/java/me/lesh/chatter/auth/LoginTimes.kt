package me.lesh.chatter.auth

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest

/** When a login needs something done: to be renewed, to be asked about, or a reminder that it ends. */
internal object LoginTimes {
    /**
     * When to renew the login of [account], or to ask Twitch whether one that cannot be renewed is
     * over. Epoch milliseconds; null while there is nothing to do.
     *
     * A renewal whose answer gets lost costs the login (see [AuthRepository.refresh]), so they are few
     * and go out while the chat is [connected], which says that the network works.
     */
    fun nextCheck(account: Account, active: Boolean, connected: Boolean, now: Long): Long? = when {
        account.refreshToken == null -> account.expiresAt.takeIf { connected && it != Long.MAX_VALUE }
        renewedInFuture(account, now) -> now.takeIf { active || connected }
        active -> {
            val before = if (connected) RENEW_BEFORE_MS else RENEW_BEFORE_OFFLINE_MS
            val halfItsTime = (account.expiresAt - account.renewedAt) / 2
            (account.expiresAt - minOf(before, halfItsTime)).coerceAtLeast(account.renewedAt + RENEW_AT_MOST_EVERY_MS)
        }
        // Nothing uses its access token, so only the refresh token has to be kept from running out.
        else -> (account.renewedAt + RENEW_INACTIVE_EVERY_MS).takeIf { connected }
    }

    /** The phone's clock was set back since [account] was renewed, so its times say nothing. */
    fun renewedInFuture(account: Account, now: Long): Boolean = account.renewedAt - now > MINUTE_MS

    fun endsSoon(account: Account, now: Long): Boolean =
        !account.renewsItself && account.expiresAt > now && account.expiresAt - now <= REMIND_BEFORE_MS

    /** Those of [accounts] whose login [endsSoon], as time goes on. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun endingSoon(accounts: Flow<List<Account>>, clock: () -> Long = System::currentTimeMillis): Flow<List<Account>> =
        accounts.transformLatest { list ->
            while (true) {
                emit(list.filter { endsSoon(it, clock()) })
                if (list.all { it.renewsItself }) break
                delay(REMIND_CHECK_MS)
            }
        }.distinctUntilChanged()

    private const val MINUTE_MS = 60_000L
    private const val DAY_MS = 24 * 60 * MINUTE_MS

    const val RENEW_BEFORE_MS = 30 * MINUTE_MS
    const val RENEW_BEFORE_OFFLINE_MS = 10 * MINUTE_MS

    /** Keeps an answer without a usable lifetime from asking Twitch without a pause. */
    private const val RENEW_AT_MOST_EVERY_MS = MINUTE_MS

    /** Twitch lets a refresh token run out 30 days after it was made. */
    const val RENEW_INACTIVE_EVERY_MS = 7 * DAY_MS
    const val REMIND_BEFORE_MS = 7 * DAY_MS
    private const val REMIND_CHECK_MS = 60 * MINUTE_MS
}
