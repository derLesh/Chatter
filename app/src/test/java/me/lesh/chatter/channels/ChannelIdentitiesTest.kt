package me.lesh.chatter.channels

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.testing.MemoryStore
import me.lesh.chatter.testing.SlowStore
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * What the shortcuts and Android's notification channels are kept in line with. Both delete what an
 * empty list no longer names, so none may come before the stored channels are read.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChannelIdentitiesTest {
    private fun TestScope.heardFrom(store: DataStore<Preferences>): Pair<ChannelRepository, List<List<String>>> {
        val channels = ChannelRepository(store, HelixApi(OkHttpClient()) { null }, backgroundScope)
        val heard = mutableListOf<List<String>>()
        backgroundScope.launch { channels.identities.collect { list -> heard += list.map { it.login } } }
        runCurrent()
        return channels to heard
    }

    @Test
    fun nothingComesBeforeTheChannelsAreRead() = runTest {
        val store = SlowStore(MemoryStore(preferencesOf(stringPreferencesKey("channels") to "forsen,xqc")))
        val (_, heard) = heardFrom(store)
        assertEquals(emptyList<List<String>>(), heard)
        store.read.complete(Unit)
        runCurrent()
        assertEquals(listOf(listOf("forsen", "xqc")), heard)
    }

    @Test
    fun reallyHavingNoChannelsIsSaid() = runTest {
        val store = SlowStore()
        val (_, heard) = heardFrom(store)
        store.read.complete(Unit)
        runCurrent()
        assertEquals(listOf(emptyList<String>()), heard)
    }

    @Test
    fun removingTheLastChannelIsSaidToo() = runTest {
        val (channels, heard) = heardFrom(MemoryStore(preferencesOf(stringPreferencesKey("channels") to "forsen")))
        channels.remove("forsen")
        runCurrent()
        assertEquals(listOf(listOf("forsen"), emptyList()), heard)
    }

    @Test
    fun aCustomNameShowsBeforeTwitchHasAnswered() = runTest {
        val (channels, _) = heardFrom(MemoryStore(preferencesOf(stringPreferencesKey("channels") to "forsen")))
        channels.rename("forsen", "Bajs")
        runCurrent()
        assertEquals("Bajs", channels.info.value["forsen"]?.displayName)
    }
}
