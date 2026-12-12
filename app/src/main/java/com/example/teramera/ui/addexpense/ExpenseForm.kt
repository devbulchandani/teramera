package com.example.teramera.ui.addexpense

import com.example.teramera.data.repository.ExpensesRepository
import com.example.teramera.data.repository.SplitInput
import com.example.teramera.data.repository.SplitResult
import com.example.teramera.data.repository.SplitType
import com.example.teramera.ui.home.formatInr
import kotlinx.coroutines.flow.StateFlow

/**
 * The contract shared by the two expense editors. Create (#41/#45) and edit (#47)
 * render the same three steps over the same state, so the steps never talk to a
 * concrete ViewModel: they take an [ExpenseFormState] plus an
 * [ExpenseFormController] and stay dumb, testable and identical in both modes.
 *
 * Everything in this file is pure Kotlin apart from the matching helper types, so
 * the prefill rules can be unit-tested without an Android runtime.
 */

/** Which expense the editor is working on. */
sealed interface ExpenseEditorMode {
    /**
     * A brand-new expense; the group picker is visible and the draft starts empty.
     * [fixedGroupId] locks the group (opening "add expense" from inside a group).
     */
    data class Create(val fixedGroupId: String? = null) : ExpenseEditorMode

    /**
     * An existing group expense. The editor re-reads the group detail on open so a
     * concurrent edit by another member cannot prefill stale numbers.
     */
    data class Edit(val expenseId: String, val groupId: String) : ExpenseEditorMode
}

/** One person the editor can show, in the order the server returns them. */
data class ExpensePerson(
    val id: String,
    val name: String,
    val isSelf: Boolean = false,
    val isDummy: Boolean = false,
)

/** A group the expense can be filed under (create mode only). */
data class GroupChoice(val id: String, val name: String)

/**
 * Everything the three steps need, in one immutable value.
 *
 * [rawValues] are the per-person inputs for the active [splitType] (paise for EXACT,
 * integer percent for PERCENT, weights for SHARES). [payers] maps a payer to the part
 * of the total they fronted; an empty map means "you paid it all".
 */
data class ExpenseFormState(
    val mode: ExpenseEditorMode = ExpenseEditorMode.Create(),
    val step: Int = 1,
    val loading: Boolean = false,
    val amountText: String = "",
    val title: String = "",
    val groupId: String? = null,
    /** Fixed group of the expense being edited; shown read-only in edit mode. */
    val groupName: String? = null,
    val splitType: SplitType = SplitType.EQUAL,
    val participantIds: Set<String> = emptySet(),
    val rawValues: Map<String, Long> = emptyMap(),
    val payers: Map<String, Long> = emptyMap(),
    val selfId: String = "",
    val people: List<ExpensePerson> = emptyList(),
    /** Groups the expense could belong to; empty in edit mode (the group is fixed). */
    val groups: List<GroupChoice> = emptyList(),
    val peopleLoading: Boolean = false,
    val peopleError: String? = null,
    /** Stored shares of the expense being edited, used to prove the prefill is lossless. */
    val shares: Map<String, Long> = emptyMap(),
    /** When the expense was created; edit mode shows the stored date instead of "now". */
    val createdAt: Long? = null,
    val canDelete: Boolean = false,
    val saving: Boolean = false,
    val deleting: Boolean = false,
    val error: String? = null,
    /** Set when the stored split could not be represented exactly (see [ExpensePrefill]). */
    val prefillNote: String? = null,
    /**
     * Edit mode only: the form differs from what the server returned. Create mode
     * leaves this false and uses [isDirty] instead.
     */
    val hasChanges: Boolean = false,
) {
    val editing: Boolean get() = mode is ExpenseEditorMode.Edit

    val amountMinor: Long get() = parseAmountMinor(amountText)

    /** Selected payers; empty means "you paid it all". */
    val payerIds: Set<String> get() = payers.keys.ifEmpty { setOf(selfId) }

    /** Participants in a stable, people-list order (the order splits are computed in). */
    val orderedParticipantIds: List<String> get() = ExpenseFormCalc.orderedParticipants(this)

    /** Participants that are no longer group members — saving stays blocked until fixed. */
    val unknownParticipantIds: Set<String>
        get() = participantIds.filterTo(mutableSetOf()) { id -> people.none { it.id == id } }

    /**
     * True when nothing has been typed yet, so closing needs no discard confirmation.
     * Being in your own split does not count: a fresh draft already includes you.
     */
    val isDirty: Boolean
        get() = amountMinor > 0 || title.isNotBlank() || splitType != SplitType.EQUAL ||
            rawValues.isNotEmpty() || payers.isNotEmpty() ||
            (participantIds - selfId).isNotEmpty()

    /**
     * Whether closing the sheet should ask before throwing work away. An edit that
     * still matches what the server returned is not unsaved work — it just closes.
     */
    val needsDiscardConfirmation: Boolean
        get() = if (editing) hasChanges else isDirty
}

