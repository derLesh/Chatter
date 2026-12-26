package me.lesh.chatter.emotes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID
import kotlin.random.Random

/** Each channel's follower emotes and who follows it, kept between app starts. */
class FollowerEmoteFilesTest {
    @get:Rule val folder = TemporaryFolder()

    private val dir by lazy { folder.root.resolve("follower") }
    private val files by lazy { FollowerEmoteFiles(dir) }
    private val at = 1_789_992_000_000L

    private fun emotes(channelId: String, vararg names: String) = names.associateWith { followerEmote(it, "emotesv2_$it", channelId) }

    private val kept = KeptFollowerEmotes(
        emotes("1", "smile", "wave"),
        loadedAt = at,
        follows = mapOf("1001" to FollowStatus(true, at + 1), "1002" to FollowStatus(false, at + 2)),
    )

    @Test
    fun everythingComesBackAsItWasWritten() {
        files.write("1", kept)
        assertEquals(kept, files.read("1"))
        val none = KeptFollowerEmotes(emptyMap(), at, emptyMap())
        files.write("2", none)
        assertEquals("a channel without follower emotes is known as one", none, files.read("2"))
    }

    @Test
    fun linesThatMakeNoSenseAreDropped() {
        val read = FollowerEmoteFiles.decode("1\n5\nf\t1001\tyes\t5\nf\t1002\t1\tnever\nf\t1003\t1\t5\ne\tbad\t../../x\ne\tsmile\t25\n", "1")!!
        assertEquals(setOf("1003"), read.follows.keys)
        assertEquals(setOf("smile"), read.emotes.keys)
    }

    @Test
    fun aMissingForeignOrBrokenFileIsNoList() {
        assertNull(files.read("1"))
        assertNull("another format", FollowerEmoteFiles.decode("0\n5\ne\tsmile\t25\n", "1"))
        assertNull("no time", FollowerEmoteFiles.decode("1\ne\tsmile\t25\n", "1"))
        dir.mkdirs()
        dir.resolve("1.tsv.gz").writeText("no gzip")
        assertNull(files.read("1"))
    }

    @Test
    fun onlyChannelIdsBecomeFiles() {
        files.write("../escape", kept)
        assertFalse(folder.root.resolve("escape.tsv.gz").exists())
        assertNull(files.read("../escape"))
    }

    @Test
    fun anAccountGoesFromEveryFile() {
        files.write("1", kept)
        files.write("2", kept.copy(emotes = emotes("2", "smile")))
        dir.resolve("3.tsv.gz").writeText("no gzip")
        files.forgetAccounts(setOf("1001"))
        assertEquals(setOf("1002"), files.read("1")!!.follows.keys)
        assertEquals(setOf("1002"), files.read("2")!!.follows.keys)
        assertEquals("the emotes are the channel's", kept.emotes, files.read("1")!!.emotes)
        assertFalse("nobody can tell who is in it", dir.resolve("3.tsv.gz").exists())
    }

    @Test
    fun theFilesStayFewAndSmall() {
        val random = Random(7)
        repeat(FollowerEmoteFiles.MAX_CHANNELS + 1) { i ->
            val id = "${10_000_000 + i}"
            val emotes = (0 until 10).associate { nr ->
                val name = "channel${i}Emote$nr"
                name to followerEmote(name, "emotesv2_" + UUID(random.nextLong(), random.nextLong()).toString().replace("-", ""), id)
            }
            val follows = (0 until 10).associate { "${900_000_000 + it}" to FollowStatus(it % 2 == 0, at + it) }
            files.write(id, KeptFollowerEmotes(emotes, at, follows))
            dir.resolve("$id.tsv.gz").setLastModified(1_000_000L + i * 1_000L)
        }
        assertNull("written longest ago", files.read("10000000"))
        assertNotNull(files.read("10000001"))
        assertEquals("the accounts asked about last", (2..9).map { "${900_000_000 + it}" }.toSet(), files.read("10000001")!!.follows.keys)
        assertTrue("100 channels took ${files.size()} bytes", files.size() < 60_000)
        files.clear()
        assertEquals(0L, files.size())
    }
}
