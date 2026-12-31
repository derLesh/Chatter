package me.lesh.chatter.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.CommandParser
import me.lesh.chatter.chat.Refusal
import me.lesh.chatter.chat.SavedReply
import me.lesh.chatter.chat.SendResult
import me.lesh.chatter.chat.SlowWait
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.ui.chat.PlannedTime
import java.util.UUID

/** What a [Composer] needs from the chat to send. */
internal interface Outbox {
    /**
     * [sendId] comes back in a [Refusal] of this message. [account] is the user id it was written
     * as; it goes out as that account or not at all. See [ChatRepository.send].
     */
    suspend fun send(channel: String, text: String, replyTo: ChatItem?, sendId: String, account: String?): SendResult

    /** How many seconds slow mode makes the user wait in [channel] after writing there. */
    fun slowSeconds(channel: String): Int

    /** Tells the user why a message did not go out. */
    suspend fun report(result: SendResult)
}

/**
 * What one window is writing: the input, the message it answers, the drafts of the pages not on
 * screen and the channel a message goes to. Drafts belong to the account they were written as, and
 * [save] keeps them for when Android ends the process in the background.
 *
 * [onInputReplaced] is called when the input changes without the user typing, after a send or a
 * refusal, so suggestions can follow.
 */
internal class Composer(
    private val scope: CoroutineScope,
    private val outbox: Outbox,
    private val onInputReplaced: () -> Unit = {},
    /** Gets the page and the id of each message sent from this window. A picture's may already be in the chat by then. */
    private val onSending: (page: String, sendId: String) -> Unit = { _, _ -> },
    /** Gets the id of a message [save] kept as a draft, once it went out and Twitch did not refuse it. */
    private val onSavedDraftDelivered: suspend (sendId: String) -> Unit = {},
    /** Deletes the start of the text as the keyboard would, which sets [input]; see [FieldKeyboard.deleteStart]. */
    private val deleteStart: (text: TextFieldValue, length: Int) -> Unit = { _, _ -> },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private var shownInput by mutableStateOf(TextFieldValue(""))
    var input: TextFieldValue
        get() = shownInput
        set(value) {
            val typed = value.text != shownInput.text
            onItsWay = onItsWay?.takeIf { value.leavesAlone(it, before = shownInput) }
            shownInput = value
            if (typed && takingOut != null) takeOutSentAfterPause()
        }

    private var onItsWay: String? = null

    /** Runs from when [onItsWay] went out until it is taken out of the input. */
    private var takingOut: Job? = null

    var replyTo by mutableStateOf<ChatItem?>(null)
        private set

    /**
     * When the input goes out while it is written for later; null sends it right away. It stays
     * with its page's draft, so it never carries over to another page's message.
     */
    var plannedTime by mutableStateOf<PlannedTime?>(null)

    /** The bot command whose hint the user pulled down in this draft; see [Draft.tuckedHint]. */
    var tuckedHint by mutableStateOf<String?>(null)

    /**
     * Counts the drafts brought onto the screen, by page or account, so what was started for one,
     * like a hint settling after a swipe, can tell it no longer has it.
     */
    var draftShown by mutableIntStateOf(0)
        private set

    /**
     * Number of replies started. The input opens the keyboard for each new one, but not for a reply
     * restored with its page's draft.
     */
    var replyStarts by mutableIntStateOf(0)
        private set

    /** Pages with an unsent draft, marked next to their name. */
    var draftPages by mutableStateOf<Set<String>>(emptySet())
        private set

    /**
     * Where typed messages go. On a channel's page that channel; on a combined chat the channel the
     * user picked, or the one of the message being answered. Null without a page and with a
     * [lostChannel].
     */
    var sendChannel by mutableStateOf<String?>(null)
        private set

    /**
     * The channel the input was written for, once it left the combined chat. Nothing is sent until
     * the user picks another one, or the text would reach people it was not meant for.
     */
    var lostChannel by mutableStateOf<String?>(null)
        private set

    /** The page on screen: a channel or a combined chat key. */
    var shownPage by mutableStateOf<String?>(null)
        private set

    /** The channels of [shownPage]: one, or all channels of the combined chat. */
    var shownChannels: List<String> = emptyList()
        private set

    /** The page on screen if it shows [channel], as a combined chat can, else the channel's own. */
    fun pageShowing(channel: String): String = shownPage?.takeIf { channel in shownChannels } ?: channel

    /** The channel last written in per combined chat. */
    private val sendChannels = HashMap<String, String>()

    /**
     * Drafts of pages not on screen. A single shared input would carry text to the next page, and a
     * swipe mid-sentence would send it there.
     */
    private val drafts = HashMap<String, Draft>()

    /** Set while a conversation is open, which shares the input but answers its own message. */
    private var beforeConversation: BeforeConversation? = null

    /**
     * The [draft] to go on with once the conversation closes, unless something else than
     * [textInInput] stands in the input by then. The two texts differ once Twitch refused a message
     * meanwhile, which waits in the draft.
     */
    private data class BeforeConversation(val draft: Draft, val textInInput: String)

    /** The account [drafts] and the input belong to; null for a guest, who cannot write. */
    private var account: String? = null

    /** The drafts of the other accounts on the phone, by user id, until one of them is active again. */
    private val otherAccounts = HashMap<String, Map<String, Draft>>()

    /** The user ids of the accounts on the phone, as [useAccount] last named them. */
    private var known: Set<String> = emptySet()

    /**
     * A message this window sent: the account it went out as, page, answered message, time and the
     * id it went out under, in case Twitch refuses it.
     */
    private class Sent(
        val text: String,
        val account: String?,
        val channel: String,
        val page: String,
        val replyTo: ChatItem?,
        val at: Long,
        val sendId: String,
    )

    /**
     * The last message this window sent per account and channel, so one account's message still
     * waiting for Twitch's answer is not lost to the next account writing there.
     */
    private val sent = HashMap<Pair<String?, String>, Sent>()

    /**
     * Pages with a message on its way, per account. A second tap there would send the same text
     * again; another account's draft on that page is a message of its own.
     */
    private val sendingPages = mutableStateMapOf<Pair<String?, String>, OnItsWay>()

    private class OnItsWay(val submitted: Draft, val sendId: String)

    /** The ids of messages [save] kept as a draft while they were on their way. */
    private val savedOnItsWay = HashSet<String>()

    /** By send id, those that went out and may still be refused before [onSavedDraftDelivered]. */
    private val awaitingRefusal = HashMap<String, Job>()

    /** By send id. */
    private val restoredOnItsWay = HashMap<String, RestoredOnItsWay>()

    private class RestoredOnItsWay(val account: String, val page: String, val onceDelivered: Draft?)

    /** Whether the input on screen is on its way, e.g. waiting for the connection to come back. */
    val sendingShown: Boolean get() = shownPage?.let { (account to it) in sendingPages } == true

    /** Whether any account has a draft or a message on its way here. */
    val hasUnsent: Boolean
        get() = !currentDraft().isEmpty || drafts.isNotEmpty() || otherAccounts.isNotEmpty() || sendingPages.isNotEmpty()

    /**
     * When slow mode lets the user write again, per account and channel: it holds back only the
     * account that wrote. Only this window's messages are known.
     */
    private val slowWaits = mutableStateMapOf<Pair<String?, String>, SlowWait>()

    /** Slow mode's wait in [sendChannel] after the user's last message there, which may be over. */
    val sendWait: SlowWait? get() = sendChannel?.let { slowWaits[account to it] }

    /**
     * Shows [page], which reads [channels]. False if nothing changed. The same page with other
     * channels is a combined chat that was edited; its input stays.
     */
    fun show(page: String?, channels: List<String>): Boolean {
        if (shownPage == page && shownChannels == channels) return false
        val draftChannel = if (shownPage == page) currentDraft().channel else swapDraft(shownPage, page)?.channel
        shownPage = page
        shownChannels = channels
        aim(draftChannel)
        return true
    }

    /** Decides where the input goes: to the channel it was [writtenFor], if any. */
    private fun aim(writtenFor: String?) {
        val wanted = replyTo?.channel ?: writtenFor
        val shown = wanted?.takeIf { it in shownChannels }
        if (wanted != null && shown == null && (input.text.isNotBlank() || plannedTime != null)) {
            sendChannel = null
            lostChannel = wanted
            return
        }
        if (shown == null) replyTo = null
        lostChannel = null
        sendChannel = shown
            ?: shownPage?.let { sendChannels[it] }?.takeIf { it in shownChannels }
            ?: shownChannels.firstOrNull()
    }

    /** Stores the input under [from] and restores the draft of [to], which it returns. */
    private fun swapDraft(from: String?, to: String?): Draft? {
        if (from != null) {
            val left = draftToKeep()
            if (left.isEmpty) drafts.remove(from) else drafts[from] = left
        }
        return bringBack(to)
    }

    /** Puts the draft of [page] on the screen, or an empty input. */
    private fun bringBack(page: String?): Draft? {
        beforeConversation = null
        val draft = page?.let(drafts::remove)
        stopTakingOut()
        input = draft?.input ?: TextFieldValue("")
        onItsWay = draft?.onItsWay
        replyTo = draft?.replyTo
        plannedTime = draft?.plannedTime
        tuckedHint = draft?.tuckedHint
        draftPages = drafts.keys.toSet()
        draftShown++
        return draft
    }

    private fun currentDraft(): Draft {
        val draft = Draft(input, replyTo, plannedTime, tuckedHint, sendChannel ?: lostChannel, onItsWay)
        return if (takingOut == null) draft else draft.withoutSent()
    }

    /** The draft from before the open conversation, as long as its text was neither changed nor sent there. */
    private fun untouchedByConversation(): Draft? =
        beforeConversation?.takeIf { it.textInInput == input.text && !sendingShown }?.draft

    /** The input on screen, for when the page or the app goes away; an open conversation goes with it. */
    private fun draftToKeep(): Draft {
        val before = untouchedByConversation() ?: return currentDraft()
        return currentDraft().copy(input = before.input, replyTo = before.replyTo, channel = before.channel)
    }

    /** Writes in [channel] from now on; it must be one of the page's channels. */
    fun selectSendChannel(channel: String) {
        if (channel !in shownChannels || channel == sendChannel) return
        sendChannel = channel
        lostChannel = null
        shownPage?.let { sendChannels[it] = channel }
        // A reply goes to the channel of the message it answers.
        if (replyTo?.channel != channel) replyTo = null
    }

    /**
     * Answers [item] with the next message. False when its channel is not on the page shown, as the
     * answer would go to another one.
     */
    fun startReply(item: ChatItem): Boolean {
        if (item.channel !in shownChannels) return false
        selectSendChannel(item.channel)
        replyTo = item
        replyStarts++
        return true
    }

    fun cancelReply() {
        replyTo = null
    }

    /** Call before the conversation starts its own reply. */
    fun openConversation() {
        beforeConversation = BeforeConversation(draftToKeep(), currentDraft().input.text)
    }

    /** Goes on with what was written before. Text from the conversation stays, but answers nobody. */
    fun closeConversation() {
        if (!returnFromConversation()) cancelReply()
    }

    /** The conversation went away without being closed. Text written in it keeps its message. */
    fun leaveConversation() {
        if (beforeConversation == null) return
        if (!returnFromConversation() && input.text.isBlank()) cancelReply()
    }

    private fun returnFromConversation(): Boolean {
        val before = untouchedByConversation()
        beforeConversation = null
        if (before == null) return false
        // With nothing begun before, a combined chat stays on the channel last answered in.
        if (!before.isEmpty) before.channel?.let(::selectSendChannel)
        replyTo = before.replyTo
        if (before.input.text != input.text) {
            input = before.input
            onInputReplaced()
        }
        // The channel may have left the combined chat, before or during the conversation.
        if (!before.isEmpty) aim(before.channel)
        return true
    }

    /** Closing the conversation must not start an answer again that went out from it. */
    private fun forgetAnswered(item: ChatItem) {
        beforeConversation = beforeConversation?.let {
            if (it.draft.replyTo?.id == item.id) it.copy(draft = it.draft.copy(replyTo = null)) else it
        }
    }

    /** Stops answering [item], here or in the draft of a page not on screen; what was typed stays. */
    fun dropReply(item: ChatItem) {
        forgetAnswered(item)
        if (replyTo?.id == item.id) replyTo = null
        drafts.filterValues { it.replyTo?.id == item.id }.forEach { (page, draft) -> keepDraft(page, draft.copy(replyTo = null)) }
    }

    /**
     * The picture screen sent [message], and [pageShowing] its channel opens next. That page gets
     * the text back if Twitch refuses it, as the screen has closed by then.
     */
    fun sentPictures(message: SentPictures) {
        message.replyTo?.let(::dropReply)
        if (CommandParser.parse(message.text) != null) return
        val page = pageShowing(message.channel)
        onSending(page, message.sendId)
        sent[message.account to message.channel] = Sent(
            message.text,
            message.account,
            message.channel,
            page,
            message.replyTo,
            now(),
            message.sendId,
        )
    }

    fun send() {
        // A message written for later only goes out through planning, even if a tap raced the page
        // that carries the time onto the screen.
        if (plannedTime != null) return
        val channel = sendChannel ?: return
        val page = shownPage ?: return
        // The account on screen when Send was tapped, even if another one is active by the time the
        // chat takes the message.
        val writer = account
        if (writer to page in sendingPages) return
        takeOutSent()
        val submitted = Draft(input, replyTo)
        val text = submitted.input.text.trim()
        onItsWay = submitted.input.text.trimEnd().ifEmpty { null }
        val sendId = UUID.randomUUID().toString()
        sendingPages[writer to page] = OnItsWay(submitted, sendId)
        if (CommandParser.parse(text) == null) onSending(page, sendId)
        scope.launch {
            try {
                when (val result = outbox.send(channel, text, submitted.replyTo, sendId, writer)) {
                    SendResult.Ok -> {
                        // A command is not a message: no slow mode, nothing to restore.
                        if (CommandParser.parse(text) == null) {
                            val at = now()
                            sent[writer to channel] = Sent(text, writer, channel, page, submitted.replyTo, at, sendId)
                            val slow = outbox.slowSeconds(channel)
                            if (slow > 0) slowWaits[writer to channel] = SlowWait(at, at + slow * 1000L)
                        }
                        clearSent(writer, page, submitted)
                        submitted.replyTo?.let(::forgetAnswered)
                        if (savedOnItsWay.remove(sendId)) reportUnlessRefused(sendId)
                        // Without its text the input can go to any channel again.
                        lostChannel?.let(::aim)
                    }
                    else -> outbox.report(result)
                }
            } finally {
                sendingPages.remove(writer to page)
            }
        }
    }

    private fun reportUnlessRefused(sendId: String) {
        awaitingRefusal[sendId] = scope.launch {
            delay(REFUSAL_WINDOW_MS)
            awaitingRefusal.remove(sendId)
            onSavedDraftDelivered(sendId)
        }
    }

    /**
     * Takes [submitted] out of [page]'s input as [writer], which the user may have changed, left or
     * switched away from meanwhile.
     */
    private fun clearSent(writer: String?, page: String, submitted: Draft) {
        if (writer != account) {
            writer?.let { id -> updateOtherDraft(id, page) { it?.afterSending(submitted) } }
        } else if (page == shownPage) {
            replyTo = currentDraft().afterSending(submitted).replyTo
            if (input.text == submitted.input.text) {
                clearInput()
                onInputReplaced()
            } else {
                takeOutSentAfterPause()
            }
        } else {
            keepDraft(page, drafts[page]?.afterSending(submitted) ?: return)
        }
    }

    /**
     * A word being written behind the sent text loses the keyboard's suggestions when the text
     * changes, so what went out leaves the input once the user stops typing.
     */
    private fun takeOutSentAfterPause() {
        stopTakingOut()
        if (onItsWay == null) return
        takingOut = scope.launch {
            delay(TYPING_PAUSE_MS)
            takeOutSent()
        }
    }

    /** Takes a message that went out from the input without waiting for a pause, before the rest is used. */
    fun takeOutSent() {
        if (takingOut == null) return
        val left = currentDraft().input
        stopTakingOut()
        onItsWay = null
        cutInputTo(left)
        onInputReplaced()
    }

    /** Empties the input after its text went out; the user may be typing the next one already. */
    fun clearInput() {
        onItsWay = null
        cutInputTo(TextFieldValue(""))
    }

    /** [left] is the end of the input. */
    private fun cutInputTo(left: TextFieldValue) {
        deleteStart(input, input.text.length - left.text.length)
        // Without a keyboard nothing was deleted.
        if (input.annotatedString != left.annotatedString || input.selection != left.selection) input = left
    }

    private fun stopTakingOut() {
        takingOut?.cancel()
        takingOut = null
    }

    private fun keepDraft(page: String, draft: Draft) {
        if (draft.isEmpty) drafts.remove(page) else drafts[page] = draft
        draftPages = drafts.keys.toSet()
    }

    /**
     * Replaces the draft of [page] that the inactive account [id] left with what [change] makes of
     * it; null keeps it as it was. An account no longer on the phone keeps nothing.
     */
    private fun updateOtherDraft(id: String, page: String, change: (Draft?) -> Draft?) {
        if (id !in known) return
        val pages = otherAccounts[id].orEmpty()
        val changed = change(pages[page]) ?: return
        val updated = if (changed.isEmpty) pages - page else pages + (page to changed)
        if (updated.isEmpty()) otherAccounts.remove(id) else otherAccounts[id] = updated
    }

    /**
     * Twitch refused a message. If it is the last one this window sent in its channel as its
     * account, it goes back into the input of its page so nothing has to be retyped, unless
     * something new is being written there. A planned message or one from another window is not
     * this window's to restore, and one written as an account the user has since switched from
     * waits in that account's draft.
     */
    fun onRefused(refusal: Refusal) {
        awaitingRefusal.remove(refusal.sendId)?.cancel()
        val channel = refusal.channel
        val key = sent.entries.firstOrNull { (key, it) -> key.second == channel && it.sendId == refusal.sendId }?.key ?: return
        val refused = sent.remove(key) ?: return
        if (now() - refused.at > REFUSAL_WINDOW_MS) return
        // A refused message started no slow mode; one refused because of it leaves the wait running.
        if (slowWaits[refused.account to channel]?.from == refused.at) slowWaits.remove(refused.account to channel)
        if (refused.account != account) {
            refused.account?.let { id -> updateOtherDraft(id, refused.page) { refused.takenBackInto(it) } }
        } else if (refused.page == shownPage) {
            // The input of a conversation answers its own message, so another one waits until it closes.
            val open = beforeConversation
            if (open != null && (refused.replyTo == null || refused.replyTo.id != replyTo?.id)) {
                beforeConversation = open.copy(draft = refused.takenBackInto(open.draft) ?: return)
                return
            }
            // An answer begun to another message is something new as well.
            if (input.text.isNotBlank() || (replyTo != null && replyTo?.id != refused.replyTo?.id)) return
            selectSendChannel(channel)
            input = TextFieldValue(refused.text, TextRange(refused.text.length))
            if (replyTo == null) replyTo = refused.replyTo
            aim(channel)
            onInputReplaced()
        } else {
            drafts[refused.page] = refused.takenBackInto(drafts[refused.page]) ?: return
            draftPages = drafts.keys.toSet()
        }
    }

    /**
     * [waiting], the draft of a page not on screen, with this refused message back in it; null if
     * something new is written there. A time picked there with nothing typed yet takes the message,
     * as the input on screen does.
     */
    private fun Sent.takenBackInto(waiting: Draft?): Draft? {
        if (waiting != null && (waiting.input.text.isNotBlank() || waiting.replyTo != null)) return null
        return Draft(TextFieldValue(text, TextRange(text.length)), replyTo, waiting?.plannedTime, channel = channel)
    }

    /**
     * Writes as [active] from now on, with its drafts, and forgets the drafts of accounts that are
     * no longer in [known]. That includes a login Twitch ended: its drafts wait until the user logs in
     * again. Null is a guest or nobody.
     */
    fun useAccount(active: String?, known: Set<String>) {
        if (active != account) {
            val left = allDrafts()
            account?.let { if (left.isEmpty()) otherAccounts.remove(it) else otherAccounts[it] = left }
            drafts.clear()
            active?.let(otherAccounts::remove)?.let(drafts::putAll)
            account = active
            val conversationOpen = beforeConversation != null
            val answering = replyTo
            val draft = bringBack(shownPage)
            // The draft goes where it was written for, not where the other account last wrote.
            aim(draft?.channel ?: sendChannel)
            if (conversationOpen && active != null) {
                openConversation()
                answering?.let { selectSendChannel(it.channel) }
                replyTo = answering
            }
        }
        this.known = known
        otherAccounts.keys.retainAll(known)
    }

    /** The drafts of [account], the input on screen included. */
    private fun allDrafts(): Map<String, Draft> {
        val all = HashMap(drafts)
        val current = draftToKeep()
        shownPage?.let { if (!current.isEmpty) all[it] = current }
        return all
    }

    /** What each account has begun on the page shown, by user id, for another window to go on with. */
    fun draftsHere(): Map<String, Draft> {
        val page = shownPage ?: return emptyMap()
        val here = HashMap(otherAccounts)
        account?.let { here[it] = allDrafts() }
        // The other window did not send it, so it has nothing to take out later.
        return here.mapNotNull { (id, pages) -> pages[page]?.let { id to it.copy(onItsWay = null) } }.toMap()
    }

    /** Whether nothing is begun on [page] as [writer], so [takeOver] would work. */
    fun hasRoom(writer: String, page: String): Boolean = when {
        writer != account -> otherAccounts[writer]?.containsKey(page) != true
        page == shownPage -> currentDraft().isEmpty
        else -> page !in drafts
    }

    /**
     * Goes on with [draft], which [writer] began in another window. False if there is no room for it
     * on [page], or before the first [useAccount]. One of an account no longer on the phone is dropped.
     */
    fun takeOver(writer: String, page: String, draft: Draft): Boolean {
        if (known.isEmpty() || !hasRoom(writer, page)) return false
        if (writer != account) {
            updateOtherDraft(writer, page) { draft }
            return true
        }
        keepDraft(page, draft)
        if (page == shownPage) {
            aim(bringBack(page)?.channel)
            onInputReplaced()
        }
        return true
    }

    /** The drafts of every account and the chosen channels, as text; null if there is nothing. Drafts without [room] are left out. */
    fun save(room: SavedRoom = SavedRoom()): String? {
        val byAccount = HashMap<String, Map<String, SavedDraft>>()
        otherAccounts.forEach { (id, pages) -> byAccount[id] = saved(id, pages) }
        account?.let { id -> allDrafts().takeIf { it.isNotEmpty() }?.let { byAccount[id] = saved(id, it) } }
        if (byAccount.isEmpty() && sendChannels.isEmpty()) return null
        return AppJson.encodeToString(SavedDrafts(fitting(byAccount, room), sendChannels))
    }

    /** The one on screen comes first, then the shortest, so one huge text costs no other draft. */
    private fun fitting(byAccount: Map<String, Map<String, SavedDraft>>, room: SavedRoom): Map<String, Map<String, SavedDraft>> {
        val sizes = byAccount.flatMap { (id, pages) -> pages.map { (page, draft) -> (id to page) to AppJson.encodeToString(draft) } }
        val kept = sizes.sortedWith(compareBy({ it.first != account to shownPage }, { it.second.length }))
            .filter { room.take(it.second) }.mapTo(HashSet()) { it.first }
        return byAccount.mapValues { (id, pages) -> pages.filterKeys { (id to it) in kept } }.filterValues { it.isNotEmpty() }
    }

    private fun saved(account: String, pages: Map<String, Draft>): Map<String, SavedDraft> = pages.mapValues { (page, draft) ->
        val onItsWay = sendingPages[account to page] ?: return@mapValues SavedDraft.of(draft)
        savedOnItsWay += onItsWay.sendId
        SavedDraft.of(draft, onItsWay.sendId, onceDelivered = draft.afterSending(onItsWay.submitted).takeUnless { it.isEmpty })
    }

    /**
     * Takes back what [save] wrote, before the first [useAccount]: the drafts wait until it names
     * their account, so none shows up for another one.
     */
    fun restore(saved: String) {
        check(account == null) { "Drafts are restored before an account is known" }
        val restored = runCatching { AppJson.decodeFromString<SavedDrafts>(saved) }.getOrNull() ?: return
        sendChannels.putAll(restored.sendChannels)
        restored.byAccount.forEach { (id, pages) ->
            otherAccounts[id] = pages.mapValues { it.value.toDraft() }
            pages.forEach { (page, draft) -> draft.sendId?.let { restoredOnItsWay[it] = RestoredOnItsWay(id, page, draft.onceDelivered?.toDraft()) } }
        }
    }

    /**
     * Takes the messages that went out after all, by the ids [delivered] names, out of the restored
     * drafts. Between [restore] and the first [useAccount], so none of them shows up.
     */
    suspend fun dropDelivered(delivered: suspend () -> Set<String>) {
        if (restoredOnItsWay.isEmpty()) return
        val sent = delivered()
        restoredOnItsWay.filterKeys { it in sent }.values.forEach {
            val others = otherAccounts[it.account].orEmpty() - it.page
            val left = if (it.onceDelivered == null) others else others + (it.page to it.onceDelivered)
            if (left.isEmpty()) otherAccounts.remove(it.account) else otherAccounts[it.account] = left
        }
        restoredOnItsWay.clear()
    }

    private companion object {
        /**
         * How long after sending a refusal may still refer to that message. Twitch answers within a
         * second; the chat uses the same window to confirm sent messages.
         */
        const val REFUSAL_WINDOW_MS = 10_000L

        /** Longer than between two letters of someone typing, short enough that the sent text does not linger. */
        const val TYPING_PAUSE_MS = 600L
    }
}

