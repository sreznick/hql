package org.hql.hprof.heap.instances.futures

import org.hql.hprof.heap.Identifier
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertEquals

class ReadinessAnalyzerTest {
    private fun id(n: Int) = Identifier(ByteBuffer.allocate(4).putInt(n).array())

    private fun operation(target: Int, first: Int, second: Int? = null, either: Boolean = false): FutureOperation {
        val kind = when {
            second == null -> OperationKind.ONE
            either -> OperationKind.EITHER
            else -> OperationKind.BOTH
        }
        return FutureOperation(id(100_000 + target), id(target), kind, id(first), second?.let(::id))
    }

    private fun analyzer(
        size: Int,
        operations: List<FutureOperation>,
        states: Map<Int, FutureState> = emptyMap(),
        problems: Map<Int, ProducerStatus> = emptyMap()
    ): ReadinessAnalyzer {
        val nodes = (1..size).associate { id(it) to (states[it] ?: FutureState.PENDING) }
        return ReadinessAnalyzer(FutureGraph(nodes, operations, problems.mapKeys { id(it.key) }))
    }

    @Test
    fun `diamond and repeated inputs are not cycles`() {
        val analyzer = analyzer(7, listOf(
            operation(3, 1, 2, either = true),
            operation(4, 3),
            operation(5, 3),
            operation(6, 4, 5),
            operation(7, 6, 6, either = true)
        ))
        assertEquals(AnalysisResult("WAITING", "1 OR 2"), analyzer.analyze(id(7)))
    }

    @Test
    fun `parallel records with the same expression collapse before printing`() {
        val operations = mutableListOf<FutureOperation>()
        var source = 1
        repeat(30) {
            operations += operation(source + 2, source, 2)
            operations += operation(source + 3, source, 2)
            operations += operation(source + 4, source + 2, source + 3, either = true)
            source += 4
        }
        val analyzer = analyzer(source, operations)
        assertEquals(AnalysisResult("WAITING", "1" + " AND 2".repeat(30)), analyzer.analyze(id(source)))
    }

    @Test
    fun `parentheses separate alternatives from conjunctions in either position`() {
        val analyzer = analyzer(7, listOf(
            operation(4, 1, 2),
            operation(5, 2, 3),
            operation(6, 4, 5, either = true),
            operation(7, 1, 6)
        ))
        assertEquals(AnalysisResult("WAITING", "1 AND ((1 AND 2) OR (2 AND 3))"), analyzer.analyze(id(7)))
    }

    @Test
    fun `an already successful alternative skips a deeper problem but not a direct failed input`() {
        val graph = listOf(operation(3, 2), operation(4, 3, 1, either = true), operation(5, 1, 2, either = true))
        for (error in listOf(FutureState.FAILED, FutureState.CANCELLED)) {
            val analyzer = analyzer(5, graph, mapOf(1 to FutureState.SUCCESS, 2 to error))
            assertEquals(AnalysisResult("EXCEPTIONAL_INPUT"), analyzer.analyze(id(3)))
            assertEquals(AnalysisResult("INPUTS_READY", "TRUE"), analyzer.analyze(id(4)))
            assertEquals(AnalysisResult("EXCEPTIONAL_INPUT"), analyzer.analyze(id(5)))
        }
    }

    @Test
    fun `unknown inputs and missing producers are distinct`() {
        val analyzer = analyzer(
            7, listOf(operation(4, 1), operation(5, 2), operation(6, 3), operation(7, 5, 4)),
            mapOf(1 to FutureState.UNKNOWN), mapOf(2 to ProducerStatus.INCOMPLETE, 3 to ProducerStatus.UNSUPPORTED)
        )
        assertEquals(AnalysisResult("UNKNOWN"), analyzer.analyze(id(4)))
        assertEquals(AnalysisResult("INCOMPLETE"), analyzer.analyze(id(7)))
        assertEquals(AnalysisResult("UNSUPPORTED"), analyzer.analyze(id(6)))
    }

    @Test
    fun `cycle does not poison an unrelated query`() {
        val analyzer = analyzer(4, listOf(operation(2, 3), operation(3, 1, 2), operation(4, 1)))
        assertEquals(AnalysisResult("CYCLE"), analyzer.analyze(id(3)))
        assertEquals(AnalysisResult("WAITING", "1"), analyzer.analyze(id(4)))
    }

    @Test
    fun `a long chain fits the explicit stack and traversal has a hard limit`() {
        val analyzer = analyzer(50_001, (2..50_001).map { operation(it, it - 1) })
        assertEquals(AnalysisResult("WAITING", "1"), analyzer.analyze(id(10_001)))
        assertEquals(AnalysisResult("LIMIT_EXCEEDED"), analyzer.analyze(id(50_001)))
    }

    @Test
    fun `exponentially expanding text is rejected instead of truncated`() {
        val analyzer = analyzer(48, (3..48).map { operation(it, it - 1, it - 2) })
        assertEquals(AnalysisResult("LIMIT_EXCEEDED"), analyzer.analyze(id(48)))
    }
}
