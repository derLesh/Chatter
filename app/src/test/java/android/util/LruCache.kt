package android.util

/** Android's own only returns null in JVM tests, so nothing would ever be found in it. */
open class LruCache<K : Any, V : Any>(private val maxSize: Int) {
    private val map = LinkedHashMap<K, V>(16, 0.75f, true)

    @Synchronized
    fun get(key: K): V? = map[key]

    @Synchronized
    fun put(key: K, value: V): V? = map.put(key, value).also { if (map.size > maxSize) map.remove(map.keys.first()) }
}
