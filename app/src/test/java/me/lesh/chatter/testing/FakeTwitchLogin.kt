package me.lesh.chatter.testing

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import me.lesh.chatter.auth.AuthRepository
import me.lesh.chatter.auth.Decrypted
import me.lesh.chatter.net.HelixApi
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStore
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.Security
import java.security.cert.Certificate
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import javax.crypto.spec.SecretKeySpec

/**
 * The real login with a Twitch that never leaves the computer. The token of a user is
 * `token-<user id>` and may do what [scopes] says; requests other than the login's are answered by
 * [answer], with 404 for null.
 */
class FakeTwitchLogin(private val scopes: Set<String> = emptySet(), private val answer: (Request) -> String? = { null }) {
    /** Every request, in order, the login's own included. */
    val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())

    /** The ids of users whose login Twitch has ended, as after a password change. */
    val ended: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    val http: OkHttpClient = OkHttpClient.Builder().addInterceptor(
        Interceptor { chain ->
            val request = chain.request()
            requests += request
            if (request.url.encodedPath == "/oauth2/validate") {
                val id = request.header("Authorization").orEmpty().substringAfter("token-")
                // https://dev.twitch.tv/docs/authentication/validate-tokens: 401 for a token that is no longer valid.
                if (id in ended) chain.answer("", 401)
                else chain.answer("""{"login":"${login(id)}","user_id":"$id","scopes":[${scopes.joinToString { "\"$it\"" }}]}""")
            } else {
                answer(request)?.let { chain.answer(it) } ?: chain.answer("", 404)
            }
        },
    ).build()

    val auth: AuthRepository
    val helix: HelixApi

    init {
        FakeKeystore.install()
        auth = AuthRepository(MemoryStore(), http, clearWebSession = {})
        helix = HelixApi(http, renew = auth::renewed) { auth.freshToken() }
        auth.helix = helix
    }

    /** Adds the account [userId] and makes it the active one. */
    suspend fun logIn(userId: String) = auth.addToken(token(userId)).getOrThrow()

    fun login(userId: String) = "user$userId"

    fun token(userId: String) = "token-$userId"
}

/** The login on top of [http], with tokens a test can read in [store]: the token with "enc:" in front. */
internal fun readableAuth(http: OkHttpClient, store: DataStore<Preferences> = MemoryStore()) = AuthRepository(
    store,
    http,
    encrypt = { "enc:$it" },
    decrypt = { Decrypted.Plain(it.removePrefix("enc:")) },
    clearWebSession = {},
)

/** Stands in for the Android Keystore, which the JVM has none of. */
internal object FakeKeystore {
    private const val NAME = "AndroidKeyStore"

    fun install() {
        if (Security.getProvider(NAME) == null) Security.addProvider(Registration)
    }

    // Android's Provider lacks the constructor that replaced this one.
    @Suppress("DEPRECATION")
    private object Registration : Provider(NAME, 1.0, "for tests") {
        private fun readResolve(): Any = Registration

        init {
            put("KeyStore.$NAME", OneKey::class.java.name)
        }
    }

    class OneKey : KeyStoreSpi() {
        private val key = SecretKeySpec(ByteArray(16), "AES")

        override fun engineGetEntry(alias: String, protParam: KeyStore.ProtectionParameter?) = KeyStore.SecretKeyEntry(key)
        override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
        override fun engineGetKey(alias: String, password: CharArray?): Key = key
        override fun engineContainsAlias(alias: String) = true
        override fun engineIsKeyEntry(alias: String) = true
        override fun engineIsCertificateEntry(alias: String) = false
        override fun engineSize() = 1
        override fun engineAliases(): Enumeration<String> = Collections.emptyEnumeration()
        override fun engineGetCertificateChain(alias: String): Array<Certificate>? = null
        override fun engineGetCertificate(alias: String): Certificate? = null
        override fun engineGetCertificateAlias(cert: Certificate): String? = null
        override fun engineGetCreationDate(alias: String): Date? = null
        override fun engineSetKeyEntry(alias: String, key: Key, password: CharArray?, chain: Array<Certificate>?) = Unit
        override fun engineSetKeyEntry(alias: String, key: ByteArray, chain: Array<Certificate>?) = Unit
        override fun engineSetCertificateEntry(alias: String, cert: Certificate) = Unit
        override fun engineDeleteEntry(alias: String) = Unit
        override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
    }
}
