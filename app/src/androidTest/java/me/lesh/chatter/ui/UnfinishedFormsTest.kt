package me.lesh.chatter.ui

import android.os.SystemClock
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.chat.ChatSnapshot
import me.lesh.chatter.ui.settings.RuleEditorPage
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** A new launcher icon waits while something is open that closing the app would lose. */
@RunWith(AndroidJUnit4::class)
class UnfinishedFormsTest {
    private val app = ApplicationProvider.getApplicationContext<ChatterApp>()
    private var open by mutableStateOf(true)

    @Test
    fun aRuleBeingWritten() = showing({
        if (open) RuleEditorPage(rule = null, savedRules = emptyList(), chat = ChatSnapshot(), loadedMessages = { emptyList() }, onSave = {}, onBack = {})
    }) { assertHoldsTheIconBack() }

    @Test
    fun aFormSheet() = showing({
        if (open) FormSheet(title = "Note", confirmLabel = "Save", onConfirm = {}, onDismiss = {}) { item { Text("Field") } }
    }) { assertHoldsTheIconBack() }

    private fun assertHoldsTheIconBack() {
        assertEquals("while open", true, unfinished())
        open = false
        SystemClock.sleep(1_000)
        assertEquals("once closed", false, unfinished())
    }

    private fun unfinished() = onMain { app.container.chat.windows.hasUnfinished() }
}
