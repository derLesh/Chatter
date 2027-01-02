package me.lesh.chatter.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import com.google.android.gms.tasks.Task
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.install.model.UpdateAvailability
import kotlinx.coroutines.suspendCancellableCoroutine
import me.lesh.chatter.ui.chat.openLink
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val PLAY_STORE = "com.android.vending"

/**
 * The versionCode of the update Google Play has for this phone, or null if there is none. Throws
 * when Play cannot say. The Play Store app answers, so this works without a request of our own.
 */
suspend fun Context.newerVersionOnPlay(): Int? {
    // Play only updates what it installed, and would answer anyone else with an error each time.
    if (packageManager.getInstallSourceInfo(packageName).installingPackageName != PLAY_STORE) return null
    val info = AppUpdateManagerFactory.create(this).appUpdateInfo.await()
    return when (info.updateAvailability()) {
        UpdateAvailability.UPDATE_AVAILABLE -> info.availableVersionCode()
        UpdateAvailability.UNKNOWN -> error("Google Play does not know yet")
        else -> null
    }
}

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { waiting ->
    addOnSuccessListener(Runnable::run) { waiting.resume(it) }
    addOnFailureListener(Runnable::run) { waiting.resumeWithException(it) }
}

/** Chatter's page on Google Play, where the update is one tap away. */
fun Context.openPlayStorePage() {
    val link = "https://play.google.com/store/apps/details?id=$packageName"
    try {
        // Named, or a browser could take the link.
        startActivity(Intent(Intent.ACTION_VIEW, link.toUri()).setPackage(PLAY_STORE))
    } catch (_: ActivityNotFoundException) {
        openLink(link)
    }
}
