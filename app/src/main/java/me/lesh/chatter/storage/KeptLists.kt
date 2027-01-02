package me.lesh.chatter.storage

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Lists kept in the cache folder between starts, so they show right away. Each can be downloaded
 * again, so clearing the cache takes them all.
 */
interface KeptLists {
    /** Bytes on disk, for the storage page. */
    fun size(): Long

    fun clear()
}

/** Several [KeptLists] counted and cleared as one; one that fails to clear does not stop the others. */
class AllKeptLists(private val parts: List<KeptLists>) : KeptLists {
    override fun size(): Long = parts.sumOf { runCatching { it.size() }.getOrDefault(0L) }

    override fun clear() = parts.forEach { runCatching { it.clear() } }
}

/** One small gzip file per key in [folder], for the keys that match [keys]. */
open class KeptListFolder internal constructor(private val folder: File, private val keys: Regex) : KeptLists {
    /** Null without a file, and for one that cannot be read. */
    internal fun text(key: String): String? = file(key)?.let(GzipText::read)

    /** At most [most] files stay, those written longest ago go first; the one of [spare] does not count. */
    internal fun keep(key: String, text: String, most: Int, spare: String? = null) {
        val file = file(key) ?: return
        if (GzipText.write(file, text) && key != spare) GzipText.trim(folder, SUFFIX, most, spare?.plus(SUFFIX))
    }

    fun delete(key: String) {
        file(key)?.delete()
    }

    override fun size(): Long = folder.listFiles()?.sumOf { it.length() } ?: 0L

    override fun clear() {
        folder.deleteRecursively()
    }

    private fun file(key: String): File? = if (keys.matches(key)) File(folder, "$key$SUFFIX") else null

    private companion object {
        const val SUFFIX = ".tsv.gz"
    }
}

/** A small gzip text file, read and written whole. */
internal object GzipText {
    /** Null without a file, and for one that cannot be read. */
    fun read(file: File): String? = runCatching {
        if (!file.isFile) return null
        file.inputStream().use { GZIPInputStream(it).bufferedReader().readText() }
    }.getOrNull()

    /**
     * Renamed into place, so a write cut short by the app ending leaves the file before it. False if
     * it could not be written.
     */
    fun write(file: File, text: String): Boolean {
        val partial = File("${file.path}.part")
        return runCatching {
            file.parentFile?.mkdirs()
            GZIPOutputStream(partial.outputStream()).bufferedWriter().use { it.write(text) }
            // Unlike renameTo, this replaces a file on Windows too, where the tests run.
            Files.move(partial.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }.onFailure { partial.delete() }.isSuccess
    }

    /** Files in [folder] ending in [suffix] beyond the [keep] written last, deleted; [spare] stays. */
    fun trim(folder: File, suffix: String, keep: Int, spare: String? = null) {
        val files = folder.listFiles { f -> f.name.endsWith(suffix) && f.name != spare } ?: return
        if (files.size <= keep) return
        files.sortedByDescending { it.lastModified() }.drop(keep).forEach { it.delete() }
    }
}
