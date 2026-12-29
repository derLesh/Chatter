package me.lesh.chatter.net

import kotlinx.coroutines.runBlocking
import me.lesh.chatter.chat.Bot
import me.lesh.chatter.chat.BotCommand
import me.lesh.chatter.chat.ChannelBot
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** Answers as api.potat.app gave them on 2026-12-29, with made-up names. */
class PotatBotApiTest {
    private var channelAnswer = 200 to JOINED

    private val api = BotApi(
        OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            val (code, body) = if (path == "/channels/northlight") channelAnswer else 418 to NO_TOKEN
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build(),
    )

    private fun inChannel() = runBlocking { api.inChannel(Bot.PotatBot, "northlight") }

    @Test
    fun aChannelsPrefixesAndCommandsAreReadWithoutALogin() {
        assertEquals(
            ChannelBot(
                prefixes = listOf("#", "-"),
                commands = listOf(BotCommand("!about", emptyList(), "A chat bot"), BotCommand("#rules", listOf("-rules"), "Be nice")),
            ),
            inChannel(),
        )
    }

    @Test
    fun aChannelItDoesNotKnowHasNoBot() {
        channelAnswer = 404 to """{"data":[],"duration":1.4345,"errors":[{"message":"Channel not found"}],"statusCode":404}"""
        assertNull(inChannel())
    }

    /** Taken for "not there", an outage would keep the bot's commands away for a day. */
    @Test
    fun anOutageIsNotTakenForAMissingBot() {
        channelAnswer = 503 to ""
        assertThrows(HttpException::class.java) { inChannel() }
    }

    private companion object {
        const val NO_TOKEN = """{"data":[],"errors":[{"message":"Unauthorized: Missing token."}],"statusCode":418,"duration":0}"""

        const val JOINED = """{"data":[{
            "profile":{"display":"Northlight","username":"northlight","pfp":"https://example.org/northlight.png"},
            "platform":"TWITCH",
            "channel":{
                "joined_at":"2023-10-07T02:02:18.519Z","platform":"TWITCH","state":"JOINED",
                "settings":{"prefix":["#","-"],"language":"english","offline_only":false,"whisper_only":true,"channel_cooldown":null,"paj_bot":null},
                "meta":{"bot_banned":false,"twitch_banned":false},
                "channel_id":"1","username":"northlight","login":"northlight",
                "commands":[
                    {"command_id":1,"name":"!about","aliases":[],"trigger":"","response":"A chat bot","help":null,"description":null,"usage":null,
                     "type":"RESPONSE","run_command":null,"active":true,"platform":"TWITCH","level":1,"user_requires":"NONE","bot_requires":"NONE"},
                    {"command_id":2,"name":"{any}rules","aliases":[],"trigger":"","response":"Be nice","help":null,"description":null,"usage":null,
                     "type":"RESPONSE","run_command":null,"active":true,"platform":"TWITCH","level":1,"user_requires":"NONE","bot_requires":"NONE"},
                    {"command_id":3,"name":null,"aliases":[],"trigger":"/^hey$/","response":"hey","help":null,"description":null,"usage":null,
                     "type":"RESPONSE","run_command":null,"active":true,"platform":"TWITCH","level":1,"user_requires":"NONE","bot_requires":"NONE"}
                ]
            }
        }],"duration":2.9186,"statusCode":200}"""
    }
}
