package me.lesh.chatter.chat

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.net.decodeStored
import me.lesh.chatter.util.takeWhole

/**
 * Private notes the user keeps on other chatters, by login and not per channel. They never leave
 * the phone except in a backup file the user saves.
 */
class NoteRepository(private val store: DataStore<Preferences>, scope: CoroutineScope) {
    private val storedNotes = store.data.map { p -> decode(p[NOTES]).orEmpty() }

    /** Note by lowercase login. */
    val notes: StateFlow<Map<String, String>> = storedNotes.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /** The notes as stored, where [notes] would still be empty right after the start. */
    suspend fun stored(): Map<String, String> = storedNotes.first()

    /** Sets a note; blank removes it. False when there is no room for another. */
    suspend fun set(login: String, note: String): Boolean {
        val key = login.lowercase()
        val written = note.trim().takeWhole(MAX_LENGTH)
        var room = true
        store.edit { p ->
            // Never writes over notes it cannot read; see decodeStored.
            val all = decode(p[NOTES]) ?: return@edit
            room = written.isEmpty() || key in all || all.size < MAX_NOTES
            if (room) p[NOTES] = AppJson.encodeToString(if (written.isEmpty()) all - key else all + (key to written))
        }
        return room
    }

    /** Replaces all notes, for restoring a backup. */
    suspend fun replaceAll(all: Map<String, String>) = store.edit { p ->
        p[NOTES] = AppJson.encodeToString(all.mapKeys { it.key.lowercase() })
    }

    companion object {
        const val MAX_LENGTH = 500
        const val MAX_NOTES = 2000

        private val NOTES = stringPreferencesKey("chatter_notes")

        private fun decode(raw: String?): Map<String, String>? = decodeStored(raw, emptyMap(), "notes")
    }
}
