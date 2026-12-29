package me.lesh.chatter.auth

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import me.lesh.chatter.debug.AppLog
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.UnrecoverableKeyException
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Result of decrypting a token; see [TokenCipher.open]. */
sealed interface Decrypted {
    data class Plain(val text: String) : Decrypted {
        /** Leaves out the token; see [Account.toString]. */
        override fun toString() = "Plain(‹redacted›)"
    }

    /** Can never be read again: the key is gone, or the text was not encrypted by us. */
    data object Lost : Decrypted

    /** The keystore did not answer this time; try again later. */
    data object Unavailable : Decrypted
}

/** Encrypts the logins' tokens and the upload sites' keys with a key that never leaves the Android Keystore. */
object TokenCipher : KeyedCipher(CipherKey(find = ::keystoreKey, create = ::newKeystoreKey))

private const val KEYSTORE = "AndroidKeyStore"
private const val ALIAS = "chatter_token_key"

private fun keystoreKey(): SecretKey? {
    val keystore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
    return (keystore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
}

/** Replaces the key under [ALIAS], and with it everything encrypted so far. */
private fun newKeystoreKey(): SecretKey {
    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
    generator.init(
        KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build(),
    )
    return generator.generateKey()
}

/**
 * The key behind [TokenCipher]. Logins and upload keys are encrypted from several threads; the lock
 * keeps two of them from each creating a key, where the second would make the first's text unreadable.
 */
internal class CipherKey(private val find: () -> SecretKey?, private val create: () -> SecretKey) {
    private val lock = Any()
    private var seen = false

    fun existing(): SecretKey? = synchronized(lock) { find()?.also { seen = true } }

    /**
     * Fails if the key is missing after it was there: that is a failed lookup, and a new key would
     * make everything encrypted so far unreadable.
     */
    fun getOrCreate(): SecretKey = synchronized(lock) {
        existing() ?: if (seen) throw KeyStoreException("The key was there before") else create().also { seen = true }
    }
}

/** [TokenCipher] with any key, for tests. */
open class KeyedCipher internal constructor(private val key: CipherKey) {
    fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key.getOrCreate()) }
        val out = cipher.iv + cipher.doFinal(plain.toByteArray())
        return Base64.getEncoder().encodeToString(out)
    }

    /**
     * Decrypts [encoded]. A lost key and an unavailable keystore are told apart: the keystore can
     * fail to answer right after boot, and treating that as lost would log the user out and drop
     * the inbox.
     *
     * Android reports a failed lookup as a missing key, so a missing one counts as unavailable. It
     * is never created here: a new key would make every stored login unreadable. If it is really
     * gone, the next [encrypt] creates one, and from then on the old text is [Decrypted.Lost].
     */
    fun open(encoded: String): Decrypted = try {
        val bytes = Base64.getDecoder().decode(encoded)
        val existing = key.existing()
        if (existing == null) {
            AppLog.w(TAG, "The keystore has no key to decrypt a token with; will try again")
            Decrypted.Unavailable
        } else {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, existing, GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
            Decrypted.Plain(String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES)))
        }
    } catch (e: Exception) {
        val lost = isForGood(e)
        // Class name only; the provider's message could contain the input.
        AppLog.w(TAG, "Could not decrypt a token (${e.javaClass.simpleName}); ${if (lost) "it is lost" else "will try again"}")
        if (lost) Decrypted.Lost else Decrypted.Unavailable
    }

    private fun isForGood(failure: Exception) = when (failure) {
        is AEADBadTagException, is KeyPermanentlyInvalidatedException, is UnrecoverableKeyException, is IllegalArgumentException -> true
        else -> false
    }

    /** The token, or null if it could not be read for whatever reason. */
    fun decrypt(encoded: String): String? = (open(encoded) as? Decrypted.Plain)?.text

    private companion object {
        const val TAG = "TokenCipher"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
