package me.lesh.chatter.channels

import me.lesh.chatter.net.HelixBlockedUser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.random.Random

/** The block list of each account, kept between app starts. */
class BlockListFilesTest {
    @get:Rule val temporary = TemporaryFolder()

    private val folder by lazy { temporary.root.resolve("blocked-users") }
    private val files by lazy { BlockListFiles(folder) }

    private val someone = HelixBlockedUser("7", "someone", "Someone")
    private val japanese = HelixBlockedUser("8", "other", "他の人")

    @Test
    fun theListComesBackAsItWasWritten() {
        // Twitch may leave the names out.
        val nameless = HelixBlockedUser("9")
        assertTrue(files.write("1", listOf(someone, japanese, nameless)))
        assertEquals(listOf(someone, japanese, nameless), files.read("1"))
        assertNull("each account has its own", files.read("2"))
    }

    @Test
    fun aTabInANameDoesNotBreakTheLineApart() {
        files.write("1", listOf(someone.copy(displayName = "Some\tOne\n")))
        assertEquals("Some One ", files.read("1")?.single()?.displayName)
    }

    @Test
    fun aBrokenFileIsNoList() {
        files.write("1", List(300) { HelixBlockedUser("$it", "user$it", "User$it") })
        val file = folder.resolve("1.tsv.gz")
        file.writeBytes(file.readBytes().let { it.copyOf(it.size / 2) })
        assertNull("cut off", files.read("1"))
        file.writeText("nothing gzip knows")
        assertNull(files.read("1"))
        assertNull("another format", BlockListFiles.decode("0\n7\tsomeone\tSomeone\n"))
        assertNull("half a line", BlockListFiles.decode("1\n7\tsomeone\tSomeone\n8\toth"))
        assertNull("empty", BlockListFiles.decode(""))
    }

    @Test
    fun nobodyBlockedLeavesNoFile() {
        files.write("1", listOf(someone))
        assertTrue(files.write("1", emptyList()))
        assertEquals(emptyList<String>(), folder.list()?.toList())
    }

    @Test
    fun anIdThatIsNoIdNeverReachesAPath() {
        assertFalse(files.write("../1", listOf(someone)))
        assertNull(files.read("../1"))
        assertFalse(temporary.root.resolve("1.tsv.gz").exists())
    }

    @Test
    fun theFileStaysSmall() {
        val random = Random(1)
        fun size(users: Int): Long {
            files.write(
                "1",
                List(users) {
                    val name = String(CharArray(random.nextInt(6, 16)) { "abcdefghijklmnopqrstuvwxyz0123456789_".random(random) })
                    HelixBlockedUser(random.nextLong(10_000_000, 1_300_000_000).toString(), name, name.replaceFirstChar(Char::uppercase))
                },
            )
            return folder.resolve("1.tsv.gz").length()
        }
        assertTrue("${size(300)}", size(300) < 8_000)
        assertTrue("${size(5_000)}", size(5_000) < 120_000)
    }
}
