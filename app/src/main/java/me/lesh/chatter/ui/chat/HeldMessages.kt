package me.lesh.chatter.ui.chat

import me.lesh.chatter.chat.ChatItem

/** The messages AutoMod holds that offer their buttons but are not among the rows [onScreen], by their keys. */
internal fun List<ChatItem>.heldOffScreen(onScreen: Collection<Any>): List<ChatItem> =
    filter { it.autoMod?.open == true && it.listKey !in onScreen }

/**
 * Where the button for held messages goes from the rows [onScreen], newest first: to the next one below
 * them, and from the last one to the oldest again. So each tap leads to another one, also past those
 * the user leaves to others.
 */
internal fun List<ChatItem>.nextHeld(onScreen: List<Any>): ChatItem? {
    val held = heldOffScreen(onScreen)
    val newestOnScreen = indexOfLast { it.listKey == onScreen.firstOrNull() }
    return held.firstOrNull { indexOf(it) > newestOnScreen } ?: held.firstOrNull()
}
