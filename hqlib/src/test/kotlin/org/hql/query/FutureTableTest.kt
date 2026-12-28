package org.hql.query

import org.hql.ColumnNotFoundException
import org.hql.hprof.heap.Heap
import org.hql.hprof.heap.Identifier
import org.hql.hprof.reader.BasicType
import org.hql.hprof.reader.BasicValue
import org.hql.hprof.reader.Hprof
import org.hql.hprof.reader.InstanceInternal
import org.hql.query.tables.Table
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private const val CF = "java.util.concurrent.CompletableFuture"
private const val FUTURES = "id | state | producer_status"
private const val DEPENDENCIES = "operation_id | target_id | operation | source_id | second_id"

class FutureTableTest {
    @Test
    fun emptyDumpRetainsBothSchemas() {
        val db = Database(Heap(Hprof()))
        db.query("SELECT * FROM futures").assertRows(FUTURES)
        db.query("SELECT * FROM future_dependencies").assertRows(DEPENDENCIES)
    }

    @ParameterizedTest
    @ValueSource(ints = [4, 8])
    fun resultsAreDecodedWithoutExpandingPayloads(width: Int) {
        val db = database(width) {
            val alt = type("$CF\$AltResult", "ex")
            val throwable = type("java.lang.Throwable", "cause")
            val cancelled = type("java.util.concurrent.CancellationException", parent = throwable)
            val wrapped = type("java.util.concurrent.CompletionException", parent = throwable)
            instance(1, type("example.Value"))
            hprof.addInstance(id(2), InstanceInternal.ObjectArray(listOf(id(2))))
            instance(3, cancelled, "cause" to 0L)
            instance(4, type("example.SubCancellation", parent = cancelled), "cause" to 0L)
            instance(5, wrapped, "cause" to 3L)
            instance(6, alt, "ex" to 0L)
            instance(7, alt, "ex" to 3L)
            instance(8, alt, "ex" to 4L)
            instance(9, alt, "ex" to 5L)
            future(0xa0)
            future(0xa1, 1)
            future(0xa2, 2)
            future(0xa3, futureClass)
            future(0xa4, 6)
            future(0xa5, 7)
            future(0xa6, 8)
            future(0xa7, 9)
            operation(0x10, uniApply, dep = 0xa5, src = 0xa0)
        }

        db.query("SELECT * FROM futures ORDER BY id").assertRows(
            FUTURES,
            "a0 | PENDING | BOUNDARY",
            "a1 | SUCCESS | FINISHED",
            "a2 | SUCCESS | FINISHED",
            "a3 | SUCCESS | FINISHED",
            "a4 | SUCCESS | FINISHED",
            "a5 | CANCELLED | FINISHED",
            "a6 | CANCELLED | FINISHED",
            "a7 | FAILED | FINISHED"
        )
        db.query("SELECT * FROM future_dependencies").assertRows(DEPENDENCIES)
    }

    @Test
    fun missingFieldsDanglingReferencesAndInvalidExceptionsAreUnknown() {
        val db = database {
            val alt = type("$CF\$AltResult", "ex")
            instance(1, alt)
            instance(2, alt, "ex" to 99L)
            instance(3, alt, "ex" to 4L)
            instance(4, type("example.NotThrowable"))
            instance(0xa0, futureClass)
            future(0xa1, 99)
            future(0xa2, 1)
            future(0xa3, 2)
            future(0xa4, 3)
        }
        db.query("SELECT state, producer_status, analysis_status, count() AS n FROM futures " +
            "GROUP BY state, producer_status, analysis_status").assertRows(
            "state | producer_status | analysis_status | n", "UNKNOWN | UNKNOWN | UNKNOWN | 5"
        )
    }

    @Test
    fun incompatibleFieldDeclarationsDoNotCountAsReferences() {
        val db = database {
            val malformed = type(CF, "result", fieldType = BasicType.INT)
            instance(1, malformed, "result" to 0L)
        }
        db.query("SELECT * FROM futures").assertRows(FUTURES, "1 | UNKNOWN | UNKNOWN")

        val brokenInput = database {
            val base = type("example.Base", "src", fieldType = BasicType.INT)
            val apply = type("$CF\$UniApply", "dep", "fn", parent = base)
            future(1)
            future(2)
            operation(3, apply, dep = 2, src = 1)
        }
        brokenInput.query("SELECT producer_status FROM futures WHERE id = '2'")
            .assertRows("producer_status", "INCOMPLETE")
    }

