package org.hql.hprof.heap.instances.fibers

import org.hql.hprof.heap.instances.Instance
import org.hql.hprof.heap.instances.fibers.enums.FiberOutcome
import org.hql.hprof.heap.instances.fibers.enums.FiberState
import org.hql.hprof.heap.instances.threads.ThreadRow
import org.hql.query.Cell
import org.hql.query.NullCell
import org.hql.query.Row
import org.hql.query.StringCell


data class CE3FiberRow(
    val instance: Instance.ObjectI,
    val state: FiberState,
    val scheduler: String?,
    val canceled: Boolean,
    val finalizing: Boolean,
    val outcome: FiberOutcome?,
    val carrierThread: ThreadRow? = null
) : Row {
    override fun get(column: String): Cell =
        when (column) {
            "id" -> instance.id.toCompactHex().toCell
            "state" -> state.toCell
            "scheduler" -> scheduler.toCell
            "outcome" -> outcome.toCell

            // only defined on RUNNING fibers
            "thread" -> carrierThread?.let { it.name ?: it.instance.id.toCompactHex() }.toCell
            "thread_id" -> carrierThread?.instance?.id?.toCompactHex().toCell
            "thread_state" -> carrierThread?.state.toCell

            // Fallback to raw heap field access for fields not exposed as table columns.
            else -> Cell.fromInstance(instance[column])
        }

    private val String?.toCell: Cell
        get() = this?.let { StringCell(this) } ?: NullCell

    private val Enum<*>?.toCell: Cell
        get() = this?.let { StringCell(name) } ?: NullCell
}