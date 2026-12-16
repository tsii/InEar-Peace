package de.klangraum.sued.core

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * K01-K12 acceptance: reproduces the 78-line oracle
 * `acceptance/trace-expected.txt` byte-exactly (UTF-8, LF, no BOM, no header,
 * trailing LF) and writes the produced trace to `docs/trace.txt`.
 */
class TraceAcceptanceTest {

    private val expectedSha256 = "e46e36b353e0a98ec41ed203d27e5653acea797e6487a4d974a7b5599d0bb12e"

    @Test
    fun k01ToK12TraceMatchesOracleByteExactly() {
        val lines = ScenarioCatalog.scenarios.flatMap { (id, tokens) ->
            ScenarioRunner(id, tokens).run()
        }
        assertEquals("trace must have 78 lines", 78, lines.size)

        // UTF-8, LF line breaks, LF after the last line, no BOM, no header.
        val text = lines.joinToString(separator = "\n", postfix = "\n")
        val produced = text.toByteArray(Charsets.UTF_8)

        val root = resolveProjectRoot()
        val expectedFile = File(root, "acceptance/trace-expected.txt")
        val expected = expectedFile.readBytes()

        // Oracle integrity: the binding file must carry its documented hash.
        assertEquals("oracle file integrity", expectedSha256, sha256(expected))

        if (!produced.contentEquals(expected)) {
            fail(firstDifference(expected, produced))
        }
        assertEquals("SHA-256 of produced trace", expectedSha256, sha256(produced))

        // Only on success: write the trace artifact next to the spec.
        File(root, "docs/trace.txt").writeBytes(produced)
    }

    /** Walks up from the test working directory to the Gradle project root. */
    private fun resolveProjectRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(8) {
            val candidate = dir ?: return@repeat
            if (File(candidate, "acceptance/trace-expected.txt").isFile &&
                File(candidate, "settings.gradle.kts").isFile
            ) return candidate
            dir = candidate.parentFile
        }
        error("project root not found from ${System.getProperty("user.dir")}")
    }

    private fun firstDifference(expected: ByteArray, produced: ByteArray): String {
        val expectedLines = String(expected, Charsets.UTF_8).split('\n')
        val producedLines = String(produced, Charsets.UTF_8).split('\n')
        val n = maxOf(expectedLines.size, producedLines.size)
        for (i in 0 until n) {
            val e = expectedLines.getOrNull(i) ?: "<missing>"
            val p = producedLines.getOrNull(i) ?: "<missing>"
            if (e != p) {
                return "first difference at line ${i + 1}:\n  expected: [$e]\n  produced: [$p]"
            }
        }
        return "byte difference beyond line content (length ${expected.size} vs ${produced.size})"
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
