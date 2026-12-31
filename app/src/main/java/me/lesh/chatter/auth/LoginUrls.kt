package me.lesh.chatter.auth

import java.net.URI
import java.net.URLDecoder

/**
 * Which URLs belong to the login. Plain java.net.URI, so the rules are testable without Android.
 */
object LoginUrls {
    /**
     * Whether [url] is Twitch's redirect, `http://localhost?code=…`. Scheme, host and port
     * must match exactly; a prefix check would let `http://localhost.example.com` or
     * `http://localhost:8080@example.com` through.
     */
    fun isRedirect(url: String): Boolean {
        val uri = parse(url) ?: return false
        return uri.scheme.equals("http", ignoreCase = true) &&
            uri.host.equals("localhost", ignoreCase = true) &&
            uri.port == -1 &&
            uri.rawUserInfo == null &&
            (uri.rawPath.isNullOrEmpty() || uri.rawPath == "/")
    }

    /** The parameters of Twitch's answer. The code flow answers in the query only; a fragment is ignored. */
    fun answer(url: String): Map<String, String> = parameters(parse(url)?.rawQuery)

    /**
     * The parameters of an answer that brings the token itself, as the website's login gets it. The
     * implicit flow answers in the fragment only; a query is ignored.
     */
    fun tokenAnswer(url: String): Map<String, String> = parameters(parse(url)?.rawFragment)

    /** The `state` parameter of an authorize address, which Twitch's answer has to repeat. */
    fun stateOf(authorizeUrl: String): String? =
        parameters(parse(authorizeUrl)?.rawQuery)["state"]?.takeIf { it.isNotEmpty() }

    /**
     * Whether the login WebView may load [url]: https on Twitch hosts only. Everything else opens
     * in the browser, which shows the address.
     */
    fun staysInLogin(url: String): Boolean {
        val uri = parse(url) ?: return false
        val host = uri.host?.lowercase() ?: return false
        return uri.scheme.equals("https", ignoreCase = true) &&
            uri.rawUserInfo == null &&
            (host == TWITCH || host.endsWith(".$TWITCH"))
    }

    private const val TWITCH = "twitch.tv"

    private fun parse(url: String): URI? = runCatching { URI(url) }.getOrNull()

    /** The parameters of a query or fragment, decoded. */
    internal fun parameters(encoded: String?): Map<String, String> =
        encoded.orEmpty().split('&').filter { it.isNotEmpty() }.associate { part ->
            decode(part.substringBefore('=')) to decode(part.substringAfter('=', ""))
        }

    private fun decode(text: String): String = runCatching { URLDecoder.decode(text, "UTF-8") }.getOrDefault(text)
}
