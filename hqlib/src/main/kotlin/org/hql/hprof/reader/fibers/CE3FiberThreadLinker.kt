package org.hql.hprof.reader.fibers

import org.hql.hprof.heap.Heap
import org.hql.hprof.heap.Identifier


/**
 * Correlates running cats-effect 3 fibers with the worker thread currently executing them.
 *
 * A CE3 fiber runs on at most one worker thread at a time and, while running, its IOFiber instance
 * sits on that thread's JVM stack, so it appears directly among the thread's stack-frame roots in the HPROF.
 * A SUSPENDED fiber lives on no thread and so never appears here.
 */
class CE3FiberThreadLinker(private val heap: Heap) {

    /**
     * Maps running fiber instance id to the object id of the thread running it.
     * The first thread found to reach a fiber wins (a fiber runs on at most one thread at a time)
     */
    fun carrierThreadByFiber(fiberIds: Set<Identifier>): Map<Identifier, Identifier> {
        if (fiberIds.isEmpty()) return emptyMap()

        val result = hashMapOf<Identifier, Identifier>()
        for ((threadId, rootIds) in heap.frameRootsByThreadObjectId) {
            for (rootId in rootIds) {
                if (rootId in fiberIds) result.putIfAbsent(rootId, threadId)
            }
        }
        return result
    }
}