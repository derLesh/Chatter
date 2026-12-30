package me.lesh.chatter.net

import kotlinx.serialization.Serializable
import java.io.IOException

@Serializable
data class HelixPage<T>(
    val data: List<T> = emptyList(),
    val pagination: Pagination? = null,
    /** Only some lists have it. Counts everyone, past the pages not fetched. */
    val total: Int = 0,
)

@Serializable
data class Pagination(val cursor: String? = null)

/** Twitch sent cursor after cursor, but nothing new. Entries can be missing: a stuck cursor has hidden thousands. */
class EndlessListException : IOException("Twitch does not end this list")

/** What Twitch sent of a list it hands out in pages. [cutShort] is why that may not be all of it. */
class HelixPages<T>(val entries: List<T>, val total: Int, val cutShort: IOException?) {
    val isEndless: Boolean get() = cutShort is EndlessListException

    /** For a list whose missing entries would be taken for removed ones. */
    fun whole(): List<T> = if (cutShort != null) throw cutShort else entries

    /** Like [whole], but with what there is of a list that would be endless the next time too. */
    fun wholeOrEndless(): List<T> = if (isEndless) entries else whole()
}

/**
 * Asks [page] for one page after another until Twitch sends no cursor or [limit] entries are there.
 * Entries with the same [key] count once: they can move to a later page meanwhile, and some lists
 * start over at their end. Throws only if the first page fails.
 */
internal suspend fun <T> collectPages(
    limit: Int = Int.MAX_VALUE,
    key: (T) -> Any? = { it },
    page: suspend (cursor: String?, number: Int) -> HelixPage<T>,
): HelixPages<T> {
    val entries = LinkedHashMap<Any?, T>()
    val cursors = HashSet<String>()
    var cursor: String? = null
    var total = 0
    var withoutNew = 0
    var number = 1
    do {
        val answer = try {
            page(cursor, number)
        } catch (e: IOException) {
            if (number == 1) throw e
            return HelixPages(entries.values.toList(), total, e)
        }
        number++
        total = answer.total
        val before = entries.size
        answer.data.forEach { entries.putIfAbsent(key(it), it) }
        withoutNew = if (entries.size > before) 0 else withoutNew + 1
        cursor = answer.pagination?.cursor?.ifEmpty { null }
        val stuck = cursor != null && !cursors.add(cursor)
        if (cursor != null && (stuck || withoutNew >= MAX_PAGES_WITHOUT_NEW)) {
            return HelixPages(entries.values.toList(), total, EndlessListException())
        }
    } while (cursor != null && entries.size < limit)
    return HelixPages(entries.values.toList(), total, cutShort = null)
}

/** Twitch filters after cutting the list into pages, so a few empty ones can come before the next entry. */
private const val MAX_PAGES_WITHOUT_NEW = 20
