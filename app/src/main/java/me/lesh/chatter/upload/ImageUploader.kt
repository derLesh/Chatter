package me.lesh.chatter.upload

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.PorterDuff
import android.net.Uri
import android.webkit.MimeTypeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.debug.LogNote
import me.lesh.chatter.net.SentOnce.once
import me.lesh.chatter.net.fetch
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.source
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class PictureTooLargeException : IOException("The picture is larger than ${ImageUploader.MAX_BYTES} bytes")

/** The site answered, but with no link in it. */
class NoLinkException : IOException("The answer holds no link")

/** Under the app's cache, where the camera app writes a photo; see `res/xml/shared_files.xml`. */
const val CAMERA_FOLDER = "camera"

/** A picture copied into the app, so it outlives the permission of the app that shared it. */
data class Picture(val file: File, val type: String)

/** The files a share, a selection or a camera result needs before any upload. */
internal interface PictureFiles {
    /** With [shrinkTooLarge] a picture past [ImageUploader.MAX_BYTES] comes in smaller instead of being refused. */
    suspend fun copy(uri: Uri, removeInfo: Boolean, shrinkTooLarge: Boolean): Picture
    fun photoTarget(): File
    suspend fun copyPhoto(photo: File, removeInfo: Boolean, shrinkTooLarge: Boolean): Picture
    fun discardPhoto(photo: File)
    fun discard(picture: Picture)
}

/**
 * Copies pictures in, uploads them, and deletes them from a site again. [cameraDir] is where the
 * phone's camera app writes photos taken from the input, and [ownFiles] the authority of the
 * FileProvider that hands them out.
 */
