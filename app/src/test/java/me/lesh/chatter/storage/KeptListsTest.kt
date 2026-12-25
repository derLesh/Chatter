package me.lesh.chatter.storage

import me.lesh.chatter.badges.TwitchBadgeFiles
import me.lesh.chatter.emotes.CheermoteFiles
import me.lesh.chatter.emotes.EmoteListFiles
import me.lesh.chatter.emotes.TwitchEmoteFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The lists kept between starts, as the storage page counts and clears them. */
class KeptListsTest {
    @get:Rule val folder = TemporaryFolder()

    private fun File.withBytes(count: Int) = apply {
        parentFile.mkdirs()
        writeBytes(ByteArray(count))
    }

    @Test
    fun theStoragePageCountsAndClearsEveryKeptList() {
        val emoteLists = folder.root.resolve("emote-lists")
        val twitchEmotes = folder.root.resolve("twitch-emotes")
        val twitchBadges = folder.root.resolve("twitch-badges")
        emoteLists.resolve("global.tsv.gz").withBytes(100)
        twitchEmotes.resolve("1001.tsv.gz").withBytes(20)
        twitchBadges.resolve("global.tsv.gz").withBytes(3)
        val cheermotes = folder.root.resolve("cheermotes")
        cheermotes.resolve("1001.tsv.gz").withBytes(4_000)
        val all = AllKeptLists(listOf(EmoteListFiles(emoteLists), TwitchEmoteFiles(twitchEmotes), TwitchBadgeFiles(twitchBadges), CheermoteFiles(cheermotes)))

        assertEquals(4_123L, all.size())
        all.clear()
        assertEquals(0L, all.size())
        assertFalse(twitchEmotes.exists() || twitchBadges.exists() || emoteLists.exists() || cheermotes.exists())
    }

    @Test
    fun oneListThatFailsDoesNotStopTheOthers() {
        val broken = object : KeptLists {
            override fun size(): Long = throw IllegalStateException("unreadable")
            override fun clear() = throw IllegalStateException("unwritable")
        }
        val badges = folder.root.resolve("twitch-badges")
        badges.resolve("1.tsv.gz").withBytes(7)
        val all = AllKeptLists(listOf(broken, TwitchBadgeFiles(badges)))

        assertEquals(7L, all.size())
        all.clear()
        assertFalse(badges.exists())
    }

    @Test
    fun aWrittenFileReadsBackAndLeavesNoPartBehind() {
        val file = folder.root.resolve("lists/a.tsv.gz")
        assertTrue(GzipText.write(file, "1\nline"))
        assertTrue(GzipText.write(file, "2\nreplaced"))
        assertEquals("2\nreplaced", GzipText.read(file))
        assertFalse(File("${file.path}.part").exists())
        assertNull(GzipText.read(folder.root.resolve("lists/missing.tsv.gz")))
    }
}
