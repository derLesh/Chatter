package me.lesh.chatter.emotes

import android.content.ContextWrapper
import coil3.ColorImage
import coil3.disk.DiskCache
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.ImageResult
import coil3.request.SuccessResult
import coil3.size.Size
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toOkioPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

/** Which file a loader for still emotes asks for. */
class StillFilesTest {
    @get:Rule val folder = TemporaryFolder()

    private val moving = Emote("catJAM", "abc", "https://cdn.7tv.app/emote/abc/2x.webp", EmoteProvider.SevenTv, animated = true)
    private val still = "https://cdn.7tv.app/emote/abc/2x_static.webp"

    private val memory by lazy { MemoryCache.Builder().maxSizeBytes(1024).build() }
    private val disk by lazy { DiskCache.Builder().directory(folder.root.resolve("images").toOkioPath()).maxSizeBytes(1024 * 1024).build() }
    private val stillFiles = StillFiles({ memory }, { disk })
    private val context = ContextWrapper(null)

    private val asked = mutableListOf<String>()

    private suspend fun load(request: ImageRequest, failing: Set<String> = emptySet()): ImageResult =
        stillFiles.intercept(Asking(request, failing))

    private fun request(emote: Emote) = ImageRequest.Builder(context).emote(emote).build()

    @Test
    fun aMovingEmoteIsLoadedFromItsStillFile() = runTest {
        assertTrue(load(request(moving)) is SuccessResult)
        assertEquals(listOf(still), asked)
    }

    @Test
    fun anEmoteNotKnownToMoveAndAnyOtherPictureLoadAsBefore() = runTest {
        load(request(moving.copy(animated = false)))
        load(ImageRequest.Builder(context).data("https://example.com/avatar.png").build())
        assertEquals(listOf(moving.url, "https://example.com/avatar.png"), asked)
    }

    @Test
    fun aStillFileThatDoesNotLoadIsReplacedByTheOrdinaryOne() = runTest {
        assertTrue(load(request(moving), failing = setOf(still)) is SuccessResult)
        assertEquals(listOf(still, moving.url), asked)
    }

    @Test
    fun withoutANetworkTheEmoteFailsAsBefore() = runTest {
        assertTrue(load(request(moving), failing = setOf(still, moving.url)) is ErrorResult)
    }

    @Test
    fun anAnimationAlreadyOnThePhoneIsNotDownloadedAgainAsAStillFile() = runTest {
        disk.openEditor(moving.url)!!.run {
            disk.fileSystem.write(data) { writeUtf8("animation") }
            disk.fileSystem.write(metadata) { writeUtf8("headers") }
            commit()
        }
        load(request(moving))
        assertEquals(listOf(moving.url), asked)
    }

    @Test
    fun aPictureInTheMemoryIsTakenWhicheverFileItCameFrom() = runTest {
        memory[MemoryCache.Key(moving.url)] = MemoryCache.Value(ColorImage())
        load(request(moving))
        memory[MemoryCache.Key(still)] = MemoryCache.Value(ColorImage())
        load(request(moving))
        assertEquals(listOf(moving.url, still), asked)
    }

    private inner class Asking(override val request: ImageRequest, private val failing: Set<String>) : Interceptor.Chain {
        override val size = Size.ORIGINAL
        override fun withRequest(request: ImageRequest) = Asking(request, failing)
        override fun withSize(size: Size) = this
        override suspend fun proceed(): ImageResult {
            val address = request.data.toString()
            asked += address
            return if (address in failing) ErrorResult(null, request, IOException("404")) else SuccessResult(ColorImage(), request)
        }
    }
}