class ImageUploader(
    http: OkHttpClient,
    private val resolver: ContentResolver,
    private val dir: File,
    private val cameraDir: File,
    private val ownFiles: String,
) : PictureFiles {
    // A photo is a few megabytes, and the phone's upload can be slow.
    private val http = http.newBuilder().writeTimeout(60, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    /**
     * The copies a window still has open, in any window of the app: a chat bubble has a view model
     * of its own and must not delete the picture the main window is about to send.
     */
    private val inUse = ConcurrentHashMap.newKeySet<File>()

    /**
     * Copies [uri] into the app. The permission to read a shared picture ends with the activity
     * that got it, and the picture has to survive a login or the app being closed in between.
     * With [removeInfo] it is copied without what tells where, when and with what it was taken;
     * a picture that cannot be cleaned is refused rather than sent with it.
     */
    override suspend fun copy(uri: Uri, removeInfo: Boolean, shrinkTooLarge: Boolean): Picture = withContext(Dispatchers.IO) {
        // Any app can share into Chatter, and a file:// link or one of Chatter's own would be read
        // with Chatter's rights. A content:// link is read with the rights the sharing app granted.
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) throw UnreadablePictureException("Not a shared content link")
        // Chatter's own FileProvider would hand over the camera's photo; that comes in through copyPhoto only.
        // Android also opens it under "0@" before the authority, the user it belongs to.
        if (uri.authority?.substringAfterLast('@') == ownFiles) throw UnreadablePictureException("One of Chatter's own files")
        val open = { resolver.openInputStream(uri) ?: throw IOException("The picture cannot be opened") }
        shrinkingTooLarge(shrinkTooLarge, ImageDecoder.createSource(resolver, uri), open) {
            keep(read(open()), resolver.getType(uri), removeInfo)
        }
    }

    /**
     * A new empty file for the camera app to write into, handed to it through the FileProvider
     * (`res/xml/shared_files.xml`). Each photo gets a name of its own, as a camera app may keep its
     * grant to the file; one left by a camera app that never came back is deleted here.
     */
    override fun photoTarget(): File {
        cameraDir.mkdirs()
        cameraDir.listFiles()?.forEach { it.delete() }
        // Created rather than left to the camera app, some of which open it to read and write.
        return File(cameraDir, "${UUID.randomUUID()}.jpg").apply { createNewFile() }
    }

    /** Copies the [photo] the camera app took in, the way [copy] does a shared picture, and deletes it. */
    override suspend fun copyPhoto(photo: File, removeInfo: Boolean, shrinkTooLarge: Boolean): Picture = withContext(Dispatchers.IO) {
        try {
            shrinkingTooLarge(shrinkTooLarge, ImageDecoder.createSource(photo), photo::inputStream) {
                keep(read(photo.inputStream()), givenType = null, removeInfo)
            }
        } finally {
            photo.delete()
        }
    }

    override fun discardPhoto(photo: File) {
        photo.delete()
    }

    /** What [keep] returns or, if the picture is too large for that, a smaller copy made from [source]. */
    private suspend fun shrinkingTooLarge(shrink: Boolean, source: ImageDecoder.Source, open: () -> InputStream, keep: () -> Picture): Picture = try {
        keep()
    } catch (e: PictureTooLargeException) {
        val shrunk = (if (shrink) PictureShrinker.shrink(source, open, MAX_BYTES) else null) ?: throw e
        store(shrunk.type) { it.write(shrunk.bytes) }
    }

    private fun keep(original: ByteArray, givenType: String?, removeInfo: Boolean): Picture {
        // What the sharing app calls it counts for nothing; it has to be a picture.
        if (!isPicture(original)) throw UnreadablePictureException("Not a picture")
        val given = PictureCleaner.typeOf(original) ?: givenType?.takeIf { it.startsWith("image/") } ?: "image/png"
        val (bytes, type) = if (removeInfo) withoutInfo(original) else original to given
        if (bytes.size > MAX_BYTES) throw PictureTooLargeException()
        return store(type) { it.write(bytes) }
    }

    /** A new copy with what [write] puts into it, kept until it is discarded. */
    internal fun store(type: String, write: (OutputStream) -> Unit): Picture {
        dir.mkdirs()
        val file = File(dir, UUID.randomUUID().toString())
        // Before it exists, so discardUnused in a window starting meanwhile leaves it alone.
        inUse += file
        try {
            file.outputStream().use(write)
        } catch (e: IOException) {
            inUse -= file
            file.delete()
            throw e
        }
        return Picture(file, type)
    }

    /** Whether [bytes] are a picture Android can read, judged by its size alone. */
    private fun isPicture(bytes: ByteArray): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        return bounds.outWidth > 0 && bounds.outHeight > 0
    }

    private fun read(input: InputStream): ByteArray = input.use { source ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val read = source.read(buffer)
            if (read < 0) break
            // Stops one buffer past the limit, without reading all of a huge file.
            if (out.size() + read > MAX_BYTES) throw PictureTooLargeException()
            out.write(buffer, 0, read)
        }
        out.toByteArray()
    }

    /**
     * [bytes] without their metadata, and the format they are in. The format is read from the
     * picture itself, not from what the sharing app said. JPEG, PNG, WebP and GIF are cleaned as
     * they are; anything else, HEIC for one, is drawn anew as a JPEG, which keeps none of it. A
     * picture too large to draw whole gets smaller on the way; see [sampleSizeFor].
     */
    private fun withoutInfo(bytes: ByteArray): Pair<ByteArray, String> {
        val type = PictureCleaner.typeOf(bytes)
        type?.let { PictureCleaner.clean(bytes, it) }?.let { return it to type }
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = true
            decoder.setTargetSampleSize(sampleSizeFor(info.size.width, info.size.height))
        }
        try {
            // JPEG has no see-through parts and would turn them black.
            if (bitmap.hasAlpha()) Canvas(bitmap).drawColor(Color.WHITE, PorterDuff.Mode.DST_OVER)
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, REDRAWN_QUALITY, out)
            return out.toByteArray() to "image/jpeg"
        } finally {
            bitmap.recycle()
        }
    }

    /** Forgets [picture] once it is sent, removed or the screen is closed. */
    override fun discard(picture: Picture) {
        inUse -= picture.file
        picture.file.delete()
    }

    /**
     * Deletes the copies an app ended mid-send left behind. [restored] are the pictures a window
     * brought back with its saved state; they stay, like every copy another window has open.
     */
    suspend fun discardUnused(restored: List<Picture>) = withContext(Dispatchers.IO) {
        inUse += restored.map { it.file }
        dir.listFiles()?.filter { it !in inUse }?.forEach { it.delete() }
    }

    /** Bytes of the copies on disk, for the storage page. */
    fun size(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L

    /**
     * Uploads [picture] to [target], with [shrink] as a smaller copy if that saves a good part of
     * it; [onProgress] gets the share sent so far, 0 to 1.
     */
    suspend fun upload(picture: Picture, target: UploadTarget, shrink: Boolean, onProgress: (Float) -> Unit): UploadedPicture {
        val host = target.host
        val shrunk = if (shrink) shrunk(picture.file) else null
        val type = shrunk?.type ?: picture.type
        val length = shrunk?.bytes?.size?.toLong() ?: picture.file.length()
        val open = { shrunk?.bytes?.inputStream() ?: picture.file.inputStream() }
        val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(type) ?: "png"
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).apply {
            host.extraFields.forEach { (name, value) -> addFormDataPart(name, value) }
            addFormDataPart(host.field, "image.$extension", ProgressBody(open, length, type.toMediaType(), onProgress))
        }.build()
        // A site of the user's own is named only in the full log; it may say whose it is.
        val site = if (target.isCustom) AppLog.hidden(target.name, "own site") else target.name
        AppLog.i(TAG, "Uploading a picture of ${length / 1024} KB to $site")
        val request = Request.Builder().url(host.url).post(body).apply {
            host.headers.forEach { (name, value) -> header(name, value) }
            if (target.isCustom) tag(LogNote::class.java, LogNote("a picture", ownSite = true))
            once()
            // Some sites end a quiet connection after five seconds, OkHttp checks it only after ten: the
            // next picture would fail on it.
            header("Connection", "close")
        }
        val answer = http.fetch(request.build())
        val link = UploadAnswer.link(answer, host.linkKey) ?: throw NoLinkException()
        AppLog.i(TAG, "Uploaded to $site")
        return UploadedPicture(link, target.deletion(answer, link))
    }

    private suspend fun shrunk(file: File): PictureShrinker.Shrunk? {
        val bytes = file.length()
        if (bytes < WORTH_SHRINKING) return null
        // Written anew a picture loses a little, so it has to be a quarter smaller at least.
        return PictureShrinker.shrink(ImageDecoder.createSource(file), file::inputStream, (bytes * 3 / 4).toInt())
            ?.also { AppLog.d(TAG, "Shrank a picture from ${bytes / 1024} to ${it.bytes.size / 1024} KB") }
    }

    /** Asks the site to delete a picture; true once it says it did. Never for [Deletion.inBrowser]. */
    suspend fun delete(deletion: Deletion): Boolean {
        check(!deletion.inBrowser) { "A deletion page is opened in the browser" }
        val form = deletion.form.takeIf { it.isNotEmpty() }?.let { fields ->
            MultipartBody.Builder().setType(MultipartBody.FORM).apply { fields.forEach { (name, value) -> addFormDataPart(name, value) } }.build()
        }
        val request = Request.Builder().url(deletion.url)
            .method(deletion.method, form ?: if (deletion.method == "GET") null else EMPTY_BODY)
            .apply { deletion.headers.forEach { (name, value) -> header(name, value) } }
        return UploadAnswer.deleted(http.fetch(request.build()))
    }

    /** Sends what [open] reads and counts what has gone out, for the pill on the send screen. */
    private class ProgressBody(private val open: () -> InputStream, private val length: Long, private val type: MediaType, private val onProgress: (Float) -> Unit) : RequestBody() {
        override fun contentType() = type
        override fun contentLength() = length

        override fun writeTo(sink: BufferedSink) {
            val total = contentLength().coerceAtLeast(1)
            var sent = 0L
            open().source().use { source ->
                while (true) {
                    val read = source.read(sink.buffer, SEGMENT)
                    if (read == -1L) break
                    sink.flush()
                    sent += read
                    onProgress(sent.toFloat() / total)
                }
            }
        }
    }

    companion object {
        private const val TAG = "Upload"

        /** 20 MB, what the common sites take. */
        const val MAX_BYTES = 20 * 1024 * 1024

        /** A smaller file is sent in a second even on a slow connection. */
        private const val WORTH_SHRINKING = 500 * 1024
        private const val SEGMENT = 64 * 1024L
        internal const val REDRAWN_QUALITY = 92
        private val EMPTY_BODY = ByteArray(0).toRequestBody()

        /**
         * 100 MB in memory at four bytes each, which 10-bit photos take as well. Photos of 12 and 24
         * megapixels stay whole; one of 48 or more would take 200 MB and up. The decoder's low-RAM
         * policy is no way to save more: it leaves only 16 bits per pixel, and skies get stripes.
         */
        internal const val MAX_DRAWN_PIXELS = 25_000_000L

        /**
         * By how much both sides are divided so that a picture stays under [MAX_DRAWN_PIXELS]. A whole
         * number, which the decoder applies while reading; any other size is scaled down from the
         * whole picture, held in memory after all.
         */
        internal fun sampleSizeFor(width: Int, height: Int): Int {
            var size = 1
            while ((width / size).toLong() * (height / size) > MAX_DRAWN_PIXELS) size++
            return size
        }
    }
}
