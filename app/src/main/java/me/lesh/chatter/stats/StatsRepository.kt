package me.lesh.chatter.stats

import android.net.TrafficStats
import android.os.Process
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import me.lesh.chatter.chat.ChatStats
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.net.decodeStored
import me.lesh.chatter.storage.waitToSave
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * What the user has done in chat, counted and kept on this device. Days are stored as dates so they
 * can still be broken down later.
 */
@Serializable
data class Stats(
    /** Chat messages the user sent. */
    val sent: Long = 0,
    /** Messages that reached a chat, from anyone. */
    val received: Long = 0,
    /** Of those, the ones addressed to the user. */
    val mentions: Long = 0,
    /** Messages sent, per channel login. */
    val sentPerChannel: Map<String, Long> = emptyMap(),
    /** Days on which something was sent, as `2026-09-20`. */
    val activeDays: Set<String> = emptySet(),
    /** When counting started. */
    val since: Long = 0,
    /**
     * Messages received while the app was not on screen, per day and channel, to show what staying
     * joined costs. Last [KEEP_DAYS] days only.
     */
    val backgroundReceived: Map<String, Map<String, Long>> = emptyMap(),
    /** Data moved per day, on screen and in the background. Last [KEEP_DAYS] days only. */
    val traffic: Map<String, Traffic> = emptyMap(),
    /** The same broken down per calendar year, for the look back at a year. Last [KEEP_YEARS] only. */
    val years: Map<Int, YearStats> = emptyMap(),
) {
    fun year(year: Int): YearStats = years[year] ?: YearStats()

    fun withoutMentionsBy(logins: Set<String>): Stats = copy(years = years.mapValues { (_, year) -> year.withoutMentionsBy(logins) })

    /**
     * Years worth a look back, newest first: past years, and the current one from December on,
     * once at least [RECAP_MIN_SENT] messages were sent in it.
     */
    fun recapYears(today: LocalDate = LocalDate.now()): List<Int> =
        years.filter { (year, stats) ->
            stats.sent >= RECAP_MIN_SENT && (year < today.year || (year == today.year && today.monthValue == 12))
        }.keys.sortedDescending()

    /**
     * The year whose look back is shown off from December 1 to January 10, at the gear and atop
     * the settings: this year in December, last year in early January. Null outside that time, or
     * when the year has too little to look back on.
     */
    fun featuredRecap(today: LocalDate = LocalDate.now()): Int? {
        val year = when {
            today.monthValue == 12 -> today.year
            today.monthValue == 1 && today.dayOfMonth <= RECAP_LAST_JANUARY_DAY -> today.year - 1
            else -> return null
        }
        return year.takeIf { it in recapYears(today) }
    }

    /**
     * Fills in the current year from the totals the first time it is counted per year. Exact while
     * counting began this year; otherwise only the active days carry over.
     */
    fun withYearSeeded(today: LocalDate = LocalDate.now()): Stats {
        if (today.year in years) return this
        val prefix = "${today.year}-"
        val days = activeDays.filter { it.startsWith(prefix) }.associateWith { 0L }
        val sinceDay = Instant.ofEpochMilli(since).atZone(ZoneId.systemDefault()).toLocalDate()
        val sinceThisYear = since > 0 && sinceDay.year == today.year
        val seeded = if (sinceThisYear) {
            YearStats(
                sent = sent,
                mentions = mentions,
                received = received,
                sentPerChannel = sentPerChannel,
                sentPerDay = days,
                countedFrom = sinceDay.toString(),
            )
        } else YearStats(sentPerDay = days, countedFrom = today.toString())
        return copy(years = years + (today.year to seeded))
    }

    /** Channels by messages sent, most first. */
    val busiestChannels: List<Pair<String, Long>>
        get() = sentPerChannel.entries.sortedByDescending { it.value }.map { it.key to it.value }

    /** Background messages per channel over the last [days] days up to [today], most first. */
    fun backgroundByChannel(days: Int, today: LocalDate = LocalDate.now()): List<Pair<String, Long>> {
        val from = today.minusDays(days - 1L).toString()
        val totals = HashMap<String, Long>()
        backgroundReceived.forEach { (day, channels) ->
            if (day >= from) channels.forEach { (login, n) -> totals[login] = (totals[login] ?: 0) + n }
        }
        return totals.entries.sortedByDescending { it.value }.map { it.key to it.value }
    }

    /** The data moved over the last [days] days up to [today]. */
    fun trafficOver(days: Int, today: LocalDate = LocalDate.now()): Traffic {
        val from = today.minusDays(days - 1L).toString()
        return traffic.filterKeys { it >= from }.values.fold(Traffic()) { sum, t -> sum + t }
    }

    /**
     * Consecutive days up to [today] with something sent; 0 if neither today nor yesterday has any.
     */
    fun streak(today: LocalDate = LocalDate.now()): Int {
        // Today only counts once it is over, so a streak may end yesterday.
        var day = if (today.toString() in activeDays) today else today.minusDays(1)
        var days = 0
        while (day.toString() in activeDays) {
            days++
            day = day.minusDays(1)
        }
        return days
    }

    /**
     * Days in the longest streak that reaches into this year, those before New Year included, so it
     * is never shorter than the current one. The look back at a year keeps to the year's own days.
     */
    fun longestStreakThisYear(today: LocalDate = LocalDate.now()): Int =
        // On January 1 the current streak may still end the day before.
        maxOf(streak(today), Streak.allIn(activeDays).filter { it.to.year >= today.year }.maxOfOrNull { it.days } ?: 0)

    companion object {
        /** The stats page shows a week at most. */
        const val KEEP_DAYS = 7

        /** This year and the two before, so a look back stays reachable for a while. */
        const val KEEP_YEARS = 3

        /** Below this, a year has too little to look back on. */
        const val RECAP_MIN_SENT = 10L

        /** The look back is shown off until January 10. */
        const val RECAP_LAST_JANUARY_DAY = 10

        /**
         * Channels in [counts] far above the rest: several times the median of the others and at
         * least [minimum], so a quiet week does not single one out for a few dozen lines.
         */
        fun outliers(counts: List<Pair<String, Long>>, minimum: Long = OUTLIER_MINIMUM): Set<String> {
            if (counts.size < 2) return emptySet()
            return counts.filter { (login, n) ->
                val others = counts.filter { it.first != login }.map { it.second }.sorted()
                val median = others[others.size / 2].coerceAtLeast(1)
                n >= minimum && n >= median * OUTLIER_FACTOR
            }.map { it.first }.toSet()
        }

        private const val OUTLIER_FACTOR = 5
        private const val OUTLIER_MINIMUM = 1_000L
    }
}

