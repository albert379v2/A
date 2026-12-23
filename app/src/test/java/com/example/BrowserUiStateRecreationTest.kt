package com.example

import com.example.data.TabProfileEntity
import com.example.ui.BrowserUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Regression tests for the blank tab after an Activity recreation
 * (theme/locale/font-scale change): the ViewModel survives with a
 * launched active tab, but the new GeckoEngineManager has no sessions.
 * [BrowserUiState.activeTabToEnsure] decides when the root composable
 * must re-ensure that tab, without auto-launching anything on cold
 * start or while the tab grid is up.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BrowserUiStateRecreationTest {

    private fun tab(id: String) = TabProfileEntity(
        id = id,
        slotNumber = 1,
        label = "Tab $id",
        currentUrl = "https://example.com/",
        pageTitle = "Example",
        contextId = "ctx_$id",
        profileDirName = "tab_$id"
    )

    @Test
    fun launchedActiveTabIsEnsuredWhenGridHidden() {
        val active = tab("a")
        val state = BrowserUiState(
            openTabs = listOf(active),
            activeTabId = "a",
            launchedTabIds = setOf("a"),
            showTabGrid = false
        )
        assertEquals(active, state.activeTabToEnsure)
    }

    @Test
    fun coldStartDoesNotAutoLaunch() {
        val state = BrowserUiState(
            openTabs = listOf(tab("a")),
            activeTabId = null,
            launchedTabIds = emptySet(),
            showTabGrid = true
        )
        assertNull(state.activeTabToEnsure)
    }

    @Test
    fun gridVisibleDoesNotEnsureInBackground() {
        val state = BrowserUiState(
            openTabs = listOf(tab("a")),
            activeTabId = "a",
            launchedTabIds = setOf("a"),
            showTabGrid = true
        )
        assertNull(state.activeTabToEnsure)
    }

    @Test
    fun unlaunchedActiveTabIsNotEnsured() {
        val state = BrowserUiState(
            openTabs = listOf(tab("a")),
            activeTabId = "a",
            launchedTabIds = emptySet(),
            showTabGrid = false
        )
        assertNull(state.activeTabToEnsure)
    }
}
