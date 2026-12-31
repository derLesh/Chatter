package me.lesh.chatter.auth

import androidx.compose.runtime.saveable.SaverScope
import me.lesh.chatter.BuildConfig
import me.lesh.chatter.ui.LoginPageSaver
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TwitchLoginPageTest {
    /** The example from RFC 7636, appendix B. */
    @Test
    fun theChallengeIsTheVerifiersHash() {
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", TwitchLoginPage.challengeOf("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
    }

    @Test
    fun theAddressAsksForACode() {
        val page = TwitchLoginPage.create()
        val url = page.url.toHttpUrl()
        assertEquals("id.twitch.tv", url.host)
        assertEquals("code", url.queryParameter("response_type"))
        assertEquals(BuildConfig.TWITCH_CLIENT_ID, url.queryParameter("client_id"))
        assertEquals("http://localhost", url.queryParameter("redirect_uri"))
        assertEquals(TwitchScopes.ALL.joinToString(" "), url.queryParameter("scope"))
        assertEquals(TwitchLoginPage.challengeOf(page.verifier), url.queryParameter("code_challenge"))
        assertEquals("S256", url.queryParameter("code_challenge_method"))
        assertEquals(null, url.queryParameter("force_verify"))
        assertEquals("true", TwitchLoginPage.create(forceVerify = true).url.toHttpUrl().queryParameter("force_verify"))
    }

    /** Twitch takes 43 to 128 letters, digits and -._~ */
    @Test
    fun everyPageHasAVerifierAndStateOfItsOwn() {
        val first = TwitchLoginPage.create()
        val second = TwitchLoginPage.create()
        assertTrue(first.verifier.matches(Regex("[A-Za-z0-9._~-]{43,128}")))
        assertNotEquals(first.verifier, second.verifier)
        assertNotEquals(LoginUrls.stateOf(first.url), LoginUrls.stateOf(second.url))
    }

    @Test
    fun theVerifierIsNotPrintedOrSentAlong() {
        val page = TwitchLoginPage.create()
        assertFalse(page.toString().contains(page.verifier))
        assertFalse(page.url.contains(page.verifier))
    }

    @Test
    fun aPageOutlivesTheScreen() {
        val everything = SaverScope { true }
        for (page in listOf(TwitchLoginPage.create(), TwitchLoginPage.create(signedOut = true, onlyFor = "1"), TwitchLoginPage.create(returning = "2"))) {
            val saved = with(LoginPageSaver) { everything.save(page) }!!
            assertEquals(page, LoginPageSaver.restore(saved))
        }
        assertEquals("from version 0.20", null, LoginPageSaver.restore(listOf("https://id.twitch.tv/oauth2/authorize", true)))
        assertEquals("no page, nothing to keep", null, with(LoginPageSaver) { everything.save(null) })
    }
}
