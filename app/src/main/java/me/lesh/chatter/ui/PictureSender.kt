package me.lesh.chatter.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.lesh.chatter.R
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.CommandParser
import me.lesh.chatter.chat.SendLimits
import me.lesh.chatter.chat.SendResult
import me.lesh.chatter.net.AnswerLostException
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.net.HttpException
import me.lesh.chatter.ui.pill.PillTone
import me.lesh.chatter.upload.NoLinkException
import me.lesh.chatter.upload.Picture
import me.lesh.chatter.upload.PictureEdit
import me.lesh.chatter.upload.PictureTooLargeException
import me.lesh.chatter.upload.UploadTarget
import me.lesh.chatter.upload.UploadedPicture
import java.util.UUID

/** What the send screen needs from the app: the upload site, the list of uploads and the chat. */
internal interface PictureOutbox {
    suspend fun upload(picture: Picture, target: UploadTarget, onProgress: (Float) -> Unit): UploadedPicture

    /** Keeps an upload under Settings → Links & images, even when the message is never sent. */
    suspend fun remember(picture: Picture, uploaded: UploadedPicture, target: UploadTarget)

    /** The user id the chat writes as now; null for a guest. */
    val account: String?

    /** Sends as [account] or not at all, even if another account is active by then; [sendId] as in [Outbox.send]. */
    suspend fun send(channel: String, text: String, replyTo: ChatItem?, sendId: String, account: String?): SendResult

    /** Tells the user why a message did not go out. */
    suspend fun report(result: SendResult)

    /** Lets go of a copied picture once it is removed or the screen closes. */
    fun discard(picture: Picture)
}

/** Where the send screen is; [Ready] until Send is tapped. */
internal sealed interface PictureStep {
    data object Ready : PictureStep

    /** [picture] of [count], counted from 1, is on its way; [progress] is the share of it sent, 0 to 1. */
    data class Uploading(val picture: Int, val count: Int, val progress: Float) : PictureStep
    data object Sending : PictureStep
    data class UploadFailed(val reason: UploadFailure) : PictureStep

    /** Uploaded, but the chat did not take the message; Send tries the message alone again. */
    data object NotSent : PictureStep

    /** Uploaded, but the links came out longer than expected and the message is past Twitch's limit. */
    data object TooLong : PictureStep
}

internal enum class UploadFailure {
    NoConnection,

    /** The picture may be online, but its link never came. */
    NotConfirmed,
    SiteError,
    TooLarge,
}

/** A message with pictures the chat took, which Twitch may still refuse; [text] has the links in it. */
internal class SentPictures(
    val channel: String,
    val text: String,
    val replyTo: ChatItem?,
    val sendId: String,
    val account: String?,
)

/** One picture on the send screen, with its link once it is online. */
internal data class SendingPicture(
    val picture: Picture,
    val uploaded: UploadedPicture? = null,
    /** What [picture] was drawn from; null while it is as it came in. */
    val editedFrom: EditedFrom? = null,
)

/** The picture before it was edited, and the [steps] since, the last one being how it looks now. */
internal class EditedFrom(val original: Picture, val steps: List<PictureEdit>)

/**
 * The pictures being sent, the message going with them, the channel and the upload site. One tap
 * on Send uploads the pictures one after another and then sends one message with all their links,
 * each on its own: no common site takes several pictures in one upload, and an album link would
 * not show the pictures in chat. A picture's [UploadedPicture] is kept once it is there, so trying
 * again after a failure never uploads the same picture twice.
 *
 * [onSent] gets the message once the chat took it; the screen then closes.
 */
