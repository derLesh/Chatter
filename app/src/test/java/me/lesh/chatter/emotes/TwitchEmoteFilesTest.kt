package me.lesh.chatter.emotes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID
import kotlin.random.Random

/** The Twitch emotes of each account, kept between app starts. */
class TwitchEmoteFilesTest {
    @get:Rule val folder = TemporaryFolder()

    private fun files() = TwitchEmoteFiles(folder.root.resolve("twitch-emotes"))

    private val kappa = Emote("Kappa", "25", twitchEmoteUrl("25"), EmoteProvider.Twitch)
    private val sub = Emote("forsenE", "emotesv2_0123456789abcdef0123456789abcdef", twitchEmoteUrl("emotesv2_0123456789abcdef0123456789abcdef"), EmoteProvider.Twitch, isChannel = true, ownerId = "22484632")
    private val forsen = EmoteOwner("22484632", "forsen", "https://static-cdn.jtvnw.net/jtv_user_pictures/forsen-profile_image-48b43e1e4f54b5c8-300x300.png")
    private val elsewhere = EmoteOwner("1", "Some\tOne", "https://example.com/1.png")
    private val noPicture = EmoteOwner("2", "nobody", null)

    private fun kept(vararg emotes: Emote) =
        KeptTwitchEmotes(emotes.toList(), subscribed = setOf("22484632"), owners = listOf(forsen, elsewhere, noPicture), loadedAt = 1_789_992_000_000L)

    @Test
    fun theEmotesComeBackAsTheyWereWritten() {
        val files = files()
        files.write("1001", kept(kappa, sub))

        val read = files.read("1001")!!
        assertEquals(listOf(kappa, sub), read.emotes)
        assertEquals(setOf("22484632"), read.subscribed)
        // A tab in a name would break the line apart.
        assertEquals(listOf(forsen, elsewhere.copy(name = "Some One"), noPicture), read.owners)
        assertEquals(1_789_992_000_000L, read.loadedAt)
    }

    @Test
    fun aPictureOnTwitchsCdnIsWrittenWithoutItsHost() {
        val text = TwitchEmoteFiles.encode(kept(kappa))
        assertFalse(text.contains("https://static-cdn.jtvnw.net"))
        assertTrue(text.contains("\tforsen-profile_image-48b43e1e4f54b5c8-300x300.png\n"))
    }

    @Test
    fun anEmoteIdThatIsNoIdIsDropped() {
        val read = TwitchEmoteFiles.decode("1\n5\ne\tKappa\t25\t\ne\tbad\t../../x\t\n")!!
        assertEquals(listOf("Kappa"), read.emotes.map { it.name })
    }

    @Test
    fun aMissingForeignOrBrokenFileIsNoList() {
        val files = files()
        assertNull(files.read("1001"))
        assertNull("another format", TwitchEmoteFiles.decode("0\n5\ne\tKappa\t25\t\n"))
        assertNull("no time", TwitchEmoteFiles.decode("1\ne\tKappa\t25\t\n"))
        folder.root.resolve("twitch-emotes").mkdirs()
        folder.root.resolve("twitch-emotes/1001.tsv.gz").writeText("no gzip")
        assertNull(files.read("1001"))
    }

    @Test
    fun onlyUserIdsBecomeFiles() {
        val files = files()
        files.write("../escape", kept(kappa))
        assertFalse(folder.root.resolve("escape.tsv.gz").exists())
        assertNull(files.read("../escape"))
    }

    @Test
    fun theAccountsWrittenLongestAgoGoFirst() {
        val files = files()
        val dir = folder.root.resolve("twitch-emotes")
        repeat(TwitchEmoteFiles.MAX_ACCOUNTS) { i ->
            files.write("${1000 + i}", kept(kappa))
            dir.resolve("${1000 + i}.tsv.gz").setLastModified(1_000_000L + i * 1_000L)
        }

        files.write("2000", kept(kappa))

        assertNull(files.read("1000"))
        assertTrue(files.read("1001") != null)
        assertTrue(files.read("2000") != null)
    }

    @Test
    fun deletingAndClearingTakeTheFiles() {
        val files = files()
        files.write("1001", kept(kappa))
        files.write("1002", kept(kappa))

        files.delete("1001")
        assertNull(files.read("1001"))
        assertTrue(files.size() > 0)
        files.clear()
        assertEquals(0L, files.size())
    }

    /** The storage page counts and clears both as one. */
    @Test
    fun theFollowerEmotesOfTheChannelsCountAndGoWithTheRest() {
        val files = files()
        files.write("1001", kept(kappa))
        val accountsOnly = files.size()
        files.followers.write("22484632", KeptFollowerEmotes(mapOf("forsenE" to sub), loadedAt = 5, follows = emptyMap()))

        assertEquals(accountsOnly + files.followers.size(), files.size())
        assertTrue(files.followers.size() > 0)
        assertEquals("an account's file is not a channel's", null, files.followers.read("1001"))
        files.clear()
        assertNull(files.followers.read("22484632"))
        assertEquals(0L, files.size())
    }

    /** An account subscribed to many channels: 2,000 emotes from 150 channels, ids in both of Twitch's forms. */
    @Test
    fun theListStaysSmall() {
        val random = Random(7)
        val owners = (0 until 150).map { i ->
            EmoteOwner("${random.nextInt(10_000_000, 900_000_000)}", "channel_name_$i", "https://static-cdn.jtvnw.net/jtv_user_pictures/${UUID(random.nextLong(), random.nextLong())}-profile_image-300x300.png")
        }
        val emotes = (0 until 2_000).map { i ->
            val owner = owners[i % owners.size]
            val id = if (i % 2 == 0) "emotesv2_" + UUID(random.nextLong(), random.nextLong()).toString().replace("-", "")
            else "${random.nextInt(1_000_000, 400_000_000)}"
            Emote("${owner.name.take(5)}Emote$i", id, twitchEmoteUrl(id), EmoteProvider.Twitch, isChannel = true, ownerId = owner.id)
        }
        val files = files()
        files.write("1001", KeptTwitchEmotes(emotes, owners.take(40).map { it.id }.toSet(), owners, loadedAt = 1_789_992_000_000L))

        val size = files.size()
        assertTrue("2,000 emotes took $size bytes", size < 45_000)
        assertEquals(2_000, files.read("1001")!!.emotes.size)
    }
}
