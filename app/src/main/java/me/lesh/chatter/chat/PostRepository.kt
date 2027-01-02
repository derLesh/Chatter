package me.lesh.chatter.chat

import android.os.SystemClock
import android.util.LruCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import me.lesh.chatter.net.HttpException
import java.io.IOException

/**
 * Posts for their cards, each fetched once while the app runs, from the [PostSource] of its site.
 * Asked only when a card comes on screen, so a channel running in the background never fetches any.
 */
class PostRepository(
    sources: List<PostSource>,
    private val scope: CoroutineScope,
    /** Milliseconds; not the phone's own clock, which can be set back. */
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    private val sources = sources.associateBy { it.site }

    /**
     * A missing post is remembered too; [Known] holds the null that [LruCache] cannot. [until]: by
     * [clock], after which it is asked again. [mayComeYet]: the site may not have made it yet.
     */
    private inner class Known(
        val post: Post?,
        val until: Long,
        val mayComeYet: Boolean = false,
        val siteFailed: Boolean = false,
    ) {
        val fresh get() = clock() < until
    }

    private val known = LruCache<PostLink, Known>(CACHE_SIZE)
    private val loading = HashMap<PostLink, Deferred<Post?>>()

    /** The post [link] points to if it was already fetched, without waiting, even if it is due to be asked again. */
    fun known(link: PostLink): Post? = known.get(cacheKey(link))?.post

    /** Whether [post] had no answer only because the site could not be reached or was busy. */
    fun mayComeLater(link: PostLink): Boolean {
        val known = known.get(cacheKey(link)) ?: return link.site in sources
        // One the site had not made yet is due again: the second try did not reach it.
        return known.post == null && (known.siteFailed || (known.mayComeYet && !known.fresh))
    }

    /** The post [link] points to, or null if it is deleted, private, or could not be read right now. */
    suspend fun post(link: PostLink): Post? {
        val key = cacheKey(link)
        known.get(key)?.takeIf { it.fresh }?.let { return it.post }
        val source = sources[link.site] ?: return null
        // The same post is often on screen twice, in the chat and in a user card.
        val load = synchronized(loading) { loading.getOrPut(key) { scope.async { fetch(source, key) } } }
        return load.await()
    }

    /** Like [post], but waits for one the site may still be making and asks for it once more. */
    suspend fun postOnceMade(link: PostLink): Post? {
        post(link)?.let { return it }
        val missing = known.get(cacheKey(link))?.takeIf { it.mayComeYet } ?: return null
        while (missing.fresh) delay(missing.until - clock())
        return post(link)
    }

    /** Two links to one post share an entry, whatever else their URLs say. */
    private fun cacheKey(link: PostLink) = link.copy(url = "")

    private suspend fun fetch(source: PostSource, key: PostLink): Post? = try {
        source.fetch(key.key).also { if (it == null) rememberMissing(source, key) else remember(source, key, it) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: HttpException) {
        // A site that is down or busy says nothing about the post: asked again soon. Any other
        // error means the post is gone or private.
        val passing = e.code == 429 || e.code in 500..599
        null.also { remember(source, key, null, freshFor = if (passing) RETRY_AFTER_MS else source.freshFor(key.key), siteFailed = passing) }
    } catch (e: IOException) {
        // Offline for a moment; not remembered, so the card asks again.
        null
    } catch (e: IllegalArgumentException) {
        // Not the JSON expected, like the HTML page FxTwitter answers a deleted post with.
        null.also { remember(source, key, null) }
    } finally {
        synchronized(loading) { loading.remove(key) }
    }

    /** Only the first time can it be too early; one still missing after the wait is gone. */
    private fun rememberMissing(source: PostSource, key: PostLink) {
        val wait = source.readyAfter(key.key)
        if (wait == 0L || known.get(key)?.mayComeYet == true) remember(source, key, null)
        else known.put(key, Known(null, clock() + wait, mayComeYet = true))
    }

    private fun remember(
        source: PostSource,
        key: PostLink,
        post: Post?,
        freshFor: Long = source.freshFor(key.key),
        siteFailed: Boolean = false,
    ) {
        val until = if (freshFor == Long.MAX_VALUE) Long.MAX_VALUE else clock() + freshFor
        known.put(key, Known(post, until, siteFailed = siteFailed))
    }

    private companion object {
        const val CACHE_SIZE = 200

        /** How long a site's failure holds before the post is asked for again. */
        const val RETRY_AFTER_MS = 60_000L
    }
}
