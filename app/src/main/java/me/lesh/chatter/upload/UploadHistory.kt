package me.lesh.chatter.upload

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import me.lesh.chatter.auth.Decrypted
import me.lesh.chatter.auth.TokenCipher
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.storage.UnsavedChanges
import me.lesh.chatter.storage.WholeTextFile
import java.io.File
import java.util.UUID

/**
 * One picture the user uploaded, newest first in [UploadHistory.uploads]. [at] is in ms; [site] its
 * name. The form and header values of its [deletion] stay encrypted, since they may hold the site's
 * key; [UploadHistory.decryptedDeletion] gives them back for sending.
 */
@Serializable
data class RecentUpload(
    val id: String,
    val link: String,
    val site: String,
    val deletion: Deletion? = null,
    val at: Long,
)

/**
 * The last pictures uploaded, as many as [keep] says, each with a preview of a few KB, so they can
 * be copied or deleted again: under 10 MB at the most, 1,000. It stays on this phone: the folder is outside the settings backup and the transfer to a
 * new phone (data_extraction_rules.xml lists only what moves), and a deletion link never goes into
 * the log, since it deletes the picture.
 *
 * A deletion can carry the key the user gave the site, catbox.moe's userhash or Imgur's Client-ID,
 * so its form and header values are encrypted like the logins, each on its own and marked as in
 * [UploaderSecrets], and only decrypted to delete. Its link stays readable: it can delete only that
 * one picture, and older builds use it as it is.
 */
