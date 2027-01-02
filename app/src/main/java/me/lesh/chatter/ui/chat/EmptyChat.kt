package me.lesh.chatter.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import me.lesh.chatter.R
import me.lesh.chatter.ui.EmptyText

/** Why a chat has no messages to show. Whether somebody wrote before, Chatter cannot know. */
enum class EmptyChatReason { NothingToLoad, LoadingFailed, LoadingOff }

/**
 * Says in the middle of a chat without messages why there are none, once [reason] has held for a
 * moment: a chat about to fill would only flash it. [topInset] and [bottomInset] are what floats
 * over the chat.
 */
@Composable
internal fun EmptyChat(reason: EmptyChatReason?, topInset: () -> Dp, bottomInset: () -> Dp, modifier: Modifier = Modifier) {
    var settled by remember { mutableStateOf<EmptyChatReason?>(null) }
    LaunchedEffect(reason) {
        if (reason != null) delay(SETTLE_MS)
        settled = reason
    }
    if (reason != null && reason == settled) EmptyChatText(reason, modifier.padding(top = topInset(), bottom = bottomInset()))
}

@Composable
internal fun EmptyChatText(reason: EmptyChatReason, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        EmptyText(
            title = stringResource(
                when (reason) {
                    EmptyChatReason.NothingToLoad -> R.string.chat_empty
                    EmptyChatReason.LoadingFailed -> R.string.chat_history_failed
                    EmptyChatReason.LoadingOff -> R.string.chat_empty_loading_off
                },
            ),
            hint = stringResource(R.string.chat_empty_hint),
            modifier = Modifier
                // Large text in a bubble with the keyboard open needs more room than there is.
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 32.dp, vertical = 16.dp)
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        )
    }
}

private const val SETTLE_MS = 1_000L
