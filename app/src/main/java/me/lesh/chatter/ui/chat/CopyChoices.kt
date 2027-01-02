package me.lesh.chatter.ui.chat

import android.content.Context
import android.content.Intent
import me.lesh.chatter.R
import me.lesh.chatter.chat.LinkText
import me.lesh.chatter.chat.Segment

/**
 * The links of a message that are worth copying without the rest of it, each once and whole. Empty for
 * a message without links and for one that is nothing but a link.
 */
internal fun linksToCopy(message: List<Segment>): List<String> {
    val links = message.filterIsInstance<Segment.Link>().map { LinkText.honest(it.url) }.distinct()
    val onlyLinks = message.all { it is Segment.Link || (it is Segment.Text && it.text.isBlank()) }
    return if (onlyLinks && links.size == 1) emptyList() else links
}

/** What the Copy button offers for a message with [links]: all of it, each link, and to share a link. */
internal fun copyChoices(
    links: List<String>,
    onCopyMessage: () -> Unit,
    onCopyLink: (String) -> Unit,
    onShareLink: (String) -> Unit,
): List<ButtonChoice> {
    if (links.isEmpty()) return emptyList()
    val message = ButtonChoice(R.string.copy_message, onClick = onCopyMessage)
    links.singleOrNull()?.let { link ->
        return listOf(
            message,
            ButtonChoice(R.string.copy_link) { onCopyLink(link) },
            ButtonChoice(R.string.share_link) { onShareLink(link) },
        )
    }
    // Written as in the message, which is how the reader knows which is which.
    fun shown(link: String) = LinkText.display(link, short = true)
    return listOf(message) +
        links.map { ButtonChoice(R.string.copy_link_named, shown(it)) { onCopyLink(it) } } +
        links.map { ButtonChoice(R.string.share_link_named, shown(it)) { onShareLink(it) } }
}

internal fun shareLink(context: Context, url: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
    context.startActivity(Intent.createChooser(send, null))
}
