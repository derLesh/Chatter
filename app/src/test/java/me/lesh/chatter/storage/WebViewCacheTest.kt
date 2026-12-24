package me.lesh.chatter.storage

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** What the login pages leave on the phone, and what of it may be cleared. */
class WebViewCacheTest {
    @get:Rule val folder = TemporaryFolder()

    private fun files(): Set<String> =
        folder.root.walk().filter { it.isFile }.map { it.relativeTo(folder.root).invariantSeparatorsPath }.toSet()

    private fun write(vararg paths: String) = paths.forEach { path ->
        folder.root.resolve(path).apply { parentFile!!.mkdirs() }.writeText("x")
    }

    private fun cache() = WebViewCache(cacheDir = File(folder.root, "cache"), dataDir = folder.root)

    @Test
    fun onlyTheCacheGoesNotTheSessionOrOtherCaches() {
        val kept = arrayOf(
            "app_webview/Default/Cookies",
            "app_webview/Default/Local Storage/leveldb/1.log",
            "app_webview/Default/Service Worker/Database/1.log",
            "cache/images/1.0",
        )
        write(*kept)
        write(
            "cache/WebView/Default/HTTP Cache/Cache_Data/1_0",
            "cache/WebView/Default/HTTP Cache/Code Cache/js/1_0",
            "cache/org.chromium.android_webview/1_0",
            "app_webview/Default/Cache/1_0",
            "app_webview/Default/Code Cache/js/1_0",
            "app_webview/Default/GPUCache/data_0",
            "app_webview/Default/Service Worker/CacheStorage/1/2",
        )
        cache().clear()
        assertEquals(kept.toSet(), files())
    }

    @Test
    fun aPhoneThatNeverOpenedALoginHasNothingToClear() {
        cache().clear()
        assertEquals(emptySet<String>(), files())
    }
}
