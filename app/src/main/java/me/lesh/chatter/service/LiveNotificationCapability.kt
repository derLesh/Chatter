package me.lesh.chatter.service

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * The secret in a live notification's launch intent. A token lets its channel join the list once;
 * the file keeps it across process death, and replacing a channel's notification replaces its token.
 */
class LiveNotificationCapability(private val file: File) {
    /** A new token for [channel], or null when it could not be saved before the notification. */
    @Synchronized
    fun issue(channel: String): String? = try {
        val token = UUID.randomUUID().toString()
        write(read() + (channel to token))
        token
    } catch (_: IOException) {
        null
    }

    /** Whether [token] was issued for [channel]; a successful check consumes it. */
    @Synchronized
    fun consume(channel: String, token: String?): Boolean {
        if (token == null) return false
        val capabilities = try {
            read()
        } catch (_: IOException) {
            return false
        }
        if (capabilities[channel] != token) return false
        return try {
            write(capabilities - channel)
            true
        } catch (_: IOException) {
            false
        }
    }

    private fun read(): Map<String, String> {
        if (!file.isFile) return emptyMap()
        return file.readLines().mapNotNull { line ->
            val separator = line.indexOf(' ')
            if (separator <= 0) null else line.substring(0, separator) to line.substring(separator + 1)
        }.toMap()
    }

    /** Renamed into place, so process death cannot leave half a token list. */
    private fun write(capabilities: Map<String, String>) {
        file.parentFile?.mkdirs()
        val partial = File("${file.path}.part")
        partial.writeText(capabilities.entries.joinToString("\n") { (channel, token) -> "$channel $token" })
        Files.move(partial.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}
