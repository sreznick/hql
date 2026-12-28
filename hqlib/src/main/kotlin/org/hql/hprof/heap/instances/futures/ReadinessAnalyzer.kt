package org.hql.hprof.heap.instances.futures

import com.google.common.cache.Cache
import com.google.common.cache.CacheBuilder
import org.hql.hprof.heap.Identifier

internal data class AnalysisResult(val status: String, val condition: String? = null)

/** Conditions describe the remaining inputs, assuming successful actions and no external completion. */
internal class ReadinessAnalyzer(private val graph: FutureGraph) {
    private val cache: Cache<Identifier, AnalysisResult> = CacheBuilder.newBuilder().maximumSize(64).build()

    fun analyze(target: Identifier): AnalysisResult = cache.get(target) { compute(target) }

    private class Visit(val id: Identifier, val finish: Boolean = false)

    private fun compute(target: Identifier): AnalysisResult {
        val path = mutableSetOf<Identifier>()
        val resolved = mutableMapOf<Identifier, Term>()
        val branches = mutableMapOf<BranchKey, Branch>()
        val pending = ArrayDeque<Visit>()
        pending.addLast(Visit(target))
        while (pending.isNotEmpty()) {
            val visit = pending.removeLast()
            val id = visit.id
            if (id in resolved) continue
            if (visit.finish) {
                val op = checkNotNull(graph.producer(id))
                val first = resolved[op.source]
                val second = op.second?.let { resolved[it] }
                // A successfully completed input is omitted from the traversal.
                resolved[id] = when {
                    first == null -> checkNotNull(second)
                    second == null || first === second -> first
                    else -> branches.getOrPut(BranchKey(op.kind, first, second)) {
                        Branch(op.kind, first, second)
                    }
                }
                path.remove(id)
                continue
            }

            if (!path.add(id)) return AnalysisResult("CYCLE")
            if (resolved.size + path.size > MAX_NODES) return AnalysisResult("LIMIT_EXCEEDED")
            val status = graph.producerStatus(id)
            if (status == ProducerStatus.BOUNDARY && id != target) {
                resolved[id] = Atom(id)
                path.remove(id)
                continue
            }
            if (status != ProducerStatus.OBSERVED) return AnalysisResult(status.name)

            val op = checkNotNull(graph.producer(id))
            val inputs = listOfNotNull(op.source, op.second)
            val waiting = mutableListOf<Identifier>()
            for (input in inputs) {
                when (graph.states[input]) {
                    FutureState.PENDING -> waiting.add(input)
                    FutureState.SUCCESS -> Unit
                    FutureState.FAILED, FutureState.CANCELLED -> return AnalysisResult("EXCEPTIONAL_INPUT")
                    FutureState.UNKNOWN, null -> return AnalysisResult("UNKNOWN")
                }
            }

            if (waiting.isEmpty() || (op.kind == OperationKind.EITHER && waiting.size < inputs.size)) {
                if (id == target) return AnalysisResult("INPUTS_READY", "TRUE")
                // Even with all data available the callback itself may still be queued.
                resolved[id] = Atom(id)
                path.remove(id)
                continue
            }
            pending.addLast(Visit(id, finish = true))
            for (input in waiting.asReversed()) pending.addLast(Visit(input))
        }
        val text = render(resolved.getValue(target)) ?: return AnalysisResult("LIMIT_EXCEEDED")
        return AnalysisResult("WAITING", text)
    }

    // Ordinary classes keep shared subtrees referential. Recursive equals/hashCode would
    // both overflow on deep chains and repeatedly expand a shared dependency.
    private sealed interface Term
    private class Atom(val id: Identifier) : Term
    private class Branch(val kind: OperationKind, val first: Term, val second: Term) : Term
    private data class BranchKey(val kind: OperationKind, val first: Term, val second: Term)
    private class Literal(val text: String) : Term

    private fun render(root: Term): String? {
        val stack = ArrayDeque<Term>()
        val text = StringBuilder()
        stack.addLast(root)
        var visits = 0
        while (stack.isNotEmpty()) {
            if (++visits > MAX_NODES) return null
            when (val term = stack.removeLast()) {
                is Atom -> text.append(term.id.toCompactHex())
                is Literal -> text.append(term.text)
                is Branch -> {
                    fun push(child: Term) {
                        val wrap = child is Branch && child.kind != term.kind
                        if (wrap) stack.addLast(Literal(")"))
                        stack.addLast(child)
                        if (wrap) stack.addLast(Literal("("))
                    }
                    push(term.second)
                    stack.addLast(Literal(if (term.kind == OperationKind.BOTH) " AND " else " OR "))
                    push(term.first)
                }
            }
            if (text.length > MAX_CHARS) return null
        }
        return text.toString()
    }

    private companion object {
        const val MAX_NODES = 50_000
        const val MAX_CHARS = 8_192
    }
}
