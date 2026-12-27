package me.lesh.chatter.net

import android.graphics.BitmapFactory
import coil3.DrawableImage
import coil3.ImageLoader
import coil3.decode.Decoder
import coil3.decode.ImageSource
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.lesh.chatter.debug.AppLog
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toOkioPath
import okio.buffer
import java.io.File
import java.io.InputStream
import java.lang.ref.WeakReference

class PictureNeedsTooMuchException(bytes: Long) : IOException("Showing the picture takes ${bytes / MEGABYTE} MB of memory")

/**
 * How much memory pictures may take while they are unpacked. The [ImageSizeLimit] does not say: a
 * small file can be a very large picture, and Android closes an app that takes too much. What is
 * refused here falls back like any picture that did not load.
 */
class PictureMemory(phoneMemory: Long) {
    /** For one picture being decoded, and for all animations shown together. */
    private val most = (phoneMemory / 16).coerceIn(128 * MEGABYTE, 256 * MEGABYTE)

    // An animation is unpacked anew for each frame, so it also costs the processor by its size.
    private val mostAnimated = most / 4

    private class Playing(picture: Any, val bytes: Long) {
        val picture = WeakReference(picture)
    }

    /** Holds what [playing] counts, and has large pictures decoded one after another. */
    private val large = Mutex()
    private val playing = ArrayList<Playing>()

    fun check(needs: PictureNeeds) {
        if (needs.decoding > (if (needs.animated) mostAnimated else most)) throw PictureNeedsTooMuchException(needs.decoding)
    }

    /** Checks the picture in [file], for whoever decodes one without an [ImageLoader]. */
    fun check(file: File) = check(needsOf(file.toOkioPath(), FileSystem.SYSTEM))

    /**
     * Runs [decode] once no other large picture is being decoded. The [animation] it returns counts
     * until nobody holds it any more.
     */
    suspend fun <T> decode(needs: PictureNeeds, animation: (T) -> Any?, decode: suspend () -> T): T =
        large.withLock {
            if (needs.playing > 0 && playingBytes() + needs.playing > most) {
                collectGarbage()
                if (playingBytes() + needs.playing > most) throw PictureNeedsTooMuchException(needs.playing)
            }
            decode().also { result ->
                if (needs.playing > 0) animation(result)?.let { playing += Playing(it, needs.playing) }
            }
        }

    /** An animation scrolled away keeps its memory until then, and that may be the room the next one needs. */
    @Suppress("ExplicitGarbageCollectionCall")
    private fun collectGarbage() = Runtime.getRuntime().gc()

    private fun playingBytes(): Long {
        playing.removeAll { it.picture.get() == null }
        return playing.sumOf { it.bytes }
    }

    companion object {
        fun needsOf(source: ImageSource): PictureNeeds =
            source.fileOrNull()?.let { needsOf(it, source.fileSystem) }
                ?: PictureNeeds.of(source.source().peek()) { pixels(source.source().peek().inputStream()) }

        private fun needsOf(file: Path, files: FileSystem): PictureNeeds = files.source(file).buffer().use { source ->
            PictureNeeds.of(source) { pixels(files.source(file).buffer().inputStream()) }
        }

        /** As Android reads the size, which is the one it unpacks. */
        private fun pixels(file: InputStream): Long {
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            file.use { BitmapFactory.decodeStream(it, null, size) }
            return size.outWidth.coerceAtLeast(0).toLong() * size.outHeight.coerceAtLeast(0)
        }
    }
}

/** Keeps an [ImageLoader] within [memory]. Has to come before its other decoders. */
class PictureMemoryLimit(private val memory: PictureMemory) : Decoder.Factory {
    override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
        val needs = PictureMemory.needsOf(result.source)
        if (needs.decoding <= SMALL) return null
        try {
            memory.check(needs)
        } catch (e: PictureNeedsTooMuchException) {
            AppLog.v("Images") { "A picture stays a link: ${e.message}" }
            throw e
        }
        val components = imageLoader.components
        val next = components.newDecoder(result, options, imageLoader, components.decoderFactories.indexOf(this) + 1) ?: return null
        return Decoder {
            // Null for a still picture, which is a bitmap.
            memory.decode(needs, animation = { (it?.image as? DrawableImage)?.drawable }) { next.first.decode() }
        }
    }

    private companion object {
        /** An ordinary picture; these are decoded side by side and not counted. */
        const val SMALL = 4 * MEGABYTE
    }
}

private const val MEGABYTE = 1024L * 1024