/**
 * What the steps and the sheet host drive. Implemented twice: [AddExpenseViewModel]
 * for create, and the edit ViewModel for an existing group expense.
 */
interface ExpenseFormController {

    val formState: StateFlow<ExpenseFormState>

    /** Called once each time the sheet opens, with the mode it was opened in. */
    fun prepare(mode: ExpenseEditorMode)

    /** Re-reads the expense (edit mode only); also the retry action after an error. */
    fun refresh() {}

    /** Create only: pick the group the expense belongs to (null = no group). */
    fun setGroup(groupId: String?) {}

    fun setTitle(value: String)

    fun onKey(ch: Char)

    fun onBackspace()

    fun setSplitType(type: SplitType)

    fun setRawValue(userId: String, value: Long)

    fun toggleParticipant(userId: String)

    fun togglePayer(userId: String)

    fun setPayerAmount(userId: String, value: Long)

    fun nextStep()

    fun previousStep()

    fun save(onDone: () -> Unit)

    /** Delete the expense being edited; ignored in create mode. */
    fun delete(onDone: () -> Unit) {}
}

/**
 * Derived values every step needs. These live here (not on a ViewModel) so the two
 * editors cannot drift apart in how they validate or preview a split.
 */
object ExpenseFormCalc {

    /**
     * Participants in people-list order, with anyone the server no longer lists
     * appended last. A stable order matters: the split engine hands leftover paise
     * to the first people in the list.
     */
    fun orderedParticipants(state: ExpenseFormState): List<String> {
        val known = state.people.map { it.id }.filter { it in state.participantIds }
        val unknown = state.participantIds
            .filter { id -> state.people.none { it.id == id } }
            .sorted()
        return known + unknown
    }

    fun splitResult(state: ExpenseFormState): SplitResult = ExpensesRepository.computeSplit(
        SplitInput(
            type = state.splitType,
            totalMinor = state.amountMinor,
            participants = orderedParticipants(state),
            rawValues = state.rawValues,
        ),
    )

    /** The split preview, or null when the current inputs are invalid. */
    fun shares(state: ExpenseFormState): List<Pair<String, Long>>? =
        (splitResult(state) as? SplitResult.Ok)?.shares

    fun validationError(state: ExpenseFormState): String? =
        (splitResult(state) as? SplitResult.Invalid)?.reason

    /** Multi-payer totals must equal the expense total exactly. */
    fun payerError(state: ExpenseFormState): String? {
        if (state.payers.size < 2) return null
        val sum = state.payers.values.sum()
        if (sum == state.amountMinor) return null
        return "Payer amounts add up to ₹${formatInr(sum)}, not ₹${formatInr(state.amountMinor)}"
    }

    /** Equal share-out of [totalMinor], with the leftover paise going to the first ids. */
    fun evenPayers(ids: Collection<String>, totalMinor: Long): Map<String, Long> {
        val people = ids.toList()
        if (people.isEmpty()) return emptyMap()
        val per = totalMinor / people.size
        var remainder = totalMinor - per * people.size
        return people.associateWith { per + if (remainder > 0) { remainder--; 1L } else 0L }
    }

    /** True when [payers] is exactly the even share-out of [totalMinor]. */
    fun isEvenSplit(payers: Map<String, Long>, totalMinor: Long): Boolean =
        payers.isNotEmpty() && payers == evenPayers(payers.keys, totalMinor)

    /**
     * Payer amounts after the total changes.
     *
     * Only a split that is still the plain even share-out follows the new total. A
     * hand-edited split is left exactly as typed — silently re-spreading it is how an
     * untouched edit used to move money — and [payerError] then asks the user to
     * rebalance before saving. An unchanged total never touches the split at all.
     */
    fun respreadPayers(
        payers: Map<String, Long>,
        oldTotalMinor: Long,
        newTotalMinor: Long,
    ): Map<String, Long> = when {
        payers.isEmpty() || newTotalMinor == oldTotalMinor -> payers
        isEvenSplit(payers, oldTotalMinor) -> evenPayers(payers.keys, newTotalMinor)
        else -> payers
    }


    fun detailsValid(state: ExpenseFormState): Boolean =
        state.title.isNotBlank() &&
            state.amountMinor > 0 &&
            state.participantIds.isNotEmpty() &&
            state.unknownParticipantIds.isEmpty() &&
            shares(state) != null &&
            payerError(state) == null
}

/**
 * Turns the stored shape of an existing expense back into editor inputs.
 *
 * The hard requirement (#47): opening the editor and saving without touching
 * anything must not move a single paisa. So every candidate representation is
 * recomputed through the same split engine the editor will use, and only a
 * representation that reproduces the stored shares exactly is accepted. When the
 * stored split type cannot express the stored shares (percent rounding, shares
 * weights that do not normalise back), we fall back to EXACT — which is always
 * exact — and only if even that fails do we report a lossy prefill.
 */
