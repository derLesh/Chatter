package me.lesh.chatter.auth

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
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
import me.lesh.chatter.net.ValidateResponse
import me.lesh.chatter.net.fetch
import me.lesh.chatter.net.postFormOnce
import me.lesh.chatter.net.retryTransient
import me.lesh.chatter.util.runCatchingCancellable
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.math.abs

data class Account(
    val login: String,
    val userId: String,
    val token: String,
    val refreshToken: String?,
    /** Epoch millis when [token] expires; [Long.MAX_VALUE] for one that does not on its own. */
    val expiresAt: Long,
    /** Epoch millis when [refreshToken] was made; 0 when unknown. */
    val renewedAt: Long = 0L,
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
    /** Whether a notification said that this login ends soon; see [LoginTimes.endsSoon]. */
    val endingNotified: Boolean = false,
    /** Whether the user answered that reminder in the app. */
    val endingSeen: Boolean = false,
    /** What [token] replaced since the app started, to tell whose request it was that Twitch refused. */
    val previousToken: String? = null,
) {
    /** The display name, or the login if Twitch has none. */
    val name: String get() = displayName.ifEmpty { login }

    /** Whether Chatter keeps this login going, so it does not end with [expiresAt]. */
    val renewsItself: Boolean get() = refreshToken != null

    /** What Chatter uses that this login was not given; see [TwitchScopes.missing]. */
    val missingScopes: Set<String> get() = TwitchScopes.missing(scopes)

    /**
     * Leaves out the tokens, so an account printed into a log or a crash report gives nothing away.
     */
    override fun toString(): String =
        "Account(login=$login, userId=$userId, token=$REDACTED, refreshToken=${refreshToken?.let { REDACTED }}, " +
            "expiresAt=$expiresAt, renewedAt=$renewedAt, displayName=$displayName, scopes=$scopes)"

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
 * Twitch login in a WebView: Twitch redirects to `http://localhost?code=...`, the WebView catches it,
 * and the code is exchanged for an access token of a few hours and a refresh token, with which
 * [refresh] gets the next pair; see [TwitchLoginPage]. A login by link or pasted token has only an
 * access token, which lasts about 60 days. Once Twitch rejects a login, the account moves to [ended]
 * until the user logs in again.
 *
 * Several accounts can be logged in. [state] is the active one, the others wait in [accounts].
 */
class AuthRepository(
    private val store: DataStore<Preferences>,
    private val http: OkHttpClient,
    private val encrypt: (String) -> String = TokenCipher::encrypt,
    private val decrypt: (String) -> Decrypted = TokenCipher::open,
    private val clearWebSession: suspend () -> Unit = WebSession::clear,
) {
    private val _state = MutableStateFlow<AuthState>(AuthState.Loading)
    val state: StateFlow<AuthState> = _state

    private val _accounts = MutableStateFlow<List<Account>>(emptyList())
    /** Every logged-in account, the active one included, in the order they were added. */
    val accounts: StateFlow<List<Account>> = _accounts

    /**
     * Accounts the keystore would not decrypt at start. They are written back unchanged by
     * [persist] and tried again on the next start, unless the user logs in to them before.
     */
    private var unreadable: List<StoredAccount> = emptyList()

    private val _ended = MutableStateFlow<List<EndedLogin>>(emptyList())
    /** Accounts whose login ended without the user logging out; see [EndedLogin]. */
    val ended: StateFlow<List<EndedLogin>> = _ended

    private val _loginEnded = MutableSharedFlow<EndedLogin>(extraBufferCapacity = 8)
    /** Each login the moment it ends, after the next account took over. */
    val loginEnded: SharedFlow<EndedLogin> = _loginEnded

    private val _loggedInBeside = MutableSharedFlow<Account>(extraBufferCapacity = 8)
    /** The account still in use, each time another one was logged in again without taking over. */
    val loggedInBeside: SharedFlow<Account> = _loggedInBeside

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

    /** Held for every change to the account list. */
    private val writeLock = Mutex()

    private var activeId: String? = null

    /**
     * The active account of the last run while it is [unreadable]. It is active again once it can be
     * read, unless the user picks another.
     */
    private var unreadableActiveId: String? = null

    /** The tokens in use with their encrypted form, so that only a new one needs the keystore. */
    private var sealedTokens: Map<String, String> = emptyMap()

    /** Tokens to revoke that the keystore did not encrypt yet. */
    private var revokeLater: List<String> = emptyList()

    /** Whether a change waits in memory for the keystore; see [saveUnsaved]. */
    private val unsaved = MutableStateFlow(false)

    /**
     * Whose session Twitch's login page left in the WebView, [NOBODY_KNOWN] after a page for another
     * account was opened, or null when nothing was kept about it. Only a hint: 7TV's login uses the
     * same page.
     */
    private var webSessionOwner: String? = null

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
        val entries = if (migrated) listOfNotNull(legacyAccount(p)) else stored
        val read = decryptAll(entries)
        val accounts = read.readable
        writeLock.withLock {
            _accounts.value = accounts
            sealedTokens = sealedTokens(accounts, entries)
            unreadable = read.unreadable
            val lost = read.lost.map {
                EndedLogin(it.login, it.userId, it.displayName, it.avatarUrl, wasActive = it.userId == p[ACTIVE_KEY])
            }
            _ended.value = (AccountStore.decodeEnded(p[ENDED_KEY]) + lost).distinctBy { it.userId }
            _removed.value = AccountStore.decodeQueue(p[REMOVED_KEY]).toSet()
            activeId = AccountStore.activeIn(accounts.map { it.userId }, p[ACTIVE_KEY])
            unreadableActiveId = p[ACTIVE_KEY]?.takeIf { active -> unreadable.any { it.userId == active } }
            guest = p[GUEST_KEY] == true
            webSessionOwner = p[WEB_SESSION_KEY]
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
            changeAccount(acc.userId, token = acc.token) { it.copy(scopes = granted) }
        }
    }

    /** See [AccountStore.readAll]. */
    private suspend fun decryptAll(stored: List<StoredAccount>): AccountStore.Read<Account> {
        val read = AccountStore.readAll(stored, wait = { attempt -> delay(DECRYPT_RETRY_MS * attempt) }) { it.decrypted() }
        if (read.unreadable.isNotEmpty()) AppLog.w(TAG, "Keeping ${read.unreadable.size} account(s) unread until the keystore answers")
        return read
    }

    private fun sealedTokens(accounts: List<Account>, stored: List<StoredAccount>): Map<String, String> = buildMap {
        for (account in accounts) {
            val entry = stored.first { it.userId == account.userId }
            put(account.token, entry.token)
            if (account.refreshToken != null && entry.refreshToken != null) put(account.refreshToken, entry.refreshToken)
        }
    }

    /** The one account an older version of the app stored, or null if there was none. */
    private fun legacyAccount(p: Preferences): StoredAccount? {
        val token = p[TOKEN_KEY] ?: return null
        val login = p[LOGIN_KEY] ?: return null
        val userId = p[USER_ID_KEY] ?: return null
        return StoredAccount(login, userId, token, p[REFRESH_KEY], expiresAt = p[EXPIRES_KEY] ?: 0L)
    }

    // ---- WebView login (authorization code flow) -------------------------------------------

    fun loginPage(): TwitchLoginPage = TwitchLoginPage.create()

    /**
     * For another account; Twitch would otherwise hand out a login for the one already logged in. A new
     * account becomes the active one, one of the [ended] ones only if it is [returning].
     */
    fun addAccountPage(returning: String? = null): TwitchLoginPage {
        // Somebody may log in on the page and then turn back.
        webSessionOwner = NOBODY_KNOWN
        return TwitchLoginPage.create(forceVerify = true, signedOut = true, returning = returning)
    }

    /** For the active login when it lacks scopes, which Twitch then asks about. */
    fun reauthorizePage(): TwitchLoginPage =
        account?.let { logInAgainPage(it.userId, forceVerify = true) } ?: TwitchLoginPage.create(forceVerify = true)

    /**
     * To log [userId] in again before its login ends. Goes through without typing while Twitch's page
     * still knows the account. The active account stays the active one.
     */
    fun logInAgainPage(userId: String, forceVerify: Boolean = false): TwitchLoginPage {
        // The session is cleared whenever an account is added or goes, so it can only be the only one's.
        val owner = webSessionOwner ?: _accounts.value.singleOrNull()?.userId
        val signedOut = owner != userId
        if (signedOut) webSessionOwner = NOBODY_KNOWN
        return TwitchLoginPage.create(forceVerify, signedOut, onlyFor = userId)
    }

    /** Stores what opening a page changed about whose session Twitch's page has. */
    suspend fun saveWebSessionOwner() = rememberWebSession(webSessionOwner)

    /**
     * Handles the redirect `http://localhost?code=...&state=...` of the login [page]. Returns null if
     * [url] is not our redirect, otherwise whether the login succeeded.
     */
    suspend fun handleRedirect(url: String, page: TwitchLoginPage): Result<Unit>? {
        if (!LoginUrls.isRedirect(url)) return null
        val expected = LoginUrls.stateOf(page.url)
        val answer = LoginUrls.answer(url)
        // Before anything the answer says is shown.
        if (expected == null || answer["state"] != expected) return Result.failure(IllegalStateException("State mismatch"))
        answer["error"]?.let { return Result.failure(IllegalStateException(answer["error_description"] ?: it)) }
        val code = answer["code"]?.takeIf { it.isNotEmpty() } ?: return Result.failure(IllegalStateException("No code"))
        // The code works once. Cancelled when the phone turns, the login would have to be typed again.
        return withContext(NonCancellable) {
            val tokens = runCatchingCancellable { exchange(code, page.verifier) }
                .getOrElse { return@withContext Result.failure(it) }
            addToken(tokens.accessToken, refreshToken = tokens.refreshToken, onlyFor = page.onlyFor, returning = page.returning)
                // Not the active account: the user may have switched by now.
                .onSuccess { rememberWebSession(_accounts.value.firstOrNull { acc -> acc.token == tokens.accessToken }?.userId) }
        }
    }

    private suspend fun exchange(code: String, verifier: String): TokenResponse = try {
        http.postFormOnce(
            TOKEN_URL,
            mapOf(
                "client_id" to BuildConfig.TWITCH_CLIENT_ID,
                "grant_type" to "authorization_code",
                "code" to code,
                "code_verifier" to verifier,
                "redirect_uri" to REDIRECT_URI,
            ),
        )
    } catch (e: HttpException) {
        AppLog.w(TAG, "Twitch did not take the login's code: HTTP ${e.code}")
        throw e
    }

    private suspend fun rememberWebSession(userId: String?) {
        webSessionOwner = userId
        store.edit { if (userId == null) it.remove(WEB_SESSION_KEY) else it[WEB_SESSION_KEY] = userId }
    }

    private suspend fun forgetWebSession() {
        clearWebSession()
        rememberWebSession(null)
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
    suspend fun addLinkedToken(token: String): Result<Unit> {
        awaitRestored()
        return addToken(token, requireClient = BuildConfig.TWITCH_CLIENT_ID)
    }

    /**
     * Revokes a token from a link the user said no to. A token an account here already uses
     * stays, since the same link may have been opened twice.
     */
    suspend fun discardLinkedToken(token: String) {
        awaitRestored()
        if (_accounts.value.any { it.token == token }) return
        queueRevoke(listOf(token))
        revokePending()
    }

    /** A link can start the app, and be answered before the stored accounts are read. */
    private suspend fun awaitRestored() {
        state.first { it != AuthState.Loading }
    }

    /**
     * Logs in with [token]. Internal for the debug build's DevLogin, which hands in tokens from
     * outside.
     * [requireClient]: a token made for another client ID fails every Helix call, so it is refused.
     * [onlyFor]: the user id of the account that is logged in again. Another one is refused with
     * [WrongAccountException], and the active account stays the active one.
     * [returning]: see [TwitchLoginPage.returning].
     */
    internal suspend fun addToken(
        token: String,
        requireClient: String? = null,
        refreshToken: String? = null,
        onlyFor: String? = null,
        returning: String? = null,
    ): Result<Unit> {
        val account = runCatchingCancellable {
            val v = if (refreshToken == null) helix.validate(token) else validateNew(token, refreshToken)
            if (requireClient != null && v.clientId != requireClient) throw ForeignTokenException(v.clientId)
            if (onlyFor != null && v.userId != onlyFor) {
                refuseOtherAccount(token, refreshToken)
                throw WrongAccountException(loggedInAs = v.login, wanted = nameOf(onlyFor))
            }
            Account(
                v.login,
                v.userId,
                token,
                refreshToken,
                expiresAt = endOf(v.expiresIn),
                renewedAt = if (refreshToken == null) 0L else System.currentTimeMillis(),
                scopes = v.scopes.toSet(),
            )
        }.getOrElse { return Result.failure(it) }
        // Once the account is there, the page that logged it in closes and takes its coroutine along.
        return withContext(NonCancellable) {
            if (hasBetterLogin(account)) {
                AppLog.i(TAG, "Keeping the login that renews itself instead of one that ends")
                switchTo(account.userId)
                return@withContext Result.success(Unit)
            }
            val saved = runCatchingCancellable { saveAccount(account, keepActive = onlyFor != null, returning) }
            if (saved.isSuccess) {
                // Afterwards, so a failed picture download cannot fail the login.
                refreshProfiles()
                this@AuthRepository.account?.takeIf { it.userId != account.userId }?.let(_loggedInBeside::tryEmit)
            }
            saved
        }
    }

    /**
     * Whether the account is here with a login that renews itself, still works and may do all that
     * [new] may, which would only end after some weeks. The token of [new] stays valid: it may log in
     * another phone.
     */
    private suspend fun hasBetterLogin(new: Account): Boolean {
        val current = _accounts.value.firstOrNull { it.userId == new.userId } ?: return false
        return !new.renewsItself && current.renewsItself &&
            current.scopes.orEmpty().containsAll(new.scopes.orEmpty()) && refresh(current)
    }

    /** Asks more than once, as the user would have to log in at Twitch again; given up on, the login is revoked. */
    private suspend fun validateNew(token: String, refreshToken: String): ValidateResponse =
        runCatchingCancellable { retryTransient("Checking the new login") { helix.validate(token) } }
            .onFailure { queueRevoke(listOf(token, refreshToken)) }
            .getOrThrow()

    /** Gives back a login nobody asked for, and has Twitch's page ask who logs in on the next try. */
    private suspend fun refuseOtherAccount(token: String, refreshToken: String?) {
        queueRevoke(listOfNotNull(token, refreshToken))
        revokePending()
        forgetWebSession()
    }

    private fun nameOf(userId: String): String =
        _accounts.value.firstOrNull { it.userId == userId }?.name
            ?: _ended.value.firstOrNull { it.userId == userId }?.name.orEmpty()

    /** Epoch millis, from Twitch's `expires_in` in seconds, where 0 is a token that does not expire on its own. */
    private fun endOf(expiresIn: Long): Long =
        if (expiresIn > 0) System.currentTimeMillis() + expiresIn * 1000L else Long.MAX_VALUE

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
            unreadableActiveId = null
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
     * Takes an account off the phone, logged in or [ended], and revokes its tokens, which
     * stay valid for weeks otherwise. If it was the active one, the next account takes over.
     */
    suspend fun remove(userId: String) {
        val gone = writeLock.withLock {
            if (_accounts.value.none { it.userId == userId } && _ended.value.none { it.userId == userId }) return
            val gone = takeOut(userId)
            _ended.value = _ended.value.filter { it.userId != userId }
            _removed.value += userId
            AppLog.i(TAG, "Removed ${if (gone == null) "an ended login" else AppLog.user(gone.login)}, ${_accounts.value.size} account(s) left")
            persist(revoke = listOfNotNull(gone?.token, gone?.refreshToken))
            publish()
            gone
        }
        if (gone == null) {
            if (webSessionOwner == userId) forgetWebSession()
            return
        }
        // Twitch's WebView session would log the next person straight back in. It cannot be told
        // which account it belongs to, so it is cleared whenever an account goes.
        forgetWebSession()
        revokePending()
    }

    /** The data of these [removed] accounts is gone. */
    suspend fun dataDeleted(userIds: Set<String>) {
        writeLock.withLock {
            _removed.value -= userIds
            persist()
        }
    }

    /**
     * Moves [acc] to [ended]. False when the account no longer holds that token: logged in anew
     * since, it has a working one.
     */
    private suspend fun end(acc: Account): Boolean {
        writeLock.withLock {
            if (_accounts.value.none { it.userId == acc.userId && it.token == acc.token }) return false
            // The one that took over from another ended account was not the user's choice.
            val wasActive = activeId == acc.userId && _ended.value.none { it.wasActive && !it.seen }
            takeOut(acc.userId)
            val ended = EndedLogin(acc.login, acc.userId, acc.displayName, acc.avatarUrl, wasActive = wasActive)
            _ended.value = _ended.value.filter { it.userId != acc.userId } + ended
            AppLog.i(TAG, "Twitch ended the login of ${AppLog.user(acc.login)}, ${_accounts.value.size} account(s) left")
            persist()
            publish()
            _loginEnded.tryEmit(ended)
        }
        forgetWebSession()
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

    /** A notification said that this login ends soon. */
    suspend fun markEndingNotified(userId: String) = changeAccount(userId) { it.copy(endingNotified = true) }

    /** The user answered the reminder that this login ends soon. */
    suspend fun markEndingSeen(userId: String) = changeAccount(userId) { it.copy(endingSeen = true) }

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
        val sealed = encryptedOrNull(tokens)
        if (sealed != null) return queueEncryptedRevoke(sealed.values.toList())
        writeLock.withLock {
            revokeLater += tokens
            unsaved.value = true
        }
    }

    private suspend fun queueEncryptedRevoke(encrypted: List<String>) {
        if (encrypted.isNotEmpty()) store.edit { it.queueRevoke(encrypted) }
    }

    private fun MutablePreferences.queueRevoke(encrypted: List<String>) {
        this[REVOKE_KEY] = AccountStore.encodeQueue(AccountStore.decodeQueue(this[REVOKE_KEY]) + encrypted)
    }

    /** Revokes what Twitch can be reached for and keeps the rest queued. */
    suspend fun revokePending() = revokeLock.withLock {
        val queued = AccountStore.decodeQueue(store.data.first()[REVOKE_KEY])
        if (queued.isEmpty()) return@withLock
        // A token that cannot be decrypted cannot be revoked either. One the keystore did not
        // answer for stays queued.
        val left = queued.filter { encrypted ->
            when (val t = withContext(Dispatchers.IO) { decrypt(encrypted) }) {
                // The same token can be pasted again while its old entry could not be read.
                is Decrypted.Plain -> _accounts.value.none { it.token == t.text } && !revoke(t.text)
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
        // By id, which stays when an account is renamed on Twitch.
        val ids = _accounts.value.map { it.userId }
        if (ids.isEmpty()) return
        val byId = runCatchingCancellable { helix.usersById(ids) }.getOrNull()?.associateBy { it.id } ?: return
        val activeUserId = account?.userId
        val following = activeUserId?.let { id -> runCatchingCancellable { helix.followedCount(id) }.getOrNull() }
        profilesRefreshedAt = System.currentTimeMillis()
        writeLock.withLock {
            val updated = _accounts.value.map { acc ->
                val profiled = byId[acc.userId]?.let {
                    acc.copy(
                        login = it.login,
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
        val now = System.currentTimeMillis()
        if (acc.refreshToken == null || acc.expiresAt - now > REFRESH_MARGIN_MS && !LoginTimes.renewedInFuture(acc, now)) return acc.token
        refresh(acc, RefreshFor.Request)
        val active = account
        // Another account may have taken over meanwhile, whose token can be hours over.
        return if (active == null || active.userId == acc.userId) active?.token else freshToken()
    }

    /**
     * Another token for a request that Twitch refused with [refused]. Null when there is none, or when
     * the account it belonged to is not the active one any more. Helix can refuse a token that works,
     * so [refresh] asks Twitch before it renews anything.
     */
    suspend fun renewed(refused: String): String? {
        val owner = _accounts.value.firstOrNull { it.token == refused || it.previousToken == refused } ?: return null
        if (owner.token == refused && owner.refreshToken != null) refresh(owner, RefreshFor.RefusedRequest)
        // Not from [account], which follows a moment after the list.
        val current = _accounts.value.firstOrNull { it.userId == owner.userId }?.token
        return current.takeIf { it != refused && account?.userId == owner.userId }
    }

    /**
     * Makes sure that [expected], active or not, has a working token: the one it has while Twitch
     * accepts it for a while yet, otherwise a new one with the refresh token. False when the login is
     * over, which moves the account to [ended].
     */
    suspend fun refresh(expected: Account? = account): Boolean = refresh(expected, RefreshFor.Login)

    private enum class RefreshFor { Login, Request, RefusedRequest }

    /**
     * For a request, a renewal that just failed is not repeated: while Twitch is down, every waiting
     * one would send the refresh token again.
     */
    private suspend fun refresh(expected: Account?, reason: RefreshFor): Boolean = refreshLock.withLock {
        val acc = _accounts.value.firstOrNull { it.userId == expected?.userId } ?: return false
        // Another caller refreshed while we waited for the lock.
        if (acc.token != expected?.token) return true
        val pause = when (reason) {
            RefreshFor.Login -> null
            RefreshFor.Request -> requestPause
            RefreshFor.RefusedRequest -> refusedPause
        }
        if (pause?.holdsFor(acc) == true) return true
        // Not cancelled with a screen that asked for it: without Twitch's answer the login is lost. Nor
        // by [accounts] changing, on which [AccountLifecycle] stops what it was doing: a login would end
        // only halfway.
        withContext(NonCancellable) {
            val refreshToken = acc.refreshToken
            if (refreshToken == null) !endIfRefused(acc) else renew(acc, refreshToken, reason)
        }
    }

    private class Pause(acc: Account, private val lengthMs: Long = RETRY_PAUSE_MS) {
        private val userId = acc.userId

        // Not the phone's clock, which can be set.
        private val from = System.nanoTime()

        fun holdsFor(acc: Account) = acc.userId == userId && System.nanoTime() - from < lengthMs * 1_000_000
    }

    /** After a renewal that failed. */
    private var requestPause: Pause? = null

    /**
     * While it holds, [renewed] asks Twitch nothing: dozens of requests can be refused at once, or all
     * of them while Helix has trouble. Much shorter when Twitch gave no answer about the login, as the
     * next one may bring a new token.
     */
    private var refusedPause: Pause? = null

    /**
     * A refresh token works once. Twitch takes a second use for theft and also ends the tokens it gave
     * out for the first one, so an answer that gets lost on the way costs the login.
     */
    private suspend fun renew(acc: Account, refreshToken: String, reason: RefreshFor): Boolean {
        AppLog.d(TAG, "Renewing the login, ${(acc.expiresAt - System.currentTimeMillis()) / 60_000} min left on it")
        // Asked first, so the renewal goes out only when it is needed and Twitch is well, and over a
        // connection that just worked, not over one that may have died unnoticed.
        val accepted = runCatchingCancellable { helix.validate(acc.token) }.getOrElse { e ->
            if ((e as? HttpException)?.code != 401) {
                AppLog.w(TAG, "Could not ask Twitch about the login, renewing it later", e)
                requestPause = Pause(acc)
                if (reason == RefreshFor.RefusedRequest) refusedPause = Pause(acc, NO_ANSWER_PAUSE_MS)
                return true
            }
            null
        }
        // With 0 seconds left it is in its last one.
        if (accepted != null && accepted.expiresIn > 0 && lastsForNow(acc, endOf(accepted.expiresIn))) {
            refusedPause = Pause(acc)
            return true
        }
        return try {
            // The refresh token is used up once this is sent, so first that the next one can be kept.
            encrypted(listOf(refreshToken))
            val t = http.postFormOnce<TokenResponse>(
                TOKEN_URL,
                mapOf(
                    "client_id" to BuildConfig.TWITCH_CLIENT_ID,
                    "grant_type" to "refresh_token",
                    "refresh_token" to refreshToken,
                ),
            )
            val now = System.currentTimeMillis()
            // The user may have logged in again or logged out while Twitch answered.
            val kept = changeAccount(acc.userId, token = acc.token) {
                it.copy(
                    token = t.accessToken,
                    refreshToken = t.refreshToken ?: refreshToken,
                    expiresAt = endOf(t.expiresIn),
                    renewedAt = now,
                    previousToken = it.token,
                )
            }
            if (kept) {
                AppLog.i(TAG, "Login renewed, valid for ${t.expiresIn / 60} min")
            } else {
                AppLog.i(TAG, "Login renewed for an account removed in the meantime, revoking it")
                queueRevoke(listOfNotNull(t.accessToken, t.refreshToken))
                revokePending()
            }
            true
        } catch (e: HttpException) {
            AppLog.w(TAG, "Renewing the login failed: HTTP ${e.code}")
            requestPause = Pause(acc)
            if (e.code != 400 && e.code != 401) return true
            !endIfRefused(acc)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "Renewing the login failed, trying again later", e)
            requestPause = Pause(acc)
            true // offline, try again later
        } finally {
            refusedPause = Pause(acc)
        }
    }

    /**
     * Whether [acc] can do without a renewal, as Twitch accepts its token until [end]. The chat can
     * refuse a login that works, and each renewal could cost it. Corrects what the phone's clock got
     * wrong, if it was set.
     */
    private suspend fun lastsForNow(acc: Account, end: Long): Boolean {
        val now = System.currentTimeMillis()
        if (end - now <= LoginTimes.RENEW_BEFORE_MS || now - acc.renewedAt > LoginTimes.RENEW_INACTIVE_EVERY_MS) return false
        AppLog.d(TAG, "Twitch accepts it for longer, keeping it")
        changeAccount(acc.userId, token = acc.token) {
            it.copy(
                expiresAt = if (abs(end - it.expiresAt) > END_TOLERANCE_MS) end else it.expiresAt,
                renewedAt = minOf(it.renewedAt, now),
            )
        }
        return true
    }

    /**
     * Ends the login of [acc] if Twitch says its token is over. The chat refusing it once is not
     * enough, and no answer, e.g. offline, is no refusal.
     */
    private suspend fun endIfRefused(acc: Account): Boolean {
        val answer = runCatchingCancellable { helix.validate(acc.token) }
        val failure = answer.exceptionOrNull()
        if ((failure as? HttpException)?.code == 401) return end(acc)
        AppLog.w(TAG, if (failure == null) "Twitch still accepts the login" else "Could not ask Twitch about the login, keeping it", failure)
        // The stored end can be wrong, e.g. after the phone's clock was set. A token in its last second
        // has 0 left, like one that never ends.
        val left = answer.getOrNull()?.expiresIn?.takeIf { it > 0 || acc.expiresAt == 0L } ?: return false
        val end = endOf(left)
        if (abs(end - acc.expiresAt) > END_TOLERANCE_MS) {
            changeAccount(acc.userId, token = acc.token) { it.copy(expiresAt = end) }
        }
        return false
    }

    /**
     * Replaces an account by what [change] makes of it, with [token] only while it still has that one.
     * False when there was no such account.
     */
    private suspend fun changeAccount(userId: String, token: String? = null, change: (Account) -> Account): Boolean =
        writeLock.withLock {
            val at = _accounts.value.indexOfFirst { it.userId == userId && (token == null || it.token == token) }
            if (at < 0) return@withLock false
            val before = _accounts.value[at]
            val changed = change(before)
            if (changed != before) {
                _accounts.value = _accounts.value.toMutableList().also { it[at] = changed }
                // First: a renewed token has to be used even if the keystore does not let it be stored.
                publish()
                persist()
            }
            true
        }

    /**
     * Adds [account] and makes it the active one, or with [keepActive] leaves that as it is, like for
     * one of the [ended] accounts other than [returning]: the user goes on with the one in use. Logged
     * into again, an account that is already here has its old tokens revoked, also those the keystore
     * would not decrypt: kept, they would bring the account back after a logout.
     */
    private suspend fun saveAccount(account: Account, keepActive: Boolean, returning: String?) {
        var unread = emptyList<StoredAccount>()
        writeLock.withLock {
            // Replaced in place: the list order is the switcher's order.
            val at = _accounts.value.indexOfFirst { it.userId == account.userId }
            val before = _accounts.value.getOrNull(at)
            val wasLoggedOut = _accounts.value.isEmpty()
            _accounts.value =
                if (at < 0) _accounts.value + account
                else _accounts.value.toMutableList().also { it[at] = account }
            unread = unreadable.filter { it.userId == account.userId }
            unreadable -= unread
            val comesBack = account.userId != returning && _ended.value.any { it.userId == account.userId }
            if (activeId == null || !keepActive && !comesBack) {
                activeId = account.userId
                unreadableActiveId = null
            }
            guest = false
            _ended.value = _ended.value.filter { it.userId != account.userId }
            // The login screen said it. With an account left, a sheet still has to.
            if (wasLoggedOut) markAllEndedSeen()
            // In the same write, so the old login goes only once the new one is stored.
            persist(revoke = before?.takeIf { it.token != account.token }?.let { listOfNotNull(it.token, it.refreshToken) }.orEmpty())
            publish()
        }
        queueEncryptedRevoke(unread.flatMap { listOfNotNull(it.token, it.refreshToken) })
        revokePending()
    }

    /**
     * Writes the accounts and the guest flag; call while holding [writeLock]. The [revoke] tokens of
     * an account that goes are queued in the same write, or a process ending in between keeps them valid.
     * Without the keystore the change stays in memory until [saveUnsaved] stores it, like one
     * [me.lesh.chatter.storage.KeepingStore] could not write.
     */
    private suspend fun persist(revoke: List<String> = emptyList()) {
        // The Keystore answers over IPC, and the callers include the UI.
        val accounts = _accounts.value
        val inUse = accounts.flatMap { listOfNotNull(it.token, it.refreshToken) }.distinct()
        val toRevoke = revokeLater + revoke
        val new = encryptedOrNull((inUse + toRevoke).filter { it !in sealedTokens })
        if (new == null) {
            revokeLater = toRevoke
            unsaved.value = true
            return
        }
        val tokens = sealedTokens + new
        sealedTokens = tokens.filterKeys { it in inUse }
        revokeLater = emptyList()
        unsaved.value = false
        val list = accounts.map { it.stored(tokens::getValue) } + unreadable
        val encryptedRevoke = toRevoke.map(tokens::getValue)
        val active = unreadableActiveId ?: activeId
        store.edit { prefs ->
            // Not prefs.clear(): the revoke queue lives in the same store.
            if (list.isEmpty()) prefs.remove(ACCOUNTS_KEY) else prefs[ACCOUNTS_KEY] = AccountStore.encode(list)
            if (_ended.value.isEmpty()) prefs.remove(ENDED_KEY) else prefs[ENDED_KEY] = AccountStore.encodeEnded(_ended.value)
            if (_removed.value.isEmpty()) prefs.remove(REMOVED_KEY) else prefs[REMOVED_KEY] = AccountStore.encodeQueue(_removed.value)
            if (active != null) prefs[ACTIVE_KEY] = active else prefs.remove(ACTIVE_KEY)
            if (guest) prefs[GUEST_KEY] = true else prefs.remove(GUEST_KEY)
            // Keys of the old single-account format.
            LEGACY_KEYS.forEach { prefs.remove(it) }
            if (encryptedRevoke.isNotEmpty()) prefs.queueRevoke(encryptedRevoke)
        }
    }

    /**
     * Each of [tokens] with its encrypted form. The keystore can fail once and answer the next time,
     * and a renewed login that is not stored is lost with the process.
     */
    private suspend fun encrypted(tokens: List<String>): Map<String, String> {
        if (tokens.isEmpty()) return emptyMap()
        return withContext(Dispatchers.IO) {
            repeat(ENCRYPT_ATTEMPTS - 1) { attempt ->
                runCatchingCancellable { tokens.associateWith(encrypt) }.onSuccess { return@withContext it }
                delay(ENCRYPT_RETRY_MS * (attempt + 1))
            }
            tokens.associateWith(encrypt)
        }
    }

    private suspend fun encryptedOrNull(tokens: List<String>): Map<String, String>? =
        runCatchingCancellable { encrypted(tokens) }
            // Class name only, as in TokenCipher.
            .onFailure { AppLog.w(TAG, "Could not encrypt a login (${it.javaClass.simpleName}), storing it later") }
            .getOrNull()

    /** Stores what [persist] could not, once the keystore answers again. Runs as long as the app. */
    suspend fun saveUnsaved(): Nothing = unsaved.collect {
        var wait = SAVE_RETRY_FIRST_MS
        while (unsaved.value) {
            delay(wait)
            wait = (wait * 2).coerceAtMost(SAVE_RETRY_LONGEST_MS)
            writeLock.withLock { if (unsaved.value) persist() }
            if (!unsaved.value) revokePending()
        }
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

    private fun Account.stored(encrypted: (String) -> String) = StoredAccount(
        login = login,
        userId = userId,
        token = encrypted(token),
        refreshToken = refreshToken?.let(encrypted),
        expiresAt = expiresAt,
        renewedAt = renewedAt,
        displayName = displayName,
        avatarUrl = avatarUrl,
        createdAt = createdAt,
        broadcasterType = broadcasterType,
        following = following,
        scopes = scopes?.sorted(),
        endingNotified = endingNotified,
        endingSeen = endingSeen,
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
                renewedAt = renewedAt,
                displayName = displayName,
                avatarUrl = avatarUrl,
                createdAt = createdAt,
                broadcasterType = broadcasterType,
                following = following,
                scopes = scopes?.toSet(),
                endingNotified = endingNotified,
                endingSeen = endingSeen,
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
        private const val TOKEN_URL = "https://id.twitch.tv/oauth2/token"

        /** Retry delays: one second, then two, then three. */
        private const val DECRYPT_RETRY_MS = 1_000L
        private const val ENCRYPT_RETRY_MS = 200L
        private const val ENCRYPT_ATTEMPTS = 4
        private const val SAVE_RETRY_FIRST_MS = 5_000L
        private const val SAVE_RETRY_LONGEST_MS = 15 * 60_000L
        private const val REFRESH_MARGIN_MS = 10 * 60_000L

        /** How long requests go on with the old token after a renewal failed. */
        private const val RETRY_PAUSE_MS = 30_000L
        private const val NO_ANSWER_PAUSE_MS = 5_000L

        /** No user id, so it matches no account. */
        private const val NOBODY_KNOWN = ""

        /** What asking Twitch twice may differ by. */
        private const val END_TOLERANCE_MS = 5 * 60_000L

        /** Profiles and follow counts change rarely; opening the settings need not ask every time. */
        private const val PROFILE_MAX_AGE_MS = 24 * 60 * 60_000L

        private val ACCOUNTS_KEY = stringPreferencesKey("accounts")
        private val ACTIVE_KEY = stringPreferencesKey("active_account")
        private val GUEST_KEY = booleanPreferencesKey("guest")
        private val WEB_SESSION_KEY = stringPreferencesKey("web_session_owner")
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
