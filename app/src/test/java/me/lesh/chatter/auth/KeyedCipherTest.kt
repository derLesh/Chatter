package me.lesh.chatter.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyStoreException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** The token encryption with a keystore of the test's own, which like Android's replaces the key on every creation. */
class KeyedCipherTest {
    private class Keystore {
        @Volatile var key: SecretKey? = null
        @Volatile var created = 0
        @Volatile var broken = false

        var cipher = newCipher()
            private set

        fun restartApp() {
            cipher = newCipher()
        }

        private fun newCipher() = KeyedCipher(CipherKey(find = ::find, create = ::create))

        private fun find(): SecretKey? {
            check(!broken) { "Keystore not ready" }
            // As slow as the real one, so that threads really meet here.
            return key.also { Thread.sleep(2) }
        }

        private fun create(): SecretKey {
            created++
            return KeyGenerator.getInstance("AES").apply { init(128) }.generateKey().also { key = it }
        }
    }

    private val keystore = Keystore()

    @Test
    fun whatWasEncryptedIsReadAgain() {
        val secret = keystore.cipher.encrypt("oauth-tökén")
        assertEquals(Decrypted.Plain("oauth-tökén"), keystore.cipher.open(secret))
        assertEquals(1, keystore.created)
        assertTrue("on one line, as stored by earlier versions", '\n' !in keystore.cipher.encrypt("x".repeat(500)))
    }

    @Test
    fun threadsEncryptingForTheFirstTimeShareOneKey() {
        val threads = 8
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(threads)
        val secrets = List(threads) { i ->
            pool.submit<String> {
                start.await()
                keystore.cipher.encrypt("token $i")
            }
        }
        start.countDown()
        val read = secrets.map { keystore.cipher.open(it.get(10, TimeUnit.SECONDS)) }
        pool.shutdown()
        assertEquals(1, keystore.created)
        assertEquals(List(threads) { Decrypted.Plain("token $it") }, read)
    }

    @Test
    fun readingNeverCreatesAKey() {
        val secret = keystore.cipher.encrypt("token")
        val key = keystore.key
        keystore.key = null
        assertEquals("the lookup may have failed, so the login is kept", Decrypted.Unavailable, keystore.cipher.open(secret))
        assertNull(keystore.key)
        assertEquals(1, keystore.created)
        keystore.key = key
        assertEquals(Decrypted.Plain("token"), keystore.cipher.open(secret))
    }

    /** Android reports a failed lookup as a missing key, and a new one would replace it. */
    @Test
    fun aKeyThatWasThereIsNeverReplaced() {
        val secret = keystore.cipher.encrypt("token")
        keystore.restartApp()
        assertEquals(Decrypted.Plain("token"), keystore.cipher.open(secret))
        val key = keystore.key
        keystore.key = null
        assertThrows(KeyStoreException::class.java) { keystore.cipher.encrypt("a renewed login") }
        assertEquals(1, keystore.created)
        keystore.key = key
        assertEquals(Decrypted.Plain("token"), keystore.cipher.open(secret))
    }

    @Test
    fun aKeystoreThatDoesNotAnswerIsAskedAgainLater() {
        val secret = keystore.cipher.encrypt("token")
        keystore.broken = true
        assertEquals(Decrypted.Unavailable, keystore.cipher.open(secret))
        keystore.broken = false
        assertEquals(Decrypted.Plain("token"), keystore.cipher.open(secret))
    }

    @Test
    fun whatAnotherKeyEncryptedOrIsNoTokenIsLost() {
        val secret = keystore.cipher.encrypt("token")
        keystore.key = null
        keystore.restartApp()
        keystore.cipher.encrypt("a new login")
        assertEquals(Decrypted.Lost, keystore.cipher.open(secret))
        assertEquals(Decrypted.Lost, keystore.cipher.open("not base64!"))
        assertEquals(Decrypted.Lost, keystore.cipher.open("QUJD"))
    }
}
