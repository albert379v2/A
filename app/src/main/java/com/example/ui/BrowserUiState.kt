package com.example.ui

import android.graphics.Bitmap
import com.example.browser.TabLiveState
import com.example.data.TabProfileEntity
import com.example.data.TabProfileRepository

data class FindInPageState(
    val isActive: Boolean = false,
    val query: String = "",
    val currentMatch: Int = 0,
    val totalMatches: Int = 0
)

data class BrowserUiState(
    val openTabs: List<TabProfileEntity> = emptyList(),
    val archivedProfiles: List<TabProfileEntity> = emptyList(),
    val activeTabId: String? = null,
    val launchedTabIds: Set<String> = emptySet(),
    val showTabGrid: Boolean = true,
    val liveStates: Map<String, TabLiveState> = emptyMap(),
    val thumbnails: Map<String, Bitmap> = emptyMap(),
    /** Pestañas activas dormidas por ahorro de memoria (sin sesión viva). */
    val suspendedTabIds: Set<String> = emptySet(),
    val editingTab: TabProfileEntity? = null,
    val renamingTab: TabProfileEntity? = null,
    val closingTabConfirmation: TabProfileEntity? = null,
    val newTabSetupSuggestedSlot: Int? = null,
    val findInPage: FindInPageState = FindInPageState(),
    val statusMessage: String? = null,
    val isInitialized: Boolean = false,
    /** Error al abrir la base de datos (p. ej. salto de esquema sin migración). Los datos no se borraron. */
    val databaseError: String? = null
) {
    val activeTab: TabProfileEntity?
        get() = activeTabId?.let { id -> openTabs.firstOrNull { it.id == id } }

    val canReturnToActiveTab: Boolean
        get() = activeTabId != null && activeTabId in launchedTabIds && openTabs.any { it.id == activeTabId }

    /**
     * Active tab whose Gecko session must exist right now: it was already
     * launched by the user and the grid is not covering it. After an
     * Activity recreation the ViewModel survives with this state but the
     * new GeckoEngineManager has no sessions, so the root composable
     * re-ensures this tab instead of showing a blank page. On cold start
     * nothing is launched and the grid is up, so this stays null and no
     * profile auto-launches.
     */
    val activeTabToEnsure: TabProfileEntity?
        get() = if (!showTabGrid) {
            activeTab?.takeIf { it.id in launchedTabIds }
        } else {
            null
        }

    val canCreateNewTab: Boolean
        get() = openTabs.size < TabProfileRepository.MAX_OPEN_TABS
}

