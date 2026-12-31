package me.lesh.chatter.testing

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/** Answers only once [read] is completed, as the real store right after the start. */
internal class SlowStore(private val store: DataStore<Preferences> = MemoryStore()) : DataStore<Preferences> by store {
    val read = CompletableDeferred<Unit>()
    override val data = flow {
        read.await()
        emitAll(store.data)
    }
}
