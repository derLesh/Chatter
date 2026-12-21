package me.lesh.chatter.auth

import androidx.core.net.toUri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import me.lesh.chatter.BuildConfig
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.net.HttpException
import me.lesh.chatter.net.fetch
import me.lesh.chatter.net.postForm
import me.lesh.chatter.util.runCatchingCancellable
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.UUID

data class Account(
    val login: String,
    val userId: String,
    val token: String,
    val refreshToken: String?,
    /** Epoch millis when [token] expires. */
    val expiresAt: Long,
    /** Kept with the login, so the switcher and the settings show them at once and offline. */
    val displayName: String = "",
    val avatarUrl: String = "",
    /** When Twitch created the account (ISO 8601); empty until known. */
    val createdAt: String = "",
    /** "partner", "affiliate" or "". */
    val broadcasterType: String = "",
    /** How many channels it follows; null until Twitch said. */
    val following: Int? = null,
    /** What [token] may do; null for accounts stored before scopes were kept. */
    val scopes: Set<String>? = null,
) {
    /** The display name, or the login if Twitch has none. */
    val name: String get() = displayName.ifEmpty { login }

    /** What Chatter uses that this login was not given; see [TwitchScopes.missing]. */
    val missingScopes: Set<String> get() = TwitchScopes.missing(scopes)

    /**
     * Leaves out the tokens, so an account printed into a log or a crash report gives nothing away.
     */
    override fun toString(): String =
        "Account(login=$login, userId=$userId, token=$REDACTED, refreshToken=${refreshToken?.let { REDACTED }}, " +
            "expiresAt=$expiresAt, displayName=$displayName, scopes=$scopes)"

    private companion object {
        const val REDACTED = "‹redacted›"
    }
}

/** A token made for another app's client ID; Helix would refuse every call made with it. */
class ForeignTokenException(clientId: String) : IllegalStateException("Token belongs to client $clientId")

/** The account a pasted token would log in; [alreadyAdded] when it is one of the accounts here. */
data class TokenOwner(val login: String, val displayName: String, val avatarUrl: String, val alreadyAdded: Boolean)

sealed interface AuthState {
    data object Loading : AuthState
    data object LoggedOut : AuthState

    /**
     * Reading without an account. Twitch lets anyone read chat; writing, whispers and everything
     * else in Helix need a login.
     */
    data object Guest : AuthState
    data class LoggedIn(val account: Account) : AuthState
}

/**
 * Twitch login through the implicit OAuth flow in a WebView: Twitch redirects to
 * `http://localhost#access_token=...` and the WebView catches it. These tokens cannot be refreshed;
 * once Twitch rejects one, the account moves to [ended] until the user logs in again. Accounts from
 * the old device code login still have a refresh token, which [refresh] renews.
 *
 * Several accounts can be logged in. [state] is the active one, the others wait in [accounts].
 */
