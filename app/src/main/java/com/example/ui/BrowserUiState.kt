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
    val editingTab: TabProfileEntity? = null,
    val renamingTab: TabProfileEntity? = null,
    val closingTabConfirmation: TabProfileEntity? = null,
    val newTabSetupSuggestedSlot: Int? = null,
    val findInPage: FindInPageState = FindInPageState(),
    val statusMessage: String? = null,
    val isInitialized: Boolean = false
) {
    val activeTab: TabProfileEntity?
        get() = activeTabId?.let { id -> openTabs.firstOrNull { it.id == id } }

    val canReturnToActiveTab: Boolean
        get() = activeTabId != null && activeTabId in launchedTabIds && openTabs.any { it.id == activeTabId }

    val canCreateNewTab: Boolean
        get() = openTabs.size < TabProfileRepository.MAX_OPEN_TABS
}
