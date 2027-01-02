package me.lesh.chatter.ui

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * True while the screen it is read in slides or is dragged away. Messages and undo offers come from
 * one channel each, which the screen coming in collects too: one the leaving screen takes would be
 * shown only as it disappears, so it lets them be.
 */
val LocalScreenLeaving = compositionLocalOf { false }

/** Whether the screen it is read in still slides or is dragged in. */
val LocalScreenArriving = staticCompositionLocalOf { { false } }
