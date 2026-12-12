package com.example.teramera.ui.addexpense

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.teramera.data.repository.SplitType
import com.example.teramera.ui.home.formatInr

/**
 * Step 2 — the decisions, in the order people make them: what it was for, who
 * fronted it, who shares it, how it splits, and what that works out to. Each
 * block gets its own label and card instead of one long undifferentiated form.
 *
 * The step is shared by both editors: it reads [ExpenseFormState] and writes
 * through [ExpenseFormController], never a concrete ViewModel. Create mode can
 * hang its own extra UI (the "add a friend by email" row) below the participant
 * chips through [participantsFooter]; edit mode passes nothing.
 */
@Composable
internal fun DetailsStep(
    state: ExpenseFormState,
    controller: ExpenseFormController,
    participantsFooter: (@Composable () -> Unit)? = null,
) {
    val shares = remember(state) { ExpenseFormCalc.shares(state) }
    val detailsValid = remember(state) { ExpenseFormCalc.detailsValid(state) }
    val showsFooter = participantsFooter != null &&
        state.groupId == null &&
        state.mode is ExpenseEditorMode.Create

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 12.dp),
        ) {
            // A prefill that could not reproduce the stored shares has to be fixed
            // here, next to the numbers — not only on the review step.
            state.prefillNote?.let { note ->
                item {
                    FieldNote(
                        text = note,
                        isError = true,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }

            item {
                FormSection("What was it for") {
                    TitleField(
                        title = state.title,
                        onTitle = controller::setTitle,
                    )
                }
            }

            item {
                FormSection("Who paid?") {
                    PaidByBlock(state = state, controller = controller)
                }
            }

            item {
                FormSection(
                    title = "Split between · ${state.participantIds.size} " +
                        (if (state.participantIds.size == 1) "person" else "people"),
                ) {
                    ParticipantBlock(
                        state = state,
                        controller = controller,
                        footer = if (showsFooter) participantsFooter else null,
                    )
                }
            }

            item {
                FormSection("How to split?") {
                    SplitTypeSelector(
                        selected = state.splitType,
                        onSelect = controller::setSplitType,
                    )
                }
            }

            if (state.splitType != SplitType.EQUAL) {
                item {
                    FormSection("Per person") {
                        val people = state.orderedParticipantIds
                        SheetCard {
                            people.forEach { userId ->
                                RawValueRow(
                                    state = state,
                                    userId = userId,
                                    type = state.splitType,
                                    onValue = controller::setRawValue,
                                )
                            }
                        }
                    }
                }
            }

            item {
                FormSection("Split preview") {
                    PreviewBlock(
                        state = state,
                        shares = shares,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
            }
        }

        ActionBar(
            label = "Review split",
            enabled = detailsValid,
            onClick = controller::nextStep,
        )
    }
}

// ---------- title ----------

@Composable
private fun TitleField(title: String, onTitle: (String) -> Unit) {
    OutlinedTextField(
        value = title,
        onValueChange = onTitle,
        placeholder = { Text("Dinner, cab, tickets…") },
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        textStyle = MaterialTheme.typography.bodyLarge,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Text,
            imeAction = androidx.compose.ui.text.input.ImeAction.Done,
        ),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            focusedBorderColor = Color.Transparent,
            unfocusedBorderColor = Color.Transparent,
            cursorColor = MaterialTheme.colorScheme.primary,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

// ---------- who paid ----------

@Composable
private fun PaidByBlock(state: ExpenseFormState, controller: ExpenseFormController) {
    val people = state.people
    val selected = state.payerIds

    if (people.isEmpty()) {
        Text(
            text = if (state.peopleLoading) "Loading members…" else "No people to split with yet.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }

    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(horizontal = 2.dp),
    ) {
        items(people, key = { it.id }) { person ->
            PayerAvatar(
                name = memberLabel(person),
                selected = person.id in selected,
                onClick = { controller.togglePayer(person.id) },
            )
        }
    }

    // Per-payer amounts once more than one person is chipping in.
    if (state.payers.size > 1) {
        Spacer(Modifier.height(10.dp))
        SheetCard {
            state.payers.forEach { (uid, minor) ->
                PayerAmountRow(
                    name = nameOf(state, uid),
                    amountMinor = minor,
                    onAmount = { controller.setPayerAmount(uid, it) },
                )
            }
        }
        val sum = state.payers.values.sum()
        FieldNote(
            text = if (sum == state.amountMinor) {
                "Adds up to ₹${formatInr(sum)} ✓"
            } else {
                "Adds up to ₹${formatInr(sum)} of ₹${formatInr(state.amountMinor)}"
            },
            isError = sum != state.amountMinor,
        )
    }
}

// ---------- who is included ----------

@Composable
private fun ParticipantBlock(
    state: ExpenseFormState,
    controller: ExpenseFormController,
    footer: (@Composable () -> Unit)?,
) {
    val members = state.people
    if (members.isEmpty()) {
        Text(
            text = when {
                state.peopleLoading -> "Loading members…"
                state.peopleError != null -> state.peopleError
                state.groupId != null -> "No members found in this group"
                else -> "No friends yet — create a group and invite someone first"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!state.peopleLoading && state.peopleError != null) {
            TextButton(
                onClick = controller::refresh,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("Try again") }
        }
        footer?.invoke()
        return
    }

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        members.forEach { person ->
            MemberChip(
                label = memberLabel(person),
                selected = person.id in state.participantIds,
                onClick = { controller.toggleParticipant(person.id) },
            )
        }
        // Participants the group no longer lists are still on the expense; keep a
        // chip for them so the user can remove them instead of being stuck.
        state.unknownParticipantIds.sorted().forEach { id ->
            MemberChip(
                label = nameOf(state, id),
                selected = true,
                onClick = { controller.toggleParticipant(id) },
            )
        }
    }

    debtLabel(state, state.participantIds.size)?.let {
        FieldNote(text = it)
    }

    unknownPeopleNote(state)?.let {
        FieldNote(text = it, isError = true)
    }

    footer?.invoke()
}

// ---------- preview ----------

@Composable
private fun PreviewBlock(
    state: ExpenseFormState,
    shares: List<Pair<String, Long>>?,
    modifier: Modifier = Modifier,
) {
    if (shares == null) {
        val error = ExpenseFormCalc.validationError(state)
        Text(
            text = error ?: "Enter per-person values above",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = modifier,
        )
        return
    }

    SheetCard(modifier = modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
        ) {
            Text(
                text = "Total",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "₹${formatInr(state.amountMinor)}",
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
            )
        }
        Hairline()
        shares.forEachIndexed { index, (userId, minor) ->
            ShareRow(
                state = state,
                userId = userId,
                amountMinor = minor,
                isPayer = userId in state.payerIds,
            )
            if (index != shares.lastIndex) Hairline()
        }
    }
}
