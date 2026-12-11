package me.lesh.chatter.ui

import android.net.Uri
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import me.lesh.chatter.R
import me.lesh.chatter.upload.Picture
import me.lesh.chatter.upload.PictureFiles
import me.lesh.chatter.upload.PictureTooLargeException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PictureInputTest {
    private val scope = TestScope()
    private val photo = File("camera.jpg")
    private val discarded = mutableListOf<File>()
    private val opened = mutableListOf<Pair<Picture, String?>>()
    private val messages = mutableListOf<Int>()
    private var tooLarge = false
    private val files = object : PictureFiles {
        override fun photoTarget() = photo
        override fun discardPhoto(photo: File) { discarded += photo }
        override suspend fun copy(uri: Uri, removeInfo: Boolean): Picture = error("Unexpected picker")
        override suspend fun copyPhoto(photo: File, removeInfo: Boolean): Picture {
            assertTrue(removeInfo)
            if (tooLarge) throw PictureTooLargeException()
            return Picture(photo, "image/jpeg")
        }
    }
    private val input = PictureInput(
        scope, files,
        open = { picture, channel, _ -> opened += picture to channel },
        channels = MutableStateFlow(listOf("first", "second")),
        sendChannel = { "gone" },
        removeInfo = { true },
        defaultUploader = { null },
        tell = { messages += it.text },
    )

    @Test fun cancellingTheCameraDiscardsOnlyItsFile() {
        input.openPhoto(input.photoTarget(), taken = false)
        scope.runCurrent()
        assertEquals(listOf(photo), discarded)
        assertTrue(opened.isEmpty())
        assertTrue(messages.isEmpty())
    }

    @Test fun copiedPhotoOpensOnTheFirstChannelWhenTheSelectedOneIsGone() {
        input.openPhoto(photo, taken = true)
        scope.runCurrent()
        assertEquals(Picture(photo, "image/jpeg") to "first", opened.single())
        assertTrue(input.opened.value)
        input.acknowledgeOpen()
        assertFalse(input.opened.value)
    }

    @Test fun failedCopyReportsTheReasonWithoutOpeningTheSendScreen() {
        tooLarge = true
        input.openPhoto(photo, taken = true)
        scope.runCurrent()
        assertEquals(listOf(R.string.picture_too_large), messages)
        assertTrue(opened.isEmpty())
        assertFalse(input.opened.value)
    }
}
