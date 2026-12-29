package com.worktime.android.ui.components

/** A one-off outcome for the snackbar, with an Undo button when [onUndo] is set. */
data class UiMessage(val text: String, val onUndo: (() -> Unit)? = null)
