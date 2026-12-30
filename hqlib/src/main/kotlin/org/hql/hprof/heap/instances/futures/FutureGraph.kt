package org.hql.hprof.heap.instances.futures

import org.hql.hprof.heap.Identifier

internal enum class FutureState { PENDING, SUCCESS, FAILED, CANCELLED, UNKNOWN }

internal enum class OperationKind { ONE, BOTH, EITHER }

internal enum class ProducerStatus {
    OBSERVED, FINISHED, BOUNDARY, UNKNOWN, INCOMPLETE, UNSUPPORTED, AMBIGUOUS
}

internal data class FutureOperation(
    val id: Identifier,
    val target: Identifier,
    val kind: OperationKind,
    val source: Identifier,
    val second: Identifier? = null
) {
    init {
        require((kind == OperationKind.ONE) == (second == null))
    }
}

/** Only observations from this dump. A missing producer does not imply an external source. */
internal class FutureGraph(
    val states: Map<Identifier, FutureState>,
    val operations: List<FutureOperation>,
    private val problems: Map<Identifier, ProducerStatus> = emptyMap()
) {
    private val byTarget = operations.groupBy { it.target }

    fun producer(id: Identifier): FutureOperation? = byTarget[id]?.singleOrNull()

    fun producerStatus(id: Identifier): ProducerStatus {
        return when (states[id]) {
            null, FutureState.UNKNOWN -> ProducerStatus.UNKNOWN
            FutureState.PENDING -> {
                val candidates = byTarget[id].orEmpty()
                val problem = problems[id]
                when {
                    candidates.isEmpty() -> problem ?: ProducerStatus.BOUNDARY
                    candidates.size > 1 || problem != null -> ProducerStatus.AMBIGUOUS
                    else -> ProducerStatus.OBSERVED
                }
            }
            else -> ProducerStatus.FINISHED
        }
    }
}
