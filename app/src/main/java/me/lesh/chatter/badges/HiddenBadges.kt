package me.lesh.chatter.badges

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
import kotlinx.serialization.Serializable
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.net.decodeStored

/**
 * A kind of badge the user hid in every channel, matched by provider and [Badge.set]. The other
 * badges of the same provider stay.
 */
@Serializable
data class HiddenBadge(
    val provider: BadgeProvider,
    val set: String,
    /** The title of the badge it was hidden from, for the list in the settings. */
    val title: String,
    /** Its picture, for the same list. */
    val url: String? = null,
    /** Its picture for light themes; see [Badge.urlOnLight]. */
    val urlOnLight: String? = null,
    /** The colour behind its picture; see [Badge.background]. */
    val background: Int? = null,
) {
    val kind: String get() = Badge.kindOf(provider, set)
}

/** Hidden kinds of badges, kept next to the settings so they move to a new phone with them. */
class HiddenBadgeRepository(private val store: DataStore<Preferences>, scope: CoroutineScope) {
    private val storedBadges = store.data.map { p -> decode(p[HIDDEN_BADGES]).orEmpty() }

    val hidden: StateFlow<List<HiddenBadge>> = storedBadges.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** The hidden kinds as stored, where [hidden] would still be empty right after the start. */
    suspend fun stored(): List<HiddenBadge> = storedBadges.first()

    /** [Badge.kind] of every hidden kind, for a lookup per badge while chat lines are drawn. */
    val hiddenKinds: StateFlow<Set<String>> = hidden
        .map { list -> list.mapTo(HashSet()) { it.kind } }
        .stateIn(scope, SharingStarted.Eagerly, emptySet())

    /** Hides every badge of [badge]'s kind. False when there is no room for another. */
    suspend fun hide(badge: Badge): Boolean {
        var room = true
        change { all ->
            val others = all.filterNot { it.kind == badge.kind }
            room = others.size < all.size || all.size < MAX_HIDDEN
            if (room) others + HiddenBadge(badge.provider, badge.set, badge.title, badge.url, badge.urlOnLight, badge.background) else all
        }
        return room
    }

    suspend fun show(kind: String) = change { all -> all.filterNot { it.kind == kind } }

    /** Replaces all hidden kinds, for restoring a backup. */
    suspend fun replaceAll(all: List<HiddenBadge>) = store.edit { p -> p[HIDDEN_BADGES] = AppJson.encodeToString(all) }

    private suspend fun change(edit: (List<HiddenBadge>) -> List<HiddenBadge>) = store.edit { p ->
        // Never writes over a list it cannot read; see decodeStored.
        val all = decode(p[HIDDEN_BADGES]) ?: return@edit
        p[HIDDEN_BADGES] = AppJson.encodeToString(edit(all))
    }

    companion object {
        const val MAX_HIDDEN = 500

        private val HIDDEN_BADGES = stringPreferencesKey("hidden_badges")

        private fun decode(raw: String?): List<HiddenBadge>? = decodeStored(raw, emptyList(), "hidden badges")
    }
}
