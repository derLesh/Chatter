package me.lesh.chatter.badges

import kotlinx.serialization.Serializable
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.net.AppJson
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Who wore which 7TV badge and paint when Chatter was last open, the latest seen last. */
@Serializable
data class KeptCosmetics(
    val badges: List<KeptBadge> = emptyList(),
    val badgeWearers: List<WornCosmetic> = emptyList(),
    val paints: List<NamePaint> = emptyList(),
    val paintWearers: List<WornCosmetic> = emptyList(),
)

/** A 7TV badge; its picture's address follows from the [id]. */
@Serializable
data class KeptBadge(val id: String, val title: String)

/**
 * The 7TV badges and paints seen so far, so names wear them right away on the next start: 7TV only
 * tells who wears what at the moment they write. One gzip file in the cache folder.
 */
class SevenTvCosmeticsFile(private val file: File) {
    /** Renamed into place, so a write cut short by the app ending leaves the old file. */
    private val partial = File("${file.path}.part")

    /** Null without a file, and for one that cannot be read. */
    fun read(): KeptCosmetics? {
        partial.delete()
        if (!file.isFile) return null
        return runCatching {
            AppJson.decodeFromString<KeptCosmetics>(GZIPInputStream(file.inputStream()).bufferedReader().use { it.readText() })
        }.onFailure { AppLog.w(TAG, "The kept 7TV badges and paints cannot be read (${it.javaClass.simpleName})") }.getOrNull()
    }

    /** False if it could not be written; the file before it is then still there. */
    fun write(cosmetics: KeptCosmetics): Boolean = runCatching {
        file.parentFile?.mkdirs()
        GZIPOutputStream(partial.outputStream()).bufferedWriter().use { it.write(AppJson.encodeToString(cosmetics)) }
        // Unlike renameTo, this replaces a file on Windows too, where the tests run.
        Files.move(partial.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }.onFailure {
        partial.delete()
        AppLog.w(TAG, "Could not keep the 7TV badges and paints (${it.javaClass.simpleName})")
    }.isSuccess

    fun delete() {
        partial.delete()
        file.delete()
    }

    /** Bytes on disk, for the storage page. */
    fun size(): Long = file.length()

    private companion object {
        const val TAG = "SevenTvCosmetics"
    }
}
