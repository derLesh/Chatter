package me.lesh.chatter.net

import kotlinx.coroutines.runBlocking
import me.lesh.chatter.debug.LogNote
import me.lesh.chatter.testing.answer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test

/** What requests that look alike by their link tell the log about themselves. */
class LogNotesTest {
    private val notes = mutableListOf<Pair<String?, String?>>()
    private val answers = ArrayDeque<String>()

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        notes += request.tag(LogNote::class.java).let { it?.text to it?.channelId }
        chain.answer(answers.removeFirstOrNull() ?: "{}")
    }.build()

    private val helix = HelixApi(http) { "token" }
    private val sevenTv = SevenTvApi(http)

    @Test
    fun laterPagesAreNumbered() = runBlocking {
        answers += listOf("""{"data":[],"pagination":{"cursor":"a"}}""", """{"data":[],"pagination":{"cursor":"b"}}""")
        helix.userEmotes("1")
        assertEquals(listOf(null to null, "page 2" to null, "page 3" to null), notes)
    }

    @Test
    fun aSubscriptionSaysItsTypeAndChannel() = runBlocking {
        helix.subscribe("channel.moderate", "2", mapOf("broadcaster_user_id" to "12", "moderator_user_id" to "34"), "session")
        helix.subscribe("user.whisper.message", "1", mapOf("user_id" to "34"), "session")
        assertEquals(listOf("channel.moderate" to "12", "user.whisper.message" to null), notes)
    }

    @Test
    fun aSevenTvQuerySaysItsNameAndChannel() = runBlocking {
        repeat(4) { answers += """{"data":{"users":{"me":null}}}""" }
        sevenTv.channel("12")
        sevenTv.activeSets(listOf("12"))
        sevenTv.activeSets(listOf("12", "34"))
        sevenTv.me("token")
        assertEquals(listOf("Channel" to "12", "ActiveSets" to "12", "ActiveSets of 2 channels" to null, "Me" to null), notes)
    }
}
