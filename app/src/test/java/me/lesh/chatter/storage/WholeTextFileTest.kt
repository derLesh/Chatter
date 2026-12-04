package me.lesh.chatter.storage

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** A folder where the file is written first stands in for a phone without room. */
class WholeTextFileTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val unsaved = UnsavedChanges()

    @Test
    fun textThatCannotBeWrittenLeavesTheOldTextAndWaits() = runTest {
        val onDisk = File(folder.root, "list.json")
        val file = WholeTextFile(onDisk, unsaved)
        file.write("old")

        // Not empty, so it cannot be deleted as a file either.
        val inTheWay = File(folder.root, "list.json.part")
        File(inTheWay, "x").also { it.parentFile!!.mkdirs() }.writeText("")
        file.write("newer")
        file.write("newest")
        assertEquals("old", file.read())

        inTheWay.deleteRecursively()
        unsaved.retry()
        assertEquals("newest", file.read())
        assertFalse(inTheWay.exists())
    }
}
