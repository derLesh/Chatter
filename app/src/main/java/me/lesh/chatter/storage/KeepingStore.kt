package me.lesh.chatter.storage

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * A preference store that outlives a failed write. DataStore throws when it cannot write and drops
 * the change, which would end the app, as most changes are made in coroutines nobody waits for.
 * Here the change stays in effect in memory and is written with the next one, or by
 * [UnsavedChanges.retry].
 *
 * Only a failed write is caught. A store that cannot be read, and any error in the change itself,
 * still throws.
 *
 * Everyone using [file] has to go through the same instance, or they would not see what waits.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class KeepingStore(
    private val name: String,
    private val file: DataStore<Preferences>,
    private val unsaved: UnsavedChanges,
    /** Off for what the app only counts for itself, which the user did not just change. */
    private val tellUser: Boolean = true,
) : DataStore<Preferences> {
    /** Everything in the store, with the changes the file lacks; null while the file has them all. */
    private val waiting = MutableStateFlow<Preferences?>(null)
    private val changing = Mutex()

    /** Whether the file has every change. */
    val saved: Boolean get() = waiting.value == null

    // Not combine(): once saved, it could show the file's old content for a moment.
    override val data: Flow<Preferences> = waiting.flatMapLatest { if (it != null) flowOf(it) else file.data }

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        update(tellUser, transform)

    private suspend fun update(tellUser: Boolean, transform: suspend (Preferences) -> Preferences): Preferences =
        changing.withLock {
            // DataStore finishes a write whose caller is gone. Not waiting for it would leave
            // [waiting] behind the file, and the next change would undo this one.
            withContext(NonCancellable) {
                var changed: Preferences? = null
                try {
                    write { transform(it).also { result -> changed = result } }
                } catch (e: IOException) {
                    // Without a result it was not the write that failed.
                    val kept = changed?.toPreferences() ?: throw e
                    waiting.value = kept
                    unsaved.failed(name, e, tellUser) { update(tellUser = false) { it } }
                    kept
                }
            }
        }

    /**
     * Like [updateData], for a change the caller acts on only once it is on the phone, e.g. before
     * a message goes out. A failed write is reported like any other, then thrown: the change is
     * dropped instead of kept in memory, and what waited before keeps waiting.
     */
    suspend fun updateSaved(transform: suspend (Preferences) -> Preferences): Preferences =
        changing.withLock {
            withContext(NonCancellable) {
                var changed = false
                try {
                    write { transform(it).also { changed = true } }
                } catch (e: IOException) {
                    if (changed) unsaved.failed(name, e, tellUser) { update(tellUser = false) { it } }
                    throw e
                }
            }
        }

    /** Writes [transform] of everything, the waiting changes included. Only under [changing]. */
    private suspend fun write(transform: suspend (Preferences) -> Preferences): Preferences {
        val written = file.updateData { stored -> transform(waiting.value ?: stored) }
        waiting.value = null
        unsaved.saved(name)
        return written
    }
}
