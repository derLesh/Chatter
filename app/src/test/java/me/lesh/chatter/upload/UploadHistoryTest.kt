package me.lesh.chatter.upload

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.auth.Decrypted
import me.lesh.chatter.net.AppJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Base64

/**
 * The last ten uploads: newest first, kept across starts, previews leaving with their entry, and
 * the site's key in a deletion encrypted on the phone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class UploadHistoryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val picture = Picture(File("shared.png"), "image/png")
    private var clock = 0L

    /** False while the keystore does not answer, as it may right after the phone starts. */
    private var answering = true

    /** Raised when the keystore loses its key: what was encrypted before can never be read again. */
    private var keyGeneration = 1

    /** Stands in for TokenCipher: Base64, so the file holds nothing in the clear, under the key generation. */
    private val encrypt: (String) -> String = { plain ->
        check(answering) { "The keystore did not answer" }
        "$keyGeneration/" + Base64.getEncoder().encodeToString(plain.toByteArray())
    }
    private val decrypt: (String) -> Decrypted = { encrypted ->
        when {
            !answering -> Decrypted.Unavailable
            encrypted.substringBefore('/') != "$keyGeneration" -> Decrypted.Lost
            else -> Decrypted.Plain(String(Base64.getDecoder().decode(encrypted.substringAfter('/'))))
        }
    }

    private val catboxDeletion = Deletion(
        "https://catbox.moe/user/api.php",
        method = "POST",
        form = mapOf("reqtype" to "deletefiles", "userhash" to "catbox-hash", "files" to "a.png"),
    )
    private val imgurDeletion = Deletion(
        "https://api.imgur.com/3/image/deletehash",
        method = "DELETE",
        headers = mapOf("Authorization" to "Client-ID imgur-client-id"),
    )
    private val toCatbox = UploadedPicture("https://files.catbox.moe/a.png", catboxDeletion)

    private fun history(dir: File, scope: TestScope, keep: Int = UploadHistory.DEFAULT_KEEP) = UploadHistory(
        dir = dir,
        scope = scope,
        keep = { keep },
        makePreview = { _, target -> target.writeText("preview") },
        io = StandardTestDispatcher(scope.testScheduler),
        now = { clock++ },
        encrypt = encrypt,
        decrypt = decrypt,
    )

    private fun uploaded(n: Int) = UploadedPicture("https://kappalol.com/$n", null)

    private fun file(dir: File) = File(dir, "history.json")

    private fun assertNothingInTheClear(dir: File) {
        val text = file(dir).readText()
        listOf("catbox-hash", "imgur-client-id").forEach { assertFalse("$it is in the clear", text.contains(it)) }
    }

    @Test
    fun theNewestComesFirstAndOnlyTheNumberKeptStay() = runTest {
        val dir = folder.newFolder()
        val history = history(dir, this, keep = 10)
        repeat(12) { history.add(picture, uploaded(it), "kappalol.com") }

        val links = history.uploads.value.map { it.link }
        assertEquals((11 downTo 2).map { "https://kappalol.com/$it" }, links)
        // Only the ten kept have a preview left.
        assertEquals(10, dir.listFiles { f -> f.name.endsWith(".webp") }!!.size)
    }

    @Test
    fun fiftyStayUnlessToldOtherwise() = runTest {
        val dir = folder.newFolder()
        val history = UploadHistory(dir, this, makePreview = { _, target -> target.writeText("preview") }, io = StandardTestDispatcher(testScheduler))
        repeat(52) { history.add(picture, uploaded(it), "kappalol.com") }
        assertEquals(50, history.uploads.value.size)
    }

    @Test
    fun keepingFewerForgetsTheOldestAndTheirPreviews() = runTest {
        val dir = folder.newFolder()
        val history = history(dir, this, keep = 100)
        repeat(60) { history.add(picture, uploaded(it), "kappalol.com") }

        history.keepAtMost(10)
        assertEquals((59 downTo 50).map { "https://kappalol.com/$it" }, history.uploads.value.map { it.link })
        assertEquals(10, dir.listFiles { f -> f.name.endsWith(".webp") }!!.size)
        val again = history(dir, this)
        testScheduler.advanceUntilIdle()
        assertEquals(10, again.uploads.value.size)
    }

    @Test
    fun sizeCountsTheListAndPreviewsOnly() = runTest {
        val dir = folder.newFolder()
        File(dir, "uploaders.json").writeText("not part of the history")
        val history = history(dir, this)
        history.add(picture, uploaded(1), "kappalol.com")
        assertEquals(file(dir).length() + "preview".length, history.size())
    }

    @Test
    fun theListIsReadAgainAfterARestart() = runTest {
        val dir = folder.newFolder()
        history(dir, this).add(picture, uploaded(1), "catbox.moe")

        val again = history(dir, this)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("https://kappalol.com/1"), again.uploads.value.map { it.link })
        assertEquals("catbox.moe", again.uploads.value.single().site)
    }

    /** An upload right after the start must not push out the ones from before. */
    @Test
    fun anUploadBeforeTheListIsReadKeepsTheOlderOnes() = runTest {
        val dir = folder.newFolder()
        history(dir, this).add(picture, uploaded(1), "kappalol.com")

        val again = history(dir, this)
        again.add(picture, uploaded(2), "kappalol.com")
        assertEquals(listOf("https://kappalol.com/2", "https://kappalol.com/1"), again.uploads.value.map { it.link })
    }

    @Test
    fun removingTakesThePreviewAlong() = runTest {
        val dir = folder.newFolder()
        val history = history(dir, this)
        val upload = history.add(picture, uploaded(1), "kappalol.com")
        assertTrue(history.preview(upload).exists())

        history.remove(upload.id)
        assertTrue(history.uploads.value.isEmpty())
        assertFalse(history.preview(upload).exists())
    }

    @Test
    fun aPreviewThatCannotBeMadeLeavesTheLink() = runTest {
        val dir = folder.newFolder()
        val history = UploadHistory(dir, this, makePreview = { _, _ -> error("not a picture") }, io = StandardTestDispatcher(testScheduler))
        history.add(picture, uploaded(1), "kappalol.com")
        assertEquals(1, history.uploads.value.size)
    }

    @Test
    fun anUploadToKappaLolMovesToKappalolCom() {
        val old = RecentUpload("1", "https://kappa.lol/AbCdE", "kappa.lol", Deletion("https://kappa.lol/api/delete?key=k"), at = 0)
        val moved = UploadHistory.movedFromKappaLol(old)
        assertEquals("https://kappalol.com/AbCdE", moved.link)
        assertEquals(Deletion("https://kappalol.com/api/delete?key=k"), moved.deletion)
        val catbox = old.copy(link = "https://files.catbox.moe/a.png", deletion = null)
        assertEquals(catbox, UploadHistory.movedFromKappaLol(catbox))
    }

    @Test
    fun theKeysToDeleteWithAreStoredEncrypted() = runTest {
        val dir = folder.newFolder()
        val history = history(dir, this)
        val catbox = history.add(picture, toCatbox, "catbox.moe")
        val imgur = history.add(picture, UploadedPicture("https://i.imgur.com/b.png", imgurDeletion), "imgur.com")

        assertNothingInTheClear(dir)
        assertTrue("the link stays readable for older builds", file(dir).readText().contains("https://api.imgur.com/3/image/deletehash"))
        val again = history(dir, this)
        assertEquals(catboxDeletion, again.decryptedDeletion(catbox.id))
        assertEquals(imgurDeletion, again.decryptedDeletion(imgur.id))
    }

    /** Older versions kept the keys in the clear; the first read encrypts them, with nothing for the user to do. */
    @Test
    fun aListKeptInTheClearIsEncryptedOnFirstRead() = runTest {
        val dir = folder.newFolder()
        file(dir).writeText(AppJson.encodeToString(listOf(RecentUpload("1", toCatbox.link, "catbox.moe", catboxDeletion, at = 0))))

        val history = history(dir, this)
        testScheduler.advanceUntilIdle()
        assertNothingInTheClear(dir)
        assertEquals(catboxDeletion, history.decryptedDeletion("1"))
    }

    /** Rather than lose the keys an older version kept in the clear, the file waits for the keystore to answer. */
    @Test
    fun aListKeptInTheClearWaitsForTheKeystore() = runTest {
        val dir = folder.newFolder()
        val inClear = AppJson.encodeToString(listOf(RecentUpload("1", toCatbox.link, "catbox.moe", catboxDeletion, at = 0)))
        file(dir).writeText(inClear)
        answering = false

        val history = history(dir, this)
        testScheduler.advanceUntilIdle()
        assertEquals(inClear, file(dir).readText())
        answering = true
        history.add(picture, uploaded(2), "kappalol.com")
        assertNothingInTheClear(dir)
        assertEquals(catboxDeletion, history(dir, this).decryptedDeletion("1"))
    }

    /** An older build installed over this one writes the list back with the keys as it found them. */
    @Test
    fun anOlderBuildAddingToTheListKeepsTheEncryptedKeys() = runTest {
        val dir = folder.newFolder()
        val catbox = history(dir, this).add(picture, toCatbox, "catbox.moe")
        val olderBuildRead = AppJson.decodeFromString<List<RecentUpload>>(file(dir).readText())
        file(dir).writeText(AppJson.encodeToString(listOf(RecentUpload("2", "https://kappalol.com/2", "kappalol.com", at = 5)) + olderBuildRead))

        val history = history(dir, this)
        assertEquals(catboxDeletion, history.decryptedDeletion(catbox.id))
        assertEquals(listOf("https://kappalol.com/2", toCatbox.link), history.uploads.value.map { it.link })
    }

    @Test
    fun aKeyTheKeystoreDoesNotAnswerForIsTriedAgain() = runTest {
        val dir = folder.newFolder()
        val history = history(dir, this)
        val catbox = history.add(picture, toCatbox, "catbox.moe")

        answering = false
        assertNull(history.decryptedDeletion(catbox.id))
        assertNotNull("the picture can still be deleted later", history.uploads.value.single().deletion)
        answering = true
        assertEquals(catboxDeletion, history.decryptedDeletion(catbox.id))
    }

    @Test
    fun aLostKeyLeavesTheUploadForItsLink() = runTest {
        val dir = folder.newFolder()
        val history = history(dir, this)
        val catbox = history.add(picture, toCatbox, "catbox.moe")

        keyGeneration++
        assertNull(history.decryptedDeletion(catbox.id))
        val again = history(dir, this)
        testScheduler.advanceUntilIdle()
        assertEquals(toCatbox.link, again.uploads.value.single().link)
        assertNull("it can no longer be deleted from the list", again.uploads.value.single().deletion)
    }

    @Test
    fun aKeyTheKeystoreCannotEncryptIsNeverWrittenInTheClear() = runTest {
        val dir = folder.newFolder()
        val history = history(dir, this)
        answering = false
        val catbox = history.add(picture, toCatbox, "catbox.moe")

        assertNothingInTheClear(dir)
        assertEquals("kept until the next change", catboxDeletion, history.decryptedDeletion(catbox.id))
        answering = true
        history.add(picture, uploaded(2), "kappalol.com")
        assertNothingInTheClear(dir)
        assertEquals(catboxDeletion, history(dir, this).decryptedDeletion(catbox.id))
    }

    /** The list of an older version, which kept its previews as JPEGs. */
    private fun olderList(dir: File, vararg ids: String) {
        file(dir).writeText(AppJson.encodeToString(ids.map { RecentUpload(it, "https://kappalol.com/$it", "kappalol.com", at = 0) }))
        ids.forEach { File(dir, "$it.jpg").writeText("older preview") }
    }

    @Test
    fun aPreviewOfAnOlderVersionIsShownCountedAndDeleted() = runTest {
        val dir = folder.newFolder()
        olderList(dir, "1")
        val history = history(dir, this)
        val added = history.add(picture, uploaded(2), "kappalol.com")
        val older = history.uploads.value.last()

        assertEquals("${added.id}.webp", history.preview(added).name)
        assertEquals("1.jpg", history.preview(older).name)
        assertEquals(file(dir).length() + "preview".length + "older preview".length, history.size())
        history.remove("1")
        assertFalse(File(dir, "1.jpg").exists())
        assertTrue(history.preview(added).exists())
    }

    @Test
    fun thePreviewsAreKnownFromTheStartWithoutLookingOnTheDisk() = runTest {
        val dir = folder.newFolder()
        olderList(dir, "1", "2")
        File(dir, "2.webp").writeText("newer preview")
        val history = history(dir, this)
        testScheduler.advanceUntilIdle()
        dir.listFiles()!!.forEach { it.delete() }
        assertEquals(listOf("1.jpg", "2.webp"), history.uploads.value.map { history.preview(it).name })
    }

    @Test
    fun keepingFewerDeletesPreviewsOfAnOlderVersionToo() = runTest {
        val dir = folder.newFolder()
        olderList(dir, "1", "2")
        history(dir, this).keepAtMost(1)
        assertTrue(File(dir, "1.jpg").exists())
        assertFalse(File(dir, "2.jpg").exists())
    }

    @Test
    fun previewsWithoutAnUploadAreDeletedAtTheStart() = runTest {
        val dir = folder.newFolder()
        olderList(dir, "1")
        listOf("lost.jpg", "lost.webp", "uploaders.json", "history.json.part").forEach { File(dir, it).writeText("x") }

        history(dir, this)
        testScheduler.advanceUntilIdle()
        assertEquals(setOf("1.jpg", "history.json", "uploaders.json", "history.json.part"), dir.list()!!.toSet())
    }

    @Test
    fun aListThatCannotBeReadDeletesNoPreviews() = runTest {
        for (list in listOf("[{\"id\":", null)) {
            val dir = folder.newFolder()
            list?.let { file(dir).writeText(it) }
            listOf("1.jpg", "2.webp").forEach { File(dir, it).writeText("x") }

            history(dir, this)
            testScheduler.advanceUntilIdle()
            assertTrue("$list", File(dir, "1.jpg").exists() && File(dir, "2.webp").exists())
        }
    }
}
