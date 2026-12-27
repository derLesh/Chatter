package me.lesh.chatter.chat

/**
 * The words of a [text] as hashes that ignore case, to rule out entries of a [WordMatcher].
 *
 * A whole-word match covers each word of the entry with exactly one word of the text, so a text
 * without the hash of one of them cannot match. That holds only for characters whose case both
 * regex engines, Java's and Android's ICU, read the same way: ICU takes "ß" for "ss" and "ﬁ" for
 * "fi". Texts with a character not in [isPlain] are left to the regex.
 *
 * Belongs to one thread: it is split when first asked.
 */
internal class TextWords(val text: String) {
    private var hashes = NOT_SPLIT
    private var count = 0
    private var bits = 0L
    private var isPlain = true

    /** False only if no entry with one of the [wanted] hashes, sorted, can match. [wantedBits] are their [bitOf]s. */
    fun mayContain(wanted: IntArray, wantedBits: Long): Boolean {
        split()
        if (!isPlain) return true
        if (bits and wantedBits == 0L) return false
        for (i in 0 until count) if (wanted.binarySearch(hashes[i]) >= 0) return true
        return false
    }

    /** The hash of the longest word, as the rarest in chat, or null if [text] has no word or is not plain. */
    fun longestWord(): Int? {
        split()
        if (!isPlain || count == 0) return null
        var longest = 0
        var hash = 0
        forEachWord { wordHash, length ->
            if (length > longest) {
                longest = length
                hash = wordHash
            }
        }
        return hash
    }

    private fun split() {
        if (hashes !== NOT_SPLIT) return
        hashes = IntArray(FIRST_SIZE)
        isPlain = forEachWord { hash, _ ->
            if (count == hashes.size) hashes = hashes.copyOf(count * 2)
            hashes[count++] = hash
            bits = bits or bitOf(hash)
        }
    }

    /** False if it stopped at a character that is not plain. */
    private inline fun forEachWord(onWord: (hash: Int, length: Int) -> Unit): Boolean {
        var hash = 0
        var length = 0
        var i = 0
        while (i < text.length) {
            val char = text[i]
            if (char.code >= 0x80) {
                val codePoint = text.codePointAt(i)
                if (!isPlain(codePoint)) return false
                i += Character.charCount(codePoint) - 1
            }
            if (isPlainWordCharacter(char)) {
                hash = hash * 31 + fold(char)
                length++
            } else if (length > 0) {
                onWord(hash, length)
                hash = 0
                length = 0
            }
            i++
        }
        if (length > 0) onWord(hash, length)
        return true
    }

    companion object {
        private val NOT_SPLIT = IntArray(0)
        private const val FIRST_SIZE = 16

        fun bitOf(hash: Int): Long = 1L shl (hash xor (hash ushr 16))

        /**
         * Characters that match only themselves and, for letters, their one other case. Left out are
         * µ, ß, İ, ı, ŉ and ſ, which also match other letters. TextWordsTest compares the whole list
         * with the regex.
         */
        fun isPlain(codePoint: Int): Boolean = when (codePoint) {
            in 0x00..0x7F -> true
            0xB5, 0xDF, 0x130, 0x131, 0x149, 0x17F -> false
            // Latin with accents.
            in 0x80..0x17F -> true
            // Cyrillic.
            in 0x400..0x45F -> true
            // Dashes, quotes, dots and the joiners inside emoji.
            in 0x200B..0x2027 -> true
            // Symbols and emoji.
            in 0x2600..0x27BF, 0xFE0F, in 0x1F1E6..0x1F1FF, in 0x1F300..0x1FAFF -> true
            // Invisible, put behind a message to send it twice.
            0xE0000 -> true
            else -> false
        }

        /** What the regex calls [\p{L}\p{N}_]. Among plain characters no surrogate is one. */
        fun isPlainWordCharacter(char: Char): Boolean = when {
            char.code < 0x80 -> char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char == '_'
            else -> when (Character.getType(char).toByte()) {
                Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER,
                Character.MODIFIER_LETTER, Character.OTHER_LETTER,
                Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER,
                -> true
                else -> false
            }
        }

        private fun fold(char: Char): Int = when {
            char.code >= 0x80 -> Character.toLowerCase(char).code
            char in 'A'..'Z' -> char.code + ('a' - 'A')
            else -> char.code
        }
    }
}
