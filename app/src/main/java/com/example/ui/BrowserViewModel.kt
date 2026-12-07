package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.browser.TabLiveState
import com.example.data.BrowserDatabase
import com.example.data.NewTabProfileConfig
import com.example.data.ProfileStorageManager
import com.example.data.ProxyConfig
import com.example.data.TabProfileEntity
import com.example.data.TabProfileRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
    val showTabGrid: Boolean = false,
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
        get() = openTabs.firstOrNull { it.id == activeTabId } ?: openTabs.firstOrNull()

    val canCreateNewTab: Boolean
        get() = openTabs.size < TabProfileRepository.MAX_OPEN_TABS
}

class BrowserViewModel(application: Application) : AndroidViewModel(application) {

    private val database = BrowserDatabase.getInstance(application)
    private val storageManager = ProfileStorageManager(application)
    val repository = TabProfileRepository(database.tabProfileDao(), storageManager)

    private val activeTabIdFlow = MutableStateFlow<String?>(null)
    private val showTabGridFlow = MutableStateFlow(false)
    private val liveStatesFlow = MutableStateFlow<Map<String, TabLiveState>>(emptyMap())
    private val thumbnailsFlow = MutableStateFlow<Map<String, Bitmap>>(emptyMap())
    private val editingTabFlow = MutableStateFlow<TabProfileEntity?>(null)
    private val renamingTabFlow = MutableStateFlow<TabProfileEntity?>(null)
    private val closingTabFlow = MutableStateFlow<TabProfileEntity?>(null)
    private val newTabSetupSlotFlow = MutableStateFlow<Int?>(null)
    private val findInPageFlow = MutableStateFlow(FindInPageState())
    private val statusMessageFlow = MutableStateFlow<String?>(null)
    private val initializedFlow = MutableStateFlow(false)

    private data class NavigationSlices(
        val activeTabId: String?,
        val showTabGrid: Boolean,
        val liveStates: Map<String, TabLiveState>,
        val thumbnails: Map<String, Bitmap>
    )

    private data class ModalSlices(
        val editingTab: TabProfileEntity?,
        val renamingTab: TabProfileEntity?,
        val closingTab: TabProfileEntity?,
        val newTabSetupSlot: Int?,
        val findInPage: FindInPageState,
        val statusMessage: String?,
        val initialized: Boolean
    )

    private val navigationSlicesFlow = combine(
        activeTabIdFlow,
        showTabGridFlow,
        liveStatesFlow,
        thumbnailsFlow
    ) { a, g, l, t -> NavigationSlices(a, g, l, t) }

    private val modalSlicesFlow = combine(
        combine(editingTabFlow, renamingTabFlow, closingTabFlow, newTabSetupSlotFlow) { e, r, c, n ->
            Quad(e, r, c, n)
        },
        combine(findInPageFlow, statusMessageFlow, initializedFlow) { f, s, i -> Triple(f, s, i) }
    ) { dialogs, extras ->
        ModalSlices(
            editingTab = dialogs.first,
            renamingTab = dialogs.second,
            closingTab = dialogs.third,
            newTabSetupSlot = dialogs.fourth,
            findInPage = extras.first,
            statusMessage = extras.second,
            initialized = extras.third
        )
    }

