package me.lesh.chatter.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okhttp3.internal.http2.ConnectionShutdownException
import okhttp3.internal.http2.ErrorCode
import okhttp3.internal.http2.StreamResetException
import java.io.IOException
import java.net.ProtocolException
import java.util.concurrent.atomic.AtomicReference

/** The request may have gone through, but its answer never came. */
class AnswerLostException(cause: IOException) : ProtocolException("No answer: ${cause.message}") {
    init {
        initCause(cause)
    }
}

/**
 * Whether a request has left the phone, for whoever cannot wait for its answer any longer: either it
 * leaves or it is called off, never both.
 */
class Departure {
    private enum class State { Waiting, Left, CalledOff }

    private val state = AtomicReference(State.Waiting)

    /** False once called off; the request must not go out then. */
    fun leave(): Boolean = state.updateAndGet { if (it == State.Waiting) State.Left else it } == State.Left

    /** False once it has left: the service may have it. */
    fun callOff(): Boolean = state.updateAndGet { if (it == State.Waiting) State.CalledOff else it } == State.CalledOff
}

/**
 * What [send] says within [maxWaitMs]. If its request has not left by then, it is called off and the
 * answer is [notSent]. Otherwise the answer is [onItsWay], and [send] goes on in this scope: what the
 * service took still gets recorded.
 */
suspend fun <T : Any> CoroutineScope.sendWithin(maxWaitMs: Long, notSent: T, onItsWay: T, send: suspend (Departure) -> T): T {
    val departure = Departure()
    val sending = async { send(departure) }
    withTimeoutOrNull(maxWaitMs) { sending.await() }?.let { return it }
    if (!departure.callOff()) return onItsWay
    sending.cancel()
    return notSent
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
    fun Request.Builder.once(departure: Departure = Departure()): Request.Builder = tag(Departure::class.java, departure)

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val departure = request.tag(Departure::class.java) ?: return chain.proceed(request)
        if (!departure.leave()) throw ProtocolException("Called off")
        return try {
            chain.proceed(request)
        } catch (e: IOException) {
            if (neverTaken(e)) throw e
            throw AnswerLostException(e)
        }
    }

    /** The connection was closing before the request went out, or the service sent it back unread. */
    private fun neverTaken(e: IOException): Boolean =
        e is ConnectionShutdownException || e is StreamResetException && e.errorCode == ErrorCode.REFUSED_STREAM
}
