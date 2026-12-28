package me.lesh.chatter.util

/** [take], but never half of an emoji: a lone half shows as a broken character and is saved as "?". */
fun String.takeWhole(maxLength: Int): String =
    if (length > maxLength && maxLength > 0 && this[maxLength - 1].isHighSurrogate()) take(maxLength - 1) else take(maxLength)
