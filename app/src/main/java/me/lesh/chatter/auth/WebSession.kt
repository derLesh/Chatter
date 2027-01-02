package me.lesh.chatter.auth

import android.webkit.CookieManager
import android.webkit.WebStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.lesh.chatter.debug.AppLog

/**
 * Cookies and storage Twitch's login page leaves in the WebView. They are a Twitch session of their
 * own and let anyone open the login page straight into the account.
 */
object WebSession {
    /** Clears the session. The WebView requires the main thread. */
    suspend fun clear() = withContext(Dispatchers.Main) { clearNow() }

    /**
     * [clear] for callers already on the main thread. The cookies go a moment later: a page that must
     * not see them is loaded in [then].
     */
    fun clearNow(then: () -> Unit = {}) {
        // Throws while the WebView is being updated by the Play Store.
        runCatching {
            WebStorage.getInstance().deleteAllData()
            CookieManager.getInstance().apply {
                removeAllCookies {
                    flush()
                    then()
                }
            }
        }.onFailure {
            AppLog.w("WebSession", "Could not clear the login session: ${it.message}")
            then()
        }
    }
}
