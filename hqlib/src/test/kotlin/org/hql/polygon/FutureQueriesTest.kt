package org.hql.polygon

import org.hql.hprof.heap.Heap
import org.hql.hprof.reader.BasicValue
import org.hql.hprof.reader.Hprof
import org.hql.hprof.reader.HprofReader
import org.hql.hprof.reader.InstanceInternal
import org.hql.polygon.dumper.JmxHeapDumper
import org.hql.polygon.fixtures.FutureFixture
import org.hql.polygon.scenario.FutureScenario
import org.hql.query.Database
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.inputStream
import kotlin.io.path.readText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FutureQueriesTest {
    private lateinit var path: Path
    private lateinit var hprof: Hprof
    private lateinit var fixture: InstanceInternal.Object
    private lateinit var database: Database

    @BeforeAll
    fun capture(@TempDir root: Path) {
        val scenario = FutureScenario()
        val dir = Files.createTempDirectory(root, "jdk${Runtime.version().feature()}-v1-0-${scenario.scenarioName}-1-")
        assertTrue(Files.notExists(dir.resolve("${scenario.scenarioName}.hprof")))
        path = PolygonRunner(JmxHeapDumper(true), dir).runAndDump(scenario).getOrThrow()
        hprof = path.inputStream().use { HprofReader(it).getHprof() }
        fixture = instances(FutureFixture::class.java.name).single()
        database = Database(Heap(hprof))
    }

    private fun instances(name: String) =
        hprof.getInstancesOfClass(hprof.classes.keys.single { hprof.getClassName(it) == name })

    private fun InstanceInternal.Object.ref(name: String) =
        (fieldValues.entries.single { hprof.getString(it.key) == name }.value as BasicValue.Object).id

    private fun id(name: String) = fixture.ref(name).toCompactHex()

    private inner class PriceIds(phase: String) {
        private val price = hprof.getInstanceById(fixture.ref(phase)) as InstanceInternal.Object
        val a = price.ref("a").toCompactHex()
        val b = price.ref("b").toCompactHex()
        val c = price.ref("c").toCompactHex()
        val p = price.ref("p").toCompactHex()
        val r = price.ref("r").toCompactHex()
    }

    private fun operations(type: String, target: String) =
        instances("java.util.concurrent.CompletableFuture\$$type")
            .filter { it.ref("dep").toCompactHex() == target }

    private fun table(text: String) = text.trim().lines().map { line ->
        line.split('|').joinToString(" | ") { it.trim() }
    }

    private fun query(sql: String) = table(buildString { database.query(sql).print(this) })

    private fun analysisQuery(target: String) =
        "SELECT id, state, readiness_condition, analysis_status FROM futures WHERE id = '$target'"

    private fun assertAnalysis(target: String, condition: String, status: String = "WAITING", state: String = "PENDING") {
        assertEquals(
            listOf("id | state | readiness_condition | analysis_status", "$target | $state | $condition | $status"),
            query(analysisQuery(target))
        )
    }

    @Test
    fun `each binary operation appears once with the original input order`() {
        with(PriceIds("pending")) {
            assertEquals(5, setOf(a, b, c, p, r).size)
            val either = operations("OrApply", p).single().id.toCompactHex()
            val both = operations("BiApply", r).single().id.toCompactHex()
            val expected = listOf("$either | $p | EITHER | $a | $b", "$both | $r | BOTH | $p | $c")
            assertEquals(
                listOf("operation_id | target_id | operation | source_id | second_id") + expected.sorted(),
                query("SELECT * FROM future_dependencies WHERE target_id = '$p' OR target_id = '$r' ORDER BY operation_id")
            )
        }
    }

    @Test
    fun `only inputs still needed at each phase remain in the formula`() {
        with(PriceIds("pending")) {
            assertAnalysis(r, "($a OR $b) AND $c")
            assertAnalysis(p, "$a OR $b")
            assertAnalysis(a, "-", "BOUNDARY")
        }
        with(PriceIds("priceReady")) { assertAnalysis(r, c) }
        with(PriceIds("rateReady")) { assertAnalysis(r, "$a OR $b") }
        assertAnalysis(PriceIds("finished").r, "-", "FINISHED", "SUCCESS")
    }

    @Test
    fun `completed futures are classified without expanding their results`() {
        val states = mapOf(
            "done" to "SUCCESS",
            "successfulNull" to "SUCCESS",
            "cyclic" to "SUCCESS",
            "failed" to "FAILED",
            "cancelled" to "CANCELLED",
            "afterCancellation" to "FAILED",
            "cancelledTarget" to "CANCELLED"
        )
        for ((name, state) in states) {
            val target = id(name)
            assertEquals(
                listOf("id | state | producer_status", "$target | $state | FINISHED"),
                query("SELECT * FROM futures WHERE id = '$target'"),
                name
            )
        }
        assertAnalysis(id("afterFailure"), "-", "EXCEPTIONAL_INPUT")
        assertEquals(listOf("id"), query("SELECT id FROM futures WHERE id = '${id("subclass")}'"))
        assertEquals(
            listOf("target_id"),
            query("SELECT target_id FROM future_dependencies WHERE target_id = '${id("cancelledTarget")}'")
        )
    }

    @Test
    fun `both inputs have positions even when one is ready or repeated`() {
        val waiting = id("waiting")
        for ((name, first) in mapOf("firstReady" to id("done"), "repeated" to waiting)) {
            val target = id(name)
            assertEquals(
                listOf("operation | source_id | second_id", "BOTH | $first | $waiting"),
                query("SELECT operation, source_id, second_id FROM future_dependencies WHERE target_id = '$target'")
            )
            assertAnalysis(target, waiting)
        }
    }

    @Test
    fun `queued callbacks have ready inputs but their dependents still wait`() {
        for (target in listOf(id("queued"), id("queuedEither"))) {
            assertEquals(
                listOf("operation | source_id | second_id", "ONE | ${id("done")} | -"),
                query("SELECT operation, source_id, second_id FROM future_dependencies WHERE target_id = '$target'")
            )
            assertAnalysis(target, "TRUE", "INPUTS_READY")
        }
        assertAnalysis(id("afterQueue"), id("queued"))
    }

    @Test
    fun `retaining only the result can lose the producer in a live dump`() {
        val target = id("resultOnly")
        val records = operations("BiApply", target)
        assertEquals(
            listOf("operation_id") + records.map { it.id.toCompactHex() }.sorted(),
            query("SELECT operation_id FROM future_dependencies WHERE target_id = '$target' ORDER BY operation_id")
        )
        if (records.isEmpty()) assertAnalysis(target, "-", "BOUNDARY")
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "HQL_FUTURE_CLI", matches = ".*")
    fun `CLI prints the pending formula for the id from this dump`() {
        val cli = System.getenv("HQL_FUTURE_CLI")
        val ids = PriceIds("pending")
        val output = path.resolveSibling("cli.txt")
        assertTrue(Files.isExecutable(Path.of(cli)), "HQL_FUTURE_CLI must point to an executable")
        val process = ProcessBuilder(cli, path.toAbsolutePath().toString(), analysisQuery(ids.r))
            .redirectErrorStream(true)
            .redirectOutput(output.toFile())
            .start()
        try {
            assertTrue(process.waitFor(90, TimeUnit.SECONDS), "CLI timed out")
            assertEquals(0, process.exitValue())
        } finally {
            if (process.isAlive) process.destroyForcibly().waitFor(5, TimeUnit.SECONDS)
        }
        val text = output.readText()
        assertFalse(text.lines().any { it.startsWith("Error:") || it.startsWith("Uncaught error") })
        val result = table(text.substringAfter("Query results:", "").substringBefore("-".repeat(40)))
        with(ids) {
            assertEquals(
                listOf("id | state | readiness_condition | analysis_status", "$r | PENDING | ($a OR $b) AND $c | WAITING"),
                result
            )
        }
        println(result.last())
    }
}
