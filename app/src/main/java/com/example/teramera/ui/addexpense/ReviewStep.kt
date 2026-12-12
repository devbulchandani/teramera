package com.example.teramera.ui.addexpense

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.example.teramera.core.time.TimeFormat
import com.example.teramera.ui.components.Baanto
import com.example.teramera.ui.components.BaantoState
import com.example.teramera.ui.home.formatInr

/**
 * Step 3 — confirmation. Same section rhythm as step 2 so the transition reads
 * as "one step further", not a different screen. In edit mode the same step
 * offers "Save changes" plus a destructive delete, with a confirmation dialog.
 */
@Composable
internal fun ReviewStep(
    state: ExpenseFormState,
    controller: ExpenseFormController,
    onSaved: () -> Unit,
) {
    // An edit keeps the expense's original date, so showing "now" there would lie.
    val date = state.createdAt ?: remember { System.currentTimeMillis() }
    val shareList = remember(state) { ExpenseFormCalc.shares(state).orEmpty() }
    val total = state.amountMinor
    val groupName = state.groupName
    val debtText = debtLabel(state, shareList.size)
    val payerText = when {
        state.payers.isEmpty() -> "You"
        state.payers.size == 1 -> nameOf(state, state.payers.keys.first())
        else -> state.payers.entries.joinToString(" + ") { (uid, minor) ->
            "${nameOf(state, uid)} ₹${formatInr(minor)}"
        }
    }
    val valid = remember(state) { ExpenseFormCalc.detailsValid(state) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val busy = state.saving || state.deleting

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 12.dp),
        ) {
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
                FormSection("Summary") {
                    SheetCard {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(vertical = 12.dp),
                        ) {
                            Baanto(state = BaantoState.Pleased, size = 56.dp, withCoin = false)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = when {
                                        debtText != null ->
                                            "$debtText${groupName?.let { " · $it" } ?: ""}"
                                        shareList.size == 1 ->
                                            "Personal expense${groupName?.let { " · $it" } ?: ""}"
                                        else ->
                                            "Splitting ${groupName ?: "no group"} · " +
                                                splitLabel(state.splitType).lowercase()
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                AmountSummary(amountMinor = total)
                                Text(
                                    text = "Paid by $payerText",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            item {
                FormSection("Who owes what") {
                    SheetCard {
                        shareList.forEachIndexed { index, (userId, minor) ->
                            ShareRow(
                                state = state,
                                userId = userId,
                                amountMinor = minor,
                                isPayer = userId in state.payerIds,
                            )
                            if (index != shareList.lastIndex) Hairline()
                        }
                    }
                }
            }

            item {
                FormSection(if (state.editing) "Added" else "When") {
                    SheetCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 14.dp),
                        ) {
                            Text(
                                text = TimeFormat.dayTime(date),
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            // People who left the group keep the expense unsaveable; name them.
            unknownPeopleNote(state)?.let { note ->
                item {
                    FieldNote(
                        text = note,
                        isError = true,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }

            state.error?.let { message ->
                item {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 12.dp, start = 4.dp),
                    )
                }
            }
        }

        ActionBar(
            label = when {
                state.editing -> "Save changes"
                shareList.size == 1 -> "Save ₹${formatInr(total)}"
                else -> "Split ₹${formatInr(total)}"
            },
            enabled = valid && !busy,
            loading = state.saving,
            onClick = { controller.save(onDone = onSaved) },
            secondary = if (state.editing && state.canDelete) {
                {
                    DeleteExpenseAction(
                        enabled = !busy,
                        deleting = state.deleting,
                        onClick = { confirmDelete = true },
                    )
                }
            } else {
                null
            },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            shape = MaterialTheme.shapes.large,
            title = { Text("Delete expense?") },
            text = {
                Text(
                    "“${state.title.ifBlank { "This expense" }}” will be removed for " +
                        "everyone in ${groupName ?: "the group"}. This can't be undone.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        confirmDelete = false
                        controller.delete(onDone = onSaved)
                    },
                ) {
                    Text(
                        if (state.deleting) "Deleting…" else "Delete",
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            },
        )
    }
}

/** Destructive secondary action under the primary button; 48 dp target. */
@Composable
private fun DeleteExpenseAction(
    enabled: Boolean,
    deleting: Boolean,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
    ) {
        if (deleting) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.error,
            )
            Spacer(Modifier.width(10.dp))
        }
        Text(
            text = if (deleting) "Deleting…" else "Delete expense",
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
private fun AmountSummary(amountMinor: Long) {
    val primary = MaterialTheme.colorScheme.primary
    val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
        .coerceAtLeast(1f)
    val maxSp = (44f / fontScale).coerceAtLeast(22f).sp
    val text = remember(amountMinor, primary) {
        buildAnnotatedString {
            withStyle(SpanStyle(color = primary, fontSize = 0.62.em)) { append("₹") }
            append(formatInr(amountMinor))
        }
    }
    Text(
        text = text,
        style = MaterialTheme.typography.displayLarge,
        autoSize = TextAutoSize.StepBased(
            minFontSize = 22.sp,
            maxFontSize = maxSp,
            stepSize = 2.sp,
        ),
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.padding(vertical = 2.dp),
    )
}
