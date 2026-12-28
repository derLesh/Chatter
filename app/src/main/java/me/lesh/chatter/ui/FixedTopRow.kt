package me.lesh.chatter.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * The first row of a list with the newest entry on top. A lazy list holds on to the row it shows
 * first: with the newest entry there, the next one would come in out of sight above it. Not 0 dp
 * high, as a list never counts an empty row as its first.
 */
internal fun LazyListScope.fixedTopRow() = item(key = "top", contentType = "top") { Spacer(Modifier.height(1.dp)) }
