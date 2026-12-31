package me.lesh.chatter.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import me.lesh.chatter.net.HelixFragment
import me.lesh.chatter.net.HelixFragmentEmote
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.testing.FakeTwitchLogin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PinnedMessagesTest {
    private fun text(t: String) = HelixFragment("text", t)
    private val builder = MessageBuilder(
        object : EmoteSource {
            override fun lookup(channelId: String?, word: String) = null
            override fun lookupOwnTwitch(channelId: String?, word: String) = null
        },
        { _, _, _ -> emptyList() },
    )

    private fun emote(name: String, id: String) = HelixFragment("emote", name, HelixFragmentEmote(id))

    @Test
    fun anEmoteUsedTwiceListsBothPlaces() {
        val fragments = listOf(emote("Kappa", "25"), text(" and "), emote("Kappa", "25"), text(" "), emote("LUL", "425618"))
        assertEquals("25:0-4,10-14/425618:16-18", emotesTag(fragments))
    }

    @Test
    fun positionsCountCodePointsLikeIrc() {
        // The emoji is two chars in Kotlin but one position on Twitch.
        val fragments = listOf(text("😀 "), emote("Kappa", "25"))
        assertEquals("25:2-6", emotesTag(fragments))
    }

    @Test
    fun aMessageWithoutEmotesHasNoTag() {
        assertNull(emotesTag(listOf(text("hello"), HelixFragment("mention", "@someone"))))
    }

    @Test
    fun theTagReadsBackToTheSameEmotes() {
        val fragments = listOf(text("😀 "), emote("Kappa", "25"), text(" hi"))
        val message = fragments.joinToString("") { it.text }
        val ranges = builder.twitchEmotes(message, emotesTag(fragments))
        assertEquals(listOf("Kappa"), ranges.map { it.name })
    }

    private suspend fun pinShown(message: String): PinnedMessage? {
        val twitch = FakeTwitchLogin(setOf("moderator:manage:chat_messages")) { request ->
            """{"data":[{"message_id":"m1","sender_user_login":"viewer","sender_user_name":"Viewer","message":$message}]}"""
                .takeIf { request.url.encodedPath == "/helix/chat/pins" }
        }
        twitch.logIn("9")
        val rooms = Rooms().apply { onRoomState("channel", mapOf("room-id" to "1337")) }
        val worker = UnconfinedTestDispatcher()
        val pins = PinnedMessages(
            twitch.helix,
            twitch.auth,
            rooms,
            MessageBuffers(TestScope(worker), worker, MutableStateFlow(Settings())),
            builder,
            worker,
        )
        pins.refresh("channel")
        return pins.pins.value["channel"]
    }

    @Test
    fun aPinTwitchHasNoMessageForIsNoEmptyBar() = runBlocking {
        assertEquals("hello", pinShown("""{"text":"hello","fragments":[]}""")?.item?.text)
        assertNull(pinShown("null"))
    }
}
