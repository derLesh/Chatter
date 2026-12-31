package me.lesh.chatter.ui.chat

import android.graphics.ImageDecoder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.network.HttpException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withTimeoutOrNull
import me.lesh.chatter.net.PictureNeedsTooMuchException
import me.lesh.chatter.net.PictureTooLargeException
import java.io.IOException
import java.net.UnknownServiceException

/**
 * When a picture on screen that failed to load is asked for again: once the network changed, and
 * after a wait that grows, since nothing tells when a host is back. One per picture, used by the row
 * that shows it, so nothing is asked for once the row is scrolled away.
 */
internal class PictureWaits(private val network: StateFlow<Any?> = PictureWaits.network) {
    private var waits = 0

    /** Returns when it is time, or as soon as [sooner] emits, but not while the app is in the background. */
    suspend fun next(lifecycle: Lifecycle, sooner: Flow<Any> = emptyFlow()) {
        val before = network.value
        val wait = (FIRST_WAIT_MS shl waits).coerceAtMost(LONGEST_WAIT_MS)
        val networkChanged = withTimeoutOrNull(wait) {
            merge(network.filter { it != before }.map { true }, sooner.map { false }).first()
        }
        if (networkChanged == true) {
            waits = 0
            delay(NETWORK_SETTLES_MS)
        } else if (wait < LONGEST_WAIT_MS) {
            waits++
        }
        lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.STARTED) }
    }

    /** What [load] returns, asked again for as long as it throws what [mayPass]; null for a picture that is gone. */
    suspend fun <T> untilLoaded(lifecycle: Lifecycle, sooner: Flow<Any> = emptyFlow(), load: suspend () -> T): T? {
        while (true) {
            try {
                return load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Whatever else goes wrong with a picture costs only the picture, running out of memory included.
                if (!mayPass(e)) return null
            }
            next(lifecycle, sooner)
        }
    }

    companion object {
        const val FIRST_WAIT_MS = 5_000L
        const val LONGEST_WAIT_MS = 60_000L

        /** By then the chat knows whether the new network is one to save data on, and shows no pictures there. */
        const val NETWORK_SETTLES_MS = 1_000L

        /** The HTTP status Coil makes up without a network; a gateway that sends it had no answer either. */
        const val NO_NETWORK = 504

        private val network = MutableStateFlow<Any?>(null)

        /** May be told the same again and again, as Android does with every change of the signal. */
        fun setNetwork(handle: Long, reachesInternet: Boolean) {
            network.value = handle to reachesInternet
        }

        /**
         * Whether a picture that failed with [error] may load later. Not one its host does not have, nor
         * a file that is no picture or too large.
         */
        fun mayPass(error: Throwable): Boolean = when (error) {
            is HttpException -> error.response.code.let { it == 408 || it == 429 || it >= 500 }
            is ImageDecoder.DecodeException, is PictureTooLargeException, is PictureNeedsTooMuchException, is UnknownServiceException -> false
            else -> error is IOException
        }
    }
}

/** For a picture that a composable asks for itself, through Coil. */
internal class PictureRetry {
    private val waits = PictureWaits()

    /** Why it could not be loaded, until it is asked for again. */
    var error by mutableStateOf<Throwable?>(null)

    var timesAskedAgain by mutableIntStateOf(0)
        private set

    /** Costs a coroutine only for a picture that failed. */
    @Composable
    fun AskAgain() {
        val failed = error ?: return
        if (!PictureWaits.mayPass(failed)) return
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(failed) {
            waits.next(lifecycle)
            timesAskedAgain++
            error = null
        }
    }
}

/** An [AsyncImage] in the chat that loads later if it could not at first. */
@Composable
internal fun RetriedImage(
    model: String?,
    contentDescription: String?,
    loader: ImageLoader,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
) {
    val retry = remember(model) { PictureRetry() }
    retry.AskAgain()
    // Coil asks again only for another model, or as an image of its own.
    key(retry.timesAskedAgain) {
        AsyncImage(model, contentDescription, loader, modifier, contentScale = contentScale, onError = { retry.error = it.result.throwable })
    }
}
