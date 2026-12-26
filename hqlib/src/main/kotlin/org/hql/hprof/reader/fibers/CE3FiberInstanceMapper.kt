package org.hql.hprof.reader.fibers

import org.hql.hprof.heap.Class
import org.hql.hprof.heap.instances.Instance
import org.hql.hprof.heap.instances.fibers.CE3FiberRow
import org.hql.hprof.heap.instances.fibers.enums.FiberOutcome
import org.hql.hprof.heap.instances.fibers.enums.FiberState

/**
 * Builds [CE3FiberRow] models from raw heap instances.
 */
interface CE3FiberMapper {
    operator fun invoke(instance: Instance.ObjectI, clsName: String): CE3FiberRow
}

/**
 * Default [CE3FiberMapper] that maps raw `cats.effect.IOFiber` heap instances into fiber models.
 *
 * Fiber is RUNNING if it has no outcome and has a carrier thread, the latter is not known at this stage,
 * so a fiber without an outcome defaults to SUSPENDED.
 */
object CE3FiberInstanceMapper : CE3FiberMapper {

    override operator fun invoke(instance: Instance.ObjectI, clsName: String): CE3FiberRow {
        val currentCtx = instance.safeGet("currentCtx") as? Instance.ObjectI
        val outcome = instance.safeGet("outcome") as? Instance.ObjectI
        return CE3FiberRow(
            instance = instance,
            state = if (outcome == null) FiberState.SUSPENDED else FiberState.FINISHED,
            scheduler = currentCtx?.takeIf { it.cls.name in SCHEDULER_CLASS_NAMES }?.cls?.name,
            canceled = instance.safeGet("canceled")?.asBoolean() ?: false,
            finalizing = instance.safeGet("finalizing")?.asBoolean() ?: false,
            outcome = outcome?.let { OUTCOME_CLASS_NAMES[it.cls.name] }
        )
    }

    private val SCHEDULER_CLASS_NAMES = setOf(
        "cats.effect.unsafe.WorkStealingThreadPool"
    )

    private val OUTCOME_CLASS_NAMES = mapOf(
        $$"cats.effect.kernel.Outcome$Canceled" to FiberOutcome.CANCELED,
        $$"cats.effect.kernel.Outcome$Succeeded" to FiberOutcome.SUCCEEDED,
        $$"cats.effect.kernel.Outcome$Errored" to FiberOutcome.ERRORED,
    )

    private fun Instance.ObjectI.safeGet(name: String): Instance? =
        try {
            fields[name]
        } catch (_: NoSuchElementException) {
            null
        }
}