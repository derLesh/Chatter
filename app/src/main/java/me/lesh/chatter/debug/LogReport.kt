package me.lesh.chatter.debug

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * The log as text: the device on top, then one line per entry, oldest first. [full] picks the log
 * with names and links instead of the private one; see [AppLog].
 */
object LogReport {
    fun text(device: List<Pair<String, String>>, entries: List<AppLog.Entry>, full: Boolean): String = buildString {
        append(deviceText(device))
        appendLine(if (full) FULL_NOTE else PRIVATE_NOTE)
        appendLine()
        entries.forEach { appendLine(line(it, full)) }
    }.trimEnd()

    fun deviceText(device: List<Pair<String, String>>): String = buildString {
        device.forEach { (label, value) -> appendLine("$label: $value") }
    }

    /** "2026-11-12 14:03:07.215Z W Http [OkHttp …]: GET api.twitch.tv/helix/users → 401 …", in UTC like the crash log. */
    fun line(entry: AppLog.Entry, full: Boolean): String =
        "${time(entry.at)} ${entry.level.letter} ${entry.tag} [${entry.thread}]: ${entry.message(full)}"

    /**
     * What fits into the log field of a new GitHub issue: the device and as many of the newest
     * lines as stay under [maxEncodedChars] once put into the link. The note above a cut log names
     * [savedAs], the file in Downloads with the whole log, or else the clipboard.
     */
    fun forIssue(
        device: List<Pair<String, String>>,
        entries: List<AppLog.Entry>,
        full: Boolean,
        savedAs: String? = null,
        maxEncodedChars: Int = ISSUE_LINK_CHARS,
    ): NewestLines {
        val note = if (savedAs != null) {
            "(Only the newest lines fit here. Attach the whole log under \"Log file\": Chatter saved it to Downloads as $savedAs.)"
        } else {
            "(Only the newest lines fit here. More of the log is in the clipboard.)"
        }
        return newest(device, entries, full, note, maxEncodedChars, ::uriEncodedLength)
    }

    /**
     * What fits into the clipboard, which refuses a text of about a megabyte with a crash; a busy
     * day's log is several.
     */
    fun forClipboard(
        device: List<Pair<String, String>>,
        entries: List<AppLog.Entry>,
        full: Boolean,
        maxChars: Int = CLIPBOARD_CHARS,
    ): NewestLines = newest(device, entries, full, "(Only the newest lines fit here. Save the log to a file to get all of it.)", maxChars, String::length)

    /** [whole] is false when older lines had to be left out, which a note above the others says. */
    class NewestLines(val text: String, val whole: Boolean)

    /** Stops at the first line too many, so a log of tens of thousands is not put together for a few of them. */
    private fun newest(
        device: List<Pair<String, String>>,
        entries: List<AppLog.Entry>,
        full: Boolean,
        note: String,
        room: Int,
        lengthOf: (String) -> Int,
    ): NewestLines {
        val head = deviceText(device) + (if (full) FULL_NOTE else PRIVATE_NOTE) + "\n\n"
        // The last line needs no line break.
        var left = room - lengthOf(head) + lengthOf("\n")
        val kept = ArrayDeque<String>()
        for (entry in entries.asReversed()) {
            val line = line(entry, full) + "\n"
            val length = lengthOf(line)
            if (length > left) break
            left -= length
            kept.addFirst(line)
        }
        if (kept.size == entries.size) return NewestLines((head + kept.joinToString("")).trimEnd(), whole = true)
        val noteLine = note + "\n"
        val noteLength = lengthOf(noteLine)
        while (left < noteLength && kept.isNotEmpty()) left += lengthOf(kept.removeFirst())
        return NewestLines((head + noteLine + kept.joinToString("")).trimEnd(), whole = false)
    }

    private const val PRIVATE_NOTE = "Log: private (no names, links or login)"
    private const val FULL_NOTE = "Log: full (with names and links, no login)"

    /**
     * The most a report may put into the link's fields, encoded. Someone logged out of GitHub goes
     * through its login page with the whole link in `return_to`, and that page fails on a link of
     * about 4 800 characters; 4 100 still passed. This leaves room for the rest of the link.
     */
    const val ISSUE_LINK_CHARS = 3_000

    /** 400 KB at two bytes each. The call that hands them over has a megabyte, shared with every other one running. */
    private const val CLIPBOARD_CHARS = 200_000

    /**
     * How long [text] gets as a query parameter of `Uri.Builder`, which keeps only letters, digits
     * and `_-!.~'()*` and writes a space as `%20`, unlike `URLEncoder`'s `+`.
     */
    fun uriEncodedLength(text: String): Int {
        var length = 0
        for (byte in text.toByteArray(Charsets.UTF_8)) {
            val c = byte.toInt().toChar()
            length += if (byte >= 0 && (c.isLetterOrDigit() || c in "_-!.~'()*")) 1 else 3
        }
        return length
    }

    private fun time(at: Long): String = format.get()!!.format(Date(at))

    // SimpleDateFormat is not thread-safe.
    private val format = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS'Z'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
    }
}
