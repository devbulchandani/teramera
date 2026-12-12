package com.example.teramera.ui.addexpense

import com.example.teramera.data.repository.SplitType

/**
 * Small, pure helpers shared by the two editor steps. Everything here takes an
 * [ExpenseFormState] (or a plain value) — never a ViewModel — so the same helpers
 * work for "Add expense" and "Edit expense". Kept out of the composables so the
 * layout files stay about layout only.
 */

internal fun initialsOf(name: String): String =
    name.split(" ").filter { it.isNotBlank() }.take(2)
        .map { it.first().uppercaseChar() }.joinToString("")

/** Display name for a person id: "You" for self, otherwise the group's name, else the id. */
internal fun nameOf(state: ExpenseFormState, userId: String): String = when {
    userId == state.selfId -> "You"
    state.people.firstOrNull { it.id == userId }?.isSelf == true -> "You"
    else -> state.people.firstOrNull { it.id == userId }?.name?.ifBlank { "Member" }
        ?: userId
}

internal fun memberLabel(person: ExpensePerson): String =
    if (person.isSelf) "You" else person.name.ifBlank { "Member" }

internal fun splitLabel(type: SplitType): String = when (type) {
    SplitType.EQUAL -> "Equal"
    SplitType.EXACT -> "Exact"
    SplitType.PERCENT -> "Percent"
    SplitType.SHARES -> "Shares"
}

/** One line that explains the selected mode, instead of four repeated descriptions. */
internal fun splitHint(type: SplitType): String = when (type) {
    SplitType.EQUAL -> "Everyone in the split pays the same amount."
    SplitType.EXACT -> "Type each person's exact amount — it must add up to the total."
    SplitType.PERCENT -> "Give each person a percentage — it must add up to 100."
    SplitType.SHARES -> "Weight each person's portion; shares are relative."
}

/**
 * When exactly one person is in the split and someone else paid, the expense is a
 * one-to-one debt rather than a split. Returns a human sentence, or null.
 */
internal fun debtLabel(state: ExpenseFormState, includedCount: Int): String? {
    if (includedCount != 1) return null
    val debtor = state.people.firstOrNull { it.id in state.participantIds } ?: return null
    val payerId = state.payerIds.firstOrNull() ?: return null
    if (debtor.id == payerId) return null
    val payer = if (payerId == state.selfId) "you" else nameOf(state, payerId)
    return "${memberLabel(debtor)} owes $payer the full amount"
}

/** Amounts and shares the editor cannot show: name the people so the note is actionable. */
internal fun unknownPeopleNote(state: ExpenseFormState): String? {
    val unknown = state.unknownParticipantIds
    if (unknown.isEmpty()) return null
    val names = unknown.sorted().joinToString(", ") { nameOf(state, it) }
    val verb = if (unknown.size == 1) "is" else "are"
    return "$names $verb no longer in this group. Remove them from the split, or add " +
        "them back to the group, before saving."
}
