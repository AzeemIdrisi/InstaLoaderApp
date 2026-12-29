package com.alphacorp.instaloader.navigation

import com.alphacorp.instaloader.core.model.TargetType
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavStateTest {

    @Test
    fun `tabs keep their place`() {
        val deep = NavState().select(AppTab.SETTINGS).push(Destination.About)
        val back = deep.select(AppTab.HOME).select(AppTab.SETTINGS)
        assertEquals(listOf(Destination.Settings, Destination.About), back.stack(AppTab.SETTINGS))
        assertEquals(listOf(Destination.Settings), back.select(AppTab.SETTINGS).stack(AppTab.SETTINGS))
    }

    @Test
    fun `back leads to the tab root, then Home, then out`() {
        val start = NavState().open(AppTab.DOWNLOADS, Destination.Job(7))
        val root = start.back()!!
        assertEquals(listOf(Destination.Downloads), root.stack(AppTab.DOWNLOADS))
        val home = root.back()!!
        assertEquals(AppTab.HOME, home.tab)
        assertNull(home.back())
    }

    @Test
    fun `a double tap opens a screen once`() {
        val state = NavState().push(Destination.Login).push(Destination.Login)
        assertEquals(listOf(Destination.Home, Destination.Login), state.stack(AppTab.HOME))
    }

    @Test
    fun `a notification replaces what the tab was showing`() {
        val state = NavState().open(AppTab.DOWNLOADS, Destination.Job(1)).open(AppTab.DOWNLOADS, Destination.Job(2))
        assertEquals(listOf(Destination.Downloads, Destination.Job(2)), state.stack(AppTab.DOWNLOADS))
    }

    @Test
    fun `state survives being saved`() {
        val state = NavState().push(Destination.Engine(TargetType.STORY)).open(AppTab.DOWNLOADS, Destination.Job(3))
        val text = Json.encodeToString(NavState.serializer(), state)
        assertEquals(state, Json.decodeFromString(NavState.serializer(), text))
    }
}
