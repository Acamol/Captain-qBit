package dev.yashgarg.qbit.ui.server

internal enum class TagAssignment {
    NONE,
    SOME,
    ALL,
}

internal fun tagAssignment(name: String, assigned: List<Set<String>>): TagAssignment {
    val count = assigned.count { name in it }
    return when {
        count == 0 -> TagAssignment.NONE
        count == assigned.size -> TagAssignment.ALL
        else -> TagAssignment.SOME
    }
}

/** Only user overrides are staged. Untouched checkboxes always follow live assignments. */
internal data class BulkTagEdits(private val changes: Map<String, Boolean> = emptyMap()) {
    fun assignment(name: String, assigned: List<Set<String>>): TagAssignment =
        when (changes[name]) {
            true -> TagAssignment.ALL
            false -> TagAssignment.NONE
            null -> tagAssignment(name, assigned)
        }

    fun toggle(name: String, assigned: List<Set<String>>): BulkTagEdits {
        val desired = assignment(name, assigned) != TagAssignment.ALL
        val original = tagAssignment(name, assigned)
        return BulkTagEdits(
            if (
                (desired && original == TagAssignment.ALL) ||
                    (!desired && original == TagAssignment.NONE)
            )
                changes - name
            else changes + (name to desired),
        )
    }

    fun additions(available: List<String>) = available.filter { changes[it] == true }

    fun removals(available: List<String>) = available.filter { changes[it] == false }
}
