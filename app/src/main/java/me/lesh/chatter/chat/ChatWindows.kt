package me.lesh.chatter.chat

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import java.util.concurrent.ConcurrentHashMap

/**
 * The chat windows on screen and the channels each shows.
 *
 * There can be two: the app and a bubble over another app. A single flag could not tell them apart,
 * so each window reports for itself and the answers are combined here. Windows are keyed by
 * identity (their view model). A window shows several channels while on a combined chat.
 */
class ChatWindows {
    private val open = ConcurrentHashMap.newKeySet<Any>()
    private val openBubbles = ConcurrentHashMap.newKeySet<Any>()
    private val shown = ConcurrentHashMap<Any, Set<String>>()
    private val covered = ConcurrentHashMap.newKeySet<Any>()

    private val _anyVisible = MutableStateFlow(false)
    /** Whether any window of the app is in front. */
    val anyVisible: StateFlow<Boolean> = _anyVisible

    /** Runs [action] once each time no window has been in front for [forMs]; one coming back sooner calls it off. */
    suspend fun onceHiddenFor(forMs: Long, action: suspend () -> Unit) {
        anyVisible.collectLatest { visible ->
            if (visible) return@collectLatest
            delay(forMs)
            action()
        }
    }

    /**
     * Whether a bubble is in front. Unlike [anyVisible] it ignores the app's own window, which may
     * report leaving only after its task is already gone.
     */
    val bubbleVisible: Boolean get() = openBubbles.isNotEmpty()

    private val _appVisible = MutableStateFlow(false)
    /** Whether the app's own window is in front, not just a bubble. */
    val appVisible: StateFlow<Boolean> = _appVisible

    private val unfinished = ConcurrentHashMap<Any, () -> Boolean>()

    /** [isUnfinished] says, on the main thread, whether closing the app would lose what the user does in [owner]. */
    fun watchUnfinished(owner: Any, isUnfinished: () -> Boolean) {
        unfinished[owner] = isUnfinished
    }

    fun forgetUnfinished(owner: Any) {
        unfinished -= owner
    }

    /** Whether the app has something open that closing it would lose, such as a draft or a login. Main thread only. */
    fun hasUnfinished(): Boolean = unfinished.values.any { it() }

    /** Whether [window] itself is on screen. */
    fun isVisible(window: Any): Boolean = window in open

    /** A window came to the front or left it, showing [channels] while there. */
    fun setVisible(window: Any, visible: Boolean, channels: Set<String>, inBubble: Boolean = false) {
        if (visible) open.add(window) else open.remove(window)
        if (visible && inBubble) openBubbles.add(window) else openBubbles.remove(window)
        setChannels(window, if (visible) channels else emptySet())
        _anyVisible.value = open.isNotEmpty()
        _appVisible.value = open.any { it !in openBubbles }
    }

    private val _watched = MutableStateFlow<Set<String>>(emptySet())
    /** Every channel on screen in any window. */
    val watched: StateFlow<Set<String>> = _watched

    /** The channels a window shows now; empty while it shows no chat. */
    fun setChannels(window: Any, channels: Set<String>) {
        if (channels.isEmpty()) shown.remove(window) else shown[window] = channels
        updateWatched()
    }

    /** Another screen, such as the settings, covers the chat of [window] or no longer does. */
    fun setCovered(window: Any, isCovered: Boolean) {
        if (isCovered) covered.add(window) else covered.remove(window)
        updateWatched()
    }

    private fun updateWatched() {
        _watched.value = shown.entries.filter { it.key !in covered }.flatMapTo(HashSet()) { it.value }
    }

    /** Whether [channel] is on screen in any window. */
    fun isWatching(channel: String): Boolean = channel in _watched.value

    /**
     * Whether the user learns of a mention in [channel] without a notification. The app counts the
     * unread mentions of every channel, while a bubble shows nothing but its own channel.
     */
    fun tellsOfMention(channel: String): Boolean = appVisible.value || isWatching(channel)

    /** Like [tellsOfMention], for a whisper; a bubble shows it only with [whispersInChat]. */
    fun tellsOfWhisper(whispersInChat: Boolean): Boolean = appVisible.value || (whispersInChat && _watched.value.isNotEmpty())

    /** The person whose whisper conversation the inbox shows, or null while it shows none. */
    val whisperConversation = MutableStateFlow<WhisperPartner?>(null)

    /**
     * Whether [whisper] would be seen right away: its conversation is open in the app. The list of
     * conversations does not count, as a new whisper there only adds to a count.
     */
    fun isReading(whisper: InboxWhisper): Boolean = appVisible.value && whisperConversation.value?.isWith(whisper) == true
}
