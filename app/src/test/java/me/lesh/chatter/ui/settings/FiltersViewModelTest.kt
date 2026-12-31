package me.lesh.chatter.ui.settings

import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.R
import me.lesh.chatter.channels.BlockListState
import me.lesh.chatter.chat.ChatRule
import me.lesh.chatter.chat.RuleRepository
import me.lesh.chatter.net.HelixChannelSearch
import me.lesh.chatter.testing.MainDispatcher
import me.lesh.chatter.testing.MemoryStore
import me.lesh.chatter.ui.PersonActions
import me.lesh.chatter.ui.channels.ChannelSearch
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.io.IOException

/** Writing, switching and deleting highlight rules. */
@OptIn(ExperimentalCoroutinesApi::class)
class FiltersViewModelTest {
    @get:Rule
    val main = MainDispatcher()

    private val told = mutableListOf<Int>()

    private var login = "me"
    private var search: suspend (String) -> List<HelixChannelSearch> = { emptyList() }

    private fun TestScope.viewModel(rules: RuleRepository = RuleRepository(MemoryStore(), backgroundScope)) = FiltersViewModel(
        ruleStore = rules,
        blockedUsers = MutableStateFlow(emptyList()),
        blockListState = MutableStateFlow(BlockListState.Known),
        person = PersonActions(
            scope = backgroundScope,
            usersByLogin = { emptyList() },
            asActiveAccount = { null },
            changeBlock = { _, _, _ -> true },
            keepNickname = { _, _ -> true },
            keepNote = { _, _ -> true },
            tell = {},
        ),
        newestMessages = { emptyList() },
        searchChannels = { search(it) },
        login = { login },
        shownName = { "Me" },
        images = { error("no pictures here") },
        tell = { told += it.text },
        lastingScope = backgroundScope,
    )

    @Test
    fun aRuleIsSavedAlthoughSavingClosesTheEditor() = runTest {
        val rules = RuleRepository(MemoryStore(), backgroundScope)
        val vm = viewModel(rules)
        val store = ViewModelStore().apply { put("filters", vm) }

        vm.saveRule(ChatRule("1", "tea"))
        store.clear()
        runCurrent()

        assertEquals(listOf("tea"), rules.rules.value.map { it.pattern })
    }

    @Test
    fun aRuleThatFindsNoRoomIsReported() = runTest {
        val rules = RuleRepository(MemoryStore(), backgroundScope)
        rules.replaceAll(List(RuleRepository.MAX_RULES) { ChatRule("$it", "word$it") })
        val vm = viewModel(rules)

        vm.saveRule(ChatRule("new", "tea"))
        runCurrent()

        assertEquals(listOf(R.string.list_full), told)
        assertEquals(RuleRepository.MAX_RULES, rules.rules.value.size)
    }

    @Test
    fun theLastOfSeveralQuickTapsOnARuleWins() = runTest {
        val rules = RuleRepository(MemoryStore(), backgroundScope)
        val rule = ChatRule("1", "tea")
        rules.save(rule)
        val vm = viewModel(rules)

        repeat(9) { vm.setRuleEnabled(rule, it % 2 == 1) }
        runCurrent()

        assertEquals(false, rules.rules.value.single().enabled)
    }

    @Test
    fun theSearchForSomebodyToBlockSaysWhyItFoundNothing() = runTest {
        val vm = viewModel()
        assertEquals(ChannelSearch.Found(emptyList()), vm.search("mila"))
        search = { throw IOException("offline") }
        assertEquals(ChannelSearch.Failed, vm.search("mila"))
        login = ""
        assertEquals("as a guest", ChannelSearch.NeedsLogin, vm.search("mila"))
    }
}
