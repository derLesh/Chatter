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

/** The user's [ChatRule]s, in the order they are applied. */
class RuleRepository(private val store: DataStore<Preferences>, scope: CoroutineScope) {
    private val storedRules = store.data.map { p -> decode(p[RULES]).orEmpty() }

    val rules: StateFlow<List<ChatRule>> = storedRules.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** The rules as stored, where [rules] would still be empty right after the start. */
    suspend fun stored(): List<ChatRule> = storedRules.first()

    /** Adds a rule, or replaces the one with the same id. False when there is no room for another. */
    suspend fun save(rule: ChatRule): Boolean {
        var room = true
        update { list ->
            val known = list.any { it.id == rule.id }
            room = known || list.size < MAX_RULES
            when {
                known -> list.map { if (it.id == rule.id) rule else it }
                room -> list + rule
                else -> list
            }
        }
        return room
    }

    suspend fun delete(id: String) = update { list -> list.filterNot { it.id == id } }

    suspend fun setEnabled(id: String, enabled: Boolean) = update { list ->
        list.map { if (it.id == id) it.copy(enabled = enabled) else it }
    }

    /** Replaces all rules, for restoring a backup. */
    suspend fun replaceAll(rules: List<ChatRule>) = store.edit { it[RULES] = AppJson.encodeToString(rules) }

    /** Never writes over rules it cannot read; see [decodeStored]. */
    private suspend fun update(transform: (List<ChatRule>) -> List<ChatRule>) {
        store.edit { p ->
            val current = decode(p[RULES]) ?: return@edit
            p[RULES] = AppJson.encodeToString(transform(current))
        }
    }

    companion object {
        /** Every message is checked against each of them. */
        const val MAX_RULES = 500

        /** Room for a regular expression over a long list of words. */
        const val MAX_PATTERN = 2000

        private val RULES = stringPreferencesKey("chat_rules")

        private fun decode(raw: String?): List<ChatRule>? = decodeStored<List<ChatRule>>(raw, emptyList(), "rules")
            // Rules stored up to 0.20.0 and in backups can have the # in front, which matched no channel.
            // One with nothing after the # keeps it: without a channel the rule would act in all of them.
            ?.map { it.copy(channel = ChatRule.channelLogin(it.channel) ?: it.channel) }
    }
}
