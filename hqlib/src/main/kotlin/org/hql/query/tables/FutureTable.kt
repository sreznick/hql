package org.hql.query.tables

import org.hql.hprof.heap.instances.futures.FutureGraph
import org.hql.hprof.heap.instances.futures.FutureRow
import org.hql.hprof.heap.instances.futures.ReadinessAnalyzer

internal class FutureTable(graph: FutureGraph) : Table() {
    override val name = "futures"
    override val baseColumns = FutureRow.DEFAULT_COLUMNS
    private val analyzer = ReadinessAnalyzer(graph)
    override val rows = graph.states.keys.map { FutureRow(it, graph, analyzer) }
}
