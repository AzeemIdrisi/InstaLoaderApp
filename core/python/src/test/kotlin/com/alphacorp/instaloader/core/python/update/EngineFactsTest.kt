package com.alphacorp.instaloader.core.python.update

import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.EngineVersion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineFactsTest {

    private fun state(
        best: String? = null,
        newest: String? = best,
        running: EngineVersion? = EngineVersion("1.0", builtIn = true),
        active: String? = null,
        bad: String? = null,
        updated: Boolean = false,
    ) = EngineFacts(EngineId.YT_DLP, CheckRecord(best, newest, "0.9"), running, active, bad, updated).state()

    @Test
    fun `offers only newer versions`() {
        assertEquals("1.1", state(best = "1.1").available)
        assertNull(state(best = "1.0.0").available)
        assertNull(state().available)
    }

    @Test
    fun `an installed update waits for a restart`() {
        val state = state(best = "1.1", active = "1.1", updated = true)
        assertTrue(state.restartPending)
        assertNull(state.available)
        assertEquals("1.0", state.installed?.version)
        assertTrue(state(running = null, active = "1.1", updated = true).restartPending)
    }

    @Test
    fun `running the active version needs no restart`() {
        assertFalse(state(running = EngineVersion("2026.01.05", false), active = "2026.1.5").restartPending)
    }

    @Test
    fun `a reset waits for a restart`() {
        assertTrue(state(running = EngineVersion("1.1", builtIn = false)).restartPending)
    }

    @Test
    fun `after a reset the same version can be installed again`() {
        val facts = EngineFacts(
            EngineId.YT_DLP, CheckRecord("1.1", "1.1", "1.1", false),
            running = EngineVersion("1.1", builtIn = false), active = null, bad = null, updatedInProcess = false,
        )
        assertNull(facts.effective)
        assertEquals("1.1", facts.state().available)
    }

    @Test
    fun `a version that failed is not offered again`() {
        assertNull(state(best = "1.1", bad = "1.1").available)
        assertEquals("1.2", state(best = "1.2", bad = "1.1").available)
    }

    @Test
    fun `newest release needs a newer app`() {
        val state = state(best = "1.1", newest = "2.0")
        assertTrue(state.needsNewerApp)
        assertEquals("1.1", state.available)
        assertTrue(state(best = null, newest = "2.0").needsNewerApp)
        assertFalse(state(best = "2.0").needsNewerApp)
        assertFalse(state(best = null, newest = "1.0").needsNewerApp)
    }

    @Test
    fun `stored version is shown until Python has answered`() {
        val state = state(running = null)
        assertEquals("0.9", state.installed?.version)
        assertFalse(state.restartPending)
    }
}
