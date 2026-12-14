package dev.yashgarg.qbit.ui.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BulkTagEditsTest {
    @Test
    fun `only explicit operations survive a poll and a reordered list of names`() {
        val assigned = listOf(setOf("remove", "untouched"))
        val edits = BulkTagEdits().toggle("remove", assigned).toggle("add", assigned)
        val liveAssigned = listOf(setOf("remove", "new assignment"))
        val liveNames = listOf("new assignment", "add", "remove", "untouched")

        assertEquals(TagAssignment.ALL, edits.assignment("new assignment", liveAssigned))
        assertEquals(TagAssignment.NONE, edits.assignment("untouched", liveAssigned))
        assertEquals(TagAssignment.ALL, edits.assignment("add", liveAssigned))
        assertEquals(TagAssignment.NONE, edits.assignment("remove", liveAssigned))
        assertEquals(listOf("add"), edits.additions(liveNames))
        assertEquals(listOf("remove"), edits.removals(liveNames))
        assertTrue(edits.removals(liveNames - "remove").isEmpty())
    }

    @Test
    fun `undoing a toggle leaves future remote changes alone`() {
        val assigned = listOf(emptySet<String>())
        val edits = BulkTagEdits().toggle("tag", assigned).toggle("tag", assigned)
        assertEquals(TagAssignment.ALL, edits.assignment("tag", listOf(setOf("tag"))))
        assertTrue(edits.additions(listOf("tag")).isEmpty())
        assertTrue(edits.removals(listOf("tag")).isEmpty())
    }

    @Test
    fun `partially assigned tags are mixed until explicitly added or removed`() {
        val assigned = listOf(setOf("partial", "all"), setOf("all"))
        val initial = BulkTagEdits()
        assertEquals(TagAssignment.SOME, initial.assignment("partial", assigned))
        assertEquals(TagAssignment.ALL, initial.assignment("all", assigned))
        assertEquals(TagAssignment.NONE, initial.assignment("none", assigned))
        assertTrue(initial.additions(listOf("partial")).isEmpty())
        assertTrue(initial.removals(listOf("partial")).isEmpty())

        val added = initial.toggle("partial", assigned)
        assertEquals(TagAssignment.ALL, added.assignment("partial", assigned))
        assertEquals(listOf("partial"), added.additions(listOf("partial")))

        val removed = added.toggle("partial", assigned)
        assertEquals(TagAssignment.NONE, removed.assignment("partial", assigned))
        assertEquals(listOf("partial"), removed.removals(listOf("partial")))
    }
}
