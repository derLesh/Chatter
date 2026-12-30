package me.lesh.chatter.util

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/**
 * What was loaded lately, by key, up to [maxBytes]; what was not used for the longest goes first.
 * Everyone waiting for the same key shares one load. Only on the thread of [scope].
 */
internal class SharedLoads<T : Any>(
    private val maxBytes: Int,
    private val bytesOf: (T) -> Int,
    /**
     * Not the caller's: a row scrolled away meanwhile would end the load for the others too. It must
     * not run a coroutine on the spot: a load done at once would leave [loading] before it is entered.
     */
    private val scope: CoroutineScope,
) {
    /** The one used last comes last. */
    private val kept = LinkedHashMap<String, T>(16, 0.75f, true)
    private val loading = HashMap<String, Deferred<T?>>()
    private var keptBytes = 0

    fun cached(key: String): T? = kept[key]

    /** Null, and tried again the next time, if [fetch] has nothing. What it throws reaches everyone waiting. */
    suspend fun get(key: String, fetch: suspend () -> T?): T? {
        cached(key)?.let { return it }
        val load = loading.getOrPut(key) {
            scope.async {
                try {
                    fetch()?.also { keep(key, it) }
                } finally {
                    loading.remove(key)
                }
            }
        }
        return load.await()
    }

    fun clear() {
        kept.clear()
        keptBytes = 0
    }

    private fun keep(key: String, value: T) {
        kept.put(key, value)?.let { keptBytes -= bytesOf(it) }
        keptBytes += bytesOf(value)
        val oldestFirst = kept.values.iterator()
        while (keptBytes > maxBytes && oldestFirst.hasNext()) {
            keptBytes -= bytesOf(oldestFirst.next())
            oldestFirst.remove()
        }
    }
}
