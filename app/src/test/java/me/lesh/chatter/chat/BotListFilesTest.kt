package me.lesh.chatter.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The bots' command lists on the phone: bounded, and gone with their channel. */
class BotListFilesTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun aRemovedChannelTakesTheListsOfEveryBotAlong() {
        val files = BotListFiles(folder.root)
        files.write("Fossabot/forsen", "a")
        files.write("PotatBot/forsen", "b")
        files.write("Fossabot/xqc", "c")
        files.write("PotatBot", "shared")
        files.deleteChannel("forsen")
        assertNull(files.read("Fossabot/forsen"))
        assertNull(files.read("PotatBot/forsen"))
        assertEquals("c", files.read("Fossabot/xqc"))
        assertEquals("shared", files.read("PotatBot"))
    }

    @Test
    fun theOldestGoOnceAllTogetherAreTooBig() {
        val list = "x".repeat(10)
        BotListFiles(folder.root).write("Fossabot/a", list)
        val first = folder.root.resolve("Fossabot/a.json.gz").apply { setLastModified(1_000) }
        // Room for two compressed lists, not for three.
        val two = 2 * first.length()
        val files = BotListFiles(folder.root, maxBytes = two)
        files.write("Fossabot/b", list)
        folder.root.resolve("Fossabot/b.json.gz").setLastModified(2_000)
        assertEquals(list, files.read("Fossabot/a"))
        files.write("Fossabot/c", list)
        assertNull(files.read("Fossabot/a"))
        assertEquals(list, files.read("Fossabot/b"))
        assertEquals(list, files.read("Fossabot/c"))
        assertEquals(two, files.size())
    }

    @Test
    fun aListIsStoredCompressed() {
        val files = BotListFiles(folder.root)
        val list = """{"name":"ping"}""".repeat(1_000)
        files.write("PotatBot", list)
        assertEquals(list, files.read("PotatBot"))
        assertEquals(folder.root.resolve("PotatBot.json.gz").length(), files.size())
        assertTrue("${files.size()} of ${list.length}", files.size() * 10 < list.length)
    }

    @Test
    fun aListOfAnOlderVersionIsReadUntilItIsWrittenAgain() {
        val older = folder.root.resolve("PotatBot.json").apply { writeText("older") }
        val files = BotListFiles(folder.root)
        assertEquals("older", files.read("PotatBot"))
        assertEquals(5L, files.size())
        files.write("PotatBot", "new")
        assertEquals("new", files.read("PotatBot"))
        assertFalse(older.exists())
    }

    @Test
    fun aRemovedChannelTakesTheListsOfAnOlderVersionAlong() {
        val folderOfBot = folder.root.resolve("Fossabot").apply { mkdirs() }
        folderOfBot.resolve("forsen.json").writeText("a")
        folderOfBot.resolve("xqc.json").writeText("b")
        val files = BotListFiles(folder.root)
        files.deleteChannel("forsen")
        assertNull(files.read("Fossabot/forsen"))
        assertEquals("b", files.read("Fossabot/xqc"))
    }
}
