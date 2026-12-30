package me.lesh.chatter.chat

import me.lesh.chatter.eventsub.HoldReason
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class CombinedMergeTest {
    private fun message(channel: String, id: String, timestamp: Long) =
        ChatItem(id = id, channel = channel, kind = MessageKind.Chat, timestamp = timestamp, login = "someone", text = id)

    /** The same rules put plainly: merge everything from the start, then keep the newest. */
    private fun mergedInFull(buffers: List<List<ChatItem>>, showingDeleted: List<String>, limit: Int): List<ChatItem> {
        val waiting = buffers.map { ArrayDeque(it) }
        val all = generateSequence {
            waiting.filter { it.isNotEmpty() }.minByOrNull { it.first().timestamp }?.removeFirst()
        }.filter { !it.deleted || it.channel in showingDeleted }.toList()
        val writtenHere = all.filter { it.sourceRoomId == null }.mapNotNull { it.sharedId }.toSet()
        val unique = all.asReversed()
            .filterNot { it.sourceRoomId != null && it.sharedId in writtenHere }
            .distinctBy { it.sharedId ?: it.id }
            .asReversed()
            .toMutableList()
        while (unique.size > limit) unique.removeAt(unique.nextToTrim { it })
        return unique
    }

    /** Few times, ids and channels, so ties, copies and messages out of order are common. */
    private fun randomBuffers(random: Random): List<List<ChatItem>> {
        val span = random.nextLong(1, 60)
        val lateBy = random.nextLong(1, 40)
        val sharedPercent = random.nextInt(0, 60)
        val sharedIds = random.nextInt(1, 40)
        // Up to more than a chat keeps.
        val heldPercent = if (random.nextBoolean()) 0 else random.nextInt(0, 100)
        return List(random.nextInt(0, 6)) { channel ->
            var time = 0L
            List(random.nextInt(0, 40)) { index ->
                time += random.nextLong(span)
                val own = message("channel$channel", "$channel-$index", time - random.nextLong(lateBy))
                    .copy(deleted = random.nextInt(5) == 0)
                when {
                    random.nextInt(100) < sharedPercent -> own.copy(
                        sharedId = "shared${random.nextInt(sharedIds)}",
                        sourceRoomId = "room".takeIf { random.nextInt(3) > 0 },
                    )
                    random.nextInt(20) == 0 -> own.copy(id = "in several channels")
                    random.nextInt(100) < heldPercent -> own.copy(autoMod = AutoModHold("$channel-$index", HoldReason.Other, "me"))
                    else -> own
                }
            }
        }
    }

    @Test
    fun stoppingEarlyGivesTheSameListAsMergingEverything() {
        repeat(20_000) { seed ->
            val random = Random(seed)
            val buffers = randomBuffers(random)
            val showingDeleted = buffers.indices.map { "channel$it" }.filter { random.nextBoolean() }
            val limit = if (buffers.flatten().any { it.awaitsDecision }) random.nextInt(2 * MAX_HOLDS_KEPT, 160) else random.nextInt(0, 60)
            assertEquals(
                "seed $seed",
                mergedInFull(buffers, showingDeleted, limit).map { it.channel to it.id },
                newestMerged(buffers, showingDeleted, limit).map { it.channel to it.id },
            )
        }
    }

    @Test
    fun anOriginalFarOlderThanItsCopyStillReplacesIt() {
        val original = message("a", "original", 1).copy(sharedId = "shared")
        val copy = message("b", "copy", 9_000_000).copy(sharedId = "shared", sourceRoomId = "room of a")
        val between = List(5) { message("a", "$it", 1_000L + it) }
        val buffers = listOf(listOf(original) + between, listOf(copy))
        assertEquals(listOf("3", "4"), newestMerged(buffers, emptyList(), limit = 2).map { it.id })
        assertEquals("original", newestMerged(buffers, emptyList(), limit = 10).first().id)
    }

    @Test
    fun aMessageOlderThanTheOneBeforeItInItsChannelStaysBehindIt() {
        val outOfOrder = listOf(message("a", "a1", 100), message("a", "a2", 10), message("a", "a3", 100))
        val buffers = listOf(outOfOrder, listOf(message("b", "b1", 50), message("b", "b2", 100)))
        assertEquals(listOf("a2", "a3", "b2"), newestMerged(buffers, emptyList(), limit = 3).map { it.id })
    }
}
