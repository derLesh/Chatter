package me.lesh.chatter.chat

import me.lesh.chatter.settings.BackupCheck
import okhttp3.HttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImageLinksTest {
    private val hosts = ImageLinks.DEFAULT_HOSTS

    private fun link(url: String) = Segment.Link(url, url)

    @Test
    fun aPictureOnAnAllowedHostIsTheUrlItself() {
        assertEquals("https://i.imgur.com/abc.png", ImageLinks.imageUrl("https://i.imgur.com/abc.png", hosts))
        assertEquals("https://i.redd.it/x.JPEG", ImageLinks.imageUrl("https://i.redd.it/x.JPEG", hosts))
        // Size or cache-busting parameters do not hide the file name.
        assertEquals(
            "https://cdn.discordapp.com/a/b.webp?width=300#top",
            ImageLinks.imageUrl("https://cdn.discordapp.com/a/b.webp?width=300#top", hosts),
        )
    }

    @Test
    fun onlyPlainPicturesAreEverFetched() {
        // SVGs can carry scripts; unknown types stay links.
        assertNull(ImageLinks.imageUrl("https://i.imgur.com/a.svg", hosts))
        assertNull(ImageLinks.imageUrl("https://i.imgur.com/a.html", hosts))
        assertNull(ImageLinks.imageUrl("https://i.imgur.com/a.php?x=.png", hosts))
        assertEquals("https://i.imgur.com/a.webp", ImageLinks.imageUrl("https://i.imgur.com/a.webp", hosts))
        assertEquals("https://i.imgur.com/a.gif", ImageLinks.imageUrl("https://i.imgur.com/a.gif", hosts))
    }

    @Test
    fun nothingButHttpIsEverFollowed() {
        assertNull(ImageLinks.imageUrl("javascript:alert(1)//imgur.com/a.png", hosts))
        assertNull(ImageLinks.imageUrl("data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=", hosts))
        assertNull(ImageLinks.imageUrl("file:///sdcard/imgur.com/a.png", hosts))
        assertNull(ImageLinks.imageUrl("content://imgur.com/a.png", hosts))
    }

    @Test
    fun aHostDressedUpAsAnAllowedOneIsStillItself() {
        assertNull(ImageLinks.imageUrl("https://imgur.com@evil.example/a.png", hosts))
        assertNull(ImageLinks.imageUrl("https://evil.example/imgur.com/a.png", hosts))
        assertNull(ImageLinks.imageUrl("https://i.imgur.com.evil.example/a.png", hosts))
    }

    /**
     * OkHttp fetches it, so OkHttp decides where the authority ends: a backslash ends it like a
     * slash, so each of these goes to evil.example.
     */
    @Test
    fun theHostIsWhatTheImageClientWouldAsk() {
        assertNull(ImageLinks.imageUrl("https://evil.example\\@imgur.com/a.png", hosts))
        assertNull(ImageLinks.imageUrl("https://evil.example\\.imgur.com/a.png", hosts))
        assertNull(ImageLinks.imageUrl("https://evil.example?@imgur.com/a.png", hosts))
        assertNull(ImageLinks.imageUrl("https://evil.example#@imgur.com/a.png", hosts))
        assertNull(ImageLinks.imageUrl("https://user@i.imgur.com/a.png", hosts))
    }

    /** The URL is returned as OkHttp parsed it, so the checked host is the requested one. */
    @Test
    fun theUrlHandedBackIsTheParsedOne() {
        assertEquals("https://i.imgur.com/a.png", ImageLinks.imageUrl("HTTPS://I.IMGUR.COM/a.png", hosts))
    }

    @Test
    fun anIdThisBuildsAUrlFromCanOnlyBeLettersAndDigits() {
        // Anything that could redirect the address stays a link.
        assertNull(ImageLinks.imageUrl("https://gyazo.com/..%2f..%2fetc", hosts))
        assertNull(ImageLinks.imageUrl("https://gyazo.com/a.b", hosts))
        assertNull(ImageLinks.imageUrl("https://gyazo.com/" + "a".repeat(100), hosts))
        // Without query and fragment, only the id is left.
        assertEquals("https://i.gyazo.com/abc.png", ImageLinks.imageUrl("https://gyazo.com/abc?w=1#top", hosts))
    }

    @Test
    fun aHostNobodyAllowedIsNeverFetched() {
        assertNull(ImageLinks.imageUrl("https://evil.example/cat.png", hosts))
        assertNull(ImageLinks.imageUrl("https://twitch.tv/forsen", hosts))
        // "lol.gif" typed in chat parses as a host, not a picture.
        assertNull(ImageLinks.imageUrl("https://lol.gif", hosts))
    }

    @Test
    fun anAllowedHostCoversItsSubdomains() {
        assertEquals("https://i.gyazo.com/a.png", ImageLinks.imageUrl("https://i.gyazo.com/a.png", listOf("gyazo.com")))
        // ...but not a host that only ends in the same letters.
        assertNull(ImageLinks.imageUrl("https://notgyazo.com/a.png", listOf("gyazo.com")))
    }

    @Test
    fun anImgurOrGyazoPageIsTurnedIntoThePictureItShows() {
        assertEquals("https://i.imgur.com/AbC123.png", ImageLinks.imageUrl("https://imgur.com/AbC123", hosts))
        assertEquals("https://i.gyazo.com/deadbeef.png", ImageLinks.imageUrl("https://gyazo.com/deadbeef", hosts))
    }

    @Test
    fun aNewDefaultHostJoinsAStoredListOnce() {
        val stored = listOf("imgur.com", "example.com")
        assertEquals(stored + "kappalol.com", ImageLinks.withNewDefaults(stored, ImageLinks.FIRST_DEFAULT_HOSTS))
        // Given before and removed since.
        assertEquals(stored, ImageLinks.withNewDefaults(stored, ImageLinks.DEFAULT_HOSTS))
        assertEquals(emptyList<String>(), ImageLinks.withNewDefaults(emptyList(), ImageLinks.FIRST_DEFAULT_HOSTS))
    }

    @Test
    fun aKappalolComLinkWithoutAFileTypeIsThePictureItself() {
        assertEquals("https://kappalol.com/mXYBA", ImageLinks.imageUrl("https://kappalol.com/mXYBA", hosts))
        assertEquals("https://kappalol.com/mXYBA.png", ImageLinks.imageUrl("https://kappalol.com/mXYBA.png", hosts))
        assertNull(ImageLinks.imageUrl("https://kappalol.com/mXYBA.mp4", hosts))
    }

    @Test
    fun anAlbumIsMoreThanOnePictureAndStaysALink() {
        assertNull(ImageLinks.imageUrl("https://imgur.com/a/AbC123", hosts))
        assertNull(ImageLinks.imageUrl("https://imgur.com/gallery/AbC123", hosts))
    }

    private fun split(segments: List<Segment>, hosts: Collection<String>) =
        LinkPreviews.pull(segments, hosts, postSites = emptySet()).let { it.rest to it.images }

    @Test
    fun everyPictureInAMessageIsTakenOut() {
        val (rest, urls) = split(
            listOf(
                Segment.Text("look "),
                link("https://i.imgur.com/one.png"),
                Segment.Text(" and "),
                link("https://i.imgur.com/two.png"),
                Segment.Text(" lol"),
            ),
            hosts,
        )
        assertEquals(listOf("https://i.imgur.com/one.png", "https://i.imgur.com/two.png"), urls)
        assertEquals(listOf(Segment.Text("look "), Segment.Text("and "), Segment.Text("lol")), rest)
    }

    @Test
    fun twoPicturesNextToEachOtherAreBothTakenOut() {
        val (rest, urls) = split(
            listOf(link("https://i.nuuls.com/a.png"), Segment.Text(" "), link("https://gyazo.com/b")),
            hosts,
        )
        assertEquals(listOf("https://i.nuuls.com/a.png", "https://i.gyazo.com/b.png"), urls)
        assertEquals(emptyList<Segment>(), rest)
    }

    @Test
    fun aPictureAtTheEndTakesItsSpaceWithIt() {
        val (rest, urls) = split(
            listOf(Segment.Text("look at "), link("https://i.imgur.com/one.png")),
            hosts,
        )
        assertEquals(1, urls.size)
        assertEquals(listOf(Segment.Text("look at")), rest)
    }

    @Test
    fun aLinkThatIsNotAPictureIsLeftWhereItIs() {
        val segments = listOf(Segment.Text("see "), link("https://twitch.tv/forsen"))
        val (rest, urls) = split(segments, hosts)
        assertEquals(emptyList<String>(), urls)
        assertEquals(segments, rest)
    }

    @Test
    fun anEmptyListOfHostsShowsNothing() {
        val segments = listOf(link("https://i.imgur.com/one.png"))
        val (rest, urls) = split(segments, emptyList())
        assertEquals(emptyList<String>(), urls)
        assertEquals(segments, rest)
    }

    @Test
    fun aWholeUrlPastedAsAHostBecomesTheHost() {
        assertEquals("imgur.com", ImageLinks.cleanHost("https://www.Imgur.com/some/path?x=1"))
        assertEquals("imgur.com", ImageLinks.cleanHost("WWW.Imgur.com"))
        assertEquals("i.nuuls.com", ImageLinks.cleanHost("  i.nuuls.com  "))
    }
    @Test
    fun anImageSourceIsThePagesSiteWithoutWww() {
        assertEquals("example.com", ImageLinks.imageSourceOf(siteOf = ::siteIn, pageUrl = "https://www.example.com/a/b?c=d"))
        assertEquals("i.example.com", ImageLinks.imageSourceOf(siteOf = ::siteIn, pageUrl = "https://i.example.com/cat.png"))
        assertEquals("example.co.uk", ImageLinks.imageSourceOf(siteOf = ::siteIn, pageUrl = "https://www.example.co.uk/"))
        assertEquals("user.github.io", ImageLinks.imageSourceOf(siteOf = ::siteIn, pageUrl = "https://user.github.io/page"))
    }

    @Test
    fun anImageSourceNeverCoversAWholePublicSuffix() {
        assertNull(ImageLinks.imageSourceOf(siteOf = ::siteIn, pageUrl = "https://www.com/"))
        assertNull(ImageLinks.imageSourceOf(siteOf = ::siteIn, pageUrl = "https://www.co.uk/"))
        assertNull(ImageLinks.imageSourceOf(siteOf = ::siteIn, pageUrl = "https://www.www.com/"))
        assertNull(ImageLinks.imageSourceOf(siteOf = ::siteIn, pageUrl = "https://github.io/"))
        assertNull(ImageLinks.imageSourceOf(siteOf = ::siteIn, pageUrl = "https://co.uk/"))
        assertNull(ImageLinks.imageSourceOf(siteOf = ::siteIn, pageUrl = "https://localhost/"))
    }

    @Test
    fun anAddressOrNoUrlIsNoImageSource() {
        assertNull(ImageLinks.imageSourceOf(siteOf = ::siteIn, pageUrl = "https://192.168.0.1/cat.png"))
        assertNull(ImageLinks.imageSourceOf(siteOf = ::siteIn, pageUrl = "https://[2001:db8::1]/cat.png"))
        assertNull(ImageLinks.imageSourceOf(siteOf = ::siteIn, pageUrl = "not a link"))
        assertNull(ImageLinks.imageSourceOf(siteOf = ::siteIn, pageUrl = "mailto:someone@example.com"))
    }

    @Test
    fun anImageSourceIsOneHostTheListKeepsAsItIs() {
        // OkHttp takes a comma in a host; stored comma-separated, it would become "com" and more.
        assertNull(ImageLinks.imageSourceOf(siteOf = ::siteIn, pageUrl = "https://com,cats.example.com/"))
        assertEquals("example.org", ImageLinks.imageSourceOf(siteOf = ::siteIn, pageUrl = "https://www.EXAMPLE.org./"))
        val pages = listOf("https://www.example.com/", "https://i.example.co.uk/", "https://user.github.io/", "https://bücher.example.com/")
        for (page in pages) {
            val source = ImageLinks.imageSourceOf(siteOf = ::siteIn, pageUrl = page)!!
            assertEquals(page, source, ImageLinks.cleanHost(source))
            assertEquals(page, listOf(source), BackupCheck.hosts(listOf(source)))
        }
    }

    /** OkHttp's public suffix lookup, for the few suffixes these tests use. */
    private fun siteIn(url: HttpUrl): String? {
        val host = url.host
        if (host.contains(':') || host.all { it.isDigit() || it == '.' }) return null
        val suffix = listOf("co.uk", "github.io", "com", "org", "uk", "io").firstOrNull { host == it || host.endsWith(".$it") } ?: return null
        if (host == suffix) return null
        return host.removeSuffix(".$suffix").substringAfterLast('.') + ".$suffix"
    }
}