/** The drafts [Composer.save] keeps: per account and page, and the chosen channel per combined chat. */
@Serializable
internal class SavedDrafts(
    val byAccount: Map<String, Map<String, SavedDraft>> = emptyMap(),
    val sendChannels: Map<String, String> = emptyMap(),
)

/**
 * A [Draft] as text. Of an answered message only what the reply strip and Twitch need; of a planned
 * time either the minutes after sending or the moment, in ms since the epoch. Without a [channel]
 * the combined chat's chosen channel applies. [sendId] is set while a message sent from here was on
 * its way, and [onceDelivered] is what is left of the draft without it; null is nothing.
 */
@Serializable
internal class SavedDraft(
    val text: String,
    val selectionStart: Int = text.length,
    val selectionEnd: Int = selectionStart,
    val reply: SavedReply? = null,
    val plannedInMinutes: Int? = null,
    val plannedAt: Long? = null,
    val channel: String? = null,
    val sendId: String? = null,
    val onceDelivered: SavedDraft? = null,
) {
    fun toDraft() = Draft(
        TextFieldValue(text, TextRange(selectionStart.coerceIn(0, text.length), selectionEnd.coerceIn(0, text.length))),
        reply?.toItem(),
        plannedInMinutes?.let(PlannedTime::In) ?: plannedAt?.let(PlannedTime::At),
        channel = channel,
    )

    companion object {
        fun of(draft: Draft, sendId: String? = null, onceDelivered: Draft? = null): SavedDraft = SavedDraft(
            text = draft.input.text,
            selectionStart = draft.input.selection.start,
            selectionEnd = draft.input.selection.end,
            reply = draft.replyTo?.let(SavedReply::of),
            plannedInMinutes = (draft.plannedTime as? PlannedTime.In)?.minutes,
            plannedAt = (draft.plannedTime as? PlannedTime.At)?.time,
            channel = draft.channel,
            sendId = sendId,
            onceDelivered = onceDelivered?.let { of(it) },
        )
    }
}
