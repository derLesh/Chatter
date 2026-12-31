package me.lesh.chatter.util

import java.util.Locale

/** "3:33" or "1:02:03", as video players write it. */
internal fun durationText(seconds: Long): String {
    val hours = seconds / 3600
    val minutes = seconds / 60 % 60
    val rest = seconds % 60
    return if (hours > 0) "%d:%02d:%02d".format(Locale.ROOT, hours, minutes, rest) else "%d:%02d".format(Locale.ROOT, minutes, rest)
}
