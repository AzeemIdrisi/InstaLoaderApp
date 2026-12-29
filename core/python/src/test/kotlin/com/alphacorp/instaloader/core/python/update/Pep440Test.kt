package com.alphacorp.instaloader.core.python.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Pep440Test {

    private fun version(text: String) = Pep440Version.parse(text)!!

    @Test
    fun `versions sort as PEP 440 defines`() {
        val ordered = listOf(
            "1.0.dev1", "1.0a1", "1.0b2", "1.0rc1", "1.0", "1.0.post1", "1.0.1", "1.9", "1.10",
            "4.16.1", "2026.1.5", "2026.12.12", "2026.12.12.1", "1!0.1",
        )
        assertEquals(ordered, ordered.shuffled().sortedBy { version(it) })
    }

    @Test
    fun `equal spellings`() {
        assertEquals(version("1.0"), version("1.0.0"))
        assertEquals(version("2026.01.05"), version("2026.1.5"))
        assertEquals(version("1.0+local.1"), version("1.0"))
        assertEquals(version("1.0").hashCode(), version("1.0.0").hashCode())
        assertTrue(Pep440Version.same("2026.01.05", "2026.1.5"))
    }

    @Test
    fun `prereleases and junk`() {
        assertTrue(version("2026.12.12.232800.dev0").isPrerelease)
        assertTrue(version("4.17rc1").isPrerelease)
        assertFalse(version("4.17.post1").isPrerelease)
        assertNull(Pep440Version.parse("latest"))
        assertNull(Pep440Version.parse("../1.0"))
    }

    @Test
    fun `requires_python`() {
        val python = version("3.15.0")
        for (allowed in listOf(null, "", ">=3.10", ">=3.8,<4", ">=3.6, !=3.7.*", "~=3.9", "==3.15.*", ">3.14")) {
            assertTrue("$allowed", SpecifierSet.allows(allowed, python))
        }
        for (refused in listOf(">=3.16", "<3.15", "<=3.14", "!=3.15.*", "~=3.9.1", "==3.14.*", "three")) {
            assertFalse(refused, SpecifierSet.allows(refused, python))
        }
    }
}
