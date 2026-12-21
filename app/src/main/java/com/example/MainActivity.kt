package com.example

import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.browser.GeckoEngineManager
import com.example.browser.TabLiveState
import com.example.browser.TabSessionListener
import com.example.browser.WebPromptRequest
import com.example.ui.BrowserUiState
import com.example.ui.BrowserViewModel
import com.example.ui.components.BrowserTopBar
import com.example.ui.components.CloseTabConfirmDialog
import com.example.ui.components.NewTabSetupDialog
import com.example.ui.components.RenameTabDialog
import com.example.ui.components.SessionHealthDialog
import com.example.ui.components.TabConfigDialog
import com.example.ui.components.TabManagerGridScreen
import com.example.ui.components.WebPromptDialogHost
import com.example.ui.theme.ElevatedContainer
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SlateTextPrimary
import com.example.ui.theme.VaultTabTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val viewModel: BrowserViewModel by viewModels()
    private lateinit var engineManager: GeckoEngineManager
    private val webPromptQueue = mutableStateListOf<WebPromptRequest>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(0xFF202124.toInt()),
            navigationBarStyle = SystemBarStyle.dark(0xFF17171A.toInt())
        )

        engineManager = GeckoEngineManager(
            context = applicationContext,
            listener = object : TabSessionListener {
                override fun onLocationChanged(tabId: String, url: String) {
                    viewModel.onLocationChanged(tabId, url)
                }

                override fun onTitleChanged(tabId: String, title: String) {
                    viewModel.onTitleChanged(tabId, title)
                }

                override fun onProgressChanged(tabId: String, progress: Int, isLoading: Boolean) {
                    viewModel.onProgressChanged(tabId, progress, isLoading)
                }

                override fun onNavigationCapabilitiesChanged(
                    tabId: String,
                    canGoBack: Boolean,
                    canGoForward: Boolean
                ) {
                    viewModel.onNavigationCapabilitiesChanged(tabId, canGoBack, canGoForward)
                }

                override fun onSessionCrashed(tabId: String) {
                    engineManager.reload(tabId)
                }

                override fun onWebPrompt(request: WebPromptRequest) {
                    runOnUiThread {
                        webPromptQueue.add(request)
                    }
                }

                override fun onProxyError(message: String) {
                    runOnUiThread {
                        viewModel.showStatusMessage(message)
                    }
                }
            }
        )

        setContent {
            VaultTabTheme {
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                val activeWebPrompt = webPromptQueue.firstOrNull()
                VaultBrowserRoot(
                    uiState = uiState,
                    engineManager = engineManager,
                    activity = this,
                    viewModel = viewModel,
                    activeWebPrompt = activeWebPrompt,
                    onWebPromptFinished = { prompt ->
                        webPromptQueue.remove(prompt)
                    }
                )
            }
        }
    }

    override fun onDestroy() {
        webPromptQueue.forEach { it.dismiss() }
        webPromptQueue.clear()
        if (::engineManager.isInitialized) {
            engineManager.releaseAllOnDestroy()
        }
        super.onDestroy()
    }
}

@Composable
private fun VaultBrowserRoot(
    uiState: BrowserUiState,
    engineManager: GeckoEngineManager,
    activity: ComponentActivity,
    viewModel: BrowserViewModel,
    activeWebPrompt: WebPromptRequest?,
    onWebPromptFinished: (WebPromptRequest) -> Unit
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val sessionHealthReport by viewModel.sessionHealthReport.collectAsStateWithLifecycle()
    val activeTab = uiState.activeTab
    val activeLiveState = activeTab?.let { uiState.liveStates[it.id] } ?: TabLiveState()

    // Do NOT auto-launch profiles on startup: GeckoView sessions start only when the user
    // selects, restores, or creates a profile from the menu.
    LaunchedEffect(uiState.activeTabId, uiState.showTabGrid) {
        engineManager.setVisibleTab(uiState.activeTabId, uiState.showTabGrid)
    }

    LaunchedEffect(uiState.statusMessage) {
        val message = uiState.statusMessage
        if (message != null) {
            snackbarHostState.showSnackbar(message)
            viewModel.consumeStatusMessage()
        }
    }

    // Handle system Back cleanly across modals, web prompts, find bar, tab grid, and browser history
    BackHandler(
        enabled = activeWebPrompt != null ||
            sessionHealthReport != null ||
            uiState.editingTab != null ||
            uiState.renamingTab != null ||
            uiState.closingTabConfirmation != null ||
            uiState.newTabSetupSuggestedSlot != null ||
            uiState.findInPage.isActive ||
            (uiState.showTabGrid && uiState.canReturnToActiveTab) ||
            activeLiveState.canGoBack
    ) {
        when {
            activeWebPrompt != null -> {
                activeWebPrompt.dismiss()
                onWebPromptFinished(activeWebPrompt)
            }
            sessionHealthReport != null -> viewModel.dismissSessionHealth()
            uiState.editingTab != null -> viewModel.dismissTabConfig()
            uiState.renamingTab != null -> viewModel.dismissRenameDialog()
            uiState.closingTabConfirmation != null -> viewModel.dismissCloseTabConfirmation()
            uiState.newTabSetupSuggestedSlot != null -> viewModel.dismissNewTabSetup()
            uiState.findInPage.isActive -> {
                activeTab?.let { engineManager.clearFindInPage(it.id) }
                viewModel.closeFindInPage()
            }
            uiState.showTabGrid && uiState.canReturnToActiveTab -> {
                viewModel.setTabGridVisible(false)
            }
            activeTab != null && activeLiveState.canGoBack -> {
                engineManager.goBack(activeTab.id)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
        ) {
            if (!uiState.showTabGrid) {
                BrowserTopBar(
                activeTab = activeTab,
                liveState = activeLiveState,
                openTabCount = uiState.openTabs.size,
                canCreateNewTab = uiState.canCreateNewTab,
                findInPage = uiState.findInPage,
                onSubmitUrl = { url ->
                    activeTab?.let { engineManager.loadUrl(it.id, url) }
                },
                onReloadOrStop = {
                    activeTab?.let { tab ->
                        if (activeLiveState.isLoading) {
                            engineManager.stop(tab.id)
                        } else {
                            engineManager.reload(tab.id)
                        }
                    }
                },
                onGoBack = {
                    activeTab?.let { engineManager.goBack(it.id) }
                },
                onGoForward = {
                    activeTab?.let { engineManager.goForward(it.id) }
                },
                onOpenTabGrid = {
                    scope.launch {
                        activeTab?.let { tab ->
                            val bmp = engineManager.captureThumbnail(tab.id)
                            if (bmp != null) {
                                viewModel.saveCapturedThumbnail(tab.id, tab.profileDirName, bmp)
                            }
                        }
                        viewModel.setTabGridVisible(true)
                    }
                },
                onNewIsolatedTab = {
                    viewModel.requestNewTabSetup()
                },
                onConfigureProxy = {
                    activeTab?.let { viewModel.openTabConfig(it) }
                },
                onCheckSessionHealth = {
                    activeTab?.let { tab ->
                        viewModel.openSessionHealth(tab) { target ->
                            engineManager.runBackgroundCheckMyIp(target, activity)
                        }
                    }
                },
                onRenameTab = {
                    activeTab?.let { viewModel.openRenameDialog(it) }
                },
                onClearTabData = {
                    activeTab?.let { tab ->
                        viewModel.clearActiveTabData(tab) {
                            engineManager.clearTabData(tab.id) {
                                viewModel.purgeContextAfterGeckoClear(tab.contextId, tab.label)
                            }
                        }
                    }
                },
                onToggleDesktopSite = {
                    activeTab?.let { tab ->
                        viewModel.toggleDesktopMode(tab.id) { enabled ->
                            engineManager.setDesktopMode(tab.id, enabled)
                        }
                    }
                },
                onOpenFindInPage = {
                    viewModel.openFindInPage()
                },
                onFindQueryChange = { query ->
                    viewModel.updateFindQuery(query)
                    activeTab?.let { tab ->
                        if (query.isEmpty()) {
                            engineManager.clearFindInPage(tab.id)
                            viewModel.updateFindMatches(0, 0)
                        } else {
                            engineManager.findInPage(tab.id, query, backwards = false) { cur, tot ->
                                viewModel.updateFindMatches(cur, tot)
                            }
                        }
                    }
                },
                onFindNext = {
                    activeTab?.let { tab ->
                        val q = uiState.findInPage.query
                        if (q.isNotEmpty()) {
                            engineManager.findInPage(tab.id, null, backwards = false) { cur, tot ->
                                viewModel.updateFindMatches(cur, tot)
                            }
                        }
                    }
                },
                onFindPrevious = {
                    activeTab?.let { tab ->
                        val q = uiState.findInPage.query
                        if (q.isNotEmpty()) {
                            engineManager.findInPage(tab.id, null, backwards = true) { cur, tot ->
                                viewModel.updateFindMatches(cur, tot)
                            }
                        }
                    }
                },
                    onCloseFindInPage = {
                        activeTab?.let { engineManager.clearFindInPage(it.id) }
                        viewModel.closeFindInPage()
                    }
                )
            }

            // Persistent FrameLayout holding all live GeckoView instances in memory
            AndroidView(
                factory = { ctx ->
                    FrameLayout(ctx).apply {
                        setBackgroundColor(0xFF17171A.toInt())
                        engineManager.attachContainer(this)
                    }
                },
                update = { frame ->
                    engineManager.attachContainer(frame)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )
        }

        // 2-Column Dark Tab Manager Grid Overlay (opaque surface prevents bleed/click-through)
        if (uiState.showTabGrid) {
            Surface(
                color = ObsidianBg,
                modifier = Modifier.fillMaxSize()
            ) {
                TabManagerGridScreen(
                    openTabs = uiState.openTabs,
                    archivedProfiles = uiState.archivedProfiles,
                    activeTabId = uiState.activeTabId,
                    launchedTabIds = uiState.launchedTabIds,
                    canReturnToActiveTab = uiState.canReturnToActiveTab,
                    liveStates = uiState.liveStates,
                    thumbnails = uiState.thumbnails,
                    canCreateNewTab = uiState.canCreateNewTab,
                    onSelectTab = { tab ->
                        viewModel.selectTab(tab.id)
                        engineManager.ensureTabSession(tab, activity, makeActive = true)
                        engineManager.setVisibleTab(tab.id, false)
                        viewModel.ensureInitialHealthCheckIfNeeded(tab) { target ->
                            engineManager.runBackgroundCheckMyIp(target, activity)
                        }
                    },
                    onCreateNewTab = {
                        viewModel.requestNewTabSetup()
                    },
                    onRequestCloseTab = { tab ->
                        viewModel.requestCloseTab(tab)
                    },
                    onEditTabConfig = { tab ->
                        viewModel.openTabConfig(tab)
                    },
                    onRestoreArchived = { archived ->
                        viewModel.restoreArchivedProfile(archived.id) { restored ->
                            engineManager.ensureTabSession(restored, activity, makeActive = true)
                            engineManager.setVisibleTab(restored.id, false)
                            viewModel.ensureInitialHealthCheckIfNeeded(restored) { target ->
                                engineManager.runBackgroundCheckMyIp(target, activity)
                            }
                        }
                    },
                    onEditArchived = { archived ->
                        viewModel.openTabConfig(archived)
                    },
                    onDeleteArchived = { archived ->
                        viewModel.deleteArchivedProfile(archived.id) { deleted, hasRemaining ->
                            engineManager.clearContextStorageOnly(
                                contextId = deleted.contextId,
                                hasRemainingProfiles = hasRemaining
                            ) {
                                viewModel.purgeContextAfterGeckoClear(deleted.contextId, deleted.label)
                            }
                        }
                    },
                    onReturnToActiveTab = {
                        viewModel.setTabGridVisible(false)
                    }
                )
            }
        }

        // Per-Tab Full Profile & Proxy Config Dialog (editable even after creation)
        uiState.editingTab?.let { tab ->
            TabConfigDialog(
                tab = tab,
                onDismiss = { viewModel.dismissTabConfig() },
                onSave = { updatedConfig ->
                    viewModel.saveFullTabConfiguration(tab.id, updatedConfig) { updated ->
                        engineManager.applyUpdatedProfile(updated, reloadPage = true)
                    }
                },
                onAnalyzeSession = { candidate ->
                    viewModel.openSessionHealth(candidate) { target ->
                        engineManager.runBackgroundCheckMyIp(target, activity)
                    }
                }
            )
        }

        sessionHealthReport?.let { report ->
            SessionHealthDialog(
                report = report,
                onDismiss = { viewModel.dismissSessionHealth() },
                onRefresh = {
                    val target = viewModel.getCurrentSessionHealthProfile() ?: return@SessionHealthDialog
                    viewModel.startSessionHealthCheck(target) { p ->
                        engineManager.runBackgroundCheckMyIp(p, activity)
                    }
                },
                onAlignWithIp = { timezone, locale ->
                    viewModel.alignSessionProfileWithIp(
                        timezone = timezone,
                        locale = locale,
                        onUpdated = { updated ->
                            engineManager.applyUpdatedProfile(updated, reloadPage = true)
                        },
                        runBackgroundCheck = { p ->
                            engineManager.runBackgroundCheckMyIp(p, activity)
                        }
                    )
                },
                onOpenCheckMyIpInTab = {
                    val target = viewModel.getCurrentSessionHealthProfile()
                    viewModel.dismissSessionHealth()
                    viewModel.dismissTabConfig()
                    if (target != null) {
                        if (target.isOpen) {
                            viewModel.selectTab(target.id)
                            engineManager.ensureTabSession(target, activity, makeActive = true)
                            engineManager.setVisibleTab(target.id, false)
                            engineManager.loadUrl(target.id, "https://checkmyip.com/es")
                        } else {
                            viewModel.restoreArchivedProfile(target.id) { restored ->
                                engineManager.ensureTabSession(restored, activity, makeActive = true)
                                engineManager.setVisibleTab(restored.id, false)
                                engineManager.loadUrl(restored.id, "https://checkmyip.com/es")
                            }
                        }
                    }
                }
            )
        }

        // Rename Tab Dialog
        uiState.renamingTab?.let { tab ->
            RenameTabDialog(
                tab = tab,
                onDismiss = { viewModel.dismissRenameDialog() },
                onSave = { newLabel ->
                    viewModel.renameTab(tab.id, newLabel)
                }
            )
        }

        // New Isolated Tab Setup Configurator Dialog
        uiState.newTabSetupSuggestedSlot?.let { slot ->
            NewTabSetupDialog(
                suggestedSlot = slot,
                onDismiss = { viewModel.dismissNewTabSetup() },
                onCreateTab = { config ->
                    viewModel.createNewTabWithConfig(config) { created ->
                        engineManager.ensureTabSession(created, activity, makeActive = true)
                        engineManager.setVisibleTab(created.id, false)
                        viewModel.ensureInitialHealthCheckIfNeeded(created) { target ->
                            engineManager.runBackgroundCheckMyIp(target, activity)
                        }
                    }
                }
            )
        }

        // Close Tab Wipe / Keep Data Confirmation Dialog
        uiState.closingTabConfirmation?.let { tab ->
            CloseTabConfirmDialog(
                tab = tab,
                onDismiss = { viewModel.dismissCloseTabConfirmation() },
                onCloseAndKeepData = {
                    viewModel.confirmCloseTab(tab.id, wipeData = false) { closed, hasRemaining ->
                        engineManager.closeTabSession(
                            tabId = closed.id,
                            clearContextStorage = false,
                            hasRemainingProfiles = hasRemaining
                        )
                    }
                },
                onCloseAndWipeData = {
                    viewModel.confirmCloseTab(tab.id, wipeData = true) { closed, hasRemaining ->
                        engineManager.closeTabSession(
                            tabId = closed.id,
                            clearContextStorage = true,
                            hasRemainingProfiles = hasRemaining
                        ) {
                            viewModel.purgeContextAfterGeckoClear(closed.contextId, closed.label)
                        }
                    }
                }
            )
        }

        // Native dark-theme prompts for <select> dropdowns, alerts, confirms, text/date/color inputs, and files
        activeWebPrompt?.let { prompt ->
            WebPromptDialogHost(
                prompt = prompt,
                onFinished = { onWebPromptFinished(prompt) }
            )
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(16.dp)
        ) { data ->
            Snackbar(
                snackbarData = data,
                containerColor = ElevatedContainer,
                contentColor = SlateTextPrimary
            )
        }
    }
}
