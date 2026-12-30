package me.lesh.chatter.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Wakes the phone when [liveAlerts] should look again, until cancelled. Its own wait stands still
 * while the phone sleeps, and without a chat connection no message wakes the phone. In deep sleep
 * Android lets the alarm ring about every nine minutes only.
 */
internal suspend fun wakeForLiveChecks(context: Context, liveAlerts: LiveAlerts): Unit = coroutineScope {
    val alarms = context.getSystemService(AlarmManager::class.java)
    val ring = PendingIntent.getBroadcast(
        context,
        0,
        Intent(ACTION_LIVE_CHECK).setPackage(context.packageName),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    fun setAlarm() {
        val wait = liveAlerts.untilNextBackgroundLook().coerceAtLeast(SHORTEST_WAIT_MS)
        alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + wait, ring)
    }
    // Registered here and not in the manifest, so an alarm can never start a Chatter that was closed.
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // The phone stays awake until this is finished.
            val pending = goAsync()
            // Undispatched, so it reaches the finally even when the service stops right now.
            launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    withTimeoutOrNull(LONGEST_LOOK_MS) { liveAlerts.lookIfDue() }
                    setAlarm()
                } finally {
                    pending.finish()
                }
            }
        }
    }
    context.registerReceiver(receiver, IntentFilter(ACTION_LIVE_CHECK), Context.RECEIVER_NOT_EXPORTED)
    try {
        setAlarm()
        awaitCancellation()
    } finally {
        context.unregisterReceiver(receiver)
        alarms.cancel(ring)
    }
}

private const val ACTION_LIVE_CHECK = "me.lesh.chatter.LIVE_CHECK"

/** Before the first look there is no time to count from, and one may be under way already. */
private const val SHORTEST_WAIT_MS = 60_000L

/** Android calls a broadcast that takes a minute a hang. */
private const val LONGEST_LOOK_MS = 25_000L
