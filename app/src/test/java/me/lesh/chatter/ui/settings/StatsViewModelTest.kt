package me.lesh.chatter.ui.settings

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.chat.UserPictures
import me.lesh.chatter.stats.StatsRepository
import me.lesh.chatter.stats.TalkedTo
import me.lesh.chatter.testing.MainDispatcher
import me.lesh.chatter.testing.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class StatsViewModelTest {
    @get:Rule
    val main = MainDispatcher()

    @Test
    fun blockedPeopleMakeRoomAmongThoseWhoMentionTheUserUntilUnblocked() = runTest {
        val repository = StatsRepository(MemoryStore(), backgroundScope).also { it.start(MutableStateFlow(true)) }
        runCurrent()
        listOf("anna" to 3, "ben" to 2, "cleo" to 1).forEach { (who, times) ->
            repeat(times) { repository.countMention(TalkedTo(who, who)) }
        }
        val blocked = MutableStateFlow(setOf("anna"))
        val vm = StatsViewModel(
            repository = repository,
            blockedLogins = blocked,
            channelInfo = MutableStateFlow(emptyMap()),
            pictures = UserPictures({ emptyMap() }, backgroundScope),
            saveData = MutableStateFlow(false),
            images = { error("no pictures here") },
            lastingScope = backgroundScope,
        )
        fun shown() = vm.stats.value.year(LocalDate.now().year)
        fun topTwo() = shown().topMentionedBy(2).map { it.first }
        assertEquals("before the first count arrives too", listOf("ben", "cleo"), topTwo())

        backgroundScope.launch { vm.stats.collect {} }
        runCurrent()
        assertEquals(listOf("ben", "cleo"), topTwo())
        assertEquals("the total stays", 6L, shown().mentions)

        blocked.value = emptySet()
        runCurrent()
        assertEquals(listOf("anna", "ben"), topTwo())
    }
}
