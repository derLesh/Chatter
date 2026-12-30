package me.lesh.chatter.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone

/** The phone's time zone. Each activity provides it once, so no row has to listen for a change itself. */
val LocalTimeZone = compositionLocalOf<ZoneId> { ZoneId.systemDefault() }

@Composable
fun rememberPhoneTimeZone(): ZoneId {
    val context = LocalContext.current
    var zone by remember { mutableStateOf(ZoneId.systemDefault()) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                // Android may still be telling the app's own default when this arrives.
                zone = intent.getStringExtra(Intent.EXTRA_TIMEZONE)?.let { TimeZone.getTimeZone(it).toZoneId() } ?: ZoneId.systemDefault()
            }
        }
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_TIMEZONE_CHANGED))
        onDispose { context.unregisterReceiver(receiver) }
    }
    return zone
}

/** Today in [LocalTimeZone]; the activity provides it. */
val LocalToday = compositionLocalOf<LocalDate> { LocalDate.now() }

@Composable
fun rememberToday(zone: ZoneId): LocalDate {
    val context = LocalContext.current
    var today by remember(zone) { mutableStateOf(LocalDate.now(zone)) }
    DisposableEffect(context, zone) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                today = LocalDate.now(zone)
            }
        }
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_DATE_CHANGED))
        onDispose { context.unregisterReceiver(receiver) }
    }
    // Android tells an app in the background late, and nobody when the clock was set by hand.
    LifecycleResumeEffect(zone) {
        today = LocalDate.now(zone)
        onPauseOrDispose { }
    }
    return today
}

/** The time of day the way the phone is set to show it, in [zone]. */
fun phoneTimeFormat(context: Context, zone: ZoneId): java.text.DateFormat =
    DateFormat.getTimeFormat(context).apply { timeZone = TimeZone.getTimeZone(zone) }