    @Test
    fun duplicateClassNamesDoNotHideInstancesOrSelectASchema() {
        val db = database {
            future(1)
            instance(2, type(CF, "result"), "result" to 0L)
        }
        db.query("SELECT * FROM futures ORDER BY id")
            .assertRows(FUTURES, "1 | UNKNOWN | UNKNOWN", "2 | UNKNOWN | UNKNOWN")
    }

    @ParameterizedTest
    @ValueSource(ints = [4, 8])
    fun inheritedInputsKeepTheirPositionsAndCoCompletionDoesNotDuplicateOperations(width: Int) {
        val db = database(width) {
            for (id in 0xaL..0xfL) future(id)
            operation(0x10, orApply, dep = 0xc, src = 0xb, snd = 0xa)
            operation(0x11, biApply, dep = 0xd, src = 0xc, snd = 0xf)
            operation(0x12, biApply, dep = 0xe, src = 0xa, snd = 0xa)
            instance(0x13, type("$CF\$CoCompletion", "base"), "base" to 0x11L)
            operation(0x14, uniApply, dep = 0, src = 0, fn = 0)
        }
        db.query("SELECT * FROM future_dependencies ORDER BY operation_id").assertRows(
            DEPENDENCIES,
            "10 | c | EITHER | b | a",
            "11 | d | BOTH | c | f",
            "12 | e | BOTH | a | a"
        )
        db.query("SELECT id, readiness_condition FROM futures WHERE producer_status = 'OBSERVED' ORDER BY id")
            .assertRows("id | readiness_condition", "c | b OR a", "d | (b OR a) AND f", "e | a")
    }

    @Test
    fun brokenAndUnsupportedOperationsDoNotInventDependencies() {
        val db = database {
            for (id in 1L..9L) future(id)
            future(0xb)
            instance(0xc, 99)
            operation(0x20, uniApply, dep = 0xb, src = 1, fn = 0xc)
            instance(0xa, type("example.SubFuture", parent = futureClass), "result" to 0L)
            operation(0x11, uniApply, dep = 2, src = 0)
            operation(0x12, uniApply, dep = 3, src = 99)
            operation(0x13, uniApply, dep = 4, src = 1, fn = 0)
            operation(0x14, uniApply, dep = 5, src = 1, fn = 99)
            operation(0x15, biApply, dep = 6, src = 1)
            operation(0x16, uniApply, dep = 7, src = 0xa)
            val compose = type("$CF\$UniCompose", "fn", parent = uniCompletion)
            operation(0x17, compose, dep = 8, src = 1)
            instance(0x18, type("$CF\$Unrecognized", "dep"), "dep" to 9L)
        }
        db.query("SELECT * FROM future_dependencies").assertRows(DEPENDENCIES)
        db.query("SELECT id, producer_status, analysis_status, isnull(readiness_condition) AS absent " +
            "FROM futures ORDER BY id").assertRows(
            "id | producer_status | analysis_status | absent",
            "1 | BOUNDARY | BOUNDARY | true",
            "2 | INCOMPLETE | INCOMPLETE | true",
            "3 | INCOMPLETE | INCOMPLETE | true",
            "4 | INCOMPLETE | INCOMPLETE | true",
            "5 | INCOMPLETE | INCOMPLETE | true",
            "6 | INCOMPLETE | INCOMPLETE | true",
            "7 | UNSUPPORTED | UNSUPPORTED | true",
            "8 | UNSUPPORTED | UNSUPPORTED | true",
            "9 | UNSUPPORTED | UNSUPPORTED | true",
            "b | INCOMPLETE | INCOMPLETE | true"
        )
    }

    @Test
    fun conflictingRecordsRemainVisibleWithoutChoosingAProducer() {
        val db = database {
            for (id in 1L..4L) future(id)
            operation(0x10, uniApply, dep = 3, src = 1)
            operation(0x11, uniApply, dep = 3, src = 2)
            operation(0x12, uniApply, dep = 4, src = 1)
            operation(0x13, uniApply, dep = 4, src = 0)
        }
        db.query("SELECT * FROM future_dependencies ORDER BY operation_id").assertRows(
            DEPENDENCIES, "10 | 3 | ONE | 1 | -", "11 | 3 | ONE | 2 | -", "12 | 4 | ONE | 1 | -"
        )
        db.query("SELECT id, producer_status, readiness_condition FROM futures WHERE id > '2' ORDER BY id")
            .assertRows("id | producer_status | readiness_condition", "3 | AMBIGUOUS | -", "4 | AMBIGUOUS | -")
    }

