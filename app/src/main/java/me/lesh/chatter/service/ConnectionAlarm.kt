package me.lesh.chatter.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.irc.ConnectionState
import me.lesh.chatter.irc.awaitConnected

/**
 * An alarm that is always [WAIT_MS] away and moves back with each of Twitch's [pings], so it only
 * rings once they stay away. Nothing else would wake the phone then: a dead connection brings no
 * messages, and the waits that would notice it or try again stand still in deep sleep.
 */
internal class ConnectionAlarm(
    private val state: StateFlow<ConnectionState>,
    private val pings: Flow<Unit>,
    /** Does what came due in the connections while the phone slept. */
    private val checkOverdue: () -> Unit,
    /** Rings in this many milliseconds, replacing the alarm before; null takes it away. */
    private val set: (waitMs: Long?) -> Unit,
) {
    /** Until cancelled. */
    suspend fun keepAhead() {
        try {
            state.collectLatest {
                if (!isWorthWaking(it)) {
                    set(null)
                } else {
                    set(WAIT_MS)
                    pings.collect { set(WAIT_MS) }
                }
            }
        } finally {
            set(null)
        }
    }

    /** Returns once the phone may sleep again. */
    suspend fun rang() {
        if (!isWorthWaking(state.value)) return
        // Trying again may not change the state, and then nobody else sets it.
        set(WAIT_MS)
        checkOverdue()
        if (state.value == ConnectionState.Connected) return
        if (state.awaitConnected(LONGEST_CONNECT_MS)) delay(CATCH_UP_MS)
    }

    /** Without a network nothing can be tried, and Android tells when one is back. */
    private fun isWorthWaking(state: ConnectionState) = state == ConnectionState.Connecting || state == ConnectionState.Connected

    companion object {
        /**
         * Twitch's PINGs are about five minutes apart, so by then the connection has been silent for
         * longer than it may be, whatever came last. Android may ring up to nine minutes late, and
         * allows seven such alarms an hour in deep sleep.
         */
        const val WAIT_MS = 12 * 60_000L

        /** As long as [me.lesh.chatter.irc.IrcConnection] gives Twitch to answer the login. */
        private const val LONGEST_CONNECT_MS = 20_000L

        /** For the history and EventSub. Beyond 20 channels, the next are joined ten seconds later. */
        private const val CATCH_UP_MS = 11_000L
    }
}

/** Runs a [ConnectionAlarm] until cancelled. */
internal suspend fun wakeForLostConnection(
    context: Context,
    state: StateFlow<ConnectionState>,
    pings: Flow<Unit>,
    checkOverdue: () -> Unit,
): Unit = coroutineScope {
    val alarms = context.getSystemService(AlarmManager::class.java)
    val ring = PendingIntent.getBroadcast(
        context,
        0,
        Intent(ACTION_CHECK_CONNECTION).setPackage(context.packageName),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val alarm = ConnectionAlarm(state, pings, checkOverdue) { waitMs ->
        if (waitMs == null) alarms.cancel(ring)
        else alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + waitMs, ring)
    }
    // Registered here and not in the manifest, so the alarm never starts a Chatter that was closed.
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            AppLog.i("ConnectionAlarm", "Woken, as Twitch's PING stayed away")
            // Android keeps the phone awake until this is finished.
            val pending = goAsync()
            // Undispatched, so it reaches the finally even when the service stops right now.
            launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    alarm.rang()
                } finally {
                    pending.finish()
                }
            }
        }
    }
    context.registerReceiver(receiver, IntentFilter(ACTION_CHECK_CONNECTION), Context.RECEIVER_NOT_EXPORTED)
    try {
        alarm.keepAhead()
    } finally {
        context.unregisterReceiver(receiver)
    }
}

private const val ACTION_CHECK_CONNECTION = "me.lesh.chatter.CHECK_CONNECTION"
