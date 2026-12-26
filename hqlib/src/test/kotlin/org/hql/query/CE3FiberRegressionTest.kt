package org.hql.query

import org.hql.hprof.heap.Heap
import org.hql.hprof.heap.instances.coroutines.enums.CoroutineState
import org.hql.hprof.heap.instances.fibers.enums.FiberState
import org.hql.hprof.reader.HprofReader
import org.hql.hprof.reader.coroutines.CoroutineHeapSearcher
import org.hql.hprof.reader.fibers.CE3FiberHeapSearcher
import org.hql.hprof.reader.fibers.CE3FiberThreadLinker
import org.hql.hprof.reader.threads.ThreadHeapSearcher
import org.hql.query.expressions.Expression
import org.hql.query.tables.CE3FiberTable
import org.hql.query.tables.CoroutineTable
import java.nio.file.Path
import kotlin.io.path.inputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Regression tests for PR #29, head 4613862fb9077fae90d9bdfd31e880d88a3d9ad0. */
class CE3FiberRegressionTest {
    private val dumpDirectory: Path = Path.of(
        System.getProperty("hql.review.dumps", "../examples/dumps/01-endless-list-grow")
    )

    @Test
    fun `loading fibers preserves coroutine is_suspended`() {
        val heap = readHeap("job_several_children")
        val row = CoroutineHeapSearcher(heap).findAll().first { it.state == CoroutineState.SUSPENDED }
        CoroutineTable(heap)
        assertSuspended(row) // Verify the starting state before introducing another table.

        CE3FiberTable(fiberHeap)

        assertSuspended(row)
    }

    @Test
    fun `loading coroutines preserves fiber is_suspended`() {
        val row = CE3FiberHeapSearcher(fiberHeap).findAll().first { it.state == FiberState.SUSPENDED }
        CE3FiberTable(fiberHeap)
        assertSuspended(row)

        CoroutineTable(readHeap("job_several_children"))

        assertSuspended(row)
    }

    @Test
    fun `carrier is the executing worker rather than the unsafeRunSync waiter`() {
        // In the committed fixture, main waits in unsafeRunSync / ArrayBlockingQueue.poll,
        // while the same fiber is also rooted by the worker executing dumpHeap.
        val fiber = CE3FiberHeapSearcher(fiberHeap).findAll()
            .single { it.instance.id.toCompactHex() == "728611870" }
        val threads = ThreadHeapSearcher(fiberHeap).findAll().associateBy { it.instance.id }
        val owners = fiberHeap.frameRootsByThreadObjectId
            .filterValues { fiber.instance.id in it }.keys
        val waiter = owners.single { threads.getValue(it).name == "main" }
        val worker = owners.single { threads.getValue(it).name?.startsWith("io-compute-") == true }
        assertEquals(2, owners.size, "The fixture must exercise ambiguous stack roots")

        val actual = CE3FiberThreadLinker(fiberHeap)
            .carrierThreadByFiber(setOf(fiber.instance.id))[fiber.instance.id]

        assertNotEquals(waiter, actual, "A waiting caller must not become the carrier")
        assertEquals(worker, actual)
    }

    @Test
    fun `null equality is false in both operand orders`() {
        assertEquals(false, compare(NullCell, "=", StringCell("CANCELED")))
        assertEquals(false, compare(StringCell("CANCELED"), "=", NullCell))
        assertEquals(true, compare(NullCell, "=", NullCell))
    }

    @Test
    fun `null inequality is true in both operand orders`() {
        assertEquals(true, compare(NullCell, "!=", StringCell("CANCELED")))
        assertEquals(true, compare(StringCell("CANCELED"), "!=", NullCell))
        assertEquals(false, compare(NullCell, "!=", NullCell))
    }

    @Test
    fun `null ordering is antisymmetric without prescribing nulls first or last`() {
        val string = StringCell("CANCELED")
        val forward = NullCell.compareTo(string).compareTo(0)
        val backward = string.compareTo(NullCell).compareTo(0)

        assertNotEquals(0, forward)
        assertEquals(-forward, backward)
    }

    private fun assertSuspended(row: Row) {
        val result = Expression.FunctionCall("is_suspended", emptyList()).eval(row)
        assertTrue(result is BooleanCell)
        assertTrue(result.v)
    }

    private fun compare(left: Cell, op: String, right: Cell): Boolean {
        val result = Expression.Comparison(Expression.Literal(left), op, Expression.Literal(right))
            .eval(object : Row {
                override fun get(column: String): Cell = error("Literal comparison must not read columns")
            })
        assertTrue(result is BooleanCell)
        return result.v
    }

    private fun readHeap(name: String): Heap =
        dumpDirectory.resolve("$name.hprof").inputStream().use { Heap(HprofReader(it).getHprof()) }

    companion object {
        // The global function registry is deliberately reinitialized by each ordering test.
        // Run this class sequentially (JUnit's default), without parallel test execution.
        private val fiberHeap: Heap by lazy {
            val directory = Path.of(
                System.getProperty("hql.review.dumps", "../examples/dumps/01-endless-list-grow")
            )
            directory.resolve("ce3_fibers.hprof").inputStream().use { Heap(HprofReader(it).getHprof()) }
        }
    }
}
