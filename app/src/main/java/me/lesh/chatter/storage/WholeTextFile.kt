package me.lesh.chatter.storage

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * A small text file that is always written as a whole. Text that cannot be written waits for the
 * next [write] or [UnsavedChanges.retry], and the file keeps what it had.
 */
class WholeTextFile(private val file: File, private val unsaved: UnsavedChanges) {
    /** Renamed into place: written directly, a full storage would leave the file empty. */
    private val partial = File("${file.path}.part")
    private var waiting: String? = null

    fun read(): String = file.readText()

    fun write(text: String) = write(text, tellUser = true)

    @Synchronized
    private fun write(text: String, tellUser: Boolean) {
        try {
            file.parentFile?.mkdirs()
            partial.writeText(text)
            // Unlike renameTo, this replaces a file on Windows too, where the tests run.
            Files.move(partial.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            waiting = null
            unsaved.saved(file.name)
        } catch (e: IOException) {
            partial.delete()
            waiting = text
            unsaved.failed(file.name, e, tellUser, retry = ::writeWaiting)
        }
    }

    @Synchronized
    private fun writeWaiting() {
        waiting?.let { write(it, tellUser = false) }
    }
}
