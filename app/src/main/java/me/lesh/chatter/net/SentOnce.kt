package me.lesh.chatter.net

import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okhttp3.internal.http2.ConnectionShutdownException
import okhttp3.internal.http2.ErrorCode
import okhttp3.internal.http2.StreamResetException
import java.io.IOException
import java.net.ProtocolException

/** The request may have gone through, but its answer never came. */
class AnswerLostException(cause: IOException) : ProtocolException("No answer: ${cause.message}") {
    init {
        initCause(cause)
    }
}

/**
 * Keeps a request marked with [once] from going out twice. When the connection breaks before the
 * answer, OkHttp repeats a request by itself, though the service may have it already: a whisper
 * would arrive twice. It leaves a [ProtocolException] alone.
 *
 * For `addNetworkInterceptor`, so a connection that could not be opened never gets here. A body that
 * is `isOneShot` would also stop the repeats that are safe, like after a redirect.
 */
object SentOnce : Interceptor {
    fun Request.Builder.once(): Request.Builder = tag(SentOnce::class.java, SentOnce)

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        return try {
            chain.proceed(request)
        } catch (e: IOException) {
            if (request.tag(SentOnce::class.java) == null || neverTaken(e)) throw e
            throw AnswerLostException(e)
        }
    }

    /** The connection was closing before the request went out, or the service sent it back unread. */
    private fun neverTaken(e: IOException): Boolean =
        e is ConnectionShutdownException || e is StreamResetException && e.errorCode == ErrorCode.REFUSED_STREAM
}