class UploadHistory(
    private val dir: File,
    scope: CoroutineScope,
    unsaved: UnsavedChanges = UnsavedChanges(),
    /** How many to keep, read at each upload; one of [KEEP_OPTIONS]. */
    private val keep: suspend () -> Int = { DEFAULT_KEEP },
    private val makePreview: (Picture, File) -> Unit = ::writePreview,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
    private val encrypt: (String) -> String = TokenCipher::encrypt,
    private val decrypt: (String) -> Decrypted = TokenCipher::open,
) {
    private val _uploads = MutableStateFlow<List<RecentUpload>>(emptyList())
    val uploads: StateFlow<List<RecentUpload>> = _uploads.asStateFlow()

    private val _deleting = MutableStateFlow<Set<String>>(emptySet())
    /** Ids of the uploads whose site is being asked to delete them. */
    val deleting: StateFlow<Set<String>> = _deleting.asStateFlow()

    private val lock = Mutex()
    private val file = WholeTextFile(File(dir, LIST_FILE), unsaved)

    init {
        scope.launch(io) {
            lock.withLock { loadOnce() }
        }
    }

    /** Ids of the uploads whose preview an older version made, noted at the start so [preview] need not look on the disk. */
    @Volatile private var withOlderPreview: Set<String> = emptySet()

    /** The small picture shown for [upload]; missing if it could not be made. Called while drawing the list. */
    fun preview(upload: RecentUpload): File =
        if (upload.id in withOlderPreview) olderPreview(upload.id) else newPreview(upload.id)

    private fun newPreview(id: String) = File(dir, "$id.$PREVIEW_TYPE")

    /** Where older versions kept it, as a JPEG. */
    private fun olderPreview(id: String) = File(dir, "$id.$OLDER_PREVIEW_TYPE")

    private fun deletePreview(id: String) {
        newPreview(id).delete()
        olderPreview(id).delete()
        withOlderPreview -= id
    }

    /** Keeps [uploaded], with a preview of [picture], and lets the oldest go past [keep]. */
    suspend fun add(picture: Picture, uploaded: UploadedPicture, site: String): RecentUpload = withContext(io) {
        lock.withLock {
            loadOnce()
            dir.mkdirs()
            val upload = RecentUpload(UUID.randomUUID().toString(), uploaded.link, site, uploaded.deletion, now())
            // Without a preview the entry still holds the link, which is what matters.
            runCatching { makePreview(picture, newPreview(upload.id)) }
            saveAtMost(keep(), listOf(upload) + _uploads.value)
            upload
        }
    }

    /** Forgets all but the newest [count], for when fewer are to be kept. */
    suspend fun keepAtMost(count: Int) = withContext(io) {
        lock.withLock {
            loadOnce()
            if (_uploads.value.size > count) saveAtMost(count, _uploads.value)
        }
    }

    /** The bytes the list and its previews take; the folder also holds the user's upload sites. */
    fun size(): Long = dir.listFiles { f -> f.name == LIST_FILE || f.isPreview }.orEmpty().sumOf { it.length() }

    private fun saveAtMost(count: Int, uploads: List<RecentUpload>) {
        // A preview leaves with its entry; the picture on the site stays.
        uploads.drop(count).forEach { deletePreview(it.id) }
        save(uploads.take(count))
    }

    /**
     * Runs [delete] with [id] in [deleting], or not at all while one is running for it: the site no
     * longer knows a picture deleted a moment ago, and its answer would pass for a failure.
     */
    suspend fun deleteOnce(id: String, delete: suspend () -> Unit) {
        if (id in _deleting.getAndUpdate { it + id }) return
        try {
            delete()
        } finally {
            _deleting.update { it - id }
        }
    }

    /** Forgets [id], after it was deleted from its site. */
    suspend fun remove(id: String) = withContext(io) {
        lock.withLock {
            loadOnce()
            if (_uploads.value.any { it.id == id }) deletePreview(id)
            save(_uploads.value.filterNot { it.id == id })
        }
    }

    /**
     * The deletion of [id] with its keys decrypted, to send to the site; null if it has none or the
     * keystore does not answer now. A key that can never be decrypted again takes the deletion off
     * the entry, which stays for its link.
     */
    suspend fun decryptedDeletion(id: String): Deletion? = withContext(io) {
        lock.withLock {
            loadOnce()
            val deletion = _uploads.value.firstOrNull { it.id == id }?.deletion ?: return@withLock null
            val results = deletion.values().filter { it.startsWith(MARK) }.associateWith { decrypt(it.removePrefix(MARK)) }
            when {
                Decrypted.Lost in results.values -> {
                    AppLog.w(TAG, "The key to delete an upload can never be decrypted again, keeping the upload without it")
                    save(_uploads.value.map { if (it.id == id) it.copy(deletion = null) else it })
                    null
                }
                Decrypted.Unavailable in results.values -> null
                else -> deletion.mapValues { (results[it] as? Decrypted.Plain)?.text ?: it }
            }
        }
    }

    private var loaded = false

    /** Reads the file before the first change, so an upload right after the start keeps the older ones. */
    private fun loadOnce() {
        if (loaded) return
        loaded = true
        val read = runCatching { AppJson.decodeFromString<List<RecentUpload>>(file.read()) }.getOrNull()
        // Only for a list that could be read: without one, every preview would look left behind.
        // Before the uploads are shown, which asks for their previews.
        read?.let(::sortPreviews)
        val stored = read.orEmpty().map(::movedFromKappaLol)
        val inClear = stored.count { !it.isSealed }
        _uploads.value = stored.map(::sealed)
        // Older versions kept the keys in the clear. While the keystore does not answer, the file
        // stays as it is rather than lose them.
        if (inClear > 0 && _uploads.value.all { it.isSealed }) {
            AppLog.i(TAG, "Encrypted the keys of $inClear recent upload(s) stored in the clear")
            write()
        }
    }

    /**
     * Fills [withOlderPreview] and deletes the previews without an upload, left when the app ended
     * between writing or deleting a preview and saving the list.
     */
    private fun sortPreviews(uploads: List<RecentUpload>) {
        val ids = uploads.mapTo(HashSet()) { it.id }
        val (kept, leftBehind) = dir.listFiles { f -> f.isPreview }.orEmpty().partition { it.nameWithoutExtension in ids }
        leftBehind.forEach { it.delete() }
        val (older, newer) = kept.partition { it.extension == OLDER_PREVIEW_TYPE }
        withOlderPreview = older.map { it.nameWithoutExtension }.toSet() - newer.map { it.nameWithoutExtension }.toSet()
    }

    private fun save(uploads: List<RecentUpload>) {
        _uploads.value = uploads.map(::sealed)
        write()
    }

    /**
     * Writes [uploads] to the file. A key the keystore did not encrypt is never written in the
     * clear: its deletion is left out of the file, kept in memory and encrypted with the next change.
     */
    private fun write() {
        file.write(AppJson.encodeToString(_uploads.value.map { if (it.isSealed) it else it.copy(deletion = null) }))
    }

    /** [upload] with the form and header values of its deletion encrypted; as it is if the keystore does not answer. */
    private fun sealed(upload: RecentUpload): RecentUpload {
        if (upload.isSealed) return upload
        return try {
            upload.copy(deletion = upload.deletion?.mapValues { if (it.inClear) MARK + encrypt(it) else it })
        } catch (e: Exception) {
            // Class name only, as in TokenCipher.
            AppLog.w(TAG, "Could not encrypt the key to delete an upload (${e.javaClass.simpleName}), will try again")
            upload
        }
    }

    companion object {
        val KEEP_OPTIONS = listOf(10, 50, 100, 250, 500, 1000)
        const val DEFAULT_KEEP = 50
        private const val TAG = "UploadHistory"
        private const val LIST_FILE = "history.json"
        private const val MARK = UploaderSecrets.MARK
        private const val PREVIEW_TYPE = "webp"
        private const val OLDER_PREVIEW_TYPE = "jpg"
        private const val PREVIEW_PX = 192
        private const val PREVIEW_QUALITY = 80
        private const val KAPPA_LOL = "https://kappa.lol/"
        private const val KAPPALOL_COM = "https://kappalol.com/"

        /**
         * [upload] with its link and deletion on kappalol.com if it went to kappa.lol: the domain is
         * frozen, and kappalol.com serves the same files and takes the same keys.
         */
        internal fun movedFromKappaLol(upload: RecentUpload): RecentUpload = upload.copy(
            link = upload.link.movedFromKappaLol(),
            deletion = upload.deletion?.let { it.copy(url = it.url.movedFromKappaLol()) },
        )

        private fun String.movedFromKappaLol() = if (startsWith(KAPPA_LOL)) KAPPALOL_COM + removePrefix(KAPPA_LOL) else this

        private val File.isPreview: Boolean get() = extension == PREVIEW_TYPE || extension == OLDER_PREVIEW_TYPE

        /** The values that may hold the site's key: the form's and the headers'. */
        private fun Deletion.values(): List<String> = form.values + headers.values

        private fun Deletion.mapValues(transform: (String) -> String) =
            copy(form = form.mapValues { transform(it.value) }, headers = headers.mapValues { transform(it.value) })

        /** A value an older version or a silent keystore left unencrypted. */
        private val String.inClear: Boolean get() = isNotBlank() && !startsWith(MARK)

        /** Whether this upload keeps no key in the clear. */
        private val RecentUpload.isSealed: Boolean get() = deletion == null || deletion.values().none { it.inClear }

        /** A WebP of [picture] no larger than [PREVIEW_PX] on its longer side. */
        fun writePreview(picture: Picture, target: File) {
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(picture.file)) { decoder, info, _ ->
                val longer = maxOf(info.size.width, info.size.height).coerceAtLeast(1)
                val scale = minOf(1f, PREVIEW_PX.toFloat() / longer)
                decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, PREVIEW_QUALITY, it) }
            bitmap.recycle()
        }
    }
}
