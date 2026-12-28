package me.lesh.chatter.debug

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import me.lesh.chatter.BuildConfig
import me.lesh.chatter.crash.CrashLog
import java.io.File
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * What the app does, for the log under Settings → About → Log, and in debug builds for logcat.
 * Each line is kept twice: private, cleaned by [LogPrivacy] and with names marked by [hidden] left
 * out, and full, with them. Login secrets are taken out of both. The last [KEPT] lines are kept on
 * the phone by [keepIn], so they outlast a restart, and older ones by day in a [LogArchive]; they
 * leave it only when the user copies, saves or reports them.
 *
 * Writing a line only hands it over: the log's own thread cleans it, keeps it and writes it to the
 * file, so the chat's socket and the main thread never wait for the cleaning. A line is in
 * [entries] and in the file only once it is cleaned, in the order the lines were written;
 * [entries] cleans what is still waiting first, so a crash report has the lines just before it.
 *
 * A single object rather than part of `AppContainer`, so code built before it, and tests, can log.
 */
object AppLog {
    /** [Verbose] is for what happens many times a minute: every image, every chat command. */
    enum class Level(val letter: Char, val priority: Int) {
        Verbose('V', Log.VERBOSE), Debug('D', Log.DEBUG), Info('I', Log.INFO), Warn('W', Log.WARN), Error('E', Log.ERROR),
    }

    /** One line. [number] counts every line written since the start, so a cleared log goes on from it. */
    class Entry(
        val number: Long,
        val at: Long,
        val level: Level,
        val tag: String,
        val thread: String,
        val private: String,
        val full: String,
    ) {
        fun message(full: Boolean) = if (full) this.full else private
    }

    /** An evening of a busy session, and a megabyte or two at most. */
    const val KEPT = 5_000

    private val lock = Any()
    private val entries = ArrayDeque<Entry>(KEPT)
    private var written = 0L

    private val _revision = MutableStateFlow(0L)
    /** Changes with every batch of lines kept and with [clear], for a screen showing the log. */
    val revision: StateFlow<Long> = _revision

    @Volatile private var file: LogFile? = null

    private val channelNames = ConcurrentHashMap<String, String>()
    private val channelsNamed = AtomicInteger()
    private val channelLogins = ConcurrentHashMap<String, String>()

    /** A line as it was written, names marked and nothing cleaned yet: its [text], or what makes it. */
    private class Written(val at: Long, val level: Level, val tag: String, val thread: String, val text: String?, val makeText: (() -> String)?)

    /** Lines written and not yet cleaned, oldest first. Its own lock. */
    private val waiting = ArrayDeque<Written>()

    /** Whether [worker] has been asked to take what is [waiting]; under the lock of [waiting]. */
    private var handedOver = false

    /** Held while lines are cleaned and kept, so they keep the order they were written in. */
    private val cleaning = Any()

    /** Cleans and keeps the lines, and writes the file; one thread, so nothing overtakes. */
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { task ->
        Thread(task, "AppLog").apply { isDaemon = true }
    }

    private val cleanOnWorker = object : Runnable {
        override fun run() {
            try {
                cleanWaitingLines()
            } finally {
                // A line written after cleanWaitingLines found nothing left saw handedOver still set.
                val more = synchronized(waiting) { waiting.isNotEmpty().also { if (!it) handedOver = false } }
                if (more) worker.execute(this)
            }
        }
    }

