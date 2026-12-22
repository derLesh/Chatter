package me.lesh.chatter.flows

import android.content.Intent
import android.net.Uri
import android.os.BadParcelableException
import android.os.Parcel
import android.os.Parcelable
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** A broken parcelable from a sharing app must not crash Chatter, open or not. */
@RunWith(AndroidJUnit4::class)
class SharedPictureIntentTest {
    private val app = ApplicationProvider.getApplicationContext<ChatterApp>()

    @Before
    fun readAsGuest() = runBlocking {
        app.container.settings.setOnboardingSeen(true)
        app.container.auth.continueAsGuest()
    }

    @Test
    fun brokenSharesDoNotCrashTheOpenApp() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            for (action in listOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE)) {
                scenario.onActivity { activity -> activity.startActivity(malformedShare(action)) }
                assertEquals(Lifecycle.State.RESUMED, scenario.state)
                scenario.recreate()
                assertEquals(Lifecycle.State.RESUMED, scenario.state)
            }
        }
    }

    @Test
    fun brokenSharesDoNotCrashAColdStart() {
        for (action in listOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE)) {
            ActivityScenario.launch<MainActivity>(malformedShare(action)).use { scenario ->
                assertEquals(Lifecycle.State.RESUMED, scenario.state)
            }
        }
    }

    @Test
    fun aValidShareExtraIsPreserved() {
        val uri = Uri.parse("content://chatter.test/picture")
        val share = Intent(Intent.ACTION_SEND).setType("image/*")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .setClassName(app, MainActivity::class.java.name)

        ActivityScenario.launch<MainActivity>(share).use { scenario ->
            scenario.onActivity { activity ->
                assertEquals(uri, activity.intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
            }
        }
    }

    private fun malformedShare(action: String): Intent {
        val broken = BrokenParcelable()
        val original = Intent(action).setType("image/*")
        if (action == Intent.ACTION_SEND) original.putExtra(Intent.EXTRA_STREAM, broken)
        else original.putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(broken))
        return original.setClassName(app, MainActivity::class.java.name)
    }

    /** Android wraps a failure to instantiate a parcelable in BadParcelableException. */
    private class BrokenParcelable : Parcelable {
        override fun describeContents() = 0
        override fun writeToParcel(parcel: Parcel, flags: Int) = Unit

        companion object {
            @JvmField
            val CREATOR = object : Parcelable.Creator<BrokenParcelable> {
                override fun createFromParcel(parcel: Parcel): BrokenParcelable =
                    throw BadParcelableException("Broken shared picture")
                override fun newArray(size: Int): Array<BrokenParcelable?> = arrayOfNulls(size)
            }
        }
    }
}
