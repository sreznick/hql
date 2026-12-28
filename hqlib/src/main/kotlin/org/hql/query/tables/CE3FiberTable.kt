package org.hql.query.tables

import org.hql.HQLQueryException
import org.hql.hprof.heap.Heap
import org.hql.hprof.heap.instances.fibers.CE3FiberRow
import org.hql.hprof.heap.instances.fibers.enums.FiberState
import org.hql.hprof.reader.fibers.CE3FiberHeapSearcher
import org.hql.hprof.reader.fibers.CE3FiberThreadLinker
import org.hql.hprof.reader.threads.ThreadHeapSearcher
import org.hql.query.BooleanCell
import org.hql.query.Row
import org.hql.query.StringCell
import org.hql.query.expressions.BuiltinFunctions

/**
 * Table implementation over cats-effect 3 fiber data
 */
class CE3FiberTable(heap: Heap) : Table() {

    override val baseColumns: List<String> = DEFAULT_COLUMNS

    // Fiber rows, each marked RUNNING and enriched with the live thread currently running it (if any).
    // The state is recovered by correlating stack-frame roots: a fiber on a carrier thread's stack
    // is RUNNING, a fiber with an outcome is FINISHED, everything else is SUSPENDED
    override val rows: List<CE3FiberRow> = buildRows(heap)

    private fun buildRows(heap: Heap): List<CE3FiberRow> {
        val base = CE3FiberHeapSearcher(heap).findAll()
        val threadsById = ThreadHeapSearcher(heap).findAll().associateBy { it.instance.id }
        val runningFiberIds = CE3FiberThreadLinker(heap).carrierThreadByFiber(base.map { it.instance.id }.toSet())
        return base.map { row ->
            val carrierId = if (row.outcome == null) runningFiberIds[row.instance.id] else null
            row.copy(
                state =
                    if (carrierId != null) FiberState.RUNNING
                    else if (row.outcome != null) FiberState.FINISHED
                    else FiberState.SUSPENDED,
                carrierThread = carrierId?.let { threadsById[it] }
            )
        }
    }

    private val rowsById: Map<String, CE3FiberRow> = rows.associateBy { it.instance.id.toCompactHex() }

    init {
        BuiltinFunctions.register("is_canceled") { row, _ ->
            BooleanCell(lookupRow(row).canceled)
        }
        BuiltinFunctions.register("is_finalizing") { row, _ ->
            BooleanCell(lookupRow(row).finalizing)
        }
        BuiltinFunctions.register("is_running") { row, _ ->
            BooleanCell(lookupRow(row).state == FiberState.RUNNING)
        }
        BuiltinFunctions.register("is_suspended") { row, _ ->
            BooleanCell(lookupRow(row).state == FiberState.SUSPENDED)
        }
        BuiltinFunctions.register("is_finished") { row, _ ->
            BooleanCell(lookupRow(row).state == FiberState.FINISHED)
        }
    }

    private fun lookupRow(row: Row): CE3FiberRow {
        val idCell = row["id"] as? StringCell ?: throw HQLQueryException("ID of fiber row $row not found")
        return rowsById[idCell.value] ?: throw HQLQueryException("row not found in ce3_fibers table")
    }

    companion object {
        private val DEFAULT_COLUMNS = listOf(
            "id", "state", "scheduler", "thread", "thread_id", "thread_state", "canceled", "finalizing", "outcome"
        )
    }
}