class AuthRepository(
    private val store: DataStore<Preferences>,
    private val http: OkHttpClient,
    private val encrypt: (String) -> String = TokenCipher::encrypt,
    private val decrypt: (String) -> Decrypted = TokenCipher::open,
    private val clearWebSession: suspend () -> Unit = WebSession::clear,
    private val writeSaved: suspend (suspend (Preferences) -> Preferences) -> Preferences = { transform ->
        store.updateData(transform)
    },
) {
    private val _state = MutableStateFlow<AuthState>(AuthState.Loading)
    val state: StateFlow<AuthState> = _state

    private val _accounts = MutableStateFlow<List<Account>>(emptyList())
    /** Every logged-in account, the active one included, in the order they were added. */
    val accounts: StateFlow<List<Account>> = _accounts

    /**
     * Accounts the keystore would not decrypt at start. They are written back unchanged by
     * [persist] and tried again on the next start.
     */
    private var unreadable: List<StoredAccount> = emptyList()

    private val _ended = MutableStateFlow<List<EndedLogin>>(emptyList())
    /** Accounts whose login ended without the user logging out; see [EndedLogin]. */
    val ended: StateFlow<List<EndedLogin>> = _ended

    private val _loginEnded = MutableSharedFlow<EndedLogin>(extraBufferCapacity = 8)
    /** Each login the moment it ends, after the next account took over. */
    val loginEnded: SharedFlow<EndedLogin> = _loginEnded

    private val _knownUserIds = MutableStateFlow<List<String>>(emptyList())
    /** Every account on the phone, the [unreadable] and [ended] ones included. */
    val knownUserIds: StateFlow<List<String>> = _knownUserIds

    private val _removed = MutableStateFlow<Set<String>>(emptySet())
    /**
     * Accounts the user logged out of or removed whose data is still to be deleted; report back
     * with [dataDeleted]. Only these lose their data. An account that is merely missing, e.g.
     * because the stored list cannot be read, keeps it for the next login.
     */
    val removed: StateFlow<Set<String>> = _removed

    private val _sessionExpired = MutableStateFlow(false)
    /** True when the last login ended on its own, so the login screen can say why it is back. */
    val sessionExpired: StateFlow<Boolean> = _sessionExpired

    /** Set by AppContainer; Helix and Auth need each other. */
    lateinit var helix: HelixApi

    private val refreshLock = Mutex()

    /** Held for every short change to the account list. */
    private val writeLock = Mutex()

    /** Serializes logging an account back in against deleting its old data. */
    private val deletionLock = Mutex()

    /** Deletes [userIds]' data with [bound], serialized against logging the same account back in. */
    internal suspend fun deleteRemoved(userIds: Set<String>, bound: AccountBound): Boolean = deletionLock.withLock {
        if (userIds.any { id -> _accounts.value.any { it.userId == id } }) return@withLock true
        if (!bound.forget(userIds)) return@withLock false
        writeLock.withLock {
            val removed = _removed.value
            try {
                _removed.value = removed - userIds
                persist()
                true
            } catch (e: Throwable) {
                _removed.value = removed
                throw e
            }
        }
    }

    private var activeId: String? = null

    /** Not stored: the first refresh after a start always asks Twitch. */
    private var profilesRefreshedAt = 0L

    val account: Account? get() = (state.value as? AuthState.LoggedIn)?.account
    val token: String? get() = account?.token

    /** Whether there is a chat to read: an account is logged in, or a guest is reading. */
    val canRead: Boolean get() = state.value.let { it is AuthState.LoggedIn || it is AuthState.Guest }

    /**
     * Reading as a guest while no account is logged in. Logging in ends it, so logging that account
     * out leads to the login screen and not back into the chat.
     */
    private var guest = false

    /** Loads the stored accounts and refreshes tokens where needed. Call once at start. */
    suspend fun restore() {
        val p = store.data.first()
        val stored = AccountStore.decode(p[ACCOUNTS_KEY])
        if (stored.isEmpty() && p[ACCOUNTS_KEY] != null) AppLog.e(TAG, "The stored accounts could not be read")
        // Older versions stored a single account in keys of its own. It becomes the first list
        // entry; the old keys are removed on the next write.
        val migrated = stored.isEmpty()
        val read = decryptAll(if (migrated) listOfNotNull(legacyAccount(p)) else stored)
        val accounts = read.readable
        writeLock.withLock {
            _accounts.value = accounts
            unreadable = read.unreadable
            val lost = read.lost.map { EndedLogin(it.login, it.userId, it.displayName, it.avatarUrl) }
            _ended.value = (AccountStore.decodeEnded(p[ENDED_KEY]) + lost).distinctBy { it.userId }
            _removed.value = AccountStore.decodeQueue(p[REMOVED_KEY]).toSet()
            activeId = AccountStore.activeIn(accounts.map { it.userId }, p[ACTIVE_KEY])
            guest = p[GUEST_KEY] == true
            // Optimistically, so the chat can connect right away, also offline.
            publish()
            if (migrated && accounts.isNotEmpty() || lost.isNotEmpty()) persist()
        }
        // Tokens from a logout that happened offline.
        revokePending()
        if (activeId == null) return
        freshToken()
        refreshProfiles()
        learnScopes()
    }

    /**
     * Asks Twitch for the scopes of accounts stored before scopes were kept, so the account page
     * can point out missing ones. Until then such an account may try every command.
     */
    private suspend fun learnScopes() {
        for (acc in _accounts.value.filter { it.scopes == null }) {
            val granted = runCatchingCancellable { helix.validate(acc.token).scopes.toSet() }.getOrNull() ?: continue
            writeLock.withLock {
                val at = _accounts.value.indexOfFirst { it.userId == acc.userId && it.token == acc.token }
                if (at < 0) return@withLock
                _accounts.value = _accounts.value.toMutableList().also { it[at] = it[at].copy(scopes = granted) }
                persist()
                publish()
            }
        }
    }

    /** See [AccountStore.readAll]. */
    private suspend fun decryptAll(stored: List<StoredAccount>): AccountStore.Read<Account> {
        val read = AccountStore.readAll(stored, wait = { attempt -> delay(DECRYPT_RETRY_MS * attempt) }) { it.decrypted() }
        if (read.unreadable.isNotEmpty()) AppLog.w(TAG, "Keeping ${read.unreadable.size} account(s) unread until the keystore answers")
        return read
    }

    /** The one account an older version of the app stored, or null if there was none. */
    private fun legacyAccount(p: Preferences): StoredAccount? {
        val token = p[TOKEN_KEY] ?: return null
        val login = p[LOGIN_KEY] ?: return null
        val userId = p[USER_ID_KEY] ?: return null
        return StoredAccount(login, userId, token, p[REFRESH_KEY], p[EXPIRES_KEY] ?: 0L)
    }

    // ---- WebView login (implicit flow) -----------------------------------------------------

    /**
     * [forceVerify] makes Twitch ask who is logging in even if its session already knows. Needed
     * for adding a second account; otherwise Twitch returns a token for the account already logged
     * in.
     */
    fun authorizeUrl(forceVerify: Boolean = false): String {
        val state = UUID.randomUUID().toString()
        return "https://id.twitch.tv/oauth2/authorize".toUri().buildUpon()
            .appendQueryParameter("response_type", "token")
            .appendQueryParameter("client_id", BuildConfig.TWITCH_CLIENT_ID)
            .appendQueryParameter("redirect_uri", REDIRECT_URI)
            .appendQueryParameter("scope", TwitchScopes.ALL.joinToString(" "))
            .appendQueryParameter("state", state)
            .apply { if (forceVerify) appendQueryParameter("force_verify", "true") }
            .build().toString()
    }

    /**
     * Handles the redirect `http://localhost#access_token=...&state=...` for the login page that
     * opened [authorizeUrl]. Returns null if [url] is not our redirect, otherwise whether the login
     * succeeded.
     *
     * The state is read from [authorizeUrl], not kept here: the screen saves that address and loads
     * it again when the phone turns, or when Android ended the app while the user fetched Twitch's
     * code from their mail. Twitch then answers with the same state once more.
     */
    suspend fun handleRedirect(url: String, authorizeUrl: String): Result<Unit>? {
        if (!LoginUrls.isRedirect(url)) return null
        val expected = LoginUrls.stateOf(authorizeUrl)
        val params = LoginUrls.answer(url)
        params["error"]?.let { return Result.failure(IllegalStateException(params["error_description"] ?: it)) }
        if (expected == null || params["state"] != expected) return Result.failure(IllegalStateException("State mismatch"))
        val token = params["access_token"] ?: return Result.failure(IllegalStateException("No token"))
        return addToken(token)
    }

    /**
     * Logs in with a token pasted by hand, for when Twitch's login page does not load in the app.
     * Null when [text] holds no token.
     */
    suspend fun addPastedToken(text: String): Result<Unit>? {
        val token = PastedToken.read(text) ?: return null
        return addToken(token, requireClient = BuildConfig.TWITCH_CLIENT_ID)
    }

    /**
     * Whose token [text] holds, shown before it logs in. Null when [text] holds no token. The
     * picture and display name are left empty when Twitch does not hand them out.
     */
    suspend fun ownerOfPasted(text: String): Result<TokenOwner>? {
        val token = PastedToken.read(text) ?: return null
        return runCatchingCancellable {
            val v = helix.validate(token)
            if (v.clientId != BuildConfig.TWITCH_CLIENT_ID) throw ForeignTokenException(v.clientId)
            val user = runCatchingCancellable { helix.userOf(token) }.getOrNull()
            TokenOwner(
                login = v.login,
                displayName = user?.displayName ?: v.login,
                avatarUrl = user?.profileImageUrl.orEmpty(),
                alreadyAdded = _accounts.value.any { it.userId == v.userId },
            )
        }
    }

    /**
     * Whose [token] is, so the app can ask before a token from a link logs in. Fails with
     * [ForeignTokenException] for a token of another app, like [addPastedToken] would.
     */
    suspend fun ownerOf(token: String): Result<String> = runCatchingCancellable {
        val v = helix.validate(token)
        if (v.clientId != BuildConfig.TWITCH_CLIENT_ID) throw ForeignTokenException(v.clientId)
        v.login
    }

    /** Logs in with a token from a link, once the user said yes to [ownerOf]'s account. */
    suspend fun addLinkedToken(token: String): Result<Unit> = addToken(token, requireClient = BuildConfig.TWITCH_CLIENT_ID)

    /**
     * Revokes a token from a link the user said no to. A token an account here already uses
     * stays, since the same link may have been opened twice.
     */
    suspend fun discardLinkedToken(token: String) {
        if (_accounts.value.any { it.token == token }) return
        queueRevoke(listOf(token))
        revokePending()
    }

    /**
     * Logs in with [token]. Internal for the debug build's DevLogin, which hands in tokens from
     * outside.
     * [requireClient]: a token made for another client ID fails every Helix call, so it is refused.
     */
    internal suspend fun addToken(token: String, requireClient: String? = null): Result<Unit> {
        val account = runCatchingCancellable {
            val v = helix.validate(token)
            if (requireClient != null && v.clientId != requireClient) throw ForeignTokenException(v.clientId)
            // expires_in == 0 means the token does not expire on its own.
            val expiresAt = if (v.expiresIn > 0) System.currentTimeMillis() + v.expiresIn * 1000L else Long.MAX_VALUE
            Account(v.login, v.userId, token, refreshToken = null, expiresAt = expiresAt, scopes = v.scopes.toSet())
        }.getOrElse { return Result.failure(it) }
        // Once the account is there, the page that logged it in closes and takes its coroutine along.
        return withContext(NonCancellable) {
            val saved = runCatchingCancellable { saveAccount(account) }
            // Afterwards, so a failed picture download cannot fail the login.
            if (saved.isSuccess) refreshProfiles()
            saved
        }
    }

    // ---- Reading as a guest -------------------------------------------------------------------

    /** Reads chats without an account until one is added; see [AuthState.Guest]. */
    suspend fun continueAsGuest() = setGuest(true)

    /** Back to the login screen. The channels stay. */
    suspend fun leaveGuest() = setGuest(false)

    private suspend fun setGuest(on: Boolean) {
        writeLock.withLock {
            guest = on
            markAllEndedSeen()
            persist()
            publish()
        }
    }

    // ---- Several accounts ---------------------------------------------------------------------

    /** Makes [userId] the active account. Does nothing for an unknown one. */
    suspend fun switchTo(userId: String) {
        writeLock.withLock {
            if (userId == activeId || _accounts.value.none { it.userId == userId }) return
            AppLog.i(TAG, "Switched to another account (${_accounts.value.size} on this phone)")
            activeId = userId
            persist()
            publish()
        }
        freshToken()
        refreshProfiles()
    }

    /** Logs the active account out; see [remove]. */
    suspend fun logout() {
        remove(activeId ?: return)
    }

    /**
     * Takes an account off the phone, logged in or [ended], and revokes its tokens: WebView tokens
     * stay valid for months otherwise. If it was the active one, the next account takes over.
     */
    suspend fun remove(userId: String) {
        writeLock.withLock {
            if (_accounts.value.none { it.userId == userId } && _ended.value.none { it.userId == userId }) return
            val accounts = _accounts.value
            val ended = _ended.value
            val removed = _removed.value
            val active = activeId
            val current = accounts.firstOrNull { it.userId == userId }
            val revoke = withContext(Dispatchers.IO) {
                listOfNotNull(current?.token, current?.refreshToken).map(encrypt)
            }
            try {
                takeOut(userId)
                _ended.value = ended.filter { it.userId != userId }
                _removed.value = removed + userId
                AppLog.i(TAG, "Removed ${if (current == null) "an ended login" else AppLog.user(current.login)}, ${_accounts.value.size} account(s) left")
                persist(revoke)
                publish()
            } catch (e: Throwable) {
                _accounts.value = accounts
                _ended.value = ended
                _removed.value = removed
                activeId = active
                throw e
            }
        }
        // Twitch's WebView session would log the next person straight back in. It cannot be told
        // which account it belongs to, so it is cleared whenever an account goes.
        clearWebSession()
        revokePending()
    }

    /**
     * Moves [acc] to [ended]. False when the account no longer holds that token: logged in anew
     * since, it has a working one.
     */
    private suspend fun end(acc: Account): Boolean {
        writeLock.withLock {
            if (_accounts.value.none { it.userId == acc.userId && it.token == acc.token }) return false
            takeOut(acc.userId)
            val ended = EndedLogin(acc.login, acc.userId, acc.displayName, acc.avatarUrl)
            _ended.value = _ended.value.filter { it.userId != acc.userId } + ended
            AppLog.i(TAG, "Twitch ended the login of ${AppLog.user(acc.login)}, ${_accounts.value.size} account(s) left")
            persist()
            publish()
            _loginEnded.tryEmit(ended)
        }
        clearWebSession()
        return true
    }

    /**
     * Takes [userId] out of the logged-in accounts, with the next one taking over; call while
     * holding [writeLock].
     */
    private fun takeOut(userId: String): Account? {
        val gone = _accounts.value.firstOrNull { it.userId == userId } ?: return null
        _accounts.value -= gone
        if (activeId == userId) activeId = _accounts.value.firstOrNull()?.userId
        return gone
    }

    /** The user was told that this login ended. */
    suspend fun markEndedSeen(userId: String) {
        writeLock.withLock {
            _ended.value = _ended.value.map { if (it.userId == userId) it.copy(seen = true) else it }
            persist()
        }
    }

    /** Call while holding [writeLock]. */
    private fun markAllEndedSeen() {
        _ended.value = _ended.value.map { it.copy(seen = true) }
    }

    // ---- Revoking tokens --------------------------------------------------------------------

    private val revokeLock = Mutex()

    /**
     * Queues [tokens] for revoking, encrypted. Stored before the first attempt, so an offline
     * logout or a killed process still revokes them on the next start.
     */
    private suspend fun queueRevoke(tokens: List<String>) {
        if (tokens.isEmpty()) return
        val encrypted = withContext(Dispatchers.IO) { tokens.map(encrypt) }
        store.edit { p ->
            p[REVOKE_KEY] = AccountStore.encodeQueue(AccountStore.decodeQueue(p[REVOKE_KEY]) + encrypted)
        }
    }

    /** Revokes what Twitch can be reached for and keeps the rest queued. */
    suspend fun revokePending() = revokeLock.withLock {
        val queued = AccountStore.decodeQueue(store.data.first()[REVOKE_KEY])
        if (queued.isEmpty()) return@withLock
        // A token that cannot be decrypted cannot be revoked either. One the keystore did not
        // answer for stays queued.
        val left = queued.filter { encrypted ->
            when (val t = withContext(Dispatchers.IO) { decrypt(encrypted) }) {
                is Decrypted.Plain -> !revoke(t.text)
                Decrypted.Lost -> false
                Decrypted.Unavailable -> true
            }
        }
        store.edit { p ->
            // Tokens queued while this ran stay queued.
            val now = AccountStore.decodeQueue(p[REVOKE_KEY]) - queued.toSet() + left
            if (now.isEmpty()) p.remove(REVOKE_KEY) else p[REVOKE_KEY] = AccountStore.encodeQueue(now)
        }
    }

    /**
     * Revokes [token] at Twitch. True when it is gone (revoked, or already invalid: Twitch answers
     * 400), false when it should be tried again.
     */
    private suspend fun revoke(token: String): Boolean = try {
        val body = FormBody.Builder()
            .add("client_id", BuildConfig.TWITCH_CLIENT_ID)
            .add("token", token)
            .build()
        http.fetch(Request.Builder().url("https://id.twitch.tv/oauth2/revoke").post(body).build())
        true
    } catch (e: HttpException) {
        e.code == 400 || e.code == 404
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    /**
     * Fills in the profiles of all accounts with one request, and the follow count of the active
     * one, and stores them. Only the active account's token may ask for its follows.
     */
    suspend fun refreshProfiles() {
        val logins = _accounts.value.map { it.login }
        if (logins.isEmpty()) return
        val byId = runCatchingCancellable { helix.users(logins) }.getOrNull()?.associateBy { it.id } ?: return
        val activeUserId = account?.userId
        val following = activeUserId?.let { id -> runCatchingCancellable { helix.followedCount(id) }.getOrNull() }
        profilesRefreshedAt = System.currentTimeMillis()
        writeLock.withLock {
            val updated = _accounts.value.map { acc ->
                val profiled = byId[acc.userId]?.let {
                    acc.copy(
                        displayName = it.displayName,
                        avatarUrl = it.profileImageUrl,
                        createdAt = it.createdAt,
                        broadcasterType = it.broadcasterType,
                    )
                } ?: acc
                if (acc.userId == activeUserId && following != null) profiled.copy(following = following) else profiled
            }
            if (updated == _accounts.value) return
            _accounts.value = updated
            persist()
            publish()
        }
    }

    /** [refreshProfiles], unless that ran less than [PROFILE_MAX_AGE_MS] ago. */
    suspend fun refreshProfilesIfStale() {
        if (System.currentTimeMillis() - profilesRefreshedAt < PROFILE_MAX_AGE_MS) return
        refreshProfiles()
    }

    // ---- Token maintenance ------------------------------------------------------------------

    /**
     * A token valid for at least a few more minutes, refreshed if needed. The old token if
     * refreshing is not possible right now, e.g. offline.
     */
    suspend fun freshToken(): String? {
        val acc = account ?: return null
        if (acc.refreshToken == null || acc.expiresAt - System.currentTimeMillis() > REFRESH_MARGIN_MS) return acc.token
        refresh(acc)
        return account?.token
    }

    /**
     * Gets a working token now: a new one with the refresh token, otherwise the old one if Twitch
     * still accepts it. False when the login is over, which moves the account to [ended].
     */
    suspend fun refresh(expected: Account? = account): Boolean = refreshLock.withLock {
        val acc = account ?: return false
        // Another caller refreshed while we waited for the lock.
        if (expected != null && acc.token != expected.token) return true
        // The user may switch accounts while Twitch answers, so every outcome names this account
        // rather than whichever is active by then.
        val refreshToken = acc.refreshToken ?: return !endIfRefused(acc)
        AppLog.d(TAG, "Renewing the login, ${(acc.expiresAt - System.currentTimeMillis()) / 60_000} min left on it")
        try {
            val t = http.postForm<TokenResponse>(
                "https://id.twitch.tv/oauth2/token",
                mapOf(
                    "client_id" to BuildConfig.TWITCH_CLIENT_ID,
                    "grant_type" to "refresh_token",
                    "refresh_token" to refreshToken,
                ),
            )
            val renewed = acc.copy(
                token = t.accessToken,
                refreshToken = t.refreshToken ?: acc.refreshToken,
                expiresAt = System.currentTimeMillis() + t.expiresIn * 1000L,
            )
            if (replaceRenewed(acc, renewed)) {
                AppLog.i(TAG, "Login renewed, valid for ${t.expiresIn / 60} min")
            } else {
                AppLog.i(TAG, "Login renewed for an account removed in the meantime, revoking it")
                queueRevoke(listOfNotNull(renewed.token, renewed.refreshToken))
                revokePending()
            }
            true
        } catch (e: HttpException) {
            AppLog.w(TAG, "Renewing the login failed: HTTP ${e.code}")
            if (e.code == 400 || e.code == 401) !endIfRefused(acc) else true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "Renewing the login failed, trying again later", e)
            true // offline, try again later
        }
    }

    /**
     * Ends the login of [acc] if Twitch says its token is over. The chat refusing it once is not
     * enough, and no answer, e.g. offline, is no refusal.
     */
    private suspend fun endIfRefused(acc: Account): Boolean {
        val failure = runCatchingCancellable { helix.validate(acc.token) }.exceptionOrNull()
        if ((failure as? HttpException)?.code == 401) return end(acc)
        AppLog.w(TAG, if (failure == null) "Twitch still accepts the login" else "Could not ask Twitch about the login, keeping it", failure)
        return false
    }

    /**
     * Puts [renewed] in place of [before], unless that account was removed or got other tokens
     * while the refresh ran. False when nothing was replaced. Twitch retires the old tokens itself.
     */
    private suspend fun replaceRenewed(before: Account, renewed: Account): Boolean = writeLock.withLock {
        val at = _accounts.value.indexOfFirst { it.userId == before.userId && it.token == before.token }
        if (at < 0) return@withLock false
        _accounts.value = _accounts.value.toMutableList().also { it[at] = renewed }
        persist()
        publish()
        true
    }

    /**
     * Adds [account] and makes it the active one. Logged into again, an account that is already
     * here has its old tokens revoked.
     */
    private suspend fun saveAccount(account: Account) {
        val replaced = deletionLock.withLock {
            writeLock.withLock {
                val accounts = _accounts.value
                val ended = _ended.value
                val removed = _removed.value
                val active = activeId
                val guestBefore = guest
                val at = accounts.indexOfFirst { it.userId == account.userId }
                val before = accounts.getOrNull(at)
                val revoke = if (before != null && before.token != account.token) {
                    withContext(Dispatchers.IO) { listOfNotNull(before.token, before.refreshToken).map(encrypt) }
                } else {
                    emptyList()
                }
                try {
                    // Replaced in place: the list order is the switcher's order.
                    _accounts.value =
                        if (at < 0) accounts + account
                        else accounts.toMutableList().also { it[at] = account }
                    activeId = account.userId
                    guest = false
                    _ended.value = ended.filter { it.userId != account.userId }
                    _removed.value = removed - account.userId
                    markAllEndedSeen()
                    persist(revoke)
                    publish()
                    before
                } catch (e: Throwable) {
                    _accounts.value = accounts
                    _ended.value = ended
                    _removed.value = removed
                    activeId = active
                    guest = guestBefore
                    throw e
                }
            }
        }
        if (replaced != null && replaced.token != account.token) revokePending()
    }

    /** Writes the accounts and the guest flag; call while holding [writeLock]. */
    private suspend fun persist(revoke: List<String> = emptyList()) {
        // An account logged in again replaces its unreadable entry.
        // The Keystore answers over IPC, and the callers include the UI.
        val list = withContext(Dispatchers.IO) { _accounts.value.map { it.stored() } } +
            unreadable.filter { u -> _accounts.value.none { it.userId == u.userId } }
        val active = activeId
        val change: suspend (Preferences) -> Preferences = { prefs ->
            prefs.toMutablePreferences().apply {
                // Not clear(): the revoke queue lives in the same store.
                if (list.isEmpty()) remove(ACCOUNTS_KEY) else this[ACCOUNTS_KEY] = AccountStore.encode(list)
                if (_ended.value.isEmpty()) remove(ENDED_KEY) else this[ENDED_KEY] = AccountStore.encodeEnded(_ended.value)
                if (_removed.value.isEmpty()) remove(REMOVED_KEY) else this[REMOVED_KEY] = AccountStore.encodeQueue(_removed.value)
                if (active != null) this[ACTIVE_KEY] = active else remove(ACTIVE_KEY)
                if (guest) this[GUEST_KEY] = true else remove(GUEST_KEY)
                if (revoke.isNotEmpty()) {
                    this[REVOKE_KEY] = AccountStore.encodeQueue(AccountStore.decodeQueue(prefs[REVOKE_KEY]) + revoke)
                }
                // Keys of the old single-account format.
                LEGACY_KEYS.forEach { remove(it) }
            }.toPreferences()
        }
        if (revoke.isEmpty()) store.updateData(change) else writeSaved(change)
    }

    /** Publishes the active account as [state]; call while holding [writeLock]. */
    private fun publish() {
        _knownUserIds.value =
            (_accounts.value.map { it.userId } + unreadable.map { it.userId } + _ended.value.map { it.userId }).distinct()
        _sessionExpired.value = _accounts.value.isEmpty() && _ended.value.any { !it.seen }
        val active = _accounts.value.firstOrNull { it.userId == activeId }
        _state.value = when {
            active != null -> AuthState.LoggedIn(active)
            guest -> AuthState.Guest
            else -> AuthState.LoggedOut
        }
    }

    private fun Account.stored() = StoredAccount(
        login = login,
        userId = userId,
        token = encrypt(token),
        refreshToken = refreshToken?.let(encrypt),
        expiresAt = expiresAt,
        displayName = displayName,
        avatarUrl = avatarUrl,
        createdAt = createdAt,
        broadcasterType = broadcasterType,
        following = following,
        scopes = scopes?.sorted(),
    )

    /** Decrypts the tokens. A lost refresh token leaves an account without one. */
    private fun StoredAccount.decrypted(): Opened<Account> {
        val plain = when (val t = decrypt(token)) {
            is Decrypted.Plain -> t.text
            Decrypted.Lost -> return Opened.Lost
            Decrypted.Unavailable -> return Opened.Unavailable
        }
        val refresh = refreshToken?.let {
            when (val r = decrypt(it)) {
                is Decrypted.Plain -> r.text
                Decrypted.Lost -> null
                Decrypted.Unavailable -> return Opened.Unavailable
            }
        }
        return Opened.Readable(
            Account(
                login = login,
                userId = userId,
                token = plain,
                refreshToken = refresh,
                expiresAt = expiresAt,
                displayName = displayName,
                avatarUrl = avatarUrl,
                createdAt = createdAt,
                broadcasterType = broadcasterType,
                following = following,
                scopes = scopes?.toSet(),
            ),
        )
    }

    @Serializable
    private data class TokenResponse(
        @SerialName("access_token") val accessToken: String,
        @SerialName("refresh_token") val refreshToken: String? = null,
        @SerialName("expires_in") val expiresIn: Long = 3600,
    ) {
        /** Leaves out the tokens; see [Account.toString]. */
        override fun toString(): String = "TokenResponse(expiresIn=$expiresIn)"
    }

    companion object {
        private const val TAG = "AuthRepository"
        const val REDIRECT_URI = "http://localhost"

        /** Retry delays: one second, then two, then three. */
        private const val DECRYPT_RETRY_MS = 1_000L
        private const val REFRESH_MARGIN_MS = 10 * 60_000L

        /** Profiles and follow counts change rarely; opening the settings need not ask every time. */
        private const val PROFILE_MAX_AGE_MS = 24 * 60 * 60_000L

        private val ACCOUNTS_KEY = stringPreferencesKey("accounts")
        private val ACTIVE_KEY = stringPreferencesKey("active_account")
        private val GUEST_KEY = booleanPreferencesKey("guest")
        private val ENDED_KEY = stringPreferencesKey("ended_logins")
        private val REMOVED_KEY = stringPreferencesKey("removed_accounts")
        /** Encrypted tokens of logged-out accounts not yet revoked at Twitch. */
        private val REVOKE_KEY = stringPreferencesKey("revoke")

        private val TOKEN_KEY = stringPreferencesKey("token")
        private val REFRESH_KEY = stringPreferencesKey("refresh_token")
        private val EXPIRES_KEY = longPreferencesKey("expires_at")
        private val LOGIN_KEY = stringPreferencesKey("login")
        private val USER_ID_KEY = stringPreferencesKey("user_id")
        private val LEGACY_KEYS = listOf(TOKEN_KEY, REFRESH_KEY, EXPIRES_KEY, LOGIN_KEY, USER_ID_KEY)
    }
}
