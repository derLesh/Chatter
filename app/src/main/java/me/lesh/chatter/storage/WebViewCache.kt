package me.lesh.chatter.storage

import java.io.File

/**
 * What the WebView of the login pages downloaded, by folder. A login empties it when its page
 * closes; this takes what an app ended mid-login, or an older version, left behind. The cookies
 * and storage of the pages are not part of it, see [me.lesh.chatter.auth.WebSession].
 */
internal class WebViewCache(private val cacheDir: File, private val dataDir: File) {
    /** Missing folders are fine, and one that cannot be deleted does not stop the others. */
    fun clear() {
        IN_CACHE.forEach { cacheDir.resolve(it).deleteRecursively() }
        IN_PROFILE.forEach { dataDir.resolve(PROFILE).resolve(it).deleteRecursively() }
    }

    private companion object {
        /** The WebView keeps its HTTP and code cache in the first; the second is from older ones. */
        val IN_CACHE = listOf("WebView", "org.chromium.android_webview")

        /** Next to the cookies and local storage, so only these folders by name. */
        const val PROFILE = "app_webview/Default"
        val IN_PROFILE = listOf("Cache", "Code Cache", "GPUCache", "Service Worker/CacheStorage")
    }
}
