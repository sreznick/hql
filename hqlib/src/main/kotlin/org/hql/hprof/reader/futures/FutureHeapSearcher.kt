package org.hql.hprof.reader.futures

import org.hql.hprof.heap.Identifier
import org.hql.hprof.heap.instances.futures.FutureGraph
import org.hql.hprof.heap.instances.futures.FutureOperation
import org.hql.hprof.heap.instances.futures.FutureState
import org.hql.hprof.heap.instances.futures.OperationKind
import org.hql.hprof.heap.instances.futures.ProducerStatus
import org.hql.hprof.reader.Hprof
import org.hql.hprof.reader.InstanceInternal

/** Scan concrete completion records once, including callbacks held only by an executor. */
internal class FutureHeapSearcher(private val hprof: Hprof) {
    fun build(): FutureGraph {
        val classes = hprof.classes.keys.asSequence()
            .filter { hprof.getClassName(it).startsWith(FUTURE_CLASS) }
            .groupBy { hprof.getClassName(it) }
        val futures = classes[FUTURE_CLASS] ?: return FutureGraph(emptyMap(), emptyList())
        val mapper = FutureInstanceMapper(hprof)
        val states = futures.asSequence().flatMap { hprof.getInstancesOfClass(it) }.associate { future ->
            future.id to if (futures.size == 1) mapper.stateOf(future) else FutureState.UNKNOWN
        }
        val operations = mutableListOf<FutureOperation>()
        val problems = mutableMapOf<Identifier, ProducerStatus>()
        val decoder = CompletionDecoder(hprof, mapper, states, operations)
        for ((name, ids) in classes) {
            if (!name.startsWith("$FUTURE_CLASS\$")) continue
            val kind = when (name.substringAfter('$')) {
                "UniApply" -> OperationKind.ONE
                "BiApply" -> OperationKind.BOTH
                "OrApply" -> OperationKind.EITHER
                else -> null
            }
            for (classId in ids) {
                for (record in hprof.getInstancesOfClass(classId)) {
                    // CoCompletion has only a 'base' pointer to a record already visited here.
                    val target = mapper.readRef(record, "dep") ?: continue
                    if (states[target] != FutureState.PENDING) continue
                    if (kind == null || ids.size != 1) {
                        problems[target] = ProducerStatus.UNSUPPORTED
                        continue
                    }
                    val problem = decoder.decode(record, target, kind) ?: continue
                    if (problem == ProducerStatus.UNSUPPORTED || target !in problems) problems[target] = problem
                }
            }
        }
        return FutureGraph(states, operations, problems)
    }
}

private class CompletionDecoder(
    private val hprof: Hprof,
    private val mapper: FutureInstanceMapper,
    private val states: Map<Identifier, FutureState>,
    private val operations: MutableList<FutureOperation>
) {
    fun decode(
        record: InstanceInternal.Object,
        target: Identifier,
        kind: OperationKind
    ): ProducerStatus? {
        val fn = mapper.readRef(record, "fn") ?: return ProducerStatus.INCOMPLETE
        if (fn.isNull()) return ProducerStatus.INCOMPLETE
        val action = hprof.instances[fn] as? InstanceInternal.Object ?: return ProducerStatus.INCOMPLETE
        if (action.classId !in hprof.classes) return ProducerStatus.INCOMPLETE
        val source = mapper.readRef(record, "src") ?: return ProducerStatus.INCOMPLETE
        val second = if (kind == OperationKind.ONE) null else {
            mapper.readRef(record, "snd") ?: return ProducerStatus.INCOMPLETE
        }
        for (input in listOfNotNull(source, second)) {
            if (input in states) continue
            val obj = hprof.instances[input] as? InstanceInternal.Object ?: return ProducerStatus.INCOMPLETE
            val visited = mutableSetOf<Identifier>()
            var current = obj.classId
            while (visited.add(current)) {
                val cls = hprof.classes[current] ?: break
                if (hprof.getClassName(current) == FUTURE_CLASS) return ProducerStatus.UNSUPPORTED
                current = cls.superclassId
            }
            return ProducerStatus.INCOMPLETE
        }
        operations.add(FutureOperation(record.id, target, kind, source, second))
        return null
    }
}
