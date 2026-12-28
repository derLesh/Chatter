package me.lesh.chatter.debug

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

/**
 * What a request is for, where its link does not say: the log shows [text] and the channel with the
 * Twitch id [channelId]. [text] is in the private log too, so it names nobody. [ownSite]: the
 * request goes to a site of the user's own, whose name may say whose it is.
 */
class LogNote(val text: String, val channelId: String? = null, val ownSite: Boolean = false)

/**
 * One log line per request: method, where to, what for, the answer, how it came (network, cache, checked
 * against the cache), protocol, size, Twitch's rate limit and how long it took. Never a body or a
 * header with a login. The private log names only the host, and the path where that is nothing but
 * the endpoint; the full log has the whole link.
 *
 * [level] for a successful answer: images go in as [AppLog.Level.Verbose], since a busy chat
 * loads many a minute.
 */
class HttpLog(private val tag: String, private val level: AppLog.Level = AppLog.Level.Debug) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val what = what(request)
        val started = System.nanoTime()
        val response = try {
            chain.proceed(request)
        } catch (e: IOException) {
            val failed = "$what failed after ${millisSince(started)} ms"
            // The error's message can name the site too.
            if (request.tag(LogNote::class.java)?.ownSite == true) AppLog.w(tag, "$failed: ${AppLog.hidden(e.toString(), e.javaClass.simpleName)}")
            else AppLog.w(tag, failed, e)
            throw e
        }
        val line = "$what → ${response.code}${details(response)} in ${millisSince(started)} ms"
        when {
            response.isSuccessful || response.code == 304 || response.code == 101 -> log(level, line)
            else -> AppLog.w(tag, line)
        }
        return response
    }

    private fun log(level: AppLog.Level, line: String) = when (level) {
        AppLog.Level.Verbose -> AppLog.v(tag, line)
        AppLog.Level.Debug -> AppLog.d(tag, line)
        AppLog.Level.Info -> AppLog.i(tag, line)
        AppLog.Level.Warn -> AppLog.w(tag, line)
        AppLog.Level.Error -> AppLog.e(tag, line)
    }

    companion object {
        /** Every path here is an endpoint; a user or channel is only ever in the query or the body. */
        private val PATH_IS_ENDPOINT =
            setOf("api.twitch.tv", "id.twitch.tv", "api.lesh.me", "api.github.com", "api.7tv.app", "api.chatterino.com")

        private val ENDPOINTS = setOf(
            "7tv.io/v3/emote-sets/global",
            "api.betterttv.net/3/cached/emotes/global",
            "api.frankerfacez.com/v1/set/global",
            "api.frankerfacez.com/v1/badges/ids",
        )

        /** Paths that end in a channel's Twitch id. */
        private val PATH_BEFORE_CHANNEL_ID = mapOf(
            "7tv.io" to "/v3/users/twitch/",
            "api.betterttv.net" to "/3/cached/users/twitch/",
            "api.frankerfacez.com" to "/v1/room/id/",
        )

        /** Paths that end in a channel's name. */
        private val PATH_BEFORE_CHANNEL_NAME = mapOf("recent-messages.robotty.de" to "/api/v2/recent-messages/")

        private val CHANNEL_PARAMS = listOf("broadcaster_id", "from_broadcaster_id")

        /** Query values that are keys: kappalol.com's deletes the picture uploaded with it. */
        private val SECRET_PARAMS = setOf("key")

        /** Paths that end in a key: Imgur deletes a picture at /3/image/<deletehash>. */
        private val SECRET_PATH_ENDS = mapOf("api.imgur.com" to listOf("3", "image"))

        /** The whole link for the full log, with keys blanked. Internal for tests. */
        internal fun full(url: HttpUrl): String {
            val builder = url.newBuilder()
            url.queryParameterNames.filter { it in SECRET_PARAMS }.forEach { builder.setQueryParameter(it, "…") }
            val prefix = SECRET_PATH_ENDS[url.host]
            if (prefix != null && url.pathSegments.size == prefix.size + 1 && url.pathSegments.take(prefix.size) == prefix) {
                builder.setPathSegment(prefix.size, "…")
            }
            return builder.build().toString()
        }

        /** "GET api.twitch.tv/helix/chat/pins for channel 3", names marked for [AppLog]. Internal for tests. */
        internal fun what(request: Request): String {
            val note = request.tag(LogNote::class.java)
            val about = note?.channelId?.let(AppLog::channelWithId) ?: channel(request.url) ?: users(request.url)
            return "${request.method} ${AppLog.hidden(full(request.url), instead = if (note?.ownSite == true) "own site" else shown(request.url))}" +
                note?.let { ", ${it.text}" }.orEmpty() + about?.let { " for $it" }.orEmpty()
        }

        private fun shown(url: HttpUrl): String {
            val whole = url.host + url.encodedPath
            val beforeChannel = PATH_BEFORE_CHANNEL_ID[url.host] ?: PATH_BEFORE_CHANNEL_NAME[url.host]
            return when {
                url.host in PATH_IS_ENDPOINT || whole in ENDPOINTS -> whole
                beforeChannel != null && url.encodedPath.startsWith(beforeChannel) -> url.host + beforeChannel.removeSuffix("/")
                else -> url.host
            }
        }

        private fun channel(url: HttpUrl): String? =
            after(PATH_BEFORE_CHANNEL_NAME, url)?.let(AppLog::channel)
                ?: (after(PATH_BEFORE_CHANNEL_ID, url) ?: twitchChannelId(url))?.let(AppLog::channelWithId)

        private fun after(prefixes: Map<String, String>, url: HttpUrl): String? =
            prefixes[url.host]?.takeIf { url.encodedPath.startsWith(it) }?.let { url.encodedPath.removePrefix(it) }

        private fun twitchChannelId(url: HttpUrl): String? =
            if (url.host == "api.twitch.tv") CHANNEL_PARAMS.firstNotNullOfOrNull(url::queryParameter) else null

        /** "14 users" for a request that asks about several at once. */
        private fun users(url: HttpUrl): String? {
            val param = when (if (url.host == "api.twitch.tv") url.encodedPath else null) {
                "/helix/users" -> if (url.queryParameter("id") != null) "id" else "login"
                "/helix/streams" -> "user_login"
                else -> return null
            }
            return when (val count = url.queryParameterValues(param).size) {
                0 -> null
                1 -> "1 user"
                else -> "$count users"
            }
        }

        /** ", cache, h2, 12 kB, 798 left" — whatever the answer says about itself. Internal for tests. */
        internal fun details(response: Response): String {
            val source = when {
                response.networkResponse == null && response.cacheResponse != null -> "cache"
                response.networkResponse?.code == 304 && response.cacheResponse != null -> "unchanged, from cache"
                else -> null
            }
            val size = response.body.contentLength().takeIf { it >= 0 }?.let(::bytes)
            // Twitch counts requests per minute; low numbers explain refused requests.
            val rateLimit = response.header("Ratelimit-Remaining")?.let { "$it of ${response.header("Ratelimit-Limit") ?: "?"} left" }
            val retry = response.header("Retry-After")?.let { "retry after $it s" }
            val parts = listOfNotNull(source, response.protocol.toString(), size, rateLimit, retry)
            return " (${parts.joinToString()})"
        }

        private fun bytes(count: Long): String = when {
            count < 1_024 -> "$count B"
            count < 1_048_576 -> "${count / 1_024} kB"
            else -> "%.1f MB".format(java.util.Locale.ROOT, count / 1_048_576.0)
        }
    }

    private fun millisSince(started: Long) = (System.nanoTime() - started) / 1_000_000
}
