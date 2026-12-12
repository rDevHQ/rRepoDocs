package com.rdev.rrepodocs.presentation.editor

import androidx.compose.ui.text.input.TextFieldValue

/**
 * Undo/redo history for the Markdown editor.
 *
 * The history is capped at [MAX_ENTRIES] snapshots. When the cap is reached the oldest snapshot is
 * dropped so a long editing session cannot grow memory without bound.
 */
internal class MarkdownEditHistory(
    private val maxEntries: Int = MAX_ENTRIES,
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
    }

    private val undoStack = mutableListOf<TextFieldValue>()
    private val redoStack = mutableListOf<TextFieldValue>()

    var canUndo = false
        private set
    var canRedo = false
        private set

    fun recordChange(previousValue: TextFieldValue, updatedValue: TextFieldValue) {
        if (previousValue.text == updatedValue.text) return

        pushUndo(previousValue)
        redoStack.clear()
        updateAvailability()
    }

    fun undo(currentValue: TextFieldValue): TextFieldValue? {
        val previousValue = undoStack.removeLastOrNull() ?: return null
        redoStack += currentValue
        updateAvailability()
        return previousValue
    }

    fun redo(currentValue: TextFieldValue): TextFieldValue? {
        val nextValue = redoStack.removeLastOrNull() ?: return null
        pushUndo(currentValue)
        updateAvailability()
        return nextValue
    }

    fun reset() {
        undoStack.clear()
        redoStack.clear()
        updateAvailability()
    }

    private fun pushUndo(value: TextFieldValue) {
        undoStack += value
        if (undoStack.size > maxEntries) {
            undoStack.removeAt(0)
        }
    }

    private fun updateAvailability() {
        canUndo = undoStack.isNotEmpty()
        canRedo = redoStack.isNotEmpty()
    }

    companion object {
        const val MAX_ENTRIES = 200
    }
}
