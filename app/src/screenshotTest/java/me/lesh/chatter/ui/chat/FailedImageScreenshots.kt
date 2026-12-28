package me.lesh.chatter.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.compose.AsyncImagePainter
import coil3.compose.AsyncImagePreviewHandler
import coil3.compose.LocalAsyncImagePreviewHandler
import coil3.request.ErrorResult
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageBody
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.settings.DeletedMessages
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.theme.ChatterTheme

/* Linked images that fail to load, next to a link that never was an image. */

private fun message(id: Int, vararg segments: Segment, deleted: Boolean = false) = ChatItem(
    id = "failed-image-$id",
    channel = "channel",
    kind = MessageKind.Chat,
    timestamp = 0L,
    login = "coffeecat",
    displayName = "CoffeeCat",
    color = 0xFF1E90FF.toInt(),
    body = MessageBody.of(segments.toList()),
    deleted = deleted,
)

private fun link(url: String) = Segment.Link(url, url)

private val image = link("https://i.imgur.com/aBcDeFg.png")
private val longImage = link("https://i.imgur.com/a-rather-long-file-name-that-does-not-fit-on-one-line-of-a-phone.png")

private val messages = listOf(
    message(1, Segment.Text("a normal link "), link("https://example.com/a")),
    message(2, Segment.Text("look at this "), image),
    message(3, image),
    message(4, Segment.Text("two of them "), image, Segment.Text(" "), link("https://i.imgur.com/hIjKlMn.jpg")),
    message(5, Segment.Text("a long one "), longImage),
    message(6, Segment.Text("deleted "), image, deleted = true),
)

@OptIn(ExperimentalCoilApi::class)
@Composable
private fun FailedImages(dark: Boolean, deleted: DeletedMessages = DeletedMessages.StruckThrough) {
    ChatterTheme(themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light, dynamicColor = false) {
        val context = LocalContext.current
        val imageLoader = remember { ImageLoader(context) }
        val failing = AsyncImagePreviewHandler { _, request ->
            AsyncImagePainter.State.Error(null, ErrorResult(null, request, IllegalStateException("not found")))
        }
        CompositionLocalProvider(LocalAsyncImagePreviewHandler provides failing) {
            Surface(color = MaterialTheme.colorScheme.background) {
                Column {
                    val style = rememberChatStyle(Settings(inlineImages = true, fullLinks = true, deletedMessages = deleted), nicknames = emptyMap())
                    messages.forEach { MessageRow(it, style, imageLoader, onGesture = { _, _ -> }) }
                }
            }
        }
    }
}

@PreviewTest
@Preview(widthDp = 360)
@Composable
fun FailedImagesLight() = FailedImages(dark = false)

@PreviewTest
@Preview(widthDp = 360)
@Composable
fun FailedImagesDark() = FailedImages(dark = true)

@PreviewTest
@Preview(widthDp = 360)
@Composable
fun FailedImagesDeletedGrayedOut() = FailedImages(dark = true, deleted = DeletedMessages.GrayedOut)
