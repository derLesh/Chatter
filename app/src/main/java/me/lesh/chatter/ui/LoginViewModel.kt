package me.lesh.chatter.ui

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import coil3.ImageLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import me.lesh.chatter.auth.AuthRepository
import me.lesh.chatter.auth.TokenOwner

/** Logging in, on the login screen and for another account from the settings. */
internal class LoginViewModel(
    private val auth: AuthRepository,
    private val images: () -> ImageLoader,
    private val lastingScope: CoroutineScope,
) : ViewModel() {
    /** Whether the last login ended without the user logging out, so the login screen can say why. */
    val sessionExpired = auth.sessionExpired
    val imageLoader: ImageLoader get() = images()

    fun loginUrl(): String = auth.authorizeUrl()

    /** Twitch's login page for another account; it has to ask who logs in. */
    fun addAccountUrl(): String = auth.authorizeUrl(forceVerify = true)

    /**
     * Twitch's login page to log the active account in again, for a login that lacks scopes. The
     * old token is revoked once the new one is in.
     */
    fun reauthorizeUrl(): String = auth.authorizeUrl(forceVerify = true)

    private val _finishedPage = MutableStateFlow<String?>(null)

    /** The address of the last login page that logged somebody in. */
    val finishedPage: StateFlow<String?> = _finishedPage

    suspend fun handleRedirect(url: String, authorizeUrl: String): Result<Unit>? =
        auth.handleRedirect(url, authorizeUrl).also { if (it?.isSuccess == true) _finishedPage.value = authorizeUrl }

    /** See [AuthRepository.addPastedToken]. */
    suspend fun logInWithPastedToken(text: String): Result<Unit>? = auth.addPastedToken(text)

    /** See [AuthRepository.ownerOfPasted]. */
    suspend fun ownerOfPastedToken(text: String): Result<TokenOwner>? = auth.ownerOfPasted(text)

    /** Reads chats without an account; see AuthState.Guest. */
    fun continueAsGuest() {
        lastingScope.launchOnMain { auth.continueAsGuest() }
    }
}

@Composable
internal fun loginViewModel(): LoginViewModel = screenViewModel { c -> LoginViewModel(c.auth, { c.imageLoader }, c.scope) }
