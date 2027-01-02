package me.lesh.chatter.ui.inbox

import me.lesh.chatter.chat.ChatterRegistry
import me.lesh.chatter.chat.InboxWhisper
import me.lesh.chatter.chat.KnownChatter
import me.lesh.chatter.chat.conversationsOf
import me.lesh.chatter.net.HelixUser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A new whisper's name completes from the people whispered with first, then the open channels. */
class NewWhisperSheetTest {
    private val conversations = conversationsOf(
        listOf(InboxWhisper("1", "mila", userId = "id-mila", displayName = "Mila", text = "hi", timestamp = 0)),
    )
    private val chatters = listOf(
        KnownChatter("emil", "Emil", null),
        KnownChatter("mila", "Mila", 7),
        KnownChatter("milan", "Milan", null),
    )
    private val known = knownCandidates(conversations, chatters, nicknames = emptyMap())

    @Test
    fun putsThePeopleWhisperedWithFirstAndEachOnce() {
        assertEquals(listOf("mila", "emil", "milan"), known.map { it.login })
        assertEquals("id-mila", known.first().userId)
    }

    @Test
    fun ranksNamesStartingWithTheTypedTextFirst() {
        assertEquals(listOf("mila", "milan", "emil"), rankCandidates(known, "mil", emptyMap(), found = null).map { it.login })
    }

    @Test
    fun findsANickname() {
        assertEquals(listOf("emil"), rankCandidates(known, "Kumpel", mapOf("emil" to "Kumpel"), found = null).map { it.login })
    }

    @Test
    fun leadsWithTheAccountTwitchFound() {
        val found = HelixUser(id = "id-anna", login = "anna", displayName = "Anna", profileImageUrl = "https://example.com/a.png")
        val ranked = rankCandidates(known, "anna", emptyMap(), found)
        assertEquals(listOf("anna"), ranked.map { it.login })
        assertEquals("id-anna", ranked.single().userId)
        assertEquals("https://example.com/a.png", ranked.single().pictureUrl)
    }

    @Test
    fun aFoundAccountReplacesTheSamePersonFromTheChat() {
        val found = HelixUser(id = "id-milan", login = "milan", displayName = "Milan")
        val ranked = rankCandidates(known, "milan", emptyMap(), found)
        assertEquals(listOf("milan"), ranked.map { it.login })
        assertEquals("id-milan", ranked.single().userId)
    }

    @Test
    fun aTypedNicknameMeansItsOwnerAndNotTheStrangerCalledThat() {
        val stranger = HelixUser(id = "id-anna", login = "anna", displayName = "Anna")
        fun loginFor(typed: String, nicknames: Map<String, String>, known: List<WhisperCandidate> = this.known): String? =
            candidateNamed(typed, known, rankCandidates(known, typed, nicknames, stranger), nicknames)?.login

        assertEquals("emil", loginFor("anna", mapOf("emil" to "Anna")))
        assertEquals("not seen anywhere yet", "gone", loginFor("anna", mapOf("gone" to "@Anna")))
        assertEquals("emil", loginFor("Anna Maria", mapOf("emil" to "Anna Maria")))
        assertEquals("which of the two?", null, loginFor("anna", mapOf("emil" to "Anna", "gone" to "Anna")))
        assertEquals("anna", loginFor("anna", emptyMap()))
        assertEquals("anna", loginFor("anna", mapOf("anna" to "Anna")))
        val seen = known + WhisperCandidate("anna", null, "Anna", null)
        assertEquals("anna", loginFor("anna", mapOf("emil" to "Anna"), seen))
    }

    @Test
    fun knowsWhatCouldBeAUsername() {
        assertTrue(isLogin("flo_plays"))
        assertFalse(isLogin("flo plays"))
        assertFalse(isLogin("ミラ"))
        assertFalse(isLogin(""))
    }

    @Test
    fun theRegistryNamesItsPeopleWithTheirLogins() {
        val registry = ChatterRegistry()
        registry.remember("chan", "Mila", "Mila", 7)
        registry.remember("chan", "emil", "Emil", null)
        registry.setPresent("chan", mapOf("emil" to "Emil", "anna" to "Anna"))
        assertEquals(
            listOf(KnownChatter("emil", "Emil", null), KnownChatter("mila", "Mila", 7), KnownChatter("anna", "Anna", null)),
            registry.people("chan"),
        )
    }
}
