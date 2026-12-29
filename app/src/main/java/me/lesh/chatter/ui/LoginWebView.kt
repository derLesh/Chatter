package me.lesh.chatter.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import me.lesh.chatter.auth.LoginUrls
import me.lesh.chatter.auth.TwitchLoginPage
import me.lesh.chatter.auth.WebSession

/**
 * Twitch's login page. Passes the redirect [isRedirect] recognizes, by default
 * `http://localhost?code=...`, to [onRedirect] and lets the page navigate only within
 * Twitch (see [LoginUrls]).
 *
 * [signedOut] clears Twitch's WebView session first, for adding another account; otherwise Twitch
 * offers the last logged-in account again.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginWebView(
    url: String,
    modifier: Modifier,
    signedOut: Boolean = false,
    isRedirect: (String) -> Boolean = LoginUrls::isRedirect,
    onRedirect: (String) -> Unit,
) {
    // The code for the login often comes from another app.
    KeepAppWhileOpen()
    var loading by remember { mutableStateOf(true) }
    // Once only: when the phone turns, the page is loaded again, and the session is by then the one
    // the user is logging in with.
    var clearSession by rememberSaveable { mutableStateOf(signedOut) }
    Box(modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    settings.javaScriptEnabled = true
                    settings.setSupportZoom(true)
                    // Set explicitly instead of relying on platform defaults.
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    clearCache(true)
                    clearFormData()
                    webViewClient = object : WebViewClient() {
                        // Twitch's page can navigate to the redirect twice; only the first one counts.
                        private var answered = false

                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            val target = request.url.toString()
                            if (isRedirect(target)) {
                                // A frame inside the page has no say in the login.
                                if (request.isForMainFrame && !answered) {
                                    answered = true
                                    onRedirect(target)
                                }
                                return true
                            }
                            // Frames inside the page (e.g. the captcha) belong to it.
                            if (!request.isForMainFrame || LoginUrls.staysInLogin(target)) return false
                            // Anything else opens in the browser: the WebView has no address bar
                            // showing which site the user is typing into.
                            val scheme = request.url.scheme?.lowercase()
                            if (scheme == "https" || scheme == "http") {
                                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
                            }
                            return true
                        }

                        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                            loading = true
                        }

                        override fun onPageFinished(view: WebView, url: String?) {
                            loading = false
                        }
                    }
                    if (clearSession) {
                        clearSession = false
                        WebSession.clearNow { loadUrl(url) }
                    } else {
                        loadUrl(url)
                    }
                }
            },
            // Otherwise the page runs on in the background until the garbage collector finds it.
            onRelease = { webView ->
                webView.stopLoading()
                // Several megabytes of scripts from the login page and its captcha, of no use until
                // the next login. The cookies stay; WebSession clears those.
                webView.clearHistory()
                webView.clearCache(true)
                webView.destroy()
            },
        )
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

/**
 * Twitch's page for [page], and only a progress bar once Twitch has answered it: loaded again, as
 * when the phone turns meanwhile, it would log in a second time.
 */
@Composable
internal fun TwitchLogin(page: TwitchLoginPage, answer: LoginAnswer?, onRedirect: (String) -> Unit) {
    val modifier = Modifier.fillMaxSize().safeDrawingPadding()
    if (answer?.page == page) Box(modifier) { LinearProgressIndicator(Modifier.fillMaxWidth()) }
    else LoginWebView(page.url, modifier, signedOut = page.signedOut, onRedirect = onRedirect)
}
