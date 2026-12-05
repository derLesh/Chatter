package me.lesh.chatter.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class InboxOwnersTest {
    private data class Row(val id: String, val owner: String?)

    private fun forget(rows: List<Row>, vararg gone: String) = InboxOwners.forget(rows, gone.toList()) { it.owner }

    private fun adoptOwnerless(rows: List<Row>, vararg accounts: String) =
        InboxOwners.adoptOwnerless(rows, accounts.toList(), { it.owner }) { row, id -> row.copy(owner = id) }

    @Test
    fun theRowsOfARemovedAccountGoWithIt() {
        val rows = listOf(Row("1", "a"), Row("2", "b"), Row("3", "a"), Row("4", null))
        assertEquals(listOf(Row("2", "b"), Row("4", null)), forget(rows, "a"))
    }

    /** No change must mean no write; the stores compare by identity. */
    @Test
    fun nothingToChangeHandsTheSameListBack() {
        val rows = listOf(Row("1", "a"), Row("2", "b"))
        assertSame(rows, forget(rows, "c"))
        assertSame(rows, adoptOwnerless(rows, "a", "b"))
    }

    /** The account list can be incomplete, so a missing account is no reason to delete its rows. */
    @Test
    fun rowsOfAnAccountThatIsNotListedStay() {
        val rows = listOf(Row("1", "a"), Row("2", "b"))
        assertSame(rows, adoptOwnerless(rows, "b"))
    }

    @Test
    fun rowsFromBeforeOwnersGoToTheOnlyAccount() {
        val rows = listOf(Row("1", null), Row("2", "a"))
        assertEquals(listOf(Row("1", "a"), Row("2", "a")), adoptOwnerless(rows, "a"))
    }

    /**
     * With two accounts nobody can tell whose a whisper was; guessing could show it to the wrong
     * one.
     */
    @Test
    fun rowsFromBeforeOwnersAreDroppedWhenTheAccountIsUnclear() {
        val rows = listOf(Row("1", null), Row("2", "b"))
        assertEquals(listOf(Row("2", "b")), adoptOwnerless(rows, "a", "b"))
    }

    @Test
    fun withoutAnAccountNothingIsDropped() {
        val rows = listOf(Row("1", null), Row("2", "a"))
        assertSame(rows, adoptOwnerless(rows))
    }
}
