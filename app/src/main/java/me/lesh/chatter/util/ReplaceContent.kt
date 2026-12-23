package me.lesh.chatter.util

import android.content.ContentResolver
import android.net.Uri

/**
 * Makes [bytes] all there is in the file at [uri], or throws. Android's default mode only writes
 * over the start, so a longer file the user chose to replace would keep its old end.
 */
fun ContentResolver.replaceContent(uri: Uri, bytes: ByteArray) =
    openOutputStream(uri, "wt")?.use { it.write(bytes) } ?: error("no output stream")
