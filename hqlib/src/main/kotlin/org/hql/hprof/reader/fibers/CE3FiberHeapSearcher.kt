package org.hql.hprof.reader.fibers

import org.hql.hprof.heap.Heap
import org.hql.hprof.heap.instances.fibers.CE3FiberRow

/**
 * Scans heap dump for known CE3 fiber implementations and converts heap instances into fiber models
 */
class CE3FiberHeapSearcher(
    private val heap: Heap,
    private val mapper: CE3FiberMapper = CE3FiberInstanceMapper
) {

    fun findAll(): List<CE3FiberRow> =
        CE3_FIBER_CLASS_NAMES
            .mapNotNull { heap.findClassByName(it) }
            .flatMap { cls -> cls.instances.map { mapper(it, cls.name) } }

    companion object {
        private val CE3_FIBER_CLASS_NAMES = listOf(
            "cats.effect.IOFiber",
            "cats.effect.unsafe.IOFiber",
        )
    }
}