    private data class Quad<A, B, C, D>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D
    )

    val uiState: StateFlow<BrowserUiState> = combine(
        repository.openTabs,
        repository.archivedProfiles,
        navigationSlicesFlow,
        modalSlicesFlow
    ) { openTabs, archived, nav, modal ->
        val resolvedActiveId = when {
            nav.activeTabId != null && openTabs.any { it.id == nav.activeTabId } -> nav.activeTabId
            else -> openTabs.firstOrNull()?.id
        }
        BrowserUiState(
            openTabs = openTabs,
            archivedProfiles = archived,
            activeTabId = resolvedActiveId,
            showTabGrid = nav.showTabGrid || openTabs.isEmpty(),
            liveStates = nav.liveStates,
            thumbnails = nav.thumbnails,
            editingTab = modal.editingTab,
            renamingTab = modal.renamingTab,
            closingTabConfirmation = modal.closingTab,
            newTabSetupSuggestedSlot = modal.newTabSetupSlot,
            findInPage = modal.findInPage,
            statusMessage = modal.statusMessage,
            isInitialized = modal.initialized
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = BrowserUiState()
    )

    init {
        viewModelScope.launch {
            val initialTabs = repository.ensureInitialTab()
            val loadedThumbs = HashMap<String, Bitmap>()
            initialTabs.forEach { tab ->
                repository.loadThumbnail(tab.profileDirName)?.let { bmp ->
                    loadedThumbs[tab.id] = bmp
                }
            }
            if (loadedThumbs.isNotEmpty()) {
                thumbnailsFlow.update { it + loadedThumbs }
            }
            activeTabIdFlow.value = initialTabs.firstOrNull()?.id
            initializedFlow.value = true
        }
    }

    fun selectTab(tabId: String) {
        activeTabIdFlow.value = tabId
        showTabGridFlow.value = false
        findInPageFlow.value = FindInPageState()
    }

    fun setTabGridVisible(visible: Boolean) {
        showTabGridFlow.value = visible
        if (visible) {
            findInPageFlow.value = FindInPageState()
        }
    }

    fun saveCapturedThumbnail(tabId: String, profileDirName: String, rawBitmap: Bitmap) {
        viewModelScope.launch {
            val scaled = repository.saveThumbnail(profileDirName, rawBitmap)
            thumbnailsFlow.update { it + (tabId to scaled) }
        }
    }

    fun requestNewTabSetup() {
        viewModelScope.launch {
            if (!uiState.value.canCreateNewTab) {
                statusMessageFlow.value = getApplication<Application>().getString(R.string.tab_limit_reached)
                return@launch
            }
            newTabSetupSlotFlow.value = repository.suggestNextSlotNumber()
        }
    }

    fun dismissNewTabSetup() {
        newTabSetupSlotFlow.value = null
    }

    fun createNewTabWithConfig(
        config: NewTabProfileConfig,
        onCreated: (TabProfileEntity) -> Unit = {}
    ) {
        viewModelScope.launch {
            val created = repository.createNewTabWithConfig(config)
            newTabSetupSlotFlow.value = null
            if (created == null) {
                statusMessageFlow.value = getApplication<Application>().getString(R.string.tab_limit_reached)
                return@launch
            }
            activeTabIdFlow.value = created.id
            showTabGridFlow.value = false
            findInPageFlow.value = FindInPageState()
            onCreated(created)
        }
    }

    fun openTabConfig(tab: TabProfileEntity) {
        editingTabFlow.value = tab
    }

    fun dismissTabConfig() {
        editingTabFlow.value = null
    }

    fun saveTabConfiguration(
        tabId: String,
        newLabel: String,
        newProxy: ProxyConfig,
        onSaved: (TabProfileEntity) -> Unit
    ) {
        viewModelScope.launch {
            val updated = repository.updateTabConfiguration(tabId, newLabel, newProxy)
            editingTabFlow.value = null
            if (updated != null) {
                onSaved(updated)
            }
        }
    }

    fun saveFullTabConfiguration(
        tabId: String,
        config: NewTabProfileConfig,
        onSaved: (TabProfileEntity) -> Unit
    ) {
        viewModelScope.launch {
            val updated = repository.updateFullTabConfiguration(tabId, config)
            editingTabFlow.value = null
            if (updated != null) {
                statusMessageFlow.value = "Perfil \"${updated.label}\" actualizado"
                onSaved(updated)
            }
        }
    }

    fun openRenameDialog(tab: TabProfileEntity) {
        renamingTabFlow.value = tab
    }

    fun dismissRenameDialog() {
        renamingTabFlow.value = null
    }

    fun renameTab(tabId: String, newLabel: String) {
        viewModelScope.launch {
            repository.renameTab(tabId, newLabel)
            renamingTabFlow.value = null
        }
    }

    fun clearActiveTabData(tab: TabProfileEntity, onCleared: () -> Unit) {
        viewModelScope.launch {
            repository.clearTabTransientFiles(tab.profileDirName, tab.contextId)
            thumbnailsFlow.update { it - tab.id }
            onCleared()
        }
    }

    fun purgeContextAfterGeckoClear(contextId: String?, label: String? = null) {
        viewModelScope.launch {
            val freedFirst = repository.purgeContextDiskArtifacts(contextId, wipeCaches = true)
            kotlinx.coroutines.delay(350L)
            val freedSecond = repository.purgeContextDiskArtifacts(contextId, wipeCaches = true)
            val totalFreed = freedFirst + freedSecond
            if (label != null) {
                val freedMb = totalFreed / (1024.0 * 1024.0)
                statusMessageFlow.value = if (freedMb >= 0.1) {
                    String.format(
                        java.util.Locale.US,
                        "Datos y caché de \"%s\" eliminados (%.1f MB liberados)",
                        label,
                        freedMb
                    )
                } else {
                    getApplication<Application>().getString(R.string.tab_data_cleared_msg, label)
                }
            }
        }
    }

    fun toggleDesktopMode(tabId: String, onToggled: (Boolean) -> Unit) {
        val current = liveStatesFlow.value[tabId]?.isDesktopMode ?: false
        val next = !current
        liveStatesFlow.update { map ->
            val prev = map[tabId] ?: TabLiveState()
            map + (tabId to prev.copy(isDesktopMode = next))
        }
        onToggled(next)
    }

    fun openFindInPage() {
        findInPageFlow.update { it.copy(isActive = true) }
    }

    fun closeFindInPage() {
        findInPageFlow.value = FindInPageState()
    }

    fun updateFindQuery(query: String) {
        findInPageFlow.update { it.copy(query = query) }
    }

    fun updateFindMatches(current: Int, total: Int) {
        findInPageFlow.update { it.copy(currentMatch = current, totalMatches = total) }
    }

    fun consumeStatusMessage() {
        statusMessageFlow.value = null
    }

    fun requestCloseTab(tab: TabProfileEntity) {
        closingTabFlow.value = tab
    }

    fun dismissCloseTabConfirmation() {
        closingTabFlow.value = null
    }

    fun confirmCloseTab(
        tabId: String,
        wipeData: Boolean,
        onClosed: (closed: TabProfileEntity, hasRemainingProfiles: Boolean) -> Unit
    ) {
        viewModelScope.launch {
            val closed = repository.closeTab(tabId, wipeData)
            closingTabFlow.value = null
            if (closed != null) {
                if (wipeData) {
                    thumbnailsFlow.update { it - tabId }
                    liveStatesFlow.update { it - tabId }
                }
                if (activeTabIdFlow.value == tabId) {
                    val remaining = uiState.value.openTabs.filter { it.id != tabId }
                    activeTabIdFlow.value = remaining.firstOrNull()?.id
                    if (remaining.isEmpty()) {
                        showTabGridFlow.value = true
                    }
                }
                val hasRemainingProfiles = repository.getAllContextIds().isNotEmpty()
                onClosed(closed, hasRemainingProfiles)
            }
        }
    }

    fun restoreArchivedProfile(tabId: String, onRestored: (TabProfileEntity) -> Unit) {
        viewModelScope.launch {
            val restored = repository.restoreArchivedProfile(tabId) ?: return@launch
            repository.loadThumbnail(restored.profileDirName)?.let { bmp ->
                thumbnailsFlow.update { it + (restored.id to bmp) }
            }
            activeTabIdFlow.value = restored.id
            showTabGridFlow.value = false
            onRestored(restored)
        }
    }

    fun deleteArchivedProfile(
        tabId: String,
        onDeleted: (deleted: TabProfileEntity, hasRemainingProfiles: Boolean) -> Unit
    ) {
        viewModelScope.launch {
            val deleted = repository.deleteArchivedProfile(tabId)
            thumbnailsFlow.update { it - tabId }
            liveStatesFlow.update { it - tabId }
            if (deleted != null) {
                val hasRemainingProfiles = repository.getAllContextIds().isNotEmpty()
                onDeleted(deleted, hasRemainingProfiles)
            }
        }
    }

    fun onLocationChanged(tabId: String, url: String) {
        liveStatesFlow.update { map ->
            val prev = map[tabId] ?: TabLiveState()
            map + (tabId to prev.copy(url = url))
        }
        viewModelScope.launch {
            repository.updateNavigationState(tabId, url = url)
        }
    }

    fun onTitleChanged(tabId: String, title: String) {
        liveStatesFlow.update { map ->
            val prev = map[tabId] ?: TabLiveState()
            map + (tabId to prev.copy(title = title))
        }
        viewModelScope.launch {
            repository.updateNavigationState(tabId, title = title)
        }
    }

    fun onProgressChanged(tabId: String, progress: Int, isLoading: Boolean) {
        liveStatesFlow.update { map ->
            val prev = map[tabId] ?: TabLiveState()
            map + (tabId to prev.copy(progress = progress, isLoading = isLoading))
        }
    }

    fun onNavigationCapabilitiesChanged(tabId: String, canGoBack: Boolean, canGoForward: Boolean) {
        liveStatesFlow.update { map ->
            val prev = map[tabId] ?: TabLiveState()
            map + (tabId to prev.copy(canGoBack = canGoBack, canGoForward = canGoForward))
        }
    }
}
