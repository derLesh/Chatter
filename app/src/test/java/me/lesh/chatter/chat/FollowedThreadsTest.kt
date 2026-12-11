package me.lesh.chatter.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowedThreadsTest {
    private var active: String? = "1"
    private val threads = FollowedThreads(account = { active }) { 0L }

    @Test
    fun theSameAccountKeepsItsThreads() {
        threads.follow("root")
        threads.unfollow("gone")
        threads.wroteIn("gone")
        assertTrue(threads.replied("root"))
        assertEquals(setOf("root"), threads.followed.value.keys)
    }

    @Test
    fun anotherAccountStartsWithoutThreadsOrUnfollows() {
        threads.follow("root")
        threads.unfollow("gone")
        active = "2"
        assertFalse(threads.isFollowing("root"))
        assertEquals(emptyMap<String, Long>(), threads.followed.value)
        threads.wroteIn("gone")
        assertTrue(threads.isFollowing("gone"))
    }

    @Test
    fun whatArrivesForThePreviousAccountChangesNothing() {
        threads.follow("root")
        active = "2"
        threads.wroteIn("late", by = "1")
        assertFalse(threads.replied("root", by = "1"))
        threads.follow("mine")
        assertEquals(setOf("mine"), threads.followed.value.keys)
    }
}
