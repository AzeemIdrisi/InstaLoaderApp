package com.alphacorp.instaloader.core.python.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RequirementsTest {

    @Test
    fun `bundled dependencies and extras are not missing`() {
        assertEquals(
            emptyList<String>(),
            Requirements.missing(
                listOf(
                    "requests>=2.25",
                    "requests[socks]; extra == \"extra\"",
                    "Charset_Normalizer (>=3)",
                    "browser_cookie3>=0.19.1; extra == \"browser-cookie3\"",
                    "brotli; (implementation_name == 'cpython' and sys_platform != 'ios') and extra == 'default'",
                    "toml; python_version < \"3.11\" and extra == \"extra\"",
                ),
            ),
        )
    }

    @Test
    fun `hard dependencies that are not bundled are missing`() {
        assertEquals(
            listOf("lxml", "tomli", "yt-dlp-ejs"),
            Requirements.missing(listOf("lxml>=5", "tomli; python_version >= \"3.9\"", "yt_dlp.ejs==0.9.0", "requests")),
        )
    }

    @Test
    fun `a bundled package in the wrong version is missing`() {
        assertEquals(
            listOf("requests", "idna"),
            Requirements.missing(listOf("requests>=3", "idna (<3)", "urllib3>=1.26,<3", "certifi")),
        )
    }

    @Test
    fun `markers for other environments are ignored`() {
        assertEquals(
            emptyList<String>(),
            Requirements.missing(
                listOf("pywin32; sys_platform == \"win32\"", "tomli; python_version < '3.11'", "x; os_name in 'nt'"),
            ),
        )
    }

    @Test
    fun `marker logic`() {
        val python = MarkerEnvironment.Bundled
        assertTrue(Requirements.applies("python_version >= '3.9' and (os_name == 'nt' or os_name == 'posix')", python))
        assertTrue(Requirements.applies("os_name == 'posix' or os_name == 'nt' and python_version < '3'", python))
        assertFalse(Requirements.applies("sys_platform not in 'linux android'", python))
        // Compared as versions, not as text.
        assertFalse(Requirements.applies("python_version < '3.9'", python))
        // An unreadable marker counts as applying, unless it is about an extra.
        assertTrue(Requirements.applies("moon_phase == 'full'", python))
        assertFalse(Requirements.applies("moon_phase == 'full' and extra == 'x'", python))
    }
}