/** Bytes received and sent while on screen and while in the background. */
@Serializable
data class Traffic(val open: Long = 0, val background: Long = 0) {
    operator fun plus(other: Traffic) = Traffic(open + other.open, background + other.background)
}

/**
 * Keeps [Stats] up to date while the chat runs. Counting only touches memory; the stats are written
 * on a slow timer that does nothing when nothing was counted.
 */
class StatsRepository(
    private val store: DataStore<Preferences>,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) : ChatStats {
    private val _stats = MutableStateFlow(Stats())
    val stats: StateFlow<Stats> = _stats

    /** What was counted before the stored stats were read, to add to them; null once they are. */
    private var early: List<(Stats) -> Stats>? = emptyList()
    private val earlyLock = Any()

    /**
     * Counted but not yet folded into [stats]. Plain counters instead of a new [Stats] per message,
     * since this runs for every message in every channel; [fold] merges them.
     */
    private val receivedDelta = AtomicLong()

    /** The same for background messages, one counter per channel. */
    private val backgroundDelta = ConcurrentHashMap<String, AtomicLong>()

    /** The day [receivedDelta] and [backgroundDelta] are from. */
    private var deltaDay = today()

    /** When [deltaDay] ends. Compared for every message, which is far cheaper than asking for the date. */
    @Volatile
    private var deltaDayEnds = deltaDay.end()

    private fun localTime(at: Long): LocalDateTime = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDateTime()

    private fun today(): LocalDate = localTime(now()).toLocalDate()

    private fun LocalDate.end(): Long = plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /** Set by [start]; on screen until then. */
    private var inFront: StateFlow<Boolean> = MutableStateFlow(true)

    /**
     * The traffic counter at the last reading (-1 before the first), and whether the app was on
     * screen since. Only [fold] touches them.
     */
    private var lastBytes = -1L
    private var bytesInFront = true

    /**
     * Signalled by every count, so the save loop sleeps while nothing happens instead of waking
     * every 30 seconds.
     */
    private val counted = Channel<Unit>(Channel.CONFLATED)

    /** What is on disk, to skip saves that change nothing. Null until loaded. */
    private var saved: Stats? = null
    private val saving = Mutex()

    /**
     * Starts loading and saving. On screen the stats are saved every 30 seconds; in the background
     * every ten minutes, since a busy channel all night would otherwise rewrite the file
     * constantly. Leaving the screen saves at once.
     */
    fun start(inFront: StateFlow<Boolean>) {
        this.inFront = inFront
        // First traffic reading, the baseline for all later ones.
        fold()
        scope.launch {
            saving.withLock {
                val loaded = load()
                // Unreadable, today's counts are only kept in memory, until a reset starts over.
                synchronized(earlyLock) {
                    _stats.value = early.orEmpty().fold(loaded ?: Stats()) { stats, change -> change(stats) }
                    early = null
                }
                saved = loaded
            }
            // Fold on every change, so traffic is attributed to the side it happened on.
            launch {
                inFront.collect { flush() }
            }
            while (isActive) {
                // Wait for a count, then let more pile up.
                counted.receive()
                waitToSave(inFront, SAVE_INTERVAL_MS, BACKGROUND_SAVE_INTERVAL_MS)
                flush()
            }
        }
    }

    /**
     * Saves what was counted, for moments the process may die: leaving the screen, memory pressure,
     * the service stopping.
     */
    fun saveNow() {
        scope.launch { flush() }
    }

    private suspend fun flush() = saving.withLock {
        // Not loaded yet, or unreadable: saving would overwrite the stored stats.
        val before = saved ?: return@withLock
        fold()
        val current = _stats.value
        if (current != before) {
            save(current)
            saved = current
        }
    }

    private fun count(change: (Stats) -> Stats) {
        synchronized(earlyLock) {
            val waiting = early
            if (waiting != null) early = waiting + change else _stats.update(change)
        }
    }

    /** Counts a sent message, the emotes in it and who it speaks to, and marks its day as active. */
    override fun countSent(channel: String, emotes: Collection<UsedEmote>, people: Collection<TalkedTo>, at: Long) {
        val sentAt = localTime(at)
        val sentOn = sentAt.toLocalDate()
        val day = sentOn.toString()
        count {
            val seeded = it.withYearSeeded(sentOn)
            seeded.copy(
                sent = it.sent + 1,
                sentPerChannel = it.sentPerChannel + (channel to (it.sentPerChannel[channel] ?: 0) + 1),
                activeDays = if (day in it.activeDays) it.activeDays else it.activeDays + day,
                years = keptYears(seeded.years + (sentOn.year to seeded.year(sentOn.year).withSent(channel, sentOn, sentAt.hour, emotes, people)), today()),
            )
        }
        counted.trySend(Unit)
    }

    /** Counts a live message; history loaded on join does not count. */
    override fun countReceived(channel: String) {
        // Before the first message of a new day joins those of the last one.
        if (now() >= deltaDayEnds) fold()
        receivedDelta.incrementAndGet()
        if (!inFront.value) backgroundDelta.computeIfAbsent(channel) { AtomicLong() }.incrementAndGet()
        counted.trySend(Unit)
    }

    /** Counts a mention and who wrote it. Folded at once, unlike received messages: mentions are few. */
    override fun countMention(by: TalkedTo?) {
        val today = today()
        count {
            val seeded = it.withYearSeeded(today)
            val year = seeded.year(today.year).let { y -> y.copy(mentions = y.mentions + 1) }
            seeded.copy(
                mentions = it.mentions + 1,
                years = keptYears(seeded.years + (today.year to (by?.let(year::withMentionedBy) ?: year)), today),
            )
        }
        counted.trySend(Unit)
    }

    /**
     * Folds the pending counts and traffic into [stats]. Synchronized: screens and saving both call
     * it, and the traffic reading must be taken and replaced atomically.
     */
    @Synchronized
    private fun fold() {
        val today = today()
        val countedDay = deltaDay
        deltaDay = today
        deltaDayEnds = today.end()
        val received = receivedDelta.getAndSet(0)
        val background = HashMap<String, Long>()
        backgroundDelta.forEach { (channel, n) -> n.getAndSet(0).takeIf { it > 0 }?.let { background[channel] = it } }
        val moved = readTraffic()
        if (received == 0L && background.isEmpty() && moved == Traffic()) return
        val day = today.toString()
        val oldest = today.minusDays(Stats.KEEP_DAYS - 1L).toString()
        count { s ->
            val counts = if (background.isEmpty()) s.backgroundReceived else {
                val ofDay = s.backgroundReceived[countedDay.toString()].orEmpty().toMutableMap()
                background.forEach { (channel, n) -> ofDay[channel] = (ofDay[channel] ?: 0) + n }
                s.backgroundReceived + (countedDay.toString() to ofDay)
            }
            val traffic = if (moved == Traffic()) s.traffic else s.traffic + (day to (s.traffic[day] ?: Traffic()) + moved)
            val seeded = s.withYearSeeded(countedDay)
            val year = seeded.year(countedDay.year)
            seeded.copy(
                received = s.received + received,
                backgroundReceived = counts.filterKeys { it >= oldest },
                traffic = traffic.filterKeys { it >= oldest },
                years = if (received == 0L) seeded.years else keptYears(
                    seeded.years + (countedDay.year to year.copy(received = year.received + received)),
                    today,
                ),
            )
        }
    }

    /**
     * Everything the app received and sent since the last reading, on the side it was on. The
     * counter only goes down when the phone restarts.
     */
    private fun readTraffic(): Traffic {
        val uid = Process.myUid()
        val rx = TrafficStats.getUidRxBytes(uid)
        val tx = TrafficStats.getUidTxBytes(uid)
        val spentInFront = bytesInFront
        bytesInFront = inFront.value
        // Negative on phones that do not count per app.
        if (rx < 0 || tx < 0) return Traffic()
        val now = rx + tx
        val before = lastBytes
        lastBytes = now
        if (before < 0) return Traffic()
        val moved = if (now >= before) now - before else now
        return if (spentInFront) Traffic(open = moved) else Traffic(background = moved)
    }

    /** Stats for a screen, updated while it is collecting. */
    fun live(intervalMs: Long = LIVE_INTERVAL_MS): Flow<Stats> = flow {
        while (true) {
            fold()
            emit(_stats.value)
            delay(intervalMs)
        }
    }

    /** Discards everything and starts counting from now. */
    suspend fun reset() {
        val fresh = Stats(since = now()).withYearSeeded(today())
        saving.withLock {
            receivedDelta.set(0)
            backgroundDelta.clear()
            deltaDay = today()
            deltaDayEnds = deltaDay.end()
            _stats.value = fresh
            save(fresh)
            saved = fresh
        }
    }

    /**
     * The stored stats, or new ones written right away, so "counting since" is the first start.
     * Null when the stored ones cannot be read; see [decodeStored].
     */
    private suspend fun load(): Stats? {
        val raw = store.data.first()[STATS] ?: return Stats(since = now()).withYearSeeded(today()).also { save(it) }
        val stored = decodeStored(raw, Stats(), "stats") ?: return null
        val today = today()
        val current = stored.withYearSeeded(today).let { it.copy(years = keptYears(it.years, today)) }
        // Stored at once: seeded from the totals, the year must not depend on a later count to be
        // kept, or a quiet December would lose it to January's seeding.
        if (current != stored) save(current)
        return current
    }

    private suspend fun save(stats: Stats) {
        store.edit { it[STATS] = AppJson.encodeToString(stats) }
    }

    private companion object {
        val STATS = stringPreferencesKey("stats")

        fun keptYears(years: Map<Int, YearStats>, today: LocalDate): Map<Int, YearStats> =
            years.filterKeys { it > today.year - Stats.KEEP_YEARS }

        /** How much counting a process death may lose while on screen. */
        const val SAVE_INTERVAL_MS = 30_000L

        /** The same in the background, where every write wakes the disk. */
        const val BACKGROUND_SAVE_INTERVAL_MS = 10 * 60_000L

        /** Refresh rate of a screen showing the stats. */
        const val LIVE_INTERVAL_MS = 250L
    }
}
