package net.thunderbird.mailguard

/** Reversible mail operation. The UI shows a snackbar "撤销" while the entry has not expired. */
data class UndoEntry(
    val id: String,
    val label: String,
    val createdAtMillis: Long,
    val expiresAtMillis: Long,
)

/**
 * Short-lived undo stack for destructive actions (delete, move, archive).
 * The actual restore command is supplied by the caller (e.g. EwsClient.moveItems back to the source folder).
 */
class UndoManager(
    private val now: () -> Long = { System.currentTimeMillis() },
    private val ttlMillis: Long = 10_000,
    private val maxEntries: Int = 10,
) {
    private data class Recorded(val entry: UndoEntry, val undo: () -> Unit)

    private val stack = ArrayDeque<Recorded>()
    private var counter = 0

    fun record(label: String, undo: () -> Unit): UndoEntry {
        val current = now()
        val entry = UndoEntry(
            id = "undo-${++counter}",
            label = label,
            createdAtMillis = current,
            expiresAtMillis = current + ttlMillis,
        )
        stack.addLast(Recorded(entry, undo))
        while (stack.size > maxEntries) stack.removeFirst()
        return entry
    }

    fun canUndo(): Boolean {
        prune()
        return stack.isNotEmpty()
    }

    fun peek(): UndoEntry? {
        prune()
        return stack.lastOrNull()?.entry
    }

    /** Runs the latest undo action. Returns the entry that was undone, or null if nothing was undoable. */
    fun undoLast(): UndoEntry? {
        prune()
        val recorded = stack.removeLastOrNull() ?: return null
        recorded.undo()
        return recorded.entry
    }

    fun discardAll() {
        stack.clear()
    }

    private fun prune() {
        val current = now()
        while (stack.isNotEmpty() && stack.last().entry.expiresAtMillis < current) {
            stack.removeLast()
        }
    }
}