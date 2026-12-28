package org.hql.hprof.reader.futures

import org.hql.hprof.heap.Identifier
import org.hql.hprof.heap.instances.futures.FutureState
import org.hql.hprof.reader.BasicType
import org.hql.hprof.reader.BasicValue
import org.hql.hprof.reader.Hprof
import org.hql.hprof.reader.InstanceInternal

internal const val FUTURE_CLASS = "java.util.concurrent.CompletableFuture"

/** Read references without materializing result payloads, which can include cyclic arrays. */
internal class FutureInstanceMapper(private val hprof: Hprof) {
    private val fields = mutableMapOf<Identifier, Map<String, Identifier>>()

    // A missing/wrongly typed field returns Kotlin null. A Java null is a zero Identifier.
    fun readRef(instance: InstanceInternal.Object, name: String): Identifier? {
        val schema = fields.getOrPut(instance.classId) {
            hprof.getInstanceFieldTypes(instance.classId)
                .groupBy { (id, _) -> hprof.strings[id] }
                .mapNotNull { (fieldName, declarations) ->
                    val field = declarations.singleOrNull()
                    if (fieldName != null && field?.second == BasicType.OBJECT) fieldName to field.first
                    else null
                }.toMap()
        }
        val field = schema[name] ?: return null
        return (instance.fieldValues[field] as? BasicValue.Object)?.id
    }

    fun stateOf(future: InstanceInternal.Object): FutureState {
        val result = readRef(future, "result") ?: return FutureState.UNKNOWN
        if (result.isNull()) return FutureState.PENDING
        if (result in hprof.classes) return FutureState.SUCCESS // Class mirror

        val value = hprof.instances[result] ?: return FutureState.UNKNOWN
        if (value !is InstanceInternal.Object) return FutureState.SUCCESS
        if (value.classId !in hprof.classes) return FutureState.UNKNOWN
        if (hprof.getClassName(value.classId) != "$FUTURE_CLASS\$AltResult") return FutureState.SUCCESS

        val ex = readRef(value, "ex") ?: return FutureState.UNKNOWN
        if (ex.isNull()) return FutureState.SUCCESS // CompletableFuture.NIL encodes a successful null
        val error = hprof.instances[ex] as? InstanceInternal.Object ?: return FutureState.UNKNOWN
        return exceptionState(error.classId)
    }

    // Only the stored exception matters. A CompletionException wrapping cancellation is FAILED.
    private fun exceptionState(classId: Identifier): FutureState {
        var current = classId
        val visited = mutableSetOf<Identifier>()
        while (visited.add(current)) {
            val cls = hprof.classes[current] ?: break
            when (hprof.getClassName(current)) {
                "java.util.concurrent.CancellationException" -> return FutureState.CANCELLED
                "java.lang.Throwable" -> return FutureState.FAILED
            }
            current = cls.superclassId
        }
        return FutureState.UNKNOWN
    }
}
