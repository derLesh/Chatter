package me.lesh.chatter.auth

import java.net.URI

/**
 * Where Twitch sends the answer of 7TV's login: 7TV's website, which the login WebView never
 * loads. The app finishes the login itself; see [me.lesh.chatter.net.SevenTvApi.finishLogin].
 */
object SevenTvLogin {
    /** Whether [url] is `https://7tv.app/login/callback?…`, exactly that host and path. */
    fun isCallback(url: String): Boolean = isAt(url, HOST, PATH)

    /**
     * Whether [url] is Twitch's authorization page, where 7TV's login sends the WebView first. That
     * first load never passes the WebView's check of where a page may go, so it is checked here.
     */
    fun isTwitchAuthorize(url: String): Boolean = isAt(url, TWITCH_ID_HOST, AUTHORIZE_PATH)

    private fun isAt(url: String, host: String, path: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        return uri.scheme.equals("https", ignoreCase = true) &&
            uri.host.equals(host, ignoreCase = true) &&
            uri.port == -1 &&
            uri.rawUserInfo == null &&
            uri.rawPath == path
    }

    /** The code in the callback [url], or null where Twitch reports an error, like a declined login. */
    fun code(url: String): String? {
        if (!isCallback(url)) return null
        val params = LoginUrls.parameters(URI(url).rawQuery)
        return params["code"]?.takeIf { it.isNotEmpty() && "error" !in params }
    }

    private const val HOST = "7tv.app"
    private const val PATH = "/login/callback"
    private const val TWITCH_ID_HOST = "id.twitch.tv"
    private const val AUTHORIZE_PATH = "/oauth2/authorize"
}