object ExpensePrefill {

    data class Result(
        val splitType: SplitType,
        val rawValues: Map<String, Long>,
        val participantIds: Set<String>,
        /** True when the derived inputs recompute to exactly the stored shares. */
        val lossless: Boolean,
        val note: String? = null,
    )

    /** Highest-fidelity prefill for one expense. */
    fun derive(
        storedSplitType: SplitType,
        /** People order the editor will use (server members, caller first). */
        order: List<String>,
        /** Stored per-person shares in paise. */
        shares: Map<String, Long>,
        totalMinor: Long,
    ): Result {
        val participants = shares.keys
        if (participants.isEmpty() || totalMinor <= 0) {
            return Result(
                splitType = SplitType.EQUAL,
                rawValues = emptyMap(),
                participantIds = participants,
                lossless = participants.isEmpty(),
            )
        }
        val people = participantsInOrder(order, participants)
        val exact = shares.mapValues { it.value.coerceAtLeast(0) }

        // Candidate inputs, best first: what the expense says it did, then EXACT.
        val candidates = buildList {
            add(candidate(storedSplitType, totalMinor, exact))
            if (storedSplitType != SplitType.EXACT) add(candidate(SplitType.EXACT, totalMinor, exact))
        }
        for ((type, raw) in candidates) {
            if (reproduces(type, people, raw, totalMinor, shares)) {
                return Result(
                    splitType = type,
                    rawValues = raw,
                    participantIds = participants,
                    lossless = true,
                )
            }
        }
        // Nothing reproduces the stored shares: show EXACT with the stored numbers so
        // the user sees what is really stored, and flag that saving re-balances it.
        return Result(
            splitType = SplitType.EXACT,
            rawValues = exact,
            participantIds = participants,
            lossless = false,
            note = "This expense's saved split can't be shown exactly — check the amounts before saving",
        )
    }

    private fun candidate(type: SplitType, totalMinor: Long, shares: Map<String, Long>): Pair<SplitType, Map<String, Long>> =
        when (type) {
            // EQUAL has no raw inputs; the participant list is the whole input.
            SplitType.EQUAL -> SplitType.EQUAL to emptyMap()
            SplitType.EXACT -> SplitType.EXACT to shares
            SplitType.PERCENT -> SplitType.PERCENT to percentValues(shares, totalMinor)
            SplitType.SHARES -> SplitType.SHARES to shares
        }

    /**
     * Integer percentages that sum to exactly 100, distributing the rounding loss to
     * the largest fractional remainders (ties broken by user id, so it is stable).
     */
    fun percentValues(shares: Map<String, Long>, totalMinor: Long): Map<String, Long> {
        if (totalMinor <= 0 || shares.isEmpty()) return emptyMap()
        val floors = linkedMapOf<String, Long>()
        val remainders = ArrayList<Pair<String, Long>>()
        var assigned = 0L
        for (id in shares.keys.sorted()) {
            val share = shares.getValue(id).coerceAtLeast(0)
            val exact = share * 100
            val floor = exact / totalMinor
            floors[id] = floor
            remainders += id to (exact % totalMinor)
            assigned += floor
        }
        var leftover = 100 - assigned
        remainders.sortWith(compareByDescending<Pair<String, Long>> { it.second }.thenBy { it.first })
        for ((id, _) in remainders) {
            if (leftover <= 0) break
            floors[id] = floors.getValue(id) + 1
            leftover -= 1
        }
        return floors
    }

    /** Participants in the editor's own order, so we verify with the real ordering. */
    private fun participantsInOrder(order: List<String>, participants: Set<String>): List<String> {
        val known = order.filter { it in participants }
        val rest = participants.filter { it !in known }.sorted()
        return known + rest
    }

    private fun reproduces(
        type: SplitType,
        people: List<String>,
        rawValues: Map<String, Long>,
        totalMinor: Long,
        shares: Map<String, Long>,
    ): Boolean {
        val computed = ExpensesRepository.computeSplit(
            SplitInput(
                type = type,
                totalMinor = totalMinor,
                participants = people,
                rawValues = rawValues,
            ),
        )
        if (computed !is SplitResult.Ok) return false
        val map = computed.shares.toMap()
        if (map.keys != shares.keys) return false
        return shares.all { (id, amount) -> map[id] == amount }
    }
}

/** The server's split-type string, or null when it is not one we know. */
fun splitTypeOf(raw: String?): SplitType? =
    SplitType.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }

/** 125050 → "1250.50"; 125000 → "1250". Keeps the keypad's own text format. */
fun amountTextOf(minor: Long): String {
    val paise = minor % 100
    val rupees = minor / 100
    return if (paise == 0L) rupees.toString() else "$rupees.${paise.toString().padStart(2, '0')}"
}
