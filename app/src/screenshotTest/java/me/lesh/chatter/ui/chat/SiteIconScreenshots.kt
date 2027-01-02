package me.lesh.chatter.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.tooling.preview.Preview
import coil3.ColorImage
import coil3.annotation.ExperimentalCoilApi
import coil3.compose.AsyncImagePreviewHandler
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.settings.Settings

/*
 * Links with their site's icon in front, at the start, the middle and the end of a line. The icon
 * must stay on the line of its link.
 */

private val link = Segment.Link("https://github.com/example/project/issues/876", "https://github.com/example/project/issues/876")

private val messages = listOf(
    coffeeCatSays(link),
    coffeeCatSays(Segment.Text("look at "), link, Segment.Text(" please")),
    coffeeCatSays(Segment.Text("the fix for this is done now:  "), link),
    coffeeCatSays(Segment.Text("the fix for this one is done now, see "), Segment.Link("example.com/a", "https://example.com/a")),
    coffeeCatSays(Segment.Text("two sites "), Segment.Link("example.com", "https://example.com"), Segment.Text(" and "), Segment.Link("example.org/b", "https://example.org/b")),
)

@OptIn(ExperimentalCoilApi::class)
@Composable
private fun SiteIcons(dark: Boolean) = ScreenshotMessages(
    messages,
    Settings(siteIcons = true),
    dark,
    pictures = AsyncImagePreviewHandler { ColorImage(Color(0xFFE8710A).toArgb(), width = 32, height = 32) },
)

@PreviewTest
@Preview(widthDp = 360)
@Composable
fun SiteIconsLight() = SiteIcons(dark = false)

@PreviewTest
@Preview(widthDp = 360)
@Composable
fun SiteIconsDark() = SiteIcons(dark = true)
