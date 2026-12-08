package me.lesh.chatter.upload

import me.lesh.chatter.auth.Decrypted

/** Where a secret sits in an [UploaderSetup]: the key of a preset site, or a header of a site of the user's own. */
internal sealed interface SecretSlot {
    data class PresetKey(val presetId: String) : SecretSlot
    data class Header(val siteId: String, val name: String) : SecretSlot
}

/**
 * How [UploaderStore] keeps the secrets of an [UploaderSetup], the keys of the preset sites and the
 * header values of the user's own: each one encrypted on its own and marked by [MARK], the rest of
 * the file readable. A site thus stays when its key can never be decrypted again, and an older
 * build reads and writes the file without breaking it, since it keeps the encrypted values as
 * they are. Free of Android for the tests.
 */
internal object UploaderSecrets {
    const val MARK = "encrypted:"

    /**
     * A setup with its secrets in the clear, and those still [waiting] for the keystore, as stored.
     * Until one is decrypted its preset goes without a key, and its header keeps the name without a
     * value. [lost] counts those that can never be read again; they stay empty for good.
     */
    class Opened(val setup: UploaderSetup, val waiting: Map<SecretSlot, String>, val lost: Int = 0)

    /** How many secrets of [stored] are in the clear, as older versions kept them. */
    fun countInClear(stored: UploaderSetup): Int = stored.secrets().values.count { it.isNotBlank() && !it.startsWith(MARK) }

    /** [stored] with its encrypted secrets taken out, all of them waiting for [open]. */
    fun read(stored: UploaderSetup): Opened {
        val waiting = stored.secrets().filterValues { it.startsWith(MARK) }
        return Opened(stored.with(waiting.mapValues { "" }), waiting)
    }

    /**
     * Decrypts the [waiting] secrets into [setup], except where the user gave the key or header a
     * new value meanwhile, or removed the header or its site.
     */
    fun open(setup: UploaderSetup, waiting: Map<SecretSlot, String>, decrypt: (String) -> Decrypted): Opened {
        val results = waiting.filterKeys { setup.isEmptyAt(it) }.mapValues { decrypt(it.value.removePrefix(MARK)) }
        val opened = results.mapNotNull { (slot, result) -> (result as? Decrypted.Plain)?.let { slot to it.text } }.toMap()
        return Opened(
            setup = setup.with(opened),
            waiting = waiting.filterKeys { results[it] == Decrypted.Unavailable },
            lost = results.values.count { it == Decrypted.Lost },
        )
    }

    /** [setup] as stored: its secrets encrypted with [encrypt], and those still [waiting] as they were. */
    fun seal(setup: UploaderSetup, waiting: Map<SecretSlot, String>, encrypt: (String) -> String): UploaderSetup {
        val encrypted = setup.secrets().filterValues { it.isNotBlank() }.mapValues { MARK + encrypt(it.value) }
        return setup.with(waiting.filterKeys { setup.isEmptyAt(it) } + encrypted)
    }

    private fun UploaderSetup.secrets(): Map<SecretSlot, String> {
        val presetKeys: List<Pair<SecretSlot, String>> = keys.map { (id, key) -> SecretSlot.PresetKey(id) to key }
        val headers = custom.flatMap { site -> site.host.headers.map { (name, value) -> SecretSlot.Header(site.id, name) to value } }
        return (presetKeys + headers).toMap()
    }

    /**
     * Whether [slot] has no value here: a preset without a key, even one the user took back, since
     * they never saw the key that waits; or a header kept without its value, not a removed one.
     */
    private fun UploaderSetup.isEmptyAt(slot: SecretSlot): Boolean = when (slot) {
        is SecretSlot.PresetKey -> keys[slot.presetId].isNullOrBlank()
        is SecretSlot.Header -> custom.firstOrNull { it.id == slot.siteId }?.host?.headers?.get(slot.name)?.isBlank() == true
    }

    /** This setup with [values] in their slots: a preset gets its key, a header only a new value. Blank keys are left out. */
    private fun UploaderSetup.with(values: Map<SecretSlot, String>): UploaderSetup = copy(
        custom = custom.map { site ->
            val headers = site.host.headers.mapValues { (name, value) -> values[SecretSlot.Header(site.id, name)] ?: value }
            site.copy(host = site.host.copy(headers = headers))
        },
        keys = (keys + values.mapNotNull { (slot, key) -> (slot as? SecretSlot.PresetKey)?.let { it.presetId to key } })
            .filterValues { it.isNotBlank() },
    )
}