    /**
     * The threads' names as cleaned, the last [THREAD_NAMES] used: a few threads write most lines,
     * but OkHttp names its threads after the link they load. Under [cleaning].
     */
    private val threadNames = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>) = size > THREAD_NAMES
    }

    fun v(tag: String, message: String, error: Throwable? = null) = write(Level.Verbose, tag, message, error)
    fun d(tag: String, message: String, error: Throwable? = null) = write(Level.Debug, tag, message, error)
    fun i(tag: String, message: String, error: Throwable? = null) = write(Level.Info, tag, message, error)
    fun w(tag: String, message: String, error: Throwable? = null) = write(Level.Warn, tag, message, error)
    fun e(tag: String, message: String, error: Throwable? = null) = write(Level.Error, tag, message, error)

    /**
     * A line that takes work to put together, written where time counts, like on the chat's
     * socket: [message] runs later, mostly on the log's own thread. It reads what it needs only
     * then, so it should read nothing that changes meanwhile, and it must not log itself.
     */
    fun v(tag: String, message: () -> String) = write(Level.Verbose, tag, null, null, message)

    /**
     * [text] for the full log only; the private one shows [instead]. Put it into a message:
     * `"Joined ${AppLog.hidden(name, "a channel")}"`.
     */
    fun hidden(text: String, instead: String = ""): String = "$START$text$SPLIT$instead$END"

    /**
     * A channel's name for the full log, and for the private one a stand-in that stays the same
     * until the app restarts: "channel 3". The private log can then follow one channel without
     * saying which.
     */
    fun channel(login: String): String {
        val name = login.lowercase()
        return hidden("#$name", channelNames.computeIfAbsent(name) { "channel ${channelsNamed.incrementAndGet()}" })
    }

    /** From now on [channelWithId] can name this channel. */
    fun rememberChannel(id: String, login: String) {
        channelLogins[id] = login
    }

    /** [channel] for where only the Twitch id is at hand, like a request; null for one not joined. */
    fun channelWithId(id: String): String? = channelLogins[id]?.let(::channel)

    fun user(login: String): String = hidden(login, "a user")

    /**
     * Keeps the log in [file] too, and brings back what an earlier start left there. Call it first
     * thing, so the start itself is in the file.
     */
    fun keepIn(file: File) {
        val log = LogFile(file, LogArchive(file.resolveSibling("days")), worker)
        this.file = log
        log.open { earlier ->
            synchronized(lock) {
                earlier.takeLast(KEPT - entries.size).asReversed().forEach(entries::addFirst)
            }
            _revision.update { it + 1 }
        }
    }

    /** Cleans what is waiting and writes out what is buffered; for a crash, before the process ends. */
    fun flushNow() {
        cleanWaitingLines()
        file?.flushNow()
    }

    /** Oldest first, every line written so far included. */
    fun entries(): List<Entry> {
        cleanWaitingLines()
        return snapshot()
    }

    /** The days with a log on the phone, newest first. Reads files: not on the main thread. */
    fun days(): List<LocalDate> = file?.days().orEmpty()

    /** Everything written on [date], oldest first, as far as the archive kept it. Reads files: not on the main thread. */
    fun day(date: LocalDate): List<Entry> = file?.day(date).orEmpty()

    fun clear() {
        cleanWaitingLines()
        synchronized(lock) { entries.clear() }
        file?.clear()
        _revision.update { it + 1 }
    }

    private fun write(level: Level, tag: String, message: String?, error: Throwable?, makeMessage: (() -> String)? = null) {
        val text = if (error == null) message else "$message: ${describe(error)}"
        val thread = Thread.currentThread().name
        var wake = false
        var behind = false
        synchronized(waiting) {
            // Timed under the lock, so the times go up in the order the lines are kept.
            waiting.addLast(Written(System.currentTimeMillis(), level, tag, thread, text, makeMessage))
            behind = waiting.size > MAX_WAITING
            if (!handedOver) {
                handedOver = true
                wake = true
            }
        }
        if (wake) worker.execute(cleanOnWorker)
        // A thread that logs faster than the log's thread can clean does the cleaning itself.
        if (behind) cleanWaitingLines()
    }

    private fun cleanWaitingLines() {
        synchronized(cleaning) {
            while (true) {
                val lines = synchronized(waiting) {
                    if (waiting.isEmpty()) return
                    ArrayList(waiting).also { waiting.clear() }
                }
                cleanAndKeep(lines)
            }
        }
    }

    /** Under [cleaning]. */
    private fun cleanAndKeep(lines: List<Written>) {
        val cleaned = lines.map { line ->
            // A line that cannot be cleaned stays out rather than stopping the log.
            runCatching { clean(line.text ?: line.makeText!!()) }.getOrElse { e -> "Left out: the line could not be cleaned (${e.javaClass.simpleName})".let { it to it } }
        }
        val threads = lines.map { line -> threadNames.getOrPut(line.thread) { LogPrivacy.clean(line.thread).take(40) } }
        val added = synchronized(lock) {
            lines.mapIndexed { i, line ->
                if (entries.size == KEPT) entries.removeFirst()
                written++
                Entry(written, line.at, line.level, line.tag, threads[i], cleaned[i].first, cleaned[i].second).also(entries::addLast)
            }
        }
        // Only the developer's own build tells logcat anything, names included. runCatching: a stub in unit tests.
        if (BuildConfig.DEBUG) added.forEach { runCatching { Log.println(it.level.priority, it.tag, it.full) } }
        file?.append(added, current = ::snapshot)
        _revision.update { it + 1 }
    }

    private fun snapshot(): List<Entry> = synchronized(lock) { entries.toList() }

    /** The private and the full text of [message]. Login secrets are looked for once when nothing in it is marked. */
    private fun clean(message: String): Pair<String, String> {
        if (message.indexOf(START) < 0) {
            val full = CrashLog.hideSecrets(message)
            return LogPrivacy.cleanWithoutSecrets(full) to full
        }
        return LogPrivacy.clean(unmark(message, full = false)) to CrashLog.hideSecrets(unmark(message, full = true))
    }

    /**
     * [message] with each mark [hidden] made replaced by its text for the [full] log, or by what
     * stands in for it in the private one. A mark left open or broken stays as it is. Internal for
     * tests.
     */
    internal fun unmark(message: String, full: Boolean): String {
        var start = message.indexOf(START)
        if (start < 0) return message
        val result = StringBuilder(message.length)
        var copied = 0
        while (start >= 0) {
            var split = start + 1
            while (split < message.length && message[split] != SPLIT && message[split] != END) split++
            val end = if (split < message.length && message[split] == SPLIT) message.indexOf(END, split + 1) else -1
            if (end < 0) {
                start = message.indexOf(START, start + 1)
                continue
            }
            result.append(message, copied, start)
            if (full) result.append(message, start + 1, split) else result.append(message, split + 1, end)
            copied = end + 1
            start = message.indexOf(START, copied)
        }
        return result.append(message, copied, message.length).toString()
    }

    /**
     * The error's kind and message, and the first line of Chatter's own code it passed: enough to
     * find it, without a stack trace that runs to pages.
     */
    private fun describe(error: Throwable): String {
        // The log's own code (the HTTP interceptor) only passes errors on; the frame that matters is the caller's.
        val frame = error.stackTrace.firstOrNull { it.className.startsWith("me.lesh.chatter") && !it.className.startsWith(HttpLog::class.java.name) }
        val where = frame?.let { " (at ${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber})" }.orEmpty()
        // The whole chain: a dropped socket is often "SocketException" caused by an errno that says why.
        val causes = generateSequence(error.cause) { it.cause?.takeIf { next -> next !== it } }.take(MAX_CAUSES)
            .joinToString("") { "; caused by ${it.javaClass.simpleName}: ${it.message}" }
        return "${error.javaClass.name}: ${error.message}$where$causes"
    }

    private const val MAX_CAUSES = 5

    /** Far more than a busy chat writes in the moment the log's thread takes to wake. */
    private const val MAX_WAITING = 1_000

    private const val THREAD_NAMES = 64

    // Control characters, so they never clash with what a message says.
    private const val START = '\u0002'
    private const val SPLIT = '\u001F'
    private const val END = '\u0003'
}
