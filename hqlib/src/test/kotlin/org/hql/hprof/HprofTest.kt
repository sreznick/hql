package org.hql.hprof

import com.charleskorn.kaml.Yaml
import kotlinx.serialization.Serializable
import org.hql.hprof.reader.HprofReader
import java.io.File
import java.nio.file.Path
import kotlin.io.path.div
import kotlin.io.path.inputStream
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.nameWithoutExtension
import kotlin.io.path.readText
import kotlin.io.path.walk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// Keep the fixture inventory explicit so accidental deletions fail this test.
private const val EXPECTED_HPROF_COUNT = 29

private fun Path.withExtension(ext: String): Path {
    return parent / (this.nameWithoutExtension + ext)
}

@Serializable
private data class HprofExpectations(
    val stringsCount: Int
)

class HprofTest {
    private val repoRoot: Path

    init {
        val classLoader = this.javaClass.getClassLoader()
        val file = File(classLoader.getResource(".")?.file
            ?: throw IllegalStateException("unable to locate test resources"))
        val p = file.absoluteFile.toPath()

        repoRoot = generateSequence(p) {
            it.parent
        }.firstOrNull {
            (it / ".git").isDirectory() &&
                    (it / "examples" / "dumps").isDirectory()
        } ?: throw IllegalStateException("unable to find repo root")
    }

    private val allHProfFiles: List<Path> = (repoRoot / "examples" / "dumps").walk()
        .filter { it.isRegularFile() && it.name.endsWith(".hprof") }
        .sorted()
        .toList()

    @Test
    fun testCommon() {
        allHProfFiles.forEach { hprofPath ->
            val yamlPath = hprofPath.withExtension(".yaml")
            assertTrue(yamlPath.isRegularFile(), "Missing expectations for ${hprofPath.name}: $yamlPath")
            val yamlData = yamlPath.readText()

            val expectations = Yaml.default.decodeFromString<HprofExpectations>(
                HprofExpectations.serializer(),
                yamlData
            )

            hprofPath.inputStream().use {
                val reader = HprofReader(it)
                val hprof = reader.getHprof()
                assertEquals(expectations.stringsCount, hprof.strings.size, "Metadata string count for ${hprofPath.name}")
            }
        }
    }

    @Test
    fun testHProfCount() {
        assertEquals(EXPECTED_HPROF_COUNT, allHProfFiles.size, "Unexpected number of HPROF fixtures")
    }
}

