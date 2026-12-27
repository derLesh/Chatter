package me.lesh.chatter.emotes

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.net.HelixCheermote
import me.lesh.chatter.net.HelixCheermoteTier
import me.lesh.chatter.net.NotLoggedInException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

/** The cheermotes kept between app starts. */
@OptIn(ExperimentalCoroutinesApi::class)
class CheermoteRepositoryTest {
    @get:Rule val folder = TemporaryFolder()

    private val hour = 60 * 60_000L
    private var clock = 1_790_000_000_000L
    private val files by lazy { CheermoteFiles(folder.root.resolve("cheermotes")) }

    /** What Twitch has for each channel besides the global ones. */
    private val custom = mutableMapOf<String, List<HelixCheermote>>()
    private val asked = mutableListOf<String>()
    private var failure: Exception? = null
    private var gate: CompletableDeferred<Unit>? = null

    private fun nextStart() = CheermoteRepository(
        helix = { channelId ->
            asked += channelId
            gate?.await()
            failure?.let { throw it }
            listOf(helix("Cheer"), helix("Party")) + custom[channelId].orEmpty()
        },
        files = files,
    ) { clock }

    private fun helix(prefix: String, color: String = "#9c3ee8", tiers: List<Int> = listOf(1, 100)) = HelixCheermote(
        prefix,
        tiers.map { bits ->
            fun image(theme: String) = mapOf("animated" to mapOf("2" to picture(prefix, theme, bits)))
            HelixCheermoteTier(bits, color, mapOf("dark" to image("dark"), "light" to image("light")))
        },
    )

    private fun picture(prefix: String, theme: String, bits: Int) =
        "https://d3aqoihi2n8ty8.cloudfront.net/actions/${prefix.lowercase()}/$theme/animated/$bits/2.gif"

    @Test
    fun theNextStartHasTheCheermotesWithoutAskingTwitch() = runTest {
        custom["1"] = listOf(helix("Own"))
        val first = nextStart().apply { loadChannel("1") }
        clock += 11 * hour
        val later = nextStart().apply { loadChannel("1") }

        assertEquals(listOf("1"), asked)
        assertEquals(first.lookup("1", "own"), later.lookup("1", "own"))
        assertEquals(first.lookup("1", "CHEER"), later.lookup("1", "cheer"))
        assertNotNull(later.lookup("1", "own"))
    }

    @Test
    fun oldCheermotesShowUntilTwitchSendsTheChangedOnes() = runTest {
        custom["1"] = listOf(helix("Own"), helix("Gone"))
        nextStart().loadChannel("1")
        clock += 12 * hour
        custom["1"] = listOf(helix("Own", color = "#000000"))
        gate = CompletableDeferred()
        val later = nextStart()

        val load = launch { later.loadChannel("1") }
        runCurrent()
        assertEquals(0xFF9C3EE8.toInt(), later.lookup("1", "own")?.tierFor(1)?.color)

        gate!!.complete(Unit)
        load.join()
        assertEquals(0xFF000000.toInt(), later.lookup("1", "own")?.tierFor(1)?.color)
        assertNull(later.lookup("1", "gone"))
        assertEquals("kept for the start after", listOf("Cheer", "Party", "Own"), files.read("1")!!.cheermotes.map { it.prefix })
    }

    @Test
    fun withoutAConnectionOldCheermotesStayAndAreAskedForAgainOnReturn() = runTest {
        nextStart().loadChannel("1")
        clock += 48 * hour
        failure = IOException("no connection")
        val later = nextStart().apply { loadChannel("1") }
        assertNotNull(later.lookup("1", "cheer"))

        failure = null
        custom["1"] = listOf(helix("Own"))
        later.retryMissing()
        assertNotNull(later.lookup("1", "own"))
        val soFar = asked.size
        later.retryMissing()
        assertEquals(soFar, asked.size)
    }

    @Test
    fun aGuestGetsTheKeptCheermotes() = runTest {
        nextStart().loadChannel("1")
        clock += 13 * hour
        failure = NotLoggedInException()
        val guest = nextStart().apply { loadChannel("1") }
        assertNotNull(guest.lookup("1", "cheer"))
    }

    @Test
    fun aClockSetBackHasTwitchAskedAgain() = runTest {
        nextStart().loadChannel("1")
        clock -= 24 * hour
        nextStart().loadChannel("1")
        assertEquals(listOf("1", "1"), asked)
        assertEquals("fresh by the new clock", clock, files.read("1")!!.loadedAt)
    }

    @Test
    fun aBrokenFileIsAskedForAgain() = runTest {
        nextStart().loadChannel("1")
        val file = folder.root.resolve("cheermotes/1.tsv.gz")
        val whole = file.readBytes()
        file.writeBytes(whole.copyOf(whole.size / 2))
        val later = nextStart().apply { loadChannel("1") }
        assertEquals(listOf("1", "1"), asked)
        assertNotNull(later.lookup("1", "cheer"))
        assertEquals(whole.size, file.readBytes().size)
    }

