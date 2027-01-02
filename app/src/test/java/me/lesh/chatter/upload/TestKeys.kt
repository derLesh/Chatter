package me.lesh.chatter.upload

import me.lesh.chatter.auth.Decrypted
import java.util.Base64

/** Stands in for TokenCipher: Base64, so a file holds nothing in the clear, under the number of the key. */
internal class TestKeys {
    /** False while the keystore does not answer, as it may right after the phone starts. */
    var answering = true
    private var key = 1

    /** What was encrypted before can never be read again. */
    fun loseTheKey() {
        key++
    }

    fun encrypt(plain: String): String {
        check(answering) { "The keystore did not answer" }
        return "$key/" + Base64.getEncoder().encodeToString(plain.toByteArray())
    }

    fun decrypt(encrypted: String): Decrypted = when {
        !answering -> Decrypted.Unavailable
        encrypted.substringBefore('/') != "$key" -> Decrypted.Lost
        else -> Decrypted.Plain(String(Base64.getDecoder().decode(encrypted.substringAfter('/'))))
    }
}
