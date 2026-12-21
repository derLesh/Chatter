package me.lesh.chatter.chat

import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.storage.UnsavedChanges
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The whispers on the phone: a folder per account, named by its user id, and in it one JSON file
 * per person, a list of their whispers newest first. A new whisper or a change of the read state
 * writes only that person's file.
 *
 * Not thread-safe; [WhisperInboxRepository] calls it under its lock.
 */
class WhisperFiles(
    private val folder: File,
    private val unsaved: UnsavedChanges,
    /** Test seam for a write in progress; production writes straight through. */
    private val beforeWrite: suspend () -> Unit = {},
    private val deleteFolder: (File) -> Boolean = { it.deleteRecursively() },
) {
    /** What [read] found: the files' whispers by [fileOf], and the files that could not be read. */
    class Stored(val whispers: Map<String, List<InboxWhisper>>, val unreadable: Set<String>)

    fun read(owner: String): Stored {
        val whispers = HashMap<String, List<InboxWhisper>>()
        val unreadable = HashSet<String>()
        accountFolder(owner).listFiles { f -> f.isFile && f.name.endsWith(SUFFIX) }?.forEach { file ->
            val key = file.name.removeSuffix(SUFFIX)
            try {
                whispers[key] = AppJson.decodeFromString<List<InboxWhisper>>(file.readText())
            } catch (e: Exception) {
                // IOException or one of the decoder's; the class name only, the message quotes whispers.
                AppLog.e(TAG, "A whisper file cannot be read (${e.javaClass.simpleName}); it is kept as it is")
                unreadable += key
            }
        }
        return Stored(whispers, unreadable)
    }

    /**
     * Writes the file [key] of [owner], or deletes it for an empty [whispers]. A write that fails is
     * reported to [unsaved], which calls [retry] later; the caller keeps the whispers meanwhile.
     * Returns whether the file has them now.
     */
    suspend fun write(owner: String, key: String, whispers: List<InboxWhisper>, retry: suspend () -> Unit): Boolean {
        beforeWrite()
        val file = accountFolder(owner).resolve(key + SUFFIX)
        val name = "whispers/$owner/$key"
        val partial = File("${file.path}.part")
        return try {
            if (whispers.isEmpty()) {
                if (file.exists() && !file.delete()) throw IOException("Could not delete the file")
            } else {
                file.parentFile?.mkdirs()
                partial.writeText(AppJson.encodeToString(whispers))
                // Unlike renameTo, this replaces a file on Windows too, where the tests run.
                Files.move(partial.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            unsaved.saved(name)
            true
        } catch (e: IOException) {
            partial.delete()
            unsaved.failed(name, e, tellUser = true, retry)
            false
        }
    }

    /** Deletes everything of [owner], the files that could not be read included. False if any file stays. */
    fun delete(owner: String): Boolean = try {
        val gone = accountFolder(owner)
        deleteFolder(gone)
        !gone.exists()
    } catch (e: SecurityException) {
        AppLog.w(TAG, "Could not delete whispers of a removed account", e)
        false
    }

    /** Bytes on disk, for the storage page. */
    fun size(): Long = folder.walk().filter { it.isFile }.sumOf { it.length() }

    private fun accountFolder(owner: String) = folder.resolve(safe(owner))

    companion object {
        private const val TAG = "WhisperFiles"
        private const val SUFFIX = ".json"

        /**
         * The file [whisper] is kept in: the other person's, by user id, which survives a change of
         * name, or by login for older whispers without one. A login has no dash, so it never reads
         * as an id.
         */
        fun fileOf(whisper: InboxWhisper): String =
            safe(whisper.userId ?: "login-${whisper.login.lowercase()}")

        /** Twitch's ids and logins are letters, digits and underscores; anything else stays out of a path. */
        private fun safe(name: String): String =
            // Asked for every whisper on each change, so a name that is fine as it is stays the same string.
            if (name.all(::isSafe)) name else String(CharArray(name.length) { name[it].takeIf(::isSafe) ?: '_' })

        private fun isSafe(c: Char) = c.isLetterOrDigit() || c == '_' || c == '-'
    }
}
