package me.lesh.chatter.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TwitchScopesTest {
    /** Moderators can moderate right after logging in. */
    @Test
    fun theLoginAsksForModerationToo() {
        assertTrue(TwitchScopes.ALL.containsAll(listOf("chat:read", "chat:edit", "moderator:manage:banned_users")))
    }

    /** A stolen token must not reach past the chat. */
    @Test
    fun theLoginAsksForNothingBeyondTheChat() {
        listOf("channel:read:stream_key", "user:read:email", "user:edit", "channel:manage:videos", "channel:manage:extensions")
            .forEach { assertFalse(it, it in TwitchScopes.ALL) }
        assertEquals(TwitchScopes.ALL.size, TwitchScopes.ALL.toSet().size)
    }

    @Test
    fun anOlderLoginIsMissingWhatItWasNotGiven() {
        val granted = TwitchScopes.ALL.toSet() - "channel:manage:raids"
        assertEquals(setOf("channel:manage:raids"), TwitchScopes.missing(granted))
        assertEquals(emptySet<String>(), TwitchScopes.missing(TwitchScopes.ALL.toSet()))
    }

    /** Or dropping a scope from the list would send everybody to log in again. */
    @Test
    fun aLoginWithMoreThanChatterAsksForIsMissingNothing() {
        val granted = TwitchScopes.ALL.toSet() + setOf("channel:manage:polls", "bits:read")
        assertEquals(emptySet<String>(), TwitchScopes.missing(granted))
    }

    /** Accounts from before scopes were stored may try; Twitch decides. */
    @Test
    fun anAccountWithUnknownScopesIsLetTry() {
        assertTrue(TwitchScopes.allows(null, "channel:manage:raids"))
        assertEquals(emptySet<String>(), TwitchScopes.missing(null))
    }
}