    @Test
    fun queriesHandleNullCellsAliasesJoinsAndGrouping() {
        val db = database {
            future(0xa1)
            future(0xb2)
            future(0xc3)
            future(0xd4)
            future(0xe5, futureClass)
            operation(0x10, uniApply, dep = 0xc3, src = 0xa1)
            operation(0x11, biApply, dep = 0xd4, src = 0xc3, snd = 0xb2)
        }
        db.query("SELECT state, count() AS n FROM futures GROUP BY state ORDER BY state")
            .assertRows("state | n", "PENDING | 4", "SUCCESS | 1")
        db.query("SELECT target_id FROM future_dependencies WHERE coalesce(second_id, '') = 'b2'")
            .assertRows("target_id", "d4")
        db.query("SELECT target_id FROM future_dependencies WHERE isnull(second_id)")
            .assertRows("target_id", "c3")
        db.query("SELECT d.target_id, f.state FROM future_dependencies AS d JOIN futures AS f " +
            "ON d.target_id = f.id ORDER BY d.target_id").assertRows(
            "d.target_id | f.state", "c3 | PENDING", "d4 | PENDING"
        )
        db.query("SELECT readiness_condition AS inputs FROM futures " +
            "ORDER BY coalesce(readiness_condition, '') DESC, id LIMIT 3")
            .assertRows("inputs", "a1 AND b2", "a1", "-")
        assertFailsWith<ColumnNotFoundException> { db.query("SELECT result FROM futures").print(StringBuilder()) }
    }

    @Test
    fun delayedProjectionUsesOnlyItsOwnDumpAndFullWidthIds() {
        fun graph(source: Long) = database {
            future(0xa)
            future(0x10000000a)
            future(0xb)
            operation(0x10, uniApply, dep = 0xb, src = source)
        }
        val sql = "SELECT readiness_condition FROM futures WHERE id = 'b'"
        val first = graph(0xa)
        first.query("SELECT result FROM $CF LIMIT 1").assertRows("result", "-")
        val delayed = first.query(sql)
        graph(0x10000000a).query(sql).assertRows("readiness_condition", "10000000a")
        delayed.assertRows("readiness_condition", "a")
        first.query(sql).assertRows("readiness_condition", "a")
    }
}

private fun Table.assertRows(vararg expected: String) {
    val buffer = StringBuilder()
    print(buffer)
    val rows = buffer.toString().trimEnd().lines().map { line ->
        line.split('|').joinToString(" | ") { it.trim() }
    }
    assertEquals(expected.toList(), rows)
}

private fun database(width: Int = 8, init: Dump.() -> Unit) = Database(Heap(Dump(width).apply(init).hprof))

private class Dump(private val width: Int) {
    val hprof = Hprof()
    private var nextId = 0x1000L
    private val strings = mutableMapOf<String, Identifier>()

    fun id(value: Long) = Identifier(ByteArray(width) { i -> (value ushr (8 * (width - i - 1))).toByte() })

    private fun string(name: String) = strings.getOrPut(name) {
        id(nextId++).also { hprof.addString(it, name) }
    }

    fun type(name: String, vararg fields: String, parent: Long = 0, fieldType: BasicType = BasicType.OBJECT): Long {
        val classId = nextId++
        hprof.addClassName(id(classId), string(name))
        hprof.addClass(id(classId), id(parent), 0, emptyMap(), fields.map { string(it) to fieldType })
        return classId
    }

    fun instance(objectId: Long, classId: Long, vararg refs: Pair<String, Long>) {
        val fields = refs.associate { (name, value) -> string(name) to BasicValue.Object(id(value)) }
        hprof.addInstance(id(objectId), InstanceInternal.Object(id(objectId), id(classId), fields))
    }

    val futureClass by lazy { type(CF, "result") }
    val uniCompletion = type("$CF\$UniCompletion", "dep", "src")
    private val biCompletion = type("$CF\$BiCompletion", "snd", parent = uniCompletion)
    val uniApply by lazy { type("$CF\$UniApply", "fn", parent = uniCompletion) }
    val biApply = type("$CF\$BiApply", "fn", parent = biCompletion)
    val orApply = type("$CF\$OrApply", "fn", parent = biCompletion)

    init {
        instance(0xff, type("example.Function"))
    }

    fun future(objectId: Long, result: Long = 0) = instance(objectId, futureClass, "result" to result)

    fun operation(objectId: Long, type: Long, dep: Long, src: Long, snd: Long? = null, fn: Long = 0xff) {
        val fields = listOfNotNull("dep" to dep, "src" to src, "fn" to fn, snd?.let { "snd" to it })
        instance(objectId, type, *fields.toTypedArray())
    }
}
