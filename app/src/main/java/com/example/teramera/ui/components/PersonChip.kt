package com.example.teramera.ui.components

import androidx.compose.ui.unit.dp

/**
 * Person chips (member toggles, participant pickers) never grow past this.
 * A single long name must not take over a row and squeeze its neighbours out,
 * which is what hid people in the edit-expense dialog (#45).
 */
val PersonChipMaxWidth = 220.dp
