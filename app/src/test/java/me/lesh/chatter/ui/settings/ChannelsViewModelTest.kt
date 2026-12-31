package me.lesh.chatter.ui.settings

import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.R
import me.lesh.chatter.channels.ChannelRepository
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.net.HelixFollowedChannel
import me.lesh.chatter.testing.MainDispatcher
import me.lesh.chatter.testing.MemoryStore
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import java.io.IOException

/** What is set on each channel, and the followed channels the live page lists. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChannelsViewModelTest {
    @get:Rule
    val main = MainDispatcher()

    private var ownId: String? = "1"
    private var follows: List<HelixFollowedChannel>? = emptyList()

    private fun TestScope.viewModel() = ChannelsViewModel(
        repository = ChannelRepository(
            MemoryStore(preferencesOf(stringPreferencesKey("channels") to "xqc,forsen")),
            HelixApi(OkHttpClient()) { null },
            backgroundScope,
        ),
        follows = { follows ?: throw IOException("offline") },
        ownId = { ownId },
        images = { error("no pictures here") },
        lastingScope = backgroundScope,
    )

    @Test
    fun thePageSaysThatAlertsNeedAChannelOnlyToWhoeverHasNoneAndCanTurnOneOn() {
        val follow = listOf(HelixFollowedChannel("lirik"))
        assertEquals(R.string.live_channels_background_hint, liveAlertsHint(channels = emptyList(), others = follow))
        assertNull("a channel is there", liveAlertsHint(listOf("xqc"), follow))
        assertNull("nothing to turn on", liveAlertsHint(emptyList(), emptyList()))
        assertNull("still loading, or failed", liveAlertsHint(emptyList(), null))
    }

    @Test
    fun aSwitchIsSavedAlthoughTheSettingsClose() = runTest {
        val vm = viewModel()
        val store = ViewModelStore().apply { put("channels", vm) }
        vm.setNotify("xqc", enabled = false)
        vm.setUnreadVisible("forsen", visible = false)
        vm.setLiveAlert("lirik", enabled = true)
        store.clear()
        runCurrent()

        assertEquals(setOf("xqc"), vm.muted.value)
        assertEquals(setOf("forsen"), vm.hiddenUnread.value)
        assertEquals(true, vm.liveAlerts.value.wanted("lirik", inList = false))
    }

    @Test
    fun theLastOfSeveralQuickTapsWins() = runTest {
        val vm = viewModel()
        repeat(9) { vm.setNotify("xqc", enabled = it % 2 == 1) }
        runCurrent()
        assertEquals(setOf("xqc"), vm.muted.value)
    }

    @Test
    fun followedChannelsAreSortedByNameWhateverTheirCase() = runTest {
        follows = listOf("xqc" to "xQc", "forsen" to "Forsen", "lirik" to "lirik")
            .map { (login, name) -> HelixFollowedChannel(login = login, displayName = name) }
        assertEquals(listOf("forsen", "lirik", "xqc"), viewModel().followed()?.map { it.login })
    }

    @Test
    fun noAnswerIsToldApartFromFollowingNobody() = runTest {
        follows = null
        assertNull(viewModel().followed())
        follows = listOf(HelixFollowedChannel(login = "xqc"))
        ownId = null
        assertEquals(emptyList<HelixFollowedChannel>(), viewModel().followed())
    }
}
