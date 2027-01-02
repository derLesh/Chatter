package me.lesh.chatter.ui.settings

import java.text.Normalizer
import java.util.Locale

/** Matching for the settings search. Lenient: ignores accents and umlauts and word order. */
object SettingsSearch {
    private val marks = Regex("\\p{Mn}+")
    private val spaces = Regex("\\s+")

    /** Lower case, without accents, "ß" as "ss". */
    fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD).replace(marks, "").lowercase(Locale.ROOT).replace("ß", "ss")

    /** The words of [query], normalized. */
    fun words(query: String): List<String> = normalize(query).split(spaces).filter { it.isNotEmpty() }

    /** Whether each of [words] occurs in one of [texts], all of them normalized; no words match nothing. */
    fun matches(words: List<String>, texts: List<String>): Boolean =
        words.isNotEmpty() && words.all { word -> texts.any { word in it } }
}
