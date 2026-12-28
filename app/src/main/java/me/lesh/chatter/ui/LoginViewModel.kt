package me.lesh.chatter.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.listSaver
import androidx.lifecycle.ViewModel
import coil3.ImageLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import me.lesh.chatter.auth.AuthRepository
import me.lesh.chatter.auth.TokenOwner
import me.lesh.chatter.auth.TwitchLoginPage

/** Logging in, on the login screen and for another account from the settings. */
internal class LoginViewModel(
    private val auth: AuthRepository,
    private val images: () -> ImageLoader,
    private val lastingScope: CoroutineScope,
) : ViewModel() {
    /** Whether the last login ended without the user logging out, so the login screen can say why. */
    val sessionExpired = auth.sessionExpired
    val imageLoader: ImageLoader get() = images()

    fun loginPage(): TwitchLoginPage = auth.loginPage()

    /** See [AuthRepository.addAccountPage]. */
    fun addAccountPage(): TwitchLoginPage = auth.addAccountPage()

    /** See [AuthRepository.reauthorizePage]. */
    fun reauthorizePage(): TwitchLoginPage = auth.reauthorizePage()

    /** See [AuthRepository.logInAgainPage]. */
    fun logInAgainPage(userId: String): TwitchLoginPage = auth.logInAgainPage(userId)

    private val _finishedPage = MutableStateFlow<TwitchLoginPage?>(null)

    /** The last login page that logged somebody in. */
    val finishedPage: StateFlow<TwitchLoginPage?> = _finishedPage

    suspend fun handleRedirect(url: String, page: TwitchLoginPage): Result<Unit>? =
        auth.handleRedirect(url, page).also { if (it?.isSuccess == true) _finishedPage.value = page }

    /** See [AuthRepository.addPastedToken]. */
    suspend fun logInWithPastedToken(text: String): Result<Unit>? = auth.addPastedToken(text)

    /** See [AuthRepository.ownerOfPasted]. */
    suspend fun ownerOfPastedToken(text: String): Result<TokenOwner>? = auth.ownerOfPasted(text)

    /** Reads chats without an account; see AuthState.Guest. */
    fun continueAsGuest() {
        lastingScope.launchOnMain { auth.continueAsGuest() }
    }
}

/** Keeps a login page while the phone turns or Android ends the app; see [TwitchLoginPage]. */
internal val LoginPageSaver = listSaver<TwitchLoginPage?, Any?>(
    save = { page -> page?.let { listOf(it.url, it.verifier, it.signedOut, it.onlyFor) }.orEmpty() },
    restore = { (url, verifier, signedOut, onlyFor) ->
        TwitchLoginPage(url as String, verifier as String, signedOut as Boolean, onlyFor as String?)
    },
)

@Composable
internal fun loginViewModel(): LoginViewModel = screenViewModel { c -> LoginViewModel(c.auth, { c.imageLoader }, c.scope) }
