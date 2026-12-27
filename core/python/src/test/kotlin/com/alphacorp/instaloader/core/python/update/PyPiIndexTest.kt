package com.alphacorp.instaloader.core.python.update

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class PyPiIndexTest {

    private val python = MarkerEnvironment.Bundled.pythonVersion

    private fun file(
        name: String,
        requiresPython: String? = ">=3.10",
        yanked: Boolean = false,
        sha256: String = "ab".repeat(32),
    ) = """{"filename":"$name","url":"https://files.pythonhosted.org/$name","size":10,"yanked":$yanked,
        "requires_python":${requiresPython?.let { "\"$it\"" }},"digests":{"md5":"x","sha256":"$sha256"}}"""

    private fun document(latest: String, requiresDist: String, vararg releases: Pair<String, List<String>>) =
        """{"info":{"version":"$latest","requires_dist":$requiresDist,"yanked":false},"last_serial":1,
        "releases":{${releases.joinToString(",") { (version, files) -> "\"$version\":[${files.joinToString(",")}]" }}}}"""

    @Test
    fun `picks the newest usable wheel`() = runTest {
        val index = PyPiIndex.parse(
            document(
                "1.10",
                """["requests>=2"]""",
                "1.9" to listOf(file("p-1.9-py3-none-any.whl")),
                "1.10" to listOf(file("p-1.10.tar.gz"), file("p-1.10-py2.py3-none-any.whl")),
                "1.11rc1" to listOf(file("p-1.11rc1-py3-none-any.whl")),
                "1.12" to listOf(file("p-1.12-py3-none-any.whl", yanked = true)),
                "1.8" to emptyList(),
            ),
        )
        val selection = PyPiIndex.select(index) { error("not needed for the latest version") }

        assertEquals("1.10", selection.best?.versionText)
        assertEquals("p-1.10-py2.py3-none-any.whl", selection.best?.wheel?.filename)
        assertEquals("1.10", selection.newestStable)
    }

    @Test
    fun `falls back when the newest release does not fit the app`() = runTest {
        val index = PyPiIndex.parse(
            document(
                "3.0",
                """["lxml"]""",
                "1.0" to listOf(file("p-1.0-py3-none-any.whl")),
                "2.0" to listOf(file("p-2.0-py3-none-any.whl", requiresPython = ">=3.16")),
                "3.0" to listOf(file("p-3.0-py3-none-any.whl")),
            ),
        )
        val asked = mutableListOf<String>()
        val selection = PyPiIndex.select(index) { asked += it; listOf("requests") }

        assertEquals("1.0", selection.best?.versionText)
        assertEquals(listOf("1.0"), asked)
        assertEquals("3.0", selection.newestStable)
    }

    @Test
    fun `platform wheels, source archives and files without a hash are refused`() {
        fun wheel(json: String) =
            PyPiIndex.pureWheel(PyPiIndex.parse(document("1", "null", "1" to listOf(json))).releases.getValue("1"), python)

        assertNull(wheel(file("p-1-cp315-cp315-manylinux_2_17_x86_64.whl")))
        assertNull(wheel(file("p-1.tar.gz")))
        assertNull(wheel(file("p-1-py3-none-any.whl", sha256 = "")))
        assertNull(wheel(file("p-1-py3-none-any.whl", requiresPython = "<3.15")))
        assertEquals("p-1-py3-none-any.whl", wheel(file("p-1-py3-none-any.whl", requiresPython = null))?.filename)
    }

    @Test
    fun `other documents are rejected`() {
        assertThrows(SerializationException::class.java) { PyPiIndex.parse("<html>") }
        assertThrows(SerializationException::class.java) { PyPiIndex.parse("[]") }
    }
}
