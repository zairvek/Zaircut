package com.zaircut.core.timeline

import com.zaircut.core.model.Project

/**
 * Undo/redo based on immutable snapshots. Snapshots share unchanged sub-objects, so keeping
 * a deep history is cheap. Consecutive edits with the same [coalesceKey] (e.g. dragging a
 * slider) are merged into one undo step.
 */
class History(initial: Project, private val maxDepth: Int = 200) {
    private val undoStack = ArrayDeque<Entry>()
    private val redoStack = ArrayDeque<Entry>()
    private var lastKey: String? = null

    data class Entry(val project: Project, val label: String)

    var current: Project = initial
        private set

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val undoLabel: String? get() = undoStack.lastOrNull()?.label
    val redoLabel: String? get() = redoStack.lastOrNull()?.label

    fun commit(next: Project, label: String, coalesceKey: String? = null): Project {
        if (next == current) return current
        if (coalesceKey == null || coalesceKey != lastKey) {
            undoStack.addLast(Entry(current, label))
            while (undoStack.size > maxDepth) undoStack.removeFirst()
        }
        lastKey = coalesceKey
        redoStack.clear()
        current = next
        return current
    }

    fun undo(): Project {
        val e = undoStack.removeLastOrNull() ?: return current
        redoStack.addLast(Entry(current, e.label))
        current = e.project
        lastKey = null
        return current
    }

    fun redo(): Project {
        val e = redoStack.removeLastOrNull() ?: return current
        undoStack.addLast(Entry(current, e.label))
        current = e.project
        lastKey = null
        return current
    }

    /** Replaces the current state without creating an undo step (e.g. metadata refresh). */
    fun replaceSilently(next: Project) {
        current = next
    }

    fun endCoalescing() {
        lastKey = null
    }
}
