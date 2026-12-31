package me.lesh.chatter.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.listSaver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.ImageLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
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

    fun addAccountPage(returning: String? = null): TwitchLoginPage = opening(auth.addAccountPage(returning))

    fun reauthorizePage(): TwitchLoginPage = opening(auth.reauthorizePage())

    fun logInAgainPage(userId: String): TwitchLoginPage = opening(auth.logInAgainPage(userId))

    private fun opening(page: TwitchLoginPage) = page.also {
        if (it.signedOut) lastingScope.launch { auth.saveWebSessionOwner() }
    }

    private val _answer = MutableStateFlow<LoginAnswer?>(null)

    /** Twitch's answer to the last login page, until [answerSeen]. Here, as the screen goes when the phone turns. */
    val answer: StateFlow<LoginAnswer?> = _answer

    /** Logs in with the redirect of [page]. Once per page: its code works only once. */
    fun handleRedirect(url: String, page: TwitchLoginPage) {
        if (_answer.value?.page == page) return
        _answer.value = LoginAnswer(page, result = null)
        viewModelScope.launch { _answer.value = auth.handleRedirect(url, page)?.let { LoginAnswer(page, it) } }
    }

    /** The screen closed the answered page and said what went wrong. */
    fun answerSeen(seen: LoginAnswer) {
        _answer.compareAndSet(seen, null)
    }

    /** See [AuthRepository.addPastedToken]. */
    suspend fun logInWithPastedToken(text: String): Result<Unit>? = auth.addPastedToken(text)

    /** See [AuthRepository.ownerOfPasted]. */
    suspend fun ownerOfPastedToken(text: String): Result<TokenOwner>? = auth.ownerOfPasted(text)

    /** Reads chats without an account; see AuthState.Guest. */
    fun continueAsGuest() {
        lastingScope.launchOnMain { auth.continueAsGuest() }
    }
}

/** What became of the login page [page]; [result] is null while Twitch is still asked about it. */
internal class LoginAnswer(val page: TwitchLoginPage, val result: Result<Unit>?)

/** Keeps a login page while the phone turns or Android ends the app; see [TwitchLoginPage]. */
internal val LoginPageSaver = listSaver<TwitchLoginPage?, Any?>(
    save = { page -> page?.let { listOf(it.url, it.verifier, it.signedOut, it.onlyFor, it.returning) }.orEmpty() },
    restore = { saved ->
        // An older version of the app kept less and may have saved it right before the update.
        if (saved.size != 5) null
        else TwitchLoginPage(saved[0] as String, saved[1] as String, saved[2] as Boolean, saved[3] as String?, saved[4] as String?)
    },
)

@Composable
internal fun loginViewModel(): LoginViewModel = screenViewModel { c -> LoginViewModel(c.auth, { c.imageLoader }, c.scope) }
