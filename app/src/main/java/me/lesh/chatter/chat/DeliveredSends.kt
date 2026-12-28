package me.lesh.chatter.chat

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first

/**
 * The ids of messages that went out after Android had saved their text as a draft, which it does
 * only when the window is left. If the process then ends, the draft is dropped instead of offered
 * for sending again.
 */
class DeliveredSends(private val store: DataStore<Preferences>) {
    suspend fun add(sendId: String) {
        store.edit { it[SEND_IDS] = (it.sendIds() + sendId).takeLast(MAX_KEPT).joinToString(",") }
    }

    suspend fun all(): Set<String> = store.data.first().sendIds().toSet()

    private fun Preferences.sendIds() = this[SEND_IDS]?.split(',').orEmpty()

    private companion object {
        val SEND_IDS = stringPreferencesKey("delivered_sends")

        /** Only the last few can still be in a saved window. */
        const val MAX_KEPT = 20
    }
}