    @Test
    fun aRemovedChannelTakesItsFileAlong() = runTest {
        val running = nextStart().apply { loadChannel("1"); loadChannel("2") }
        running.removeChannel("1")
        assertNull(files.read("1"))
        assertNull(running.lookup("1", "cheer"))
        assertNotNull(files.read("2"))
    }

    @Test
    fun aChannelRemovedWhileTwitchAnswersLeavesNoFile() = runTest {
        gate = CompletableDeferred()
        val running = nextStart()
        val load = launch { running.loadChannel("1") }
        runCurrent()
        running.removeChannel("1")
        gate!!.complete(Unit)
        load.join()
        assertNull(files.read("1"))
        assertNull(running.lookup("1", "cheer"))
    }

    @Test
    fun aRemovedChannelIsNotRetried() = runTest {
        failure = IOException("no connection")
        val running = nextStart().apply { loadChannel("1") }
        running.removeChannel("1")
        running.retryMissing()
        assertEquals(listOf("1"), asked)
    }

    @Test
    fun loadingAgainAfterAnAccountSwitchAsksNothing() = runTest {
        val running = nextStart()
        repeat(2) { running.loadChannel("1") }
        assertEquals(listOf("1"), asked)
    }

    @Test
    fun aReloadAsksForFreshCheermotesAndIsRetriedWhenItFails() = runTest {
        val running = nextStart().apply { loadChannel("1") }
        custom["1"] = listOf(helix("Own"))
        failure = IOException("no connection")
        running.reload(listOf("1", "not joined"))
        assertNotNull(running.lookup("1", "cheer"))

        failure = null
        running.retryMissing()
        assertNotNull(running.lookup("1", "own"))
        assertEquals(listOf("1", "1", "1"), asked)
    }

    @Test
    fun channelsShareEqualCheermotesLoadedOrKept() = runTest {
        custom["2"] = listOf(helix("Own"))
        nextStart().loadChannel("1")
        val running = nextStart()
        listOf("1", "2", "3").forEach { running.loadChannel(it) }
        assertSame(running.lookup("1", "cheer"), running.lookup("2", "cheer"))
        assertSame(running.lookup("1", "party"), running.lookup("3", "party"))
        assertNull(running.lookup("1", "own"))
    }

    @Test
    fun anEmptyAnswerIsNotKept() = runTest {
        CheermoteRepository({ emptyList() }, files = files) { clock }.loadChannel("1")
        assertNull(files.read("1"))
    }

    @Test
    fun filesInAnotherFormatOrWithoutATimeAreNoList() {
        val text = CheermoteFiles.encode(listOf(Cheermote.from(helix("Cheer"))!!), loadedAt = 5)
        assertEquals(listOf(Cheermote.from(helix("Cheer"))), CheermoteFiles.decode(text)!!.cheermotes)
        assertNull(CheermoteFiles.decode(text.replaceFirst("1\n", "0\n")))
        assertNull(CheermoteFiles.decode(text.replaceFirst("5\n", "")))
        assertNull(CheermoteFiles.decode(""))
    }

    @Test
    fun aLineCutShortOrWithAnUntrustedPictureIsLeftOut() {
        val good = Cheermote.from(helix("Cheer"))!!
        val text = CheermoteFiles.encode(listOf(good, Cheermote.from(helix("Party"))!!), loadedAt = 5)
        assertEquals(listOf(good), CheermoteFiles.decode(text.dropLast(60))!!.cheermotes)
        val foreign = text.replace("https://d3aqoihi2n8ty8.cloudfront.net/actions/party", "https://example.com/party")
        assertEquals(listOf(good), CheermoteFiles.decode(foreign)!!.cheermotes)
    }

    @Test
    fun onlyChannelIdsBecomeFilesAndTheOldestGoFirst() {
        val dir = folder.root.resolve("cheermotes")
        val cheer = listOf(Cheermote.from(helix("Cheer"))!!)
        files.write("../escape", cheer, loadedAt = 1)
        assertFalse(folder.root.resolve("escape.tsv.gz").exists())
        repeat(CheermoteFiles.MAX_CHANNELS) { i ->
            files.write("$i", cheer, loadedAt = 1)
            dir.resolve("$i.tsv.gz").setLastModified(1_000_000L + i * 1_000L)
        }
        files.write("999", cheer, loadedAt = 1)
        assertNull(files.read("0"))
        assertNotNull(files.read("1"))
        assertNotNull(files.read("999"))
    }

    /** 34 global cheermotes and 5 of the channel's, each with all seven tiers Twitch has. */
    @Test
    fun aFileStaysSmall() {
        val tiers = listOf(1, 100, 500, 1_000, 5_000, 10_000, 100_000)
        files.write("71092938", (0 until 39).map { Cheermote.from(helix("Prefix$it", tiers = tiers))!! }, loadedAt = clock)
        assertTrue("took ${files.size()} bytes", files.size() < 4_096)
    }
}
