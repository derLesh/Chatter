package me.lesh.chatter.eventsub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EventSubPlanTest {
    @Test
    fun whispersAreHeardFirstWithEitherScope() {
        for (scope in listOf("user:read:whispers", "user:manage:whispers")) {
            val subs = EventSubPlan.subscriptions("me", scopes = setOf(scope, "moderator:manage:automod"), moderated = listOf("10"))
            assertEquals(EventSubSubscription(EventSubPlan.WHISPER_TYPE, "1", mapOf("user_id" to "me")), subs.first())
        }
        val without = EventSubPlan.subscriptions("me", scopes = setOf("whispers:read"), moderated = emptyList())
        assertTrue(without.isEmpty())
    }

    @Test
    fun aModHearsOfAutoModInEachChannelInOrder() {
        val subs = EventSubPlan.subscriptions("me", scopes = null, moderated = listOf("10", "20"))
        assertEquals(
            listOf("10", "10", "20", "20"),
            subs.filter { it.type.startsWith("automod.") }.map { it.condition["broadcaster_user_id"] },
        )
        assertTrue(subs.filter { "broadcaster_user_id" in it.condition }.all { it.condition["moderator_user_id"] == "me" })
    }

    @Test
    fun aLoginWithoutTheScopeAsksForNoAutoMod() {
        val subs = EventSubPlan.subscriptions("me", scopes = setOf("chat:read"), moderated = listOf("10"))
        assertTrue(subs.none { it.type.startsWith("automod.") })
    }

    @Test
    fun theModLogNeedsEveryScopeItReads() {
        val all = EventSubPlan.subscriptions("me", scopes = null, moderated = listOf("10"))
        assertTrue(all.any { it.type == "channel.moderate" })
        val partly = EventSubPlan.subscriptions(
            "me",
            scopes = setOf("moderator:manage:banned_users", "moderator:manage:automod"),
            moderated = listOf("10"),
        )
        assertTrue(partly.none { it.type == "channel.moderate" })
    }

    @Test
    fun ownHoldsAreHeardInChannelsLookedAtButNotWhereTheUserModerates() {
        val subs = EventSubPlan.subscriptions("me", scopes = null, moderated = listOf("10"), visited = listOf("10", "20", "30"))
        val holdChannels = subs.filter { it.type == "channel.chat.user_message_hold" }.map { it.condition["broadcaster_user_id"] }
        assertEquals(listOf("20", "30"), holdChannels)
        assertTrue(subs.filter { it.type.startsWith("channel.chat.") }.all { it.condition["user_id"] == "me" })
    }

    @Test
    fun onlyTheLatestChannelsLookedAtCount() {
        val visited = (1..30).map { it.toString() }
        val subs = EventSubPlan.subscriptions("me", scopes = null, moderated = emptyList(), visited = visited)
            .filter { it.type == "channel.chat.user_message_hold" }
        assertEquals(EventSubPlan.MAX_VISITED, subs.size)
        assertEquals("1", subs.first().condition["broadcaster_user_id"])
    }

    @Test
    fun titlesAreHeardForAFewOfTheLatestChannelsOnly() {
        val visited = (1..30).map { it.toString() }
        val updates = EventSubPlan.subscriptions("me", scopes = setOf("chat:read"), moderated = emptyList(), visited = visited)
        assertEquals((1..EventSubPlan.MAX_WITHOUT_SCOPE).map { it.toString() }, updates.map { it.condition["broadcaster_user_id"] })
        assertTrue(updates.all { it.type == "channel.update" })
    }

    /** Two phones with Chatter have to fit into the ten Twitch allows without a scope. */
    @Test
    fun hearingOfRaidsTakesThePlaceOfOneTitle() {
        val visited = (1..30).map { it.toString() }
        val subs = EventSubPlan.subscriptions("me", scopes = setOf("chat:read"), moderated = emptyList(), visited = visited, raidsFrom = "1")
        assertEquals(EventSubSubscription("channel.raid", "1", mapOf("from_broadcaster_user_id" to "1")), subs.first())
        assertEquals(listOf("1", "2", "3", "4"), subs.drop(1).map { it.condition["broadcaster_user_id"] })
        assertEquals(EventSubPlan.MAX_WITHOUT_SCOPE, subs.size)
    }

    /** Twitch takes 300 per connection, which a mod of many channels reaches. */
    @Test
    fun aModOfManyChannelsStillHearsOfTheRaid() {
        val moderated = (1..100).map { it.toString() }
        val subs = EventSubPlan.subscriptions("me", scopes = null, moderated = moderated, visited = listOf("7"), raidsFrom = "7")
        assertTrue(subs.indexOfFirst { it.type == "channel.raid" } < 300)
    }

    @Test
    fun aModHearsOfSuspiciousChattersWhereTheLoginAllowsIt() {
        val subs = EventSubPlan.subscriptions("me", scopes = null, moderated = listOf("10"))
        assertEquals(
            listOf("channel.suspicious_user.message", "channel.suspicious_user.update"),
            subs.filter { it.type.startsWith("channel.suspicious_user.") }.map { it.type },
        )
        val without = EventSubPlan.subscriptions("me", scopes = setOf("moderator:manage:suspicious_users"), moderated = listOf("10"))
        assertTrue(without.none { it.type.startsWith("channel.suspicious_user.") })
    }

    @Test
    fun aModHearsOfUnbanRequestsWhereTheLoginAllowsIt() {
        val subs = EventSubPlan.subscriptions("me", scopes = setOf(EventSubPlan.UNBAN_REQUESTS_SCOPE), moderated = listOf("10"))
        assertEquals(
            listOf("channel.unban_request.create", "channel.unban_request.resolve"),
            subs.filter { it.type.startsWith("channel.unban_request.") }.map { it.type },
        )
        val without = EventSubPlan.subscriptions("me", scopes = setOf("chat:read"), moderated = listOf("10"))
        assertTrue(without.none { it.type.startsWith("channel.unban_request.") })
    }
}
