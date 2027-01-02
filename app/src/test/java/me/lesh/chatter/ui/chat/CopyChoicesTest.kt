package me.lesh.chatter.ui.chat

import me.lesh.chatter.R
import me.lesh.chatter.chat.Segment
import org.junit.Assert.assertEquals
import org.junit.Test

class CopyChoicesTest {
    private val article = Segment.Link("news.example/2026/12/trains-stand-still-again?id=7", "https://news.example/2026/12/trains-stand-still-again?id=7")
    private val video = Segment.Link("video.example/w", "https://video.example/w")

    private fun words(text: String) = Segment.Text(text)

    @Test
    fun aLinkBetweenWordsIsCopiedWhole() {
        assertEquals(listOf(article.url), linksToCopy(listOf(words("strike again "), article, words(" great"))))
    }

    @Test
    fun aMessageThatIsOnlyALinkIsCopiedAtOnce() {
        assertEquals(emptyList<String>(), linksToCopy(listOf(article)))
        assertEquals(emptyList<String>(), linksToCopy(listOf(words(" "), article, words(" "))))
        assertEquals(emptyList<String>(), linksToCopy(listOf(words("no link here"))))
    }

    @Test
    fun twoLinksCanBeToldApartAndTheSameOneComesOnce() {
        assertEquals(listOf(article.url, video.url), linksToCopy(listOf(article, words(" "), video, words(" "), article)))
    }

    @Test
    fun aLinkThatPosesAsAnotherSiteIsCopiedAsWhatItIs() {
        val scam = Segment.Link("twitch.tv@evil.example/login", "https://twitch.tv@evil.example/login")
        assertEquals(listOf("https://evil.example/login"), linksToCopy(listOf(words("log in here "), scam)))
    }

    @Test
    fun everyChoiceCopiesOrSharesWhatItSays() {
        val done = mutableListOf<String>()
        fun choices(vararg links: String) = copyChoices(links.toList(), { done += "message" }, { done += "copy $it" }, { done += "share $it" })

        val one = choices("https://a.example/x")
        assertEquals(listOf(R.string.copy_message, R.string.copy_link, R.string.share_link), one.map { it.label })
        one.forEach { it.onClick() }
        assertEquals(listOf("message", "copy https://a.example/x", "share https://a.example/x"), done)

        done.clear()
        val two = choices("https://a.example/x", "https://b.example/y")
        assertEquals(listOf(null, "a.example/x", "b.example/y", "a.example/x", "b.example/y"), two.map { it.arg })
        two.forEach { it.onClick() }
        assertEquals(
            listOf("message", "copy https://a.example/x", "copy https://b.example/y", "share https://a.example/x", "share https://b.example/y"),
            done,
        )
        assertEquals("nothing to choose without a link", 0, choices().size)
    }
}
