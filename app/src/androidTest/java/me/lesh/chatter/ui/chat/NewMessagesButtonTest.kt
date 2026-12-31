package me.lesh.chatter.ui.chat

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import me.lesh.chatter.R
import me.lesh.chatter.ui.buttons
import me.lesh.chatter.ui.said
import me.lesh.chatter.ui.showing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** What a screen reader says on the button to the newest message. */
@RunWith(AndroidJUnit4::class)
class NewMessagesButtonTest {
    private val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
    private var arrived by mutableIntStateOf(0)

    private fun name() = buttons().single().said

    private fun numbered(count: Int) = resources.getQuantityString(R.plurals.new_messages_count, count, "$count")

    private fun withTheButton(test: () -> Unit) = showing({
        Box(Modifier.safeDrawingPadding()) {
            ChatButtons(
                leftNewest = true,
                newMessages = arrived,
                onNewest = {},
                missedMentions = 0,
                onMissedMention = {},
                heldMessages = 0,
                onHeldMessage = {},
            )
        }
    }, test)

    @Test
    fun itSaysWhereItLeadsAndHowManyAreNew() = withTheButton {
        assertEquals(resources.getString(R.string.more_messages), name())
        arrived = 1
        SystemClock.sleep(500)
        assertEquals(numbered(1), name())
    }

    @Test
    fun inABusyChatTheNameFollowsOnlyNowAndThen() = withTheButton {
        val said = LinkedHashSet<String>()
        repeat(50) {
            arrived++
            SystemClock.sleep(100)
            said += name()
        }
        assertTrue("Said $said", said.size <= 2)
        SystemClock.sleep(10_000)
        assertEquals(numbered(50), name())
    }
}
