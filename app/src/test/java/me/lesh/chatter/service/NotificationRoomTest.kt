package me.lesh.chatter.service

import me.lesh.chatter.service.NotificationRoom.Kind
import me.lesh.chatter.service.NotificationRoom.Shown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationRoomTest {
    private var time = 0L
    private var shown = emptyList<Shown>()

    /** As Android would: what is already up is replaced, and past 50 nothing new is shown. */
    private fun post(kind: Kind, tag: String): Boolean {
        val id = kind.ordinal
        shown = shown - NotificationRoom.toRemove(shown, kind, id, tag).toSet()
        val others = shown.filterNot { it.id == id && it.tag == tag }
        if (others.size >= ANDROID_LIMIT) return false
        shown = others + Shown(id, tag, kind, time++)
        return true
    }

    private fun tags(kind: Kind) = shown.filter { it.kind == kind }.map { it.tag }

    @Test
    fun aMentionGetsThroughAfterANightOfStreams() {
        shown = listOf(Shown(1, null, Kind.Other, time++))
        repeat(60) { post(Kind.Live, "live$it") }
        assertEquals((40..59).map { "live$it" }, tags(Kind.Live))

        assertTrue(post(Kind.Conversation, "mention"))
        assertEquals("room for both, so no stream goes", 20, tags(Kind.Live).size)
    }

    @Test
    fun mentionsInManyChannelsTakeTheRoomOfTheOldestStreams() {
        repeat(20) { post(Kind.Live, "live$it") }
        repeat(30) { assertTrue(post(Kind.Conversation, "mention$it")) }
        assertEquals((10..19).map { "live$it" }, tags(Kind.Live))
        assertEquals(30, tags(Kind.Conversation).size)
    }

    @Test
    fun theNewestMentionReplacesTheOldestWhenNoStreamIsLeft() {
        shown = listOf(Shown(1, null, Kind.Other, time++))
        repeat(60) { assertTrue(post(Kind.Conversation, "mention$it")) }
        assertEquals((21..59).map { "mention$it" }, tags(Kind.Conversation))
        assertEquals("the connection's own stays", 1, tags(Kind.Other).size)
    }

    @Test
    fun aStreamGoingLiveNeverRemovesAMention() {
        repeat(40) { post(Kind.Conversation, "mention$it") }
        repeat(20) { assertTrue(post(Kind.Live, "live$it")) }
        assertEquals(40, tags(Kind.Conversation).size)
        assertEquals(listOf("live19"), tags(Kind.Live))
    }

    @Test
    fun anUpdateRemovesNothing() {
        repeat(20) { post(Kind.Live, "live$it") }
        repeat(20) { post(Kind.Conversation, "mention$it") }
        val tags = shown.map { it.tag }.toSet()
        post(Kind.Conversation, "mention3")
        post(Kind.Live, "live3")
        assertEquals(tags, shown.map { it.tag }.toSet())
    }

    private companion object {
        const val ANDROID_LIMIT = 50
    }
}
