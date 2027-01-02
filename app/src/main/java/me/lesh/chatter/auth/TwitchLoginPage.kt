package me.lesh.chatter.auth

import me.lesh.chatter.BuildConfig
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

/**
 * Twitch's login page for the authorization code flow with PKCE, which gives a login that can be
 * renewed: [url] carries a hash of [verifier], and Twitch exchanges the code it answers with only for
 * whoever knows the verifier itself. That takes the place of a secret, which an app cannot keep.
 *
 * The screens save all of it, since the page is loaded again when the phone turns, or when Android
 * ended the app while the user fetched Twitch's code from their mail.
 */
data class TwitchLoginPage(
    val url: String,
    val verifier: String,
    /** Opens without the session Twitch's page left behind, which would offer the last account again. */
    val signedOut: Boolean = false,
    /** The user id of the account logged in again here; a login as anyone else is refused. */
    val onlyFor: String? = null,
    /** The user id of the account that was in use until its login ended. Logged in here, it is again. */
    val returning: String? = null,
) {
    /** Leaves out the verifier; see [Account.toString]. */
    override fun toString(): String = "TwitchLoginPage(signedOut=$signedOut, onlyFor=$onlyFor, returning=$returning)"

    companion object {
        /** [forceVerify] makes Twitch ask who is logging in even if its session already knows. */
        fun create(
            forceVerify: Boolean = false,
            signedOut: Boolean = false,
            onlyFor: String? = null,
            returning: String? = null,
        ): TwitchLoginPage {
            val verifier = base64Url(ByteArray(VERIFIER_BYTES).also(SecureRandom()::nextBytes))
            val url = "https://id.twitch.tv/oauth2/authorize".toHttpUrl().newBuilder()
                .addQueryParameter("response_type", "code")
                .addQueryParameter("client_id", BuildConfig.TWITCH_CLIENT_ID)
                .addQueryParameter("redirect_uri", AuthRepository.REDIRECT_URI)
                .addQueryParameter("scope", TwitchScopes.ALL.joinToString(" "))
                .addQueryParameter("state", UUID.randomUUID().toString())
                .addQueryParameter("code_challenge", challengeOf(verifier))
                .addQueryParameter("code_challenge_method", "S256")
                .apply { if (forceVerify) addQueryParameter("force_verify", "true") }
                .build().toString()
            return TwitchLoginPage(url, verifier, signedOut, onlyFor, returning)
        }

        fun challengeOf(verifier: String): String =
            base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

        private fun base64Url(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

        /** 43 characters, the shortest verifier Twitch takes. */
        private const val VERIFIER_BYTES = 32
    }
}

/** The login page for one account was answered with another one, which stays logged out. */
class WrongAccountException(val loggedInAs: String, val wanted: String) :
    IllegalStateException("Logged in to another account than the one asked for")
