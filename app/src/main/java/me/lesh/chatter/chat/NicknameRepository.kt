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
 * Nicknames the user gave other chatters, by login and not per channel: a nickname applies wherever
 * that person chats.
 */
class NicknameRepository(private val store: DataStore<Preferences>, scope: CoroutineScope) {
    private val storedNicknames = store.data.map { p -> decode(p[NICKNAMES]).orEmpty() }

    /** Nickname by lowercase login. */
    val nicknames: StateFlow<Map<String, String>> = storedNicknames.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /** The nicknames as stored, where [nicknames] would still be empty right after the start. */
    suspend fun stored(): Map<String, String> = storedNicknames.first()

    /** Sets a nickname; blank restores the Twitch name. False when there is no room for another. */
    suspend fun set(login: String, nickname: String): Boolean {
        val key = login.lowercase()
        var room = true
        store.edit { p ->
            // Never writes over nicknames it cannot read; see decodeStored.
            val all = decode(p[NICKNAMES]) ?: return@edit
            val chosen = nickname.trim().takeWhole(maxLength(all[key].orEmpty()))
            room = chosen.isEmpty() || key in all || all.size < MAX_NICKNAMES
            if (room) p[NICKNAMES] = AppJson.encodeToString(if (chosen.isEmpty()) all - key else all + (key to chosen))
        }
        return room
    }

    /** Replaces all nicknames, for restoring a backup. */
    suspend fun replaceAll(all: Map<String, String>) = store.edit { p ->
        p[NICKNAMES] = AppJson.encodeToString(all.mapKeys { it.key.lowercase() })
    }

    fun nicknameOf(login: String?): String? = login?.let { nicknames.value[it.lowercase()] }

    companion object {
        const val MAX_LENGTH = 200
        const val MAX_NICKNAMES = 2000

        /** How long [current] may become; one from before there was a limit keeps its length. */
        fun maxLength(current: String): Int = maxOf(MAX_LENGTH, current.length)

        private val NICKNAMES = stringPreferencesKey("chatter_nicknames")

        private fun decode(raw: String?): Map<String, String>? = decodeStored(raw, emptyMap(), "nicknames")
    }
}
