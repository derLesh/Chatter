package me.lesh.chatter.chat

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.testing.MemoryStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** Repositories must leave stored lists they cannot read untouched. */
class StoredListsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun stop() = scope.cancel()

    /** What a version writing a different shape might leave behind. */
    private val fromTheFuture = """{"version":2,"rules":[]}"""

    private val rulesKey = stringPreferencesKey("chat_rules")
    private val mentionsKey = stringPreferencesKey("inbox_mentions")

    @Test
    fun aRuleSavedOverUnreadableRulesDoesNotWipeThem() = runBlocking {
        val store = MemoryStore(mutablePreferencesOf(rulesKey to fromTheFuture))
        val rules = RuleRepository(store, scope)
        rules.save(ChatRule(id = "1", pattern = "hi"))
        assertEquals(fromTheFuture, store.data.first()[rulesKey])
    }

    @Test
    fun readableRulesAreChangedAsUsual() = runBlocking {
        val store = MemoryStore()
        val rules = RuleRepository(store, scope)
        rules.save(ChatRule(id = "1", pattern = "hi"))
        rules.save(ChatRule(id = "2", pattern = "ho"))
        rules.delete("1")
        assertEquals(listOf("2"), rules.rules.first { it.size == 1 }.map { it.id })
    }

    @Test
    fun aRuleSavedForAChannelWithItsHashActsThere() = runBlocking {
        val saved = """[{"id":"1","pattern":"hi","channel":"#forsen"},{"id":"2","pattern":"ho"}]"""
        val rules = RuleRepository(MemoryStore(mutablePreferencesOf(rulesKey to saved)), scope)
        assertEquals(listOf("forsen", null), rules.rules.first { it.isNotEmpty() }.map { it.channel })
    }

    /** 0.20.0 took these, and its backups have them. */
    @Test
    fun aRuleSavedForAChannelWithoutANameDoesNotActEverywhere() = runBlocking {
        val rules = RuleRepository(MemoryStore(), scope)
        rules.replaceAll(listOf("#", "@").map { ChatRule(id = it, pattern = "gg", action = RuleAction.Hide, channel = it) })
        rules.setEnabled("#", true)
        val message = ChatItem(id = "m", channel = "forsen", kind = MessageKind.Chat, timestamp = 0, login = "a", text = "gg")
        assertEquals(emptyList<ChatRule>(), RuleEngine(rules.stored()).matching(message))
    }

    @Test
    fun aRulesChannelIsReadHoweverItIsTyped() {
        assertEquals("forsen", ChatRule.channelLogin(" #Forsen "))
        assertEquals("forsen", ChatRule.channelLogin("@forsen"))
        assertEquals("a # alone is every channel", null, ChatRule.channelLogin("#"))
    }

    @Test
    fun aNewMentionDoesNotWriteOverAnInboxThatCannotBeRead() = runBlocking {
        val store = MemoryStore(mutablePreferencesOf(mentionsKey to fromTheFuture))
        val inbox = MentionInboxRepository(store, MutableStateFlow("1"), scope)
        val item = ChatItem(id = "m", channel = "forsen", kind = MessageKind.Chat, timestamp = 0, login = "a", text = "@lukas")
        inbox.add(item, read = false, account = "1")
        assertEquals(fromTheFuture, store.data.first()[mentionsKey])
    }
}
