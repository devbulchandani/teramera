package com.example.teramera.ui.addexpense

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * One three-step expense editor for both flows (#47): adding and editing render
 * the same [ExpenseFormState] through the same [ExpenseFormController], so a group
 * expense can be edited with full parity — title, amount, several payers,
 * participants, all four split types with per-person values, and delete.
 *
 * The sheet is deliberately not drag-dismissible and does not close on an outside
 * tap: only the X or Back closes it, and only after the draft has been confirmed
 * for discard. A scroll or a stray swipe must never throw a half-filled expense
 * away. An *edit* that still matches the server is not unsaved work, so it closes
 * immediately ([ExpenseFormState.needsDiscardConfirmation]).
 *
 * Layout is modular: this file owns the sheet chrome and the two hosts,
 * [AddExpenseHeader] the ink header, and each step owns its own scroll container
 * and pinned action bar.
 */
@Composable
fun ExpenseEditorSheet(mode: ExpenseEditorMode, onDismiss: () -> Unit) {
    when (mode) {
        is ExpenseEditorMode.Create -> CreateEditorHost(mode = mode, onDismiss = onDismiss)
        is ExpenseEditorMode.Edit -> EditEditorHost(mode = mode, onDismiss = onDismiss)
    }
}

// ---------- create ----------

@Composable
private fun CreateEditorHost(
    mode: ExpenseEditorMode.Create,
    onDismiss: () -> Unit,
    viewModel: AddExpenseViewModel = hiltViewModel(),
) {
    val state by viewModel.formState.collectAsStateWithLifecycle()
    val search by viewModel.friendSearchState.collectAsStateWithLifecycle()
    // Config changes recompose the sheet; only a genuinely new open resets the draft.
    var prepared by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (!prepared) {
            prepared = true
            viewModel.prepare(mode)
        }
    }

    // Lock the group (if any) and load its members. Re-fires when server mode flips
    // on — the first pass can land before the signed-in state + synced groups arrive.
    LaunchedEffect(mode.fixedGroupId, state.selfId) {
        if (mode.fixedGroupId != null) {
            viewModel.setGroup(mode.fixedGroupId)
        } else {
            viewModel.ensureServerDefaults()
        }
    }

    ExpenseEditorScaffold(
        state = state,
        controller = viewModel,
        onDismiss = onDismiss,
        onSaved = onDismiss,
        // "Add a friend by email" is a group-less create affordance; edit never sees it.
        participantsFooter = {
            FriendSearchFooter(
                search = search,
                onQueryChange = viewModel::onFriendQueryChange,
                onAdd = viewModel::addFriendByEmail,
            )
        },
    )
}

/** Group-less splits can reach someone you're square with by email. */
@Composable
private fun FriendSearchFooter(
    search: FriendSearchState,
    onQueryChange: (String) -> Unit,
    onAdd: () -> Unit,
) {
    Column {
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = search.query,
                onValueChange = onQueryChange,
                placeholder = { Text("Add a friend's email") },
                singleLine = true,
                shape = MaterialTheme.shapes.small,
                textStyle = MaterialTheme.typography.bodyMedium,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onAdd,
                enabled = !search.searching && search.query.isNotBlank(),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(if (search.searching) "Adding…" else "Add")
            }
        }
        search.error?.let { FieldNote(text = it, isError = true) }
    }
}

// ---------- edit ----------

@Composable
private fun EditEditorHost(
    mode: ExpenseEditorMode.Edit,
    onDismiss: () -> Unit,
    viewModel: EditExpenseViewModel = hiltViewModel(),
) {
    val state by viewModel.formState.collectAsStateWithLifecycle()

    // The ViewModel ignores a repeat prepare for a mode it already loaded, so a
    // config change cannot re-read the server underneath a half-typed edit.
    LaunchedEffect(mode) { viewModel.prepare(mode) }

    // A failed detail read leaves nobody to show: block the form and offer a retry.
    val blockingError = state.error.takeIf { !state.loading && state.people.isEmpty() }

    ExpenseEditorScaffold(
        state = state,
        controller = viewModel,
        onDismiss = onDismiss,
        onSaved = onDismiss,
        blockingError = blockingError,
        onRetry = viewModel::refresh,
    )
}

