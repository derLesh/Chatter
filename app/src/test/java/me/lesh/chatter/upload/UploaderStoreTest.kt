package me.lesh.chatter.upload

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.auth.Decrypted
import me.lesh.chatter.net.AppJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Base64

/** The keys of the upload sites: encrypted on the phone, taken over from older versions, kept through keystore trouble. */
@OptIn(ExperimentalCoroutinesApi::class)
class UploaderStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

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

    private val own = CustomUploader(
        "mine",
        UploadHost("https://img.example/upload", "file", "link", headers = mapOf("Authorization" to "Bearer own-token")),
    )
    private val withKeys = UploaderSetup(custom = listOf(own), keys = mapOf("imgur.com" to "imgur-client-id", "catbox.moe" to "catbox-hash"))
    private val secrets = listOf("imgur-client-id", "catbox-hash", "own-token")

    private fun file() = folder.root.resolve("uploaders.json")

    private fun store(file: File, scope: TestScope) =
        UploaderStore(file, scope.backgroundScope, io = StandardTestDispatcher(scope.testScheduler), encrypt = encrypt, decrypt = decrypt)

    private fun assertNothingInTheClear(file: File) {
        val text = file.readText()
        secrets.forEach { assertFalse("$it is in the clear", text.contains(it)) }
    }

    @Test
    fun keysAndHeadersAreStoredEncrypted() = runTest {
        val file = file()
        store(file, this).update { withKeys }

        assertNothingInTheClear(file)
        assertTrue("the site itself stays readable", file.readText().contains("https://img.example/upload"))
        assertEquals(withKeys, store(file, this).stored())
    }

    /** Older versions kept the keys in the clear; the first read encrypts them, with nothing for the user to do. */
    @Test
    fun aFileKeptInTheClearIsEncryptedOnFirstRead() = runTest {
        val file = file().apply { writeText(AppJson.encodeToString(withKeys)) }

        assertEquals(withKeys, store(file, this).stored())
        assertNothingInTheClear(file)
        assertEquals(withKeys, store(file, this).stored())
    }

    /**
     * An older build, as other work installs one now and then, takes the encrypted values for keys
     * and writes them back as they are. A key it adds in the clear is encrypted on the next read.
     */
    @Test
    fun anOlderBuildEditingTheFileKeepsTheEncryptedKeys() = runTest {
        val file = file()
        store(file, this).update { withKeys }

        val other = CustomUploader("other", UploadHost("https://other.example/upload", "file", "", headers = mapOf("X-Key" to "other-key")))
        val asOlderBuildsReadIt = AppJson.decodeFromString<UploaderSetup>(file.readText())
        file.writeText(AppJson.encodeToString(asOlderBuildsReadIt.copy(custom = asOlderBuildsReadIt.custom + other)))

        assertEquals(withKeys.copy(custom = withKeys.custom + other), store(file, this).stored())
        assertFalse(file.readText().contains("other-key"))
    }

    /** Right after the phone starts the keystore may not answer: the sites show, and a change meanwhile loses no key. */
    @Test
    fun keysTheKeystoreDoesNotAnswerForAreKept() = runTest {
        val file = file()
        store(file, this).update { withKeys }

        answering = false
        val store = store(file, this)
        val waiting = store.stored()
        assertEquals(mapOf("Authorization" to ""), waiting.custom.single().host.headers)
        assertNull("Imgur waits for its Client-ID", waiting.target("imgur.com"))
        assertNull("the user's own site waits for its header", waiting.target("mine"))

        // Saving the Imgur sheet as shown takes back a key the user could not see.
        val second = CustomUploader("second", UploadHost("https://second.example/upload", "file", "link"))
        store.update { it.copy(custom = it.custom + second, keys = it.keys - "imgur.com") }

        answering = true
        val all = withKeys.copy(custom = withKeys.custom + second)
        assertEquals(all, store.stored())
        assertEquals(all, store(file, this).stored())
    }

    @Test
    fun aKeyGivenAgainWhileTheOldOneWaitsReplacesIt() = runTest {
        val file = file()
        store(file, this).update { withKeys }

        answering = false
        val store = store(file, this)
        store.update { it.copy(keys = it.keys + ("imgur.com" to "new-client-id")) }

        answering = true
        val replaced = withKeys.copy(keys = withKeys.keys + ("imgur.com" to "new-client-id"))
        assertEquals(replaced, store.stored())
        assertEquals(replaced, store(file, this).stored())
    }

    /** The settings only watch the setup, so a screen starting to show it is when the keystore is asked again. */
    @Test
    fun aScreenShowingTheSitesAsksTheKeystoreAgain() = runTest {
        val file = file()
        store(file, this).update { withKeys }

        answering = false
        val store = store(file, this)
        assertEquals(emptyMap<String, String>(), store.stored().keys)

        answering = true
        val shown = mutableListOf<UploaderSetup>()
        backgroundScope.launch { store.setup.collect { shown += it } }
        runCurrent()
        assertEquals(withKeys, shown.last())
    }

    /** With the keystore's key gone the sites stay, and only want their key again. */
    @Test
    fun aLostKeyLeavesItsSiteForANewOne() = runTest {
        val file = file()
        store(file, this).update { withKeys }

        keyGeneration++
        val store = store(file, this)
        val left = store.stored()
        assertEquals(emptyMap<String, String>(), left.keys)
        assertEquals(own.host.copy(headers = mapOf("Authorization" to "")), left.custom.single().host)
        assertNull("it waits for its header again", left.target("mine"))
        assertFalse("the lost values left the file", file.readText().contains(UploaderSecrets.MARK))

        store.update { it.copy(custom = listOf(own)) }
        assertEquals(UploaderSetup(custom = listOf(own)), store(file, this).stored())
    }

    @Test
    fun aKeyTheKeystoreCannotEncryptIsNeverWrittenInTheClear() = runTest {
        val file = file()
        val store = store(file, this)

        answering = false
        store.update { it.copy(keys = mapOf("catbox.moe" to "catbox-hash")) }
        assertEquals("catbox-hash", store.setup.value.keys["catbox.moe"])
        assertFalse(file.exists())

        answering = true
        store.stored()
        assertNothingInTheClear(file)
        assertEquals(mapOf("catbox.moe" to "catbox-hash"), store(file, this).stored().keys)
    }
}
