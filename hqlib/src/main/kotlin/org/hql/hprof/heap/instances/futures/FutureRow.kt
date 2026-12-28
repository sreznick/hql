package org.hql.hprof.heap.instances.futures

import org.hql.ColumnNotFoundException
import org.hql.hprof.heap.Identifier
import org.hql.query.Cell
import org.hql.query.NullCell
import org.hql.query.Row
import org.hql.query.StringCell

internal class FutureRow(
    private val id: Identifier,
    private val graph: FutureGraph,
    private val analyzer: ReadinessAnalyzer
) : Row {
    override fun get(column: String): Cell = when (column) {
        "id" -> StringCell(id.toCompactHex())
        "state" -> StringCell(graph.states.getValue(id).name)
        "producer_status" -> StringCell(graph.producerStatus(id).name)
        "readiness_condition" -> analyzer.analyze(id).condition?.let(::StringCell) ?: NullCell
        "analysis_status" -> StringCell(analyzer.analyze(id).status)
        else -> throw ColumnNotFoundException(column, DEFAULT_COLUMNS + listOf("readiness_condition", "analysis_status"))
    }

    companion object {
        val DEFAULT_COLUMNS = listOf("id", "state", "producer_status")
    }
}
