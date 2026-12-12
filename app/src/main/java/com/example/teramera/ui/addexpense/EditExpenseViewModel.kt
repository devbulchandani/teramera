package com.example.teramera.ui.addexpense

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.teramera.core.network.LedgerApi
import com.example.teramera.core.network.PaymentDto
import com.example.teramera.core.network.UpdateExpenseRequestDto
import com.example.teramera.core.network.userMessage
import com.example.teramera.data.repository.SplitType
import com.example.teramera.data.sync.SyncRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import retrofit2.HttpException
import javax.inject.Inject

/**
 * The edit half of the shared expense editor (#47).
 *
 * It re-reads `GET /groups/{groupId}/detail` on open instead of trusting the row
 * the user tapped, then prefills every field through [ExpensePrefill] so opening
 * the editor and saving without touching anything cannot move a paisa: an
 * unchanged form is compared against an immutable [snapshot] and saving it calls
 * `onDone()` with **no network call at all** ([ExpenseFormState.hasChanges]).
 *
 * The mode arrives through [prepare] (no `SavedStateHandle`), because the sheet is
 * opened from a `rememberSaveable` id in the group screen and re-opened on a config
 * change without recreating the ViewModel.
 */
@HiltViewModel
class EditExpenseViewModel @Inject constructor(
    private val ledgerApi: LedgerApi,
    private val syncRepository: SyncRepository,
) : ViewModel(), ExpenseFormController {

    private val state = MutableStateFlow(ExpenseFormState(loading = true))

    override val formState: StateFlow<ExpenseFormState> = state

    private var mode: ExpenseEditorMode.Edit? = null

    /** What the server returned; the form is "unchanged" while it still matches. */
    private var snapshot: ExpenseFormState? = null

    override fun prepare(mode: ExpenseEditorMode) {
        val edit = mode as? ExpenseEditorMode.Edit ?: return
        // A config change re-runs the host's LaunchedEffect against the same
        // ViewModel; never re-read the server underneath a half-typed edit.
        if (this.mode == edit && snapshot != null) return
        this.mode = edit
        this.snapshot = null
        this.toggleMemory = null
        state.value = ExpenseFormState(mode = edit, loading = true)
        load()
    }

    /**
     * Re-reads the expense and re-prefills. Also the retry action after a load
     * error, and the "show me the truth" action after a 403.
     *
     * Documented choice: the current step is kept, but a draft with unsaved edits
     * is replaced by the server's version and the user is told so
     * ([DISCARDED_NOTE]) — the form never silently drops what was typed.
     */
    override fun refresh() {
        if (mode == null || state.value.loading) return
        load(preservedStep = state.value.step, discardNote = state.value.hasChanges)
    }

    private fun load(
        preservedStep: Int = 1,
        discardNote: Boolean = false,
        silent: Boolean = false,
        extraError: String? = null,
    ) {
        val edit = mode ?: return
        val before = state.value
        if (!silent) {
            state.value = before.copy(loading = true, saving = false, deleting = false, error = extraError)
        }
        viewModelScope.launch {
            try {
                val detail = ledgerApi.groupDetail(edit.groupId)
                val people = detail.members.map { member ->
                    ExpensePerson(
                        id = member.id,
                        name = member.name.ifBlank { "Member" },
                        isSelf = member.isSelf,
                        isDummy = member.isDummy,
                    )
                }
                val selfId = detail.members.firstOrNull { it.isSelf }?.id
                    ?: detail.members.firstOrNull()?.id
                    ?: ""
                val expense = detail.expenses.firstOrNull {
                    it.id == edit.expenseId || it.parentId == edit.expenseId
                }
                if (expense == null) {
                    // Nothing to edit: a blocking error with a retry, not an empty form.
                    state.value = ExpenseFormState(
                        mode = edit,
                        step = 1,
                        loading = false,
                        groupId = detail.id,
                        groupName = detail.name,
                        selfId = selfId,
                        error = extraError ?: MISSING_EXPENSE,
                    )
                    return@launch
                }
                val shares = expense.shares.associate { it.userId to it.amountMinor }
                val prefill = ExpensePrefill.derive(
                    storedSplitType = splitTypeOf(expense.splitType) ?: SplitType.EQUAL,
                    order = detail.members.map { it.id },
                    shares = shares,
                    totalMinor = expense.amountMinor,
                )
                val participants = if (shares.isNotEmpty()) {
                    shares.keys
                } else {
                    expense.participantIds.toSet()
                }
                val payers = expense.payments
                    .associate { it.userId to it.amountMinor }
                    .filterKeys { it.isNotBlank() }
                    .ifEmpty { mapOf(expense.paidByUserId to expense.amountMinor) }
                    .filterKeys { it.isNotBlank() }
                val prefilled = ExpenseFormState(
                    mode = edit,
                    step = preservedStep.coerceIn(1, 3),
                    loading = false,
                    amountText = amountTextOf(expense.amountMinor),
                    title = expense.title,
                    groupId = detail.id,
                    groupName = detail.name,
                    splitType = prefill.splitType,
                    participantIds = participants,
                    rawValues = prefill.rawValues,
                    payers = payers,
                    selfId = selfId,
                    people = people,
                    groups = emptyList(),
                    peopleLoading = false,
                    peopleError = null,
                    shares = shares,
                    createdAt = expense.createdAt,
                    canDelete = expense.canDelete || expense.canEdit,
                    saving = false,
                    deleting = false,
                    error = extraError ?: if (discardNote) DISCARDED_NOTE else null,
                    prefillNote = prefill.note.takeIf { !prefill.lossless },
                    hasChanges = false,
                )
                snapshot = prefilled
                toggleMemory = null
                state.value = prefilled
            } catch (e: Exception) {
                state.update {
                    it.copy(
                        loading = false,
                        saving = false,
                        deleting = false,
                        error = extraError ?: e.userMessage("Couldn't load this expense"),
                    )
                }
            }
        }
    }

    // ---- editing ----

    override fun setTitle(value: String) = mutate { it.copy(title = value) }

    override fun onKey(ch: Char) = mutate { s ->
        val t = s.amountText
        val next = when {
            ch == '.' && (t.contains('.') || t.isEmpty()) -> t
            t.contains('.') && t.substringAfter('.').length >= 2 -> t
            t.replace(".", "").length >= 9 -> t
            else -> t + ch
        }
        s.withAmountText(next)
    }

    override fun onBackspace() = mutate { it.withAmountText(it.amountText.dropLast(1)) }

    /**
     * Amount edits only re-spread payers that were still the plain even share-out; a
     * hand-edited split is left alone (and [ExpenseFormCalc.payerError] asks for a
     * rebalance before saving). Crucially, a keystroke that does not change the amount
     * — a rejected second ".", the 9-digit cap, a deleted-then-retyped digit — must not
     * touch the payers at all, or an untouched expense would be saved with a new split.
     */
    private fun ExpenseFormState.withAmountText(text: String): ExpenseFormState {
        val next = copy(amountText = text)
        return next.copy(payers = ExpenseFormCalc.respreadPayers(payers, amountMinor, next.amountMinor))
    }

    override fun setSplitType(type: SplitType) = mutate { it.copy(splitType = type) }

    override fun setRawValue(userId: String, value: Long) =
        mutate { it.copy(rawValues = it.rawValues + (userId to value)) }

    override fun toggleParticipant(userId: String) = mutate { s ->
        // whoever fronted the money stays in the split, and you are always in it
        if (userId in s.payerIds || userId == s.selfId) {
            s
        } else {
            val next = s.participantIds.toMutableSet()
            if (!next.remove(userId)) next.add(userId)
            if (next.isEmpty()) s else s.copy(participantIds = next)
        }
    }

    /**
     * The payer map as it was before the last toggle, plus the map that toggle
     * produced. Used to make "off and back on" a true undo without ever resurrecting
     * amounts the user has since edited: a restore only happens when the current map
     * is still exactly what the previous toggle left behind.
     */
    private var toggleMemory: Pair<Map<String, Long>, Map<String, Long>>? = null

    override fun togglePayer(userId: String) = mutate { s ->
        val current = s.payers.ifEmpty { mapOf(s.selfId to s.amountMinor) }
        val next = current.keys.toMutableSet()
        if (!next.remove(userId)) next.add(userId)
        val restored = toggleMemory
            ?.takeIf {
                it.second == current &&
                    it.first.keys == next &&
                    it.first.values.sum() == s.amountMinor
            }
            ?.first
        val result = when {
            next.isEmpty() -> emptyMap()
            restored != null -> restored
            next.size == 1 -> mapOf(next.first() to s.amountMinor)
            else -> ExpenseFormCalc.evenPayers(next, s.amountMinor)
        }
        toggleMemory = current to result
        s.copy(payers = result)
    }

    override fun setPayerAmount(userId: String, value: Long) = mutate { s ->
        if (userId !in s.payers) s
        else s.copy(payers = s.payers + (userId to value.coerceAtLeast(0)))
    }

    override fun nextStep() = mutate { it.copy(step = (it.step + 1).coerceAtMost(3)) }

    override fun previousStep() = mutate { it.copy(step = (it.step - 1).coerceAtLeast(1)) }

    /** The group of an existing expense never changes, so there is nothing to pick. */
    override fun setGroup(groupId: String?) = Unit

    // ---- save / delete ----

    override fun save(onDone: () -> Unit) {
        val edit = mode ?: return
        val s = state.value
        if (s.saving || s.deleting || s.loading) return

        // The no-op guarantee (#47): nothing changed → close, touch nothing. This has
        // to come first: an unchanged form should not be held hostage by a validation
        // rule about data the user did not touch. Never treat a failed load (no
        // snapshot) as "unchanged".
        if (!s.hasChanges && snapshot != null) {
            onDone()
            return
        }

        saveBlocker(s)?.let { message ->
            state.update { it.copy(error = message) }
            return
        }

        state.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            try {
                val participants = s.orderedParticipantIds
                ledgerApi.updateExpense(
                    expenseId = edit.expenseId,
                    body = UpdateExpenseRequestDto(
                        title = s.title.trim(),
                        amountMinor = s.amountMinor,
                        participantIds = participants,
                        splitType = s.splitType.name,
                        // EQUAL is carried by the participant list alone.
                        participants = if (s.splitType == SplitType.EQUAL) {
                            null
                        } else {
                            participants.associateWith { s.rawValues[it] ?: 0L }
                        },
                        // Always send explicit payments so payers are authoritative.
                        payments = if (s.payers.size > 1) {
                            s.payers.entries.map { PaymentDto(it.key, it.value) }
                        } else {
                            listOf(
                                PaymentDto(
                                    userId = s.payerIds.firstOrNull() ?: s.selfId,
                                    amountMinor = s.amountMinor,
                                ),
                            )
                        },
                    ),
                )
                syncRepository.refreshNow()
                state.update { it.copy(saving = false) }
                onDone()
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    override fun delete(onDone: () -> Unit) {
        val edit = mode ?: return
        val s = state.value
        if (s.saving || s.deleting || s.loading || !s.canDelete) return
        state.update { it.copy(deleting = true, error = null) }
        viewModelScope.launch {
            try {
                ledgerApi.deleteExpense(edit.expenseId)
                syncRepository.refreshNow()
                state.update { it.copy(deleting = false) }
                onDone()
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    /** Every reason the current form cannot be sent, as one human sentence. */
    private fun saveBlocker(s: ExpenseFormState): String? = when {
        s.title.isBlank() -> "Give the expense a title"
        s.amountMinor <= 0L -> "Enter an amount"
        s.participantIds.isEmpty() -> "Pick at least one person"
        s.payers.isEmpty() && s.selfId.isBlank() ->
            "Couldn't work out who paid — reload the expense"
        s.unknownParticipantIds.isNotEmpty() -> unknownPeopleNote(s) ?: "Someone left this group"
        ExpenseFormCalc.payerError(s) != null -> ExpenseFormCalc.payerError(s)
        // A prefill that could not reproduce the stored shares is unsaveable until the
        // numbers are fixed; say that, instead of "exact amounts add up to…".
        !ExpenseFormCalc.detailsValid(s) ->
            s.prefillNote ?: ExpenseFormCalc.validationError(s) ?: "Check the split values"
        else -> null
    }

    private fun fail(e: Exception) {
        state.update { it.copy(saving = false, deleting = false, error = messageFor(e)) }
        if (e is HttpException && e.code() == 403) {
            // The user may have been removed from the group: re-read the detail so
            // the screen shows the truth, but keep the 403 message and the step.
            load(
                preservedStep = state.value.step,
                silent = true,
                extraError = FORBIDDEN,
            )
        }
    }

    private fun messageFor(e: Exception): String = when {
        e is HttpException && e.code() == 403 -> FORBIDDEN
        e is HttpException && e.code() == 404 -> MISSING_EXPENSE
        e is HttpException && e.code() == 400 -> e.userMessage("Check the details and try again")
        else -> e.userMessage("Couldn't save your changes")
    }

    // ---- change tracking ----

    /** Apply an edit and recompute [ExpenseFormState.hasChanges] against the snapshot. */
    private fun mutate(block: (ExpenseFormState) -> ExpenseFormState) {
        state.update { current ->
            val next = block(current)
            val base = snapshot
            next.copy(hasChanges = base != null && differs(base, next))
        }
    }

    private fun differs(base: ExpenseFormState, now: ExpenseFormState): Boolean =
        base.amountMinor != now.amountMinor ||
            base.title.trim() != now.title.trim() ||
            base.splitType != now.splitType ||
            base.participantIds != now.participantIds ||
            valuesOf(base) != valuesOf(now) ||
            normalizedPayers(base) != normalizedPayers(now)

    /** Raw inputs of the people currently in the split; stale keys are ignored. */
    private fun valuesOf(s: ExpenseFormState): Map<String, Long> =
        s.rawValues.filterKeys { it in s.participantIds }

    /** An empty payer map means "you paid it all", same as an explicit self payment. */
    private fun normalizedPayers(s: ExpenseFormState): Map<String, Long> =
        if (s.payers.isEmpty()) mapOf(s.selfId to s.amountMinor) else s.payers

    private companion object {
        const val FORBIDDEN = "Only members of this group can edit this expense."
        const val MISSING_EXPENSE = "This expense no longer exists."
        const val DISCARDED_NOTE =
            "Reloaded from the server — your unsaved changes were replaced."
    }
}
