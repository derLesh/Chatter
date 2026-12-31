package me.lesh.chatter.ui.chat

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.serviceLoaderEnabled
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.MainActivity
import me.lesh.chatter.badges.Badge
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageBody
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.Post
import me.lesh.chatter.chat.PostRepository
import me.lesh.chatter.chat.PostSite
import me.lesh.chatter.chat.PostSource
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.theme.ChatterTheme
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * A message whose emote, badge, linked picture, post and site icon could not be loaded, and that stays
 * on screen. Each picture is of one color, by which it is found on the screen.
 */
@RunWith(AndroidJUnit4::class)
class PicturesAfterOutageTest {
    private enum class Hosts { Unreachable, NoNetwork, Gone, Up }

    private enum class Picture(val host: String, val color: Int) {
        Emote("emote.test", Color.MAGENTA),
        Badge("badge.test", Color.YELLOW),
        Linked("i.imgur.com", Color.CYAN),
        PostAvatar("post.test", Color.GREEN),
        SiteIcon("icons.duckduckgo.com", Color.BLUE),
    }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val scope = CoroutineScope(Dispatchers.Default)
    private lateinit var activity: MainActivity

    @Volatile private var hosts = Hosts.Unreachable
    private val asked = ConcurrentLinkedQueue<String>()

    private val answers = Interceptor { chain ->
        val request = chain.request()
        asked += request.url.toString()
        val picture = Picture.entries.firstOrNull { it.host == request.url.host }
        val status = when (hosts) {
            Hosts.Unreachable -> throw UnknownHostException()
            Hosts.NoNetwork -> 504
            Hosts.Gone -> 404
            Hosts.Up -> if (picture == null) 404 else 200
        }
        val body = if (status == 200 && picture != null) png(picture.color) else ByteArray(0)
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("")
            .body(body.toResponseBody("image/png".toMediaType())).build()
    }

    private val posts = PostRepository(
        listOf(
            object : PostSource {
                override val site = PostSite.X
                override suspend fun fetch(key: String): Post? {
                    asked += "post"
                    if (hosts == Hosts.Gone) return null
                    if (hosts != Hosts.Up) throw IOException()
                    return Post(
                        name = "Someone", handle = "someone", avatarUrl = "https://${Picture.PostAvatar.host}/1", text = "A post", replies = 0,
                        reposts = 0, likes = 0, postedAt = 0, nsfw = false, media = null,
                    )
                }
            },
        ),
        scope,
    )

    @Before
    fun open() {
        val app = ApplicationProvider.getApplicationContext<ChatterApp>()
        // The login screen moves all the time, and a test waits for the screen to come to rest.
        runBlocking {
            app.container.settings.setOnboardingSeen(true)
            app.container.auth.continueAsGuest()
        }
        activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
    }

    @After
    fun close() {
        scope.cancel()
        instrumentation.runOnMainSync { activity.finish() }
        // The benchmark runner waits 45 seconds for an activity that is still closing.
        waitFor(12_000) { activity.isDestroyed }
    }

    @Test
    fun theyLoadOnceTheirHostsAreBack() {
        show(Hosts.Unreachable)
        assertEquals(emptySet<Picture>(), onScreen())
        hosts = Hosts.Up
        assertAllLoadWithin(12_000)
    }

    @Test
    fun theyLoadOnceThereIsANetworkAgain() {
        show(Hosts.NoNetwork)
        // The next time without a new network would be after 35 seconds.
        SystemClock.sleep(16_000)
        assertEquals(emptySet<Picture>(), onScreen())
        hosts = Hosts.Up
        PictureWaits.setNetwork(handle = -1, reachesInternet = true)
        assertAllLoadWithin(8_000)
    }

    @Test
    fun thoseThatAreGoneAreAskedForOnce() {
        show(Hosts.Gone)
        SystemClock.sleep(12_000)
        assertEquals(asked.distinct(), asked.toList())
    }

    private fun show(hosts: Hosts) {
        this.hosts = hosts
        val http = OkHttpClient.Builder().addInterceptor(answers).build()
        val imageLoader = ImageLoader.Builder(activity)
            .serviceLoaderEnabled(false)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { http })) }
            .diskCache(null)
            .build()
        val item = message(site = hosts.name.lowercase())
        instrumentation.runOnMainSync {
            activity.setContent {
                ChatterTheme {
                    CompositionLocalProvider(LocalPosts provides posts) {
                        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                            val settings = Settings(postSites = setOf(PostSite.X), siteIcons = true)
                            MessageRow(item, rememberChatStyle(settings, emptyMap()), imageLoader, onGesture = null)
                        }
                    }
                }
            }
        }
        SystemClock.sleep(SHOWN_MS)
    }

    /** [site] differs per test, since the app remembers which sites have no icon. */
    private fun message(site: String) = ChatItem(
        id = "1",
        channel = "channel",
        kind = MessageKind.Chat,
        timestamp = 1,
        login = "chatter",
        displayName = "Chatter",
        text = "text",
        body = MessageBody.of(
            listOf(
                Segment.EmoteSeg(Emote("emote", "1", "https://${Picture.Emote.host}/1", EmoteProvider.SevenTv)),
                Segment.Text(" "),
                Segment.Link("$site.test", "https://$site.test/"),
                Segment.Text(" "),
                Segment.Link("picture", "https://${Picture.Linked.host}/1.png"),
                Segment.Text(" "),
                Segment.Link("post", "https://x.com/someone/status/1"),
            ),
            listOf(Badge("https://${Picture.Badge.host}/1", "Badge")),
        ),
    )

    private fun assertAllLoadWithin(millis: Long) {
        waitFor(millis) { onScreen().size == Picture.entries.size }
        assertEquals(Picture.entries.toSet(), onScreen())
    }

    private fun onScreen(): Set<Picture> {
        val screen = instrumentation.uiAutomation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false)
        val pixels = IntArray(screen.width * screen.height)
        screen.getPixels(pixels, 0, screen.width, 0, 0, screen.width, screen.height)
        val counts = pixels.asList().groupingBy { it }.eachCount()
        return Picture.entries.filterTo(mutableSetOf()) { (counts[it.color] ?: 0) > ENOUGH_PIXELS }
    }

    private fun waitFor(millis: Long, condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + millis
        while (!condition() && SystemClock.uptimeMillis() < until) SystemClock.sleep(200)
    }

    private fun png(color: Int): ByteArray {
        val picture = createBitmap(64, 64).apply { eraseColor(color) }
        return ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private companion object {
        const val SHOWN_MS = 2_000L
        const val ENOUGH_PIXELS = 50
    }
}
