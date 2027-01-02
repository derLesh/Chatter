package me.lesh.chatter.ui.chat

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.core.graphics.createBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.serviceLoaderEnabled
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import me.lesh.chatter.R
import me.lesh.chatter.badges.Badge
import me.lesh.chatter.chat.AutoModHold
import me.lesh.chatter.chat.MessageBody
import me.lesh.chatter.chat.Post
import me.lesh.chatter.chat.PostRepository
import me.lesh.chatter.chat.PostSite
import me.lesh.chatter.chat.PostSource
import me.lesh.chatter.chat.ReplyInfo
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.eventsub.HoldReason
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.click
import me.lesh.chatter.ui.inWindow
import me.lesh.chatter.ui.nodes
import me.lesh.chatter.ui.onMain
import me.lesh.chatter.ui.said
import me.lesh.chatter.ui.screenReaderStops
import me.lesh.chatter.ui.theme.ChatterTheme
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/** A finger on each part of a message in the chat, resting and tapping. */
@RunWith(AndroidJUnit4::class)
class HoldAnywhereTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val scope = CoroutineScope(Dispatchers.Default)

    /** What the chat did, such as "Hold 1". */
    private val done = mutableListOf<String>()

    private val posts = PostRepository(
        listOf(
            object : PostSource {
                override val site = PostSite.X
                override suspend fun fetch(key: String) = Post(name = "Someone", handle = "someone", avatarUrl = null, text = "A post", nsfw = false)
            },
        ),
        scope,
    )

    @After
    fun close() = scope.cancel()

    @Test
    fun aHoldOnAnyPartOpensTheCardAndATapDoesWhatThePartDoes() = inChat {
        val parts = mapOf<String, Pair<() -> Offset, String>>(
            "the text" to (::text to "Tap 1"),
            "the name" to (::name to "NameTap 1"),
            "a link" to (::link to "Opened https://example.com/shady"),
            "a link's second line" to (::wrappedLink to "Opened $WRAPPED"),
            "an emote" to (::emote to "Emote Kappa"),
            "the reply line" to (::replyLine to "Thread 1"),
            "a linked picture" to (::picture to "Opened $PICTURE"),
            "a link card" to (::card to "Opened $POST"),
        )
        for ((part, touched) in parts) {
            val (place, tapped) = touched
            assertEquals("Held $part", listOf("Hold 1"), doneBy(place(), HELD_MS))
            assertEquals("Tapped $part", listOf(tapped), doneBy(place(), TAPPED_MS))
        }
    }

    @Test
    fun aBadgeKeepsItsHold() = inChat {
        val badge = part("Badge").boundsInWindow
        assertEquals(listOf("Badge Badge"), doneBy(badge.center, HELD_MS))
        assertEquals(listOf("Tap 1"), doneBy(badge.center, TAPPED_MS))
        for (beside in around(badge)) assertEquals("Held at $beside by $badge", 1, doneBy(beside, HELD_MS).size)
    }

    @Test
    fun aSlowPressOnDenyStillDenies() = inChat {
        val deny = part(instrumentation.targetContext.getString(R.string.automod_deny)).boundsInWindow
        assertEquals(listOf("Deny 2"), doneBy(deny.center, HELD_MS))
        for (beside in around(deny)) assertEquals("Held at $beside by $deny", 1, doneBy(beside, HELD_MS).size)
    }

    @Test
    fun aScreenReaderHoldsTheMessageAndTapsItsParts() = inChat {
        val message = screenReaderStops().single { SemanticsActions.OnLongClick in it.config && "words" in it.said }
        onMain { message.config[SemanticsActions.OnLongClick].action!!() }
        screenReaderStops().single { it.said == "Kappa" }.click()
        assertEquals(listOf("Hold 1", "Emote Kappa"), done)
    }

    /** Compose widens what is small for a finger, so a touch there can reach it as well as the message. */
    private fun around(part: Rect) = listOf(part.topCenter - Offset(0f, 3f), part.bottomCenter + Offset(0f, 3f), part.centerLeft - Offset(3f, 0f))

    private fun text() = letter("words").center
    private fun name() = letter("Chatter").center
    private fun link() = letter("example.com/shady").center
    private fun wrappedLink(): Offset {
        val layout = line().second
        val (start, end) = listOf("a-page", "next-line").map { layout.getLineForOffset(layout.layoutInput.text.indexOf(it)) }
        assertTrue("The link is in one line", end > start)
        return letter("next-line").center
    }

    private fun emote() = part("Kappa").boundsInWindow.center
    private fun replyLine() = nodes(merged = false).first { it.said.contains("answered words") }.boundsInWindow.center
    private fun picture() = part(instrumentation.targetContext.getString(R.string.linked_image)).boundsInWindow.center
    private fun card() = part("A post").boundsInWindow.center

    /** Where the first letter of [word] is. */
    private fun letter(word: String): Rect {
        val (node, layout) = line()
        return layout.getBoundingBox(layout.layoutInput.text.indexOf(word)).translate(node.positionInWindow)
    }

    private fun line(): Pair<SemanticsNode, TextLayoutResult> {
        val node = nodes(merged = false).single { it.said.contains("example.com/shady") && SemanticsActions.GetTextLayoutResult in it.config }
        val layout = mutableListOf<TextLayoutResult>()
        onMain { node.config[SemanticsActions.GetTextLayoutResult].action!!(layout) }
        return node to layout.single()
    }

    private fun part(said: String) = nodes(merged = false).first { it.said == said }

    private fun doneBy(at: Offset, forMs: Long): List<String> {
        done.clear()
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at.x, at.y, 0)
            instrumentation.sendPointerSync(event)
            event.recycle()
            if (action == MotionEvent.ACTION_DOWN) SystemClock.sleep(forMs)
        }
        SystemClock.sleep(SETTLED_MS)
        return done.toList()
    }

    private fun inChat(test: () -> Unit) = inWindow { activity ->
        val answers = Interceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("")
                .body(png().toResponseBody("image/png".toMediaType())).build()
        }
        val http = OkHttpClient.Builder().addInterceptor(answers).build()
        val imageLoader = ImageLoader.Builder(activity)
            .serviceLoaderEnabled(false)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { http })) }
            .diskCache(null)
            .build()
        val links = object : UriHandler {
            override fun openUri(uri: String) {
                done += "Opened $uri"
            }
        }
        val messages = MutableStateFlow(listOf(message(), heldMessage()))
        instrumentation.runOnMainSync {
            activity.setContent {
                val system = LocalViewConfiguration.current
                val touch = remember(system) {
                    object : ViewConfiguration by system {
                        override val longPressTimeoutMillis = HOLD_MS
                    }
                }
                ChatterTheme {
                    CompositionLocalProvider(LocalPosts provides posts, LocalUriHandler provides links, LocalViewConfiguration provides touch) {
                        ChatList(
                            messages = messages,
                            style = rememberChatStyle(Settings(postSites = setOf(PostSite.X), fullLinks = true), emptyMap()),
                            imageLoader = imageLoader,
                            onGesture = { item, gesture -> done += "$gesture ${item.id}" },
                            onEmoteClick = { done += "Emote ${it.seg.emote.name}" },
                            onBadgeHold = { done += "Badge ${it.title}" },
                            holdAnywhere = true,
                            modifier = Modifier.fillMaxSize().safeDrawingPadding(),
                        )
                    }
                }
            }
        }
        SystemClock.sleep(SHOWN_MS)
        test()
    }

    private fun message() = chatMessage(1).copy(
        reply = ReplyInfo("0", "parent", "Parent", "answered words"),
        body = MessageBody.of(
            listOf(
                Segment.Text("words "),
                Segment.Link("example.com/shady", "https://example.com/shady"),
                Segment.Text(" "),
                Segment.EmoteSeg(Emote("Kappa", "1", "https://emote.test/1", EmoteProvider.SevenTv)),
                Segment.Text(" "),
                Segment.Link(WRAPPED.removePrefix("https://"), WRAPPED),
                Segment.Text(" "),
                Segment.Link("picture", PICTURE),
                Segment.Text(" "),
                Segment.Link("post", POST),
            ),
            listOf(Badge("https://badge.test/1", "Badge")),
        ),
    )

    private fun heldMessage() = chatMessage(2).copy(autoMod = AutoModHold("2", HoldReason.BlockedTerm, owner = "me"))

    private fun png(): ByteArray {
        val picture = createBitmap(64, 64).apply { eraseColor(Color.CYAN) }
        return ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private companion object {
        const val WRAPPED = "https://example.com/a-page-whose-address-goes-on/and-on/until-it-reaches/the-next-line-of-the-message"
        const val PICTURE = "https://i.imgur.com/1.png"
        const val POST = "https://x.com/someone/status/1"

        const val SHOWN_MS = 2_000L
        const val SETTLED_MS = 400L
        const val TAPPED_MS = 50L

        /** Longer than on a phone: on a slow emulator a tap would otherwise count as a hold. */
        const val HOLD_MS = 800L
        const val HELD_MS = HOLD_MS + 300
    }
}
