package org.hql.query.tables

import org.hql.hprof.heap.instances.futures.FutureGraph
import org.hql.query.MapRow
import org.hql.query.NullCell
import org.hql.query.StringCell

internal class FutureDependencyTable(graph: FutureGraph) : Table() {
    override val name = "future_dependencies"
    override val baseColumns = listOf("operation_id", "target_id", "operation", "source_id", "second_id")
    override val rows = graph.operations.map { op ->
        MapRow(mapOf(
            "operation_id" to StringCell(op.id.toCompactHex()),
            "target_id" to StringCell(op.target.toCompactHex()),
            "operation" to StringCell(op.kind.name),
            "source_id" to StringCell(op.source.toCompactHex()),
            "second_id" to (op.second?.let { StringCell(it.toCompactHex()) } ?: NullCell)
        ))
    }
}
