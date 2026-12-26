package me.lesh.chatter.emotes

import me.lesh.chatter.net.SevenTvSetState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The emote lists kept between app starts. */
class EmoteListFilesTest {
    @get:Rule val folder = TemporaryFolder()

    private fun files() = EmoteListFiles(folder.root.resolve("emote-lists"))

    private val wide = Emote("AngelThump", "566ca1a365dbbdab32ec055b", "https://cdn.betterttv.net/emote/566ca1a365dbbdab32ec055b/2x.webp", EmoteProvider.Bttv, aspectRatio = 3f, animated = true)
    private val overlay = Emote("RainTime", "01F", "https://cdn.7tv.app/emote/01F/2x.webp", EmoteProvider.SevenTv, zeroWidth = true, isChannel = true, unlisted = true, author = "some\tone")
    private val unmeasured = Emote("LUL", "9", "https://cdn.frankerfacez.com/emote/9/2", EmoteProvider.Ffz, sizeKnown = false, ownerId = "123")
    private val cursed = Emote("ffzCursed", "720729", "https://cdn.frankerfacez.com/emote/720729/2", EmoteProvider.Ffz, modifier = 16385)

    private val set = KeptSevenTv(SevenTvSetState("01SET", "2026-12-03T01:46:04.369+00:00", emoteCount = 968), "01USER", loadedAt = 1_766_000_000_000)

    @Test
    fun aListComesBackAsItWasWritten() {
        val files = files()
        files.write("71092938", KeptEmotes(ProviderEmotes(ffz = mapOf("LUL" to unmeasured, "ffzCursed" to cursed), bttv = mapOf("AngelThump" to wide), sevenTv = mapOf("RainTime" to overlay)), set))

        assertEquals(set, files.read("71092938")!!.sevenTv)
        val read = files.read("71092938")!!.emotes
        assertEquals(wide, read.bttv["AngelThump"])
        assertEquals(unmeasured, read.ffz["LUL"])
        assertEquals(cursed, read.ffz["ffzCursed"])
        // A tab in a name would break the line apart.
        assertEquals(overlay.copy(author = "some one"), read.sevenTv["RainTime"])
    }

    @Test
    fun aMissingOrForeignFileIsNoList() {
        val files = files()
        assertNull(files.read("123"))
        assertNull(EmoteListFiles.decode("0\nBttv\tx\t1\tu\t1.0\t1\t\t"))
    }

    @Test
    fun aListFromBeforeEffectsReadsAsNoEffects() {
        val read = EmoteListFiles.decode("1\nFfz\tffzX\t720508\tu\t1.0\t1\t\t")!!.emotes
        assertEquals(0, read.ffz.getValue("ffzX").modifier)
    }

    @Test
    fun aListFromBeforeTheSetWasKeptHasItsEmotesButNoSet() {
        val read = EmoteListFiles.decode("1\nSevenTv\tRainTime\t01F\tu\t1.0\t1\t\t\n")!!
        assertEquals(setOf("RainTime"), read.emotes.sevenTv.keys)
        assertNull(read.sevenTv)
    }

    @Test
    fun aSetThatCannotBeReadBackWholeCountsAsUnknown() {
        val text = EmoteListFiles.encode(KeptEmotes(ProviderEmotes(sevenTv = mapOf("RainTime" to overlay)), set))
        assertEquals(set, EmoteListFiles.decode(text)!!.sevenTv)
        assertNull("an emote is missing", EmoteListFiles.decode(text.lines().take(2).joinToString("\n"))!!.sevenTv)
        assertNull("the time is broken", EmoteListFiles.decode(text.replace("${set.loadedAt}", "x"))!!.sevenTv)
        assertNull("the line is cut short", EmoteListFiles.decode(text.replace("\t${set.loadedAt}", ""))!!.sevenTv)
    }

    @Test
    fun onlyChannelIdsAndTheGlobalListBecomeFiles() {
        val files = files()
        files.write("../escape", KeptEmotes(ProviderEmotes(bttv = mapOf("AngelThump" to wide))))
        assertFalse(folder.root.resolve("escape.tsv.gz").exists())
        assertNull(files.read("../escape"))
    }

    @Test
    fun aRemovedChannelLosesItsListButTheGlobalOneStays() {
        val files = files()
        val list = KeptEmotes(ProviderEmotes(bttv = mapOf("AngelThump" to wide)))
        files.write(EmoteListFiles.GLOBAL, list)
        files.write("1", list)

        files.delete("1")

        assertTrue(files.read(EmoteListFiles.GLOBAL) != null)
        assertNull(files.read("1"))
    }

    @Test
    fun theChannelsWrittenLongestAgoGoFirstButTheGlobalListStays() {
        val files = files()
        val dir = folder.root.resolve("emote-lists")
        val list = KeptEmotes(ProviderEmotes(bttv = mapOf("AngelThump" to wide)))
        files.write(EmoteListFiles.GLOBAL, list)
        dir.resolve("global.tsv.gz").setLastModified(1_000L)
        repeat(EmoteListFiles.MAX_CHANNELS) { i ->
            files.write("$i", list)
            dir.resolve("$i.tsv.gz").setLastModified(1_000_000L + i * 1_000L)
        }

        files.write("999", list)

        assertNull("the oldest channel went", files.read("0"))
        assertTrue(files.read("1") != null)
        assertTrue(files.read("999") != null)
        assertTrue(files.read(EmoteListFiles.GLOBAL) != null)
    }

    @Test
    fun aListFromBeforeStillFilesKeepsItsEmotesAndHasTheSetLoadedAgain() {
        val read = EmoteListFiles.decode("1\n7tv-set\ts1\tt1\t1\tu1\t1000\t1\nSevenTv\tcatJAM\tabc\tu\t1.0\t5\t\t")!!
        assertEquals(Emote("catJAM", "abc", "u", EmoteProvider.SevenTv, isChannel = true), read.emotes.sevenTv["catJAM"])
        assertNull(read.sevenTv)
    }
}