internal class PictureSender(
    private val scope: CoroutineScope,
    private val outbox: PictureOutbox,
    /** How many pictures are still copied in for this message. */
    private val stillComing: () -> Int = { 0 },
    private val onSent: (SentPictures) -> Unit,
) {
    var pictures by mutableStateOf<List<SendingPicture>>(emptyList())
        private set
    /** The index in [pictures] of the one shown large. */
    var shown by mutableIntStateOf(0)
        private set

    /**
     * A new number whenever the pictures start over or close, so pictures copied in for one set do
     * not land in the next, and the screen starts its pager anew. Those in [kept] have theirs again.
     */
    var session by mutableIntStateOf(0)
        private set

    /** Something to tell on the send screen, such as pictures left out; [takeNotice] clears it. */
    var notice by mutableStateOf<UiMessage?>(null)
        private set

    private var typed by mutableStateOf(TextFieldValue(""))
    var text: TextFieldValue
        get() = typed
        set(value) {
            typed = value
            // The text may be short enough now; Send says if not.
            if (step == PictureStep.TooLong) step = PictureStep.Ready
        }
    /** Emotes, emoji and names for the word being typed in [text]. */
    var suggestions by mutableStateOf<List<Suggestion>>(emptyList())
    var channel by mutableStateOf<String?>(null)
        private set
    /** The message in [channel] the pictures answer. */
    var replyTo by mutableStateOf<ChatItem?>(null)
        private set
    /** Where the pictures go; null only while the site of a restored picture is looked up. */
    var uploader by mutableStateOf<UploadTarget?>(null)
        private set
    var step by mutableStateOf<PictureStep>(PictureStep.Ready)
        private set

    private var job: Job? = null

    val isOpen: Boolean get() = pictures.isNotEmpty()
    val isBusy: Boolean get() = step is PictureStep.Uploading || step == PictureStep.Sending
    val allOnline: Boolean get() = pictures.all { it.uploaded != null }

    /** Pictures [send] waits for: one that arrives after the tap would be left out unseen. */
    val awaited: Int get() = if (isOpen) stillComing() else 0

    /** How many more pictures fit into the message. */
    val room: Int get() = MAX_PICTURES - pictures.size

    /** Whether [send] has all it needs; pictures already online go without a site. */
    val canSend: Boolean get() = isOpen && channel != null && !isBusy && (allOnline || uploader != null)

    /**
     * What the links add to the typed text: the real ones once online, [LINK_ROOM] before, and a
     * space before each, except before the first when there is no text.
     */
    val attachedLength: Int
        get() {
            val links = pictures.sumOf { (it.uploaded?.link?.let(SendLimits::length) ?: LINK_ROOM) + 1 }
            return if (text.text.isBlank()) links - 1 else links
        }

    /** Starts over with [pictures]; pictures already open are let go. */
    fun open(pictures: List<Picture>, channel: String?, uploader: UploadTarget?, replyTo: ChatItem? = null) {
        close()
        this.pictures = whatFits(pictures, MAX_PICTURES).map(::SendingPicture)
        if (pictures.size > MAX_PICTURES) notice = LEFT_OUT
        this.channel = channel
        this.replyTo = replyTo?.takeIf { it.channel == channel }
        this.uploader = uploader
    }

    /**
     * Adds [more] after the pictures of [session], open or in [kept], and shows the first of them.
     * They are let go past [MAX_PICTURES], while uploading, and when that message was closed meanwhile.
     */
    fun add(more: List<Picture>, session: Int) {
        val waiting = kept.find { it.session == session }
        when {
            waiting != null -> kept = kept.map { if (it == waiting) it.with(more) else it }
            session == this.session && isOpen && !isBusy -> current(editUnsaved = false).with(more).let {
                pictures = it.pictures
                shown = it.shown
                step = it.step
                notice = it.notice
            }
            else -> more.forEach(outbox::discard)
        }
    }

    private fun KeptPictures.with(more: List<Picture>): KeptPictures {
        val added = whatFits(more, MAX_PICTURES - pictures.size)
        val told = if (added.size < more.size) LEFT_OUT else notice
        if (added.isEmpty()) return copy(notice = told)
        return copy(pictures = pictures + added.map(::SendingPicture), shown = pictures.size, step = PictureStep.Ready, notice = told)
    }

    private fun whatFits(more: List<Picture>, room: Int): List<Picture> {
        more.drop(room).forEach(outbox::discard)
        return more.take(room)
    }

    /** Shows [message] on the send screen, while it is open. */
    fun tell(message: UiMessage) {
        if (isOpen) notice = message
    }

    fun takeNotice(): UiMessage? = notice.also { notice = null }

    fun show(index: Int) {
        if (index in pictures.indices) shown = index
    }

    /** Takes the picture at [index] out of the message; the last one closes the screen. */
    fun remove(index: Int) {
        if (isBusy || index !in pictures.indices) return
        if (pictures.size == 1) {
            close()
            return
        }
        discard(pictures[index])
        pictures = pictures.filterIndexed { i, _ -> i != index }
        if (shown > index || shown == pictures.size) shown--
        step = PictureStep.Ready
    }

    /**
     * Puts [new], the same picture edited, in the place of [old] and shows it. False when [old] was
     * closed meanwhile; [new] is then up to the caller.
     */
    fun replace(old: SendingPicture, new: SendingPicture): Boolean {
        val index = pictures.indexOf(old)
        if (index < 0 || isBusy) return false
        if (old.picture != new.picture && old.picture != new.editedFrom?.original) outbox.discard(old.picture)
        pictures = pictures.map { if (it == old) new else it }
        shown = index
        step = PictureStep.Ready
        return true
    }

    private fun discard(item: SendingPicture) {
        outbox.discard(item.picture)
        item.editedFrom?.let { outbox.discard(it.original) }
    }

    fun selectChannel(login: String) {
        if (isBusy) return
        channel = login
        // Twitch takes an answer only in the channel of the message it answers.
        if (replyTo?.channel != login) replyTo = null
    }

    fun cancelReply() {
        if (!isBusy) replyTo = null
    }

    /** Another site for these pictures only; not once all of them are uploaded. */
    fun selectUploader(choice: UploadTarget) {
        if (!isBusy && !allOnline) {
            uploader = choice
            if (step is PictureStep.UploadFailed) step = PictureStep.Ready
        }
    }

    fun send() {
        if (!canSend || awaited > 0) return
        val channel = channel ?: return
        val replyTo = replyTo
        val target = uploader
        // Bound at the tap: an upload takes a while, and the links must not go out as an account
        // switched to meanwhile, by the user or because a login ran out.
        val account = outbox.account
        // Busy before the work starts, so a second tap cannot upload a picture twice.
        step = if (allOnline) PictureStep.Sending else uploading(pictures.indexOfFirst { it.uploaded == null }, 0f)
        job = scope.launch {
            if (!uploadMissing(target)) return@launch
            val message = messageWith(pictures.mapNotNull { it.uploaded?.link })
            if (SendLimits.length(message) > SendLimits.MAX_LENGTH) {
                step = PictureStep.TooLong
                return@launch
            }
            step = PictureStep.Sending
            val sendId = UUID.randomUUID().toString()
            val result = outbox.send(channel, message, replyTo, sendId, account)
            if (result == SendResult.Ok) {
                // Cleared first, so closing does not cancel this very send.
                job = null
                close()
                onSent(SentPictures(channel, message, replyTo, sendId, account))
            } else {
                step = PictureStep.NotSent
                outbox.report(result)
            }
        }
    }

    /** Uploads the pictures not online yet, one after another. False after a failure, which [step] then names. */
    private suspend fun uploadMissing(target: UploadTarget?): Boolean {
        while (true) {
            val index = pictures.indexOfFirst { it.uploaded == null }
            if (index < 0) return true
            target ?: return false
            val picture = pictures[index].picture
            val uploaded = try {
                uploadShowingProgress(picture, target, index)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                step = PictureStep.UploadFailed(
                    when (e) {
                        is PictureTooLargeException -> UploadFailure.TooLarge
                        is AnswerLostException -> UploadFailure.NotConfirmed
                        is HttpException, is NoLinkException -> UploadFailure.SiteError
                        else -> UploadFailure.NoConnection
                    },
                )
                return false
            }
            pictures = pictures.map { if (it.picture == picture) it.copy(uploaded = uploaded) else it }
            // A cancel right now must not lose a picture that is already online.
            withContext(NonCancellable) { outbox.remember(picture, uploaded, target) }
            currentCoroutineContext().ensureActive()
        }
    }

    /**
     * The progress comes from the network's thread, and only this coroutine's child brings it into
     * [step]: it ends with the upload, so a late report cannot mark a cancelled upload busy again.
     */
    private suspend fun uploadShowingProgress(picture: Picture, target: UploadTarget, index: Int): UploadedPicture = coroutineScope {
        val progress = MutableStateFlow(0f)
        val shown = launch { progress.collect { step = uploading(index, it) } }
        try {
            outbox.upload(picture, target) { progress.value = it.coerceIn(0f, 1f) }
        } finally {
            shown.cancel()
        }
    }

    private fun uploading(index: Int, progress: Float) = PictureStep.Uploading(index + 1, pictures.size, progress)

    /** The typed text with the [links] after it. */
    fun messageWith(links: List<String>): String {
        fun joined(parts: List<String>) = parts.filter { it.isNotEmpty() }.joinToString(" ")
        val typed = text.text.trim()
        val message = joined(listOf(typed) + links)
        // The chat would run "/ban name" as a command, and Twitch drops a message that starts like one.
        return if (CommandParser.parse(message) == null) message else joined(links + typed)
    }

    /** Stops an upload or send on its way; what was uploaded stays, for Send to use. */
    fun cancel() {
        job?.cancel()
        job = null
        step = if (allOnline) PictureStep.NotSent else PictureStep.Ready
    }

    fun close() {
        job?.cancel()
        job = null
        pictures.forEach(::discard)
        clear()
    }

    private fun clear() {
        pictures = emptyList()
        shown = 0
        session = newSession()
        notice = null
        text = TextFieldValue("")
        suggestions = emptyList()
        channel = null
        replyTo = null
        step = PictureStep.Ready
    }

    private var lastSession = 0

    private fun newSession() = ++lastSession

    /**
     * Messages that made way for a chat asked for from outside, or for one already open when their
     * pictures came in; the newest last. The chat one was for offers it again, and nothing goes out
     * before the user is back on the send screen.
     */
    var kept by mutableStateOf<List<KeptPictures>>(emptyList())
        private set

    /** What [account] wrote for one of [channels]; what a guest prepared is for whoever logs in. */
    fun keptFor(channels: List<String>, account: String?): KeptPictures? =
        kept.lastOrNull { (it.account == null || it.account == account) && (it.channel == null || it.channel in channels) }

    /**
     * Closes the send screen and returns its message, now in [kept]; null when it was closed, and
     * while the message is on its way, which closing would take back. With [editUnsaved] the editor
     * holds changes that are lost, and the message says so later: the picture may show what they
     * were to hide.
     */
    fun makeWay(editUnsaved: Boolean): KeptPictures? {
        if (!isOpen || isBusy) return null
        val message = current(editUnsaved)
        clear()
        keep(message)
        return message
    }

    /** Puts [pictures] into [kept], for [channel] and without a text. */
    fun keep(pictures: List<Picture>, channel: String?, uploader: UploadTarget?, replyTo: ChatItem?) = keep(
        KeptPictures(
            newSession(), outbox.account, pictures.map(::SendingPicture), shown = 0, TextFieldValue(""), channel,
            replyTo, uploader?.id, PictureStep.Ready, notice = null,
        ),
    )

    private fun current(editUnsaved: Boolean) = KeptPictures(
        session, outbox.account, pictures, shown, text, channel, replyTo, uploader?.id, step,
        notice = if (editUnsaved) EDIT_LOST else notice,
    )

    private fun keep(message: KeptPictures) {
        kept = kept + message
        kept.dropLast(MAX_KEPT).forEach(::letGo)
    }

    /** Deletes what [message] kept. */
    fun letGo(message: KeptPictures) {
        if (message !in kept) return
        kept = kept - message
        message.pictures.forEach(::discard)
    }

    /** Goes on with [message] on the send screen; [site] as in [restore]. */
    fun goOn(message: KeptPictures, site: suspend (String?) -> UploadTarget?) {
        if (isOpen || message !in kept) return
        kept = kept - message
        show(message, site)
    }

    fun keepAccounts(known: Collection<String>) = letGoOf { it.account != null && it.account !in known }

    fun keepChannels(open: Collection<String>) = letGoOf { it.channel != null && it.channel !in open }

    private fun letGoOf(isGone: (KeptPictures) -> Boolean) = kept.filter(isGone).forEach(::letGo)

    private fun show(message: KeptPictures, site: suspend (String?) -> UploadTarget?) {
        pictures = message.pictures
        shown = message.shown
        session = message.session
        text = message.text
        channel = message.channel
        replyTo = message.replyTo
        step = message.step
        notice = message.notice
        uploader = null
        scope.launch {
            val found = site(message.uploader)
            // Another site may have been picked meanwhile, or other pictures opened with their own.
            if (session == message.session && uploader == null) uploader = found
        }
    }

    /**
     * The open pictures as text, for when Android ends the app in the background; null if none.
     * [editUnsaved] as in [makeWay].
     */
    fun save(editUnsaved: Boolean = false, room: SavedRoom = SavedRoom()): String? =
        if (isOpen) AppJson.encodeToString(SavedPictures.of(current(editUnsaved), room)) else null

    fun saveKept(room: SavedRoom = SavedRoom()): String? =
        kept.takeIf { it.isNotEmpty() }?.let { all -> AppJson.encodeToString(all.map { SavedPictures.of(it, room) }) }

    /**
     * Takes back what [save] wrote. The pictures are there at once, their site once [site] has
     * found it by its id or picked another: the sites are read from a file, and Android may have
     * just started the app.
     */
    fun restore(saved: String, site: suspend (String?) -> UploadTarget?) {
        val restored = runCatching { AppJson.decodeFromString<SavedPictures>(saved) }.getOrNull() ?: return
        restored.toKept(newSession())?.let { show(it, site) }
    }

    fun restoreKept(saved: String) {
        kept = runCatching { AppJson.decodeFromString<List<SavedPictures>>(saved) }.getOrNull().orEmpty().mapNotNull { it.toKept(newSession()) }
    }

    companion object {
        /** About 13 links of the common sites fit into a message; ten leave room for some text. */
        const val MAX_PICTURES = 10

        /** Room the message keeps for a link not uploaded yet; those of the common sites are 27 to 35 characters. */
        const val LINK_ROOM = 40

        /** Each can hold [MAX_PICTURES] files in the cache. */
        const val MAX_KEPT = 5

        private val LEFT_OUT = UiMessage(R.string.picture_limit, "$MAX_PICTURES", PillTone.Warning)
        internal val EDIT_LOST = UiMessage(R.string.picture_edit_lost)
    }
}