// ---------- shared chrome ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExpenseEditorScaffold(
    state: ExpenseFormState,
    controller: ExpenseFormController,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
    participantsFooter: (@Composable () -> Unit)? = null,
    blockingError: String? = null,
    onRetry: (() -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    val requestClose: () -> Unit = {
        if (state.needsDiscardConfirmation) confirmDiscard = true else onDismiss()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = false,
        shape = RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp),
        containerColor = MaterialTheme.colorScheme.background,
        dragHandle = null,
        properties = ModalBottomSheetProperties(
            shouldDismissOnBackPress = false,
            shouldDismissOnClickOutside = false,
        ),
    ) {
        // Back must live inside the sheet's dialog composition: Material3 hosts
        // the sheet in its own window with its own back dispatcher, so a handler
        // registered outside it never fires. Composed here it is added after
        // Material3's own callback and wins while it is enabled.
        BackHandler {
            when {
                state.loading || blockingError != null -> onDismiss()
                state.step > 1 -> controller.previousStep()
                state.needsDiscardConfirmation -> confirmDiscard = true
                else -> onDismiss()
            }
        }

        BoxWithConstraints(modifier = Modifier.fillMaxHeight()) {
            if (state.loading || blockingError != null) {
                StatusPanel(
                    message = blockingError ?: "Loading expense…",
                    loading = state.loading,
                    onRetry = onRetry,
                    onClose = onDismiss,
                )
            } else {
                // Landscape, short screens and large font scales get a slimmer
                // header so the step below keeps usable height.
                val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                val compact = maxHeight < 520.dp || fontScale >= 1.5f
                Column(modifier = Modifier.fillMaxSize()) {
                    AddExpenseHeader(
                        state = state,
                        compact = compact,
                        onClose = requestClose,
                        onBack = if (state.step > 1) controller::previousStep else null,
                        onSelectGroup = controller::setGroup,
                    )
                    AnimatedContent(
                        targetState = state.step,
                        transitionSpec = {
                            val direction = if (targetState > initialState) 1 else -1
                            (slideInHorizontally(tween(260)) { direction * it / 5 } +
                                fadeIn(tween(180))) togetherWith
                                (slideOutHorizontally(tween(220)) { -direction * it / 5 } +
                                    fadeOut(tween(140)))
                        },
                        modifier = Modifier.weight(1f),
                        label = "expenseStep",
                    ) { step ->
                        when (step) {
                            1 -> AmountStep(state = state, controller = controller)
                            2 -> DetailsStep(
                                state = state,
                                controller = controller,
                                participantsFooter = participantsFooter,
                            )
                            else -> ReviewStep(
                                state = state,
                                controller = controller,
                                onSaved = onSaved,
                            )
                        }
                    }
                }
            }
        }

        if (confirmDiscard) {
            AlertDialog(
                onDismissRequest = { confirmDiscard = false },
                shape = MaterialTheme.shapes.large,
                title = { Text("Discard this expense?") },
                text = { Text("Your unfinished expense will be lost. You can keep editing instead.") },
                confirmButton = {
                    TextButton(
                        onClick = {
                            confirmDiscard = false
                            onDismiss()
                        },
                    ) { Text("Discard") }
                },
                dismissButton = {
                    TextButton(onClick = { confirmDiscard = false }) { Text("Keep editing") }
                },
            )
        }
    }
}

/** Loading / blocking-error body: the sheet keeps its chrome and offers a retry. */
@Composable
private fun StatusPanel(
    message: String,
    loading: Boolean,
    onRetry: (() -> Unit)?,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp, vertical = 40.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (loading) {
            CircularProgressIndicator()
            Spacer(Modifier.height(16.dp))
        }
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (!loading) {
            Spacer(Modifier.height(12.dp))
            if (onRetry != null) {
                TextButton(
                    onClick = onRetry,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("Try again") }
            }
            TextButton(
                onClick = onClose,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("Close") }
        }
    }
}
