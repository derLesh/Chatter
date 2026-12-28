package me.lesh.chatter.chat

/**
 * Finds the user's name or keywords as whole words; see [WordMatcher]. The [shownName] of someone
 * who writes it in another script than their login counts behind an "@" only: names like "하루" or
 * "さくら" are everyday words.
 */
class MentionMatcher(login: String, keywords: List<String>, shownName: String = "") {
    private val words = WordMatcher.of((listOf(login) + keywords).map { it.trim().removePrefix("@") })
    private val atShownName = shownName.trim().takeUnless { it.isEmpty() || it.equals(login, ignoreCase = true) }?.let { WordMatcher.of(listOf("@$it")) }

    fun matches(text: String): Boolean = words?.containsIn(text) == true ||
        (atShownName != null && '@' in text && atShownName.containsIn(text))
}
