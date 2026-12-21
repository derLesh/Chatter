package me.lesh.chatter.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LiveNotificationCapabilityTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val file get() = File(folder.root, "live-notifications")

    @Test
    fun aNotificationCapabilityOpensOnlyItsChannelOnce() {
        val capabilities = LiveNotificationCapability(file)
        val token = capabilities.issue("first")!!
        assertFalse(capabilities.consume("first", null))
        assertFalse(capabilities.consume("second", token))
        assertFalse(capabilities.consume("first", "forged"))
        assertTrue(capabilities.consume("first", token))
        assertFalse("a captured intent cannot be replayed", capabilities.consume("first", token))
    }

    @Test
    fun aCapabilitySurvivesANewProcessAndReplacementInvalidatesTheOldIntent() {
        val first = LiveNotificationCapability(file).issue("channel")!!
        val recreated = LiveNotificationCapability(file)
        assertTrue(recreated.consume("channel", first))

        val old = LiveNotificationCapability(file).issue("channel")!!
        val new = LiveNotificationCapability(file).issue("channel")!!
        assertNotEquals(old, new)
        assertFalse(LiveNotificationCapability(file).consume("channel", old))
        assertTrue(LiveNotificationCapability(file).consume("channel", new))
    }

    @Test
    fun independentChannelsKeepIndependentCapabilities() {
        val capabilities = LiveNotificationCapability(file)
        val first = capabilities.issue("first")!!
        val second = capabilities.issue("second")!!
        assertTrue(capabilities.consume("first", first))
        assertTrue(capabilities.consume("second", second))
    }

    @Test
    fun aCapabilityThatCannotBeSavedIsNotIssued() {
        File("${file.path}.part").apply { mkdirs(); resolve("occupied").writeText("x") }
        assertNull(LiveNotificationCapability(file).issue("channel"))
    }

    @Test
    fun aConsumedCapabilityThatCannotBeErasedDoesNotAuthorize() {
        val capabilities = LiveNotificationCapability(file)
        val token = capabilities.issue("channel")!!
        File("${file.path}.part").apply { mkdirs(); resolve("occupied").writeText("x") }
        assertFalse(capabilities.consume("channel", token))
    }
}
