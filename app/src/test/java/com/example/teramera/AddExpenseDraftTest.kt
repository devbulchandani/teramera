package com.example.teramera

import com.example.teramera.ui.addexpense.AddDraft
import com.example.teramera.ui.addexpense.normaliseCreateDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Regression for the v0.6.18 report: in the Add-expense sheet the "Split between"
 * chips could not be selected on a "No group" expense.
 *
 * The mapping from the draft to the UI normalised the selected group with
 * `!effectiveGroups.any { it.id == d.groupId }`, which is true for a null group, so
 * every emission wiped `includedServer` — a tap was undone before the UI showed it.
 */
class AddExpenseDraftTest {

    private val groups = listOf("g-home", "g-trip")

    @Test
    fun `a no-group draft keeps its participants`() {
        val draft = AddDraft(groupId = null, includedServer = setOf("self", "u2"))
        val out = normaliseCreateDraft(draft, groups)
        assertEquals(setOf("self", "u2"), out.includedServer)
        assertNull(out.groupId)
    }

    @Test
    fun `toggling someone onto a no-group draft is not undone by the normaliser`() {
        // What toggleParticipantServer does: add the id to the draft.
        val before = AddDraft(groupId = null, includedServer = setOf("self"))
        val toggled = before.copy(includedServer = before.includedServer + "u2")
        assertEquals(setOf("self", "u2"), normaliseCreateDraft(toggled, groups).includedServer)
        // ... and removing them again sticks too.
        val removed = toggled.copy(includedServer = toggled.includedServer - "u2")
        assertEquals(setOf("self"), normaliseCreateDraft(removed, groups).includedServer)
    }

    @Test
    fun `no-group is valid even when there are no groups at all`() {
        val draft = AddDraft(groupId = null, includedServer = setOf("self", "u2"))
        assertEquals(draft, normaliseCreateDraft(draft, emptyList()))
    }

    @Test
    fun `a draft in a group that still exists is left alone`() {
        val draft = AddDraft(groupId = "g-home", includedServer = setOf("self", "u2", "u3"))
        assertEquals(draft, normaliseCreateDraft(draft, groups))
    }

    @Test
    fun `a draft in a group that vanished falls back to no group`() {
        val draft = AddDraft(groupId = "g-deleted", includedServer = setOf("self", "u2"))
        val out = normaliseCreateDraft(draft, groups)
        assertNull(out.groupId)
        assertEquals(emptySet<String>(), out.includedServer)
    }

    @Test
    fun `switching back to a still-valid group after a fallback keeps it`() {
        val fallback = normaliseCreateDraft(AddDraft(groupId = "g-deleted"), groups)
        val picked = fallback.copy(groupId = "g-trip", includedServer = setOf("self", "u9"))
        assertEquals(picked, normaliseCreateDraft(picked, groups))
    }
}
