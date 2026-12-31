package me.lesh.chatter.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import coil3.annotation.ExperimentalCoilApi
import coil3.compose.AsyncImagePainter
import coil3.compose.AsyncImagePreviewHandler
import coil3.request.ErrorResult
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.settings.DeletedMessages
import me.lesh.chatter.settings.Settings

/* Linked images that fail to load, next to a link that never was an image. */

private fun link(url: String) = Segment.Link(url, url)

private val image = link("https://i.imgur.com/aBcDeFg.png")
private val longImage = link("https://i.imgur.com/a-rather-long-file-name-that-does-not-fit-on-one-line-of-a-phone.png")

private val messages = listOf(
    coffeeCatSays(Segment.Text("a normal link "), link("https://example.com/a")),
    coffeeCatSays(Segment.Text("look at this "), image),
    coffeeCatSays(image),
    coffeeCatSays(Segment.Text("two of them "), image, Segment.Text(" "), link("https://i.imgur.com/hIjKlMn.jpg")),
    coffeeCatSays(Segment.Text("a long one "), longImage),
    coffeeCatSays(Segment.Text("deleted "), image, deleted = true),
)

@OptIn(ExperimentalCoilApi::class)
private val failing = AsyncImagePreviewHandler { _, request ->
    AsyncImagePainter.State.Error(null, ErrorResult(null, request, IllegalStateException("not found")))
}

@OptIn(ExperimentalCoilApi::class)
@Composable
private fun FailedImages(dark: Boolean, deleted: DeletedMessages = DeletedMessages.StruckThrough) =
    ScreenshotMessages(messages, Settings(inlineImages = true, fullLinks = true, deletedMessages = deleted), dark, failing)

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
