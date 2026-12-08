package me.lesh.chatter.upload

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import me.lesh.chatter.auth.Decrypted
import me.lesh.chatter.auth.TokenCipher
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.storage.UnsavedChanges
import me.lesh.chatter.storage.WholeTextFile
import java.io.File

/** The user's own upload sites and the keys given to the preset ones, by [PresetUploader.id]. */
@Serializable
data class UploaderSetup(
    val custom: List<CustomUploader> = emptyList(),
    val keys: Map<String, String> = emptyMap(),
) {
    /** Every site a picture can go to now, the presets first. */
    val targets: List<UploadTarget>
        get() = PresetUploader.entries.mapNotNull { UploadTarget.of(it, keys[it.id]) } + custom.mapNotNull(UploadTarget::of)

    fun target(id: String): UploadTarget? = targets.firstOrNull { it.id == id }

    /** The site [id], else [default] from the settings, else the first one: a site may be removed or lack its key. */
    fun targetOrDefault(id: String?, default: String): UploadTarget? =
        id?.let(::target) ?: target(default) ?: targets.firstOrNull()
}

/**
 * Where [UploaderSetup] is kept: a file of its own next to the list of uploads, not the settings.
 * Keys and the user's own sites with their headers can open an account, so they stay on this
 * phone, outside the settings backup and the transfer to a new one, and the keys and header values
 * are encrypted like the logins; see [UploaderSecrets].
 */
class UploaderStore(
    file: File,
    scope: CoroutineScope,
    unsaved: UnsavedChanges = UnsavedChanges(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val encrypt: (String) -> String = TokenCipher::encrypt,
    private val decrypt: (String) -> Decrypted = TokenCipher::open,
) {
    private val file = WholeTextFile(file, unsaved)
    private val _setup = MutableStateFlow(UploaderSetup())
    val setup: StateFlow<UploaderSetup> = _setup.asStateFlow()
    private val lock = Mutex()
    private var loaded = false

    /**
     * Secrets the keystore did not decrypt yet, as stored. Each is written back as it is and tried
     * again, until the user gives its key or header a new value.
     */
    private var waiting = emptyMap<SecretSlot, String>()

    /** The file lags behind [setup]: keys stored in the clear or lost, or a change the keystore did not encrypt. */
    private var unwritten = false

    init {
        scope.launch(io) { lock.withLock { loadOnce() } }
        // The settings show [setup] without asking the store, so a screen starting to show it is
        // when the secrets the keystore did not answer for are tried again.
        scope.launch(io) {
            _setup.subscriptionCount.map { it > 0 }.distinctUntilChanged().filter { it }.collect {
                lock.withLock {
                    loadOnce()
                    catchUp()
                }
            }
        }
    }

    /**
     * The setup as stored, where [setup] would still be empty right after the start. Secrets the
     * keystore did not answer for are tried again first.
     */
    suspend fun stored(): UploaderSetup = withContext(io) {
        lock.withLock {
            loadOnce()
            catchUp()
            _setup.value
        }
    }

    suspend fun update(change: (UploaderSetup) -> UploaderSetup) = withContext(io) {
        lock.withLock {
            loadOnce()
            _setup.value = change(_setup.value)
            unwritten = true
            catchUp()
        }
    }

    private suspend fun loadOnce() {
        if (loaded) return
        loaded = true
        val stored = runCatching { AppJson.decodeFromString<UploaderSetup>(file.read()) }.getOrDefault(UploaderSetup())
        val inClear = UploaderSecrets.countInClear(stored)
        if (inClear > 0) {
            AppLog.i(TAG, "Encrypting $inClear upload key(s) stored in the clear")
            unwritten = true
        }
        val read = UploaderSecrets.read(stored)
        _setup.value = read.setup
        waiting = read.waiting
        // Right after the phone starts, the keystore may take a few seconds to answer.
        for (attempt in 0 until OPEN_ATTEMPTS) {
            if (waiting.isEmpty()) break
            if (attempt > 0) delay(OPEN_RETRY_MS * attempt)
            openWaiting()
        }
        if (waiting.isNotEmpty()) AppLog.w(TAG, "Keeping ${waiting.size} upload key(s) encrypted until the keystore answers")
        if (unwritten) write()
    }

    /** Tries the waiting secrets once more and writes what the file lacks. */
    private fun catchUp() {
        if (waiting.isNotEmpty()) openWaiting()
        if (unwritten) write()
    }

    private fun openWaiting() {
        val opened = UploaderSecrets.open(_setup.value, waiting, decrypt)
        _setup.value = opened.setup
        waiting = opened.waiting
        if (opened.lost > 0) {
            AppLog.w(TAG, "${opened.lost} upload key(s) can never be decrypted again, their sites wait for new ones")
            unwritten = true
        }
    }

    private fun write() {
        val sealed = try {
            UploaderSecrets.seal(_setup.value, waiting, encrypt)
        } catch (e: Exception) {
            // Class name only, as in TokenCipher. The change waits in memory, never written in the clear.
            AppLog.w(TAG, "Could not encrypt the upload keys (${e.javaClass.simpleName}), will try again")
            return
        }
        file.write(AppJson.encodeToString(sealed))
        unwritten = false
    }

    private companion object {
        const val TAG = "UploaderStore"
        const val OPEN_ATTEMPTS = 4

        /** Waits of one second, then two, then three, as for the logins. */
        const val OPEN_RETRY_MS = 1_000L
    }
}
