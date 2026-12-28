package com.example

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.browser.ContextMenuRequest
import com.example.browser.SitePermissionRequest
import com.example.browser.GeckoEngineManager
import com.example.browser.TabLiveState
import com.example.browser.WebPromptRequest
import com.example.ui.BrowserUiState
import com.example.ui.BrowserViewModel
import com.example.ui.components.BrowserTopBar
import com.example.ui.components.ContextMenuDialog
import com.example.ui.components.HistoryDialog
import com.example.ui.components.CloseTabConfirmDialog
import com.example.ui.components.ProfileEditorDialog
import com.example.ui.components.ProfileTemplatesDialog
import com.example.ui.components.ProxyBankDialog
import com.example.ui.components.RenameTabDialog
import com.example.ui.components.SessionHealthDialog
import com.example.ui.components.SitePermissionDialog
import com.example.ui.components.TabManagerGridScreen
import com.example.ui.components.WebPromptDialogHost
import com.example.ui.theme.ElevatedContainer
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SlateTextPrimary
import kotlinx.coroutines.launch

@Composable
internal fun VaultBrowserRoot(
    uiState: BrowserUiState,
    engineManager: GeckoEngineManager,
    activity: ComponentActivity,
    viewModel: BrowserViewModel,
    activeWebPrompt: WebPromptRequest?,
    onWebPromptFinished: (WebPromptRequest) -> Unit,
    activeContextMenu: ContextMenuRequest? = null,
    onContextMenuFinished: (ContextMenuRequest) -> Unit = {},
    activeSitePermission: SitePermissionRequest? = null,
    onSitePermissionDecision: (SitePermissionRequest, Boolean, Boolean) -> Unit =
        { _, _, _ -> },
    fullScreenTabId: String? = null
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val sessionHealthReport by viewModel.sessionHealthReport.collectAsStateWithLifecycle()
    val historyProfile by viewModel.historyProfile.collectAsStateWithLifecycle()
    val historyEntries by viewModel.historyEntries.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val previousSessions by viewModel.previousSessions.collectAsStateWithLifecycle()
    val savedProxies by viewModel.savedProxies.collectAsStateWithLifecycle()
    val showProxyBank by viewModel.showProxyBank.collectAsStateWithLifecycle()
    val profileTemplates by viewModel.profileTemplates.collectAsStateWithLifecycle()
    val showTemplates by viewModel.showTemplates.collectAsStateWithLifecycle()
    val batchState by viewModel.batchState.collectAsStateWithLifecycle()
    val activeTab = uiState.activeTab
    val activeLiveState = activeTab?.let { uiState.liveStates[it.id] } ?: TabLiveState()
    // Fullscreen DOM de la pestaña visible: sin barra superior y con las
    // barras del sistema ocultas (modo inmersivo en MainActivity).
    val isFullScreen = fullScreenTabId != null &&
        fullScreenTabId == uiState.activeTabId && !uiState.showTabGrid

    // Do NOT auto-launch profiles on startup: GeckoView sessions start only when the user
    // selects, restores, or creates a profile from the menu. The one
    // exception is an already-launched active tab after an Activity
    // recreation (theme/locale/font-scale change): the ViewModel survives
    // but the new engine has no sessions, so re-ensure the active tab
    // instead of leaving a blank page. ensureTabSession is idempotent
    // and fail-closed for proxy profiles, so this is a no-op in normal
    // composition and never loads a proxy tab direct.
    LaunchedEffect(uiState.activeTabId, uiState.showTabGrid, uiState.launchedTabIds) {
        val tabToEnsure = uiState.activeTabToEnsure
        if (tabToEnsure != null) {
            engineManager.ensureTabSession(tabToEnsure, activity, makeActive = true)
        } else {
            engineManager.setVisibleTab(uiState.activeTabId, uiState.showTabGrid)
        }
    }

    // Error de base de datos (salto de esquema sin migración): diálogo
    // bloqueante. Los datos siguen en disco; cerrar la app es la salida
    // segura hasta actualizar a una versión con la migración.
    uiState.databaseError?.let { error ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Base de datos no disponible") },
            text = { Text(error) },
            confirmButton = {
                TextButton(onClick = { activity.finish() }) { Text("Cerrar") }
            }
        )
    }

    // Miniaturas bajo demanda: cargar de disco solo al mostrar la
    // cuadrícula, no todas al arrancar la app.
    LaunchedEffect(uiState.showTabGrid, uiState.openTabs) {
        if (uiState.showTabGrid) {
            viewModel.ensureThumbnailsLoaded(uiState.openTabs)
        }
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
        enabled = isFullScreen ||
            activeSitePermission != null ||
            activeContextMenu != null ||
            activeWebPrompt != null ||
            sessionHealthReport != null ||
            historyProfile != null ||
            uiState.editingTab != null ||
            uiState.renamingTab != null ||
            uiState.closingTabConfirmation != null ||
            uiState.newTabSetupSuggestedSlot != null ||
            uiState.findInPage.isActive ||
            (uiState.showTabGrid && uiState.canReturnToActiveTab) ||
            activeLiveState.canGoBack
    ) {
        when {
            isFullScreen -> activeTab?.let { engineManager.exitFullScreen(it.id) }
            activeSitePermission != null ->
                onSitePermissionDecision(activeSitePermission, false, false)
            activeContextMenu != null -> onContextMenuFinished(activeContextMenu)
            activeWebPrompt != null -> {
                activeWebPrompt.dismiss()
                onWebPromptFinished(activeWebPrompt)
            }
            sessionHealthReport != null -> viewModel.dismissSessionHealth()
            historyProfile != null -> viewModel.dismissHistory()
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
            if (!uiState.showTabGrid && !isFullScreen) {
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
                onOpenHistory = {
                    activeTab?.let { viewModel.openHistory(it) }
                },
                onAddBookmark = {
                    activeTab?.let { tab ->
                        val url = activeLiveState.url.ifBlank { tab.currentUrl }
                        val title = activeLiveState.title.ifBlank { tab.pageTitle }
                        viewModel.addBookmark(tab, url, title)
                    }
                },
                onOpenProxyBank = {
                    viewModel.openProxyBank()
                },
                onShareLink = {
                    val url = activeLiveState.url.ifBlank { activeTab?.currentUrl.orEmpty() }
                    if (url.startsWith("http://", true) || url.startsWith("https://", true)) {
                        shareLink(activity, url, activeLiveState.title)
                    } else {
                        viewModel.showStatusMessage(
                            activity.getString(R.string.no_link_to_share_msg)
                        )
                    }
                },
                onCopyLink = {
                    val url = activeLiveState.url.ifBlank { activeTab?.currentUrl.orEmpty() }
                    if (url.startsWith("http://", true) || url.startsWith("https://", true)) {
                        copyToClipboard(activity, url)
                        viewModel.showStatusMessage(
                            activity.getString(R.string.link_copied_msg)
                        )
                    } else {
                        viewModel.showStatusMessage(
                            activity.getString(R.string.no_link_to_share_msg)
                        )
                    }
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
                    suspendedTabIds = uiState.suspendedTabIds,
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
                        viewModel.deleteArchivedProfile(archived.id) { deleted, hasRemaining, contextStillUsed ->
                            // A sibling child tab may share this contextId;
                            // clearing it would wipe the sibling's data.
                            if (!contextStillUsed) {
                                engineManager.clearContextStorageOnly(
                                    contextId = deleted.contextId,
                                    hasRemainingProfiles = hasRemaining
                                ) {
                                    viewModel.purgeContextAfterGeckoClear(deleted.contextId, deleted.label)
                                }
                            }
                        }
                    },
                    onReturnToActiveTab = {
                        viewModel.setTabGridVisible(false)
                    },
                    onOpenProxyBank = {
                        viewModel.openProxyBank()
                    },
                    savedProxyCount = savedProxies.size,
                    onCloneProfile = { tab ->
                        viewModel.cloneProfile(tab)
                    },
                    onSaveOrganization = { tab, folder, tags, status, pinned ->
                        viewModel.saveOrganization(
                            tabId = tab.id,
                            folderName = folder,
                            tagsInput = tags,
                            statusLabel = status,
                            isPinned = pinned
                        )
                    },
                    onOpenTemplates = {
                        viewModel.openTemplates()
                    },
                    templateCount = profileTemplates.size,
                    onSaveAsTemplate = { tab, templateName ->
                        viewModel.saveTemplateFromProfile(tab, templateName)
                    }
                )
            }
        }

        // Editor de perfil por secciones (editable también tras crear).
        uiState.editingTab?.let { tab ->
            ProfileEditorDialog(
                tab = tab,
                suggestedSlot = tab.slotNumber,
                allProfiles = uiState.openTabs + uiState.archivedProfiles,
                onDismiss = { viewModel.dismissTabConfig() },
                onSave = { updatedConfig ->
                    viewModel.saveFullTabConfiguration(tab.id, updatedConfig) { updated ->
                        engineManager.applyUpdatedProfile(updated, reloadPage = true)
                    }
                },
                savedProxies = savedProxies,
                onSaveProxyToBank = { entry ->
                    viewModel.saveProxyToBank(entry, isEdit = false)
                },
                onAnalyzeSession = { candidate ->
                    viewModel.openSessionHealth(candidate) { target ->
                        engineManager.runBackgroundCheckMyIp(target, activity)
                    }
                },
                onOpenHistory = { candidate ->
                    viewModel.dismissTabConfig()
                    viewModel.openHistory(candidate)
                },
                onDeleteProfile = { candidate ->
                    viewModel.dismissTabConfig()
                    if (candidate.isOpen) {
                        viewModel.requestCloseTab(candidate)
                    } else {
                        viewModel.deleteArchivedProfile(candidate.id) {
                                deleted, hasRemaining, contextStillUsed ->
                            if (!contextStillUsed) {
                                engineManager.clearContextStorageOnly(
                                    contextId = deleted.contextId,
                                    hasRemainingProfiles = hasRemaining
                                ) {
                                    viewModel.purgeContextAfterGeckoClear(
                                        deleted.contextId, deleted.label
                                    )
                                }
                            }
                        }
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

        // Nuevo perfil: mismo editor por secciones, sin perfil previo.
        uiState.newTabSetupSuggestedSlot?.let { slot ->
            ProfileEditorDialog(
                tab = null,
                suggestedSlot = slot,
                allProfiles = uiState.openTabs + uiState.archivedProfiles,
                onDismiss = { viewModel.dismissNewTabSetup() },
                savedProxies = savedProxies,
                onSaveProxyToBank = { entry ->
                    viewModel.saveProxyToBank(entry, isEdit = false)
                },
                onSave = { config ->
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

        // Plantillas y creación en lote: perfiles nuevos en disco,
        // sin abrirse ni consumir límite de pestañas.
        if (showTemplates) {
            ProfileTemplatesDialog(
                templates = profileTemplates,
                savedProxies = savedProxies,
                batchState = batchState,
                onDismiss = { viewModel.dismissTemplates() },
                onDeleteTemplate = { template ->
                    viewModel.deleteTemplate(template)
                },
                onCreateBatch = { template, count, pattern, mode, sameProxy, autodetect ->
                    viewModel.createProfilesBatch(
                        template = template,
                        count = count,
                        namePattern = pattern,
                        mode = mode,
                        sameProxy = sameProxy,
                        autodetect = autodetect
                    )
                },
                onCancelBatch = { viewModel.cancelProfilesBatch() },
                onDismissBatchResult = { viewModel.dismissBatchResult() }
            )
        }

        // Banco de proxies: copias independientes de los perfiles.
        if (showProxyBank) {
            ProxyBankDialog(
                entries = savedProxies,
                onDismiss = { viewModel.dismissProxyBank() },
                onSave = { entry, isEdit ->
                    viewModel.saveProxyToBank(entry, isEdit)
                },
                onDelete = { entry -> viewModel.deleteProxyFromBank(entry) },
                onImport = { entries -> viewModel.importProxiesToBank(entries) },
                onCopyExport = { text ->
                    copyToClipboard(activity, text)
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            "Banco copiado. Contiene credenciales: " +
                                "pégalo solo donde confíes."
                        )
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
                    viewModel.confirmCloseTab(tab.id, wipeData = false) { closed, hasRemaining, _ ->
                        engineManager.closeTabSession(
                            tabId = closed.id,
                            clearContextStorage = false,
                            hasRemainingProfiles = hasRemaining
                        )
                    }
                },
                onCloseAndWipeData = {
                    viewModel.confirmCloseTab(tab.id, wipeData = true) { closed, hasRemaining, contextStillUsed ->
                        // Child tabs share the source contextId: only wipe
                        // the context when no sibling profile still uses it.
                        engineManager.closeTabSession(
                            tabId = closed.id,
                            clearContextStorage = !contextStillUsed,
                            hasRemainingProfiles = hasRemaining
                        ) {
                            if (!contextStillUsed) {
                                viewModel.purgeContextAfterGeckoClear(closed.contextId, closed.label)
                            }
                        }
                    }
                }
            )
        }

        // Historial/marcadores/sesiones del contenedor: abrir carga en
        // ESE perfil (restaurándolo si está en disco) por el flujo
        // fail-closed existente (loadUrl), nunca en otro perfil.
        historyProfile?.let { profile ->
            HistoryDialog(
                profile = profile,
                entries = historyEntries,
                bookmarks = bookmarks,
                previousSessions = previousSessions,
                onDismiss = { viewModel.dismissHistory() },
                onOpenEntry = { url ->
                    viewModel.dismissHistory()
                    if (profile.isOpen) {
                        viewModel.selectTab(profile.id)
                        engineManager.ensureTabSession(profile, activity, makeActive = true)
                        engineManager.setVisibleTab(profile.id, false)
                        engineManager.loadUrl(profile.id, url)
                    } else {
                        viewModel.restoreArchivedProfile(profile.id) { restored ->
                            engineManager.ensureTabSession(
                                restored, activity, makeActive = true
                            )
                            engineManager.setVisibleTab(restored.id, false)
                            engineManager.loadUrl(restored.id, url)
                        }
                    }
                },
                onDeleteEntry = { entryId -> viewModel.deleteHistoryEntry(entryId) },
                onClearHistory = { viewModel.clearHistoryForCurrentProfile() },
                onDeleteBookmark = { id -> viewModel.deleteBookmark(id) },
                onDeleteSession = { id -> viewModel.deletePreviousSession(id) },
                onClearSessions = { viewModel.clearPreviousSessionsForCurrentProfile() }
            )
        }

        // Long-press context menu for links/images. Opening in another
        // profile loads through that profile's own proxy and fail-closed
        // gate; child tabs share the source container (PR #7 flow).
        activeContextMenu?.let { request ->
            val sourceTab = uiState.openTabs.firstOrNull { it.id == request.tabId }
            val otherProfiles = (uiState.openTabs + uiState.archivedProfiles)
                .filter { it.id != request.tabId && it.contextId != sourceTab?.contextId }
            ContextMenuDialog(
                request = request,
                otherProfiles = otherProfiles,
                onDismiss = { onContextMenuFinished(request) },
                onOpenInChildTab = { uri ->
                    onContextMenuFinished(request)
                    viewModel.openChildTab(request.tabId, uri) { child ->
                        if (child != null) {
                            engineManager.ensureTabSession(child, activity, makeActive = true)
                            engineManager.setVisibleTab(child.id, false)
                        }
                    }
                },
                onOpenInProfile = { profile, uri ->
                    onContextMenuFinished(request)
                    if (profile.isOpen) {
                        viewModel.selectTab(profile.id)
                        engineManager.ensureTabSession(profile, activity, makeActive = true)
                        engineManager.setVisibleTab(profile.id, false)
                        engineManager.loadUrl(profile.id, uri)
                    } else {
                        viewModel.restoreArchivedProfile(profile.id) { restored ->
                            engineManager.ensureTabSession(restored, activity, makeActive = true)
                            engineManager.setVisibleTab(restored.id, false)
                            engineManager.loadUrl(restored.id, uri)
                        }
                    }
                },
                onCopyLink = { uri ->
                    onContextMenuFinished(request)
                    copyToClipboard(activity, uri)
                    viewModel.showStatusMessage(activity.getString(R.string.link_copied_msg))
                },
                onShareLink = { uri ->
                    onContextMenuFinished(request)
                    shareLink(activity, uri, null)
                },
                onSaveImage = { uri ->
                    onContextMenuFinished(request)
                    engineManager.saveImage(request.tabId, uri, request.pageUri)
                },
                onCopyImageAddress = { uri ->
                    onContextMenuFinished(request)
                    copyToClipboard(activity, uri)
                    viewModel.showStatusMessage(
                        activity.getString(R.string.image_address_copied_msg)
                    )
                },
                onExternalLinkRefused = {
                    onContextMenuFinished(request)
                    viewModel.showStatusMessage(
                        "Enlace externo no abierto para no salir del contenedor."
                    )
                }
            )
        }

        // Permiso de sitio (ubicación, cámara, micrófono, notificaciones):
        // una vez / siempre / bloquear, recordado por contenedor+origen.
        activeSitePermission?.let { request ->
            SitePermissionDialog(
                request = request,
                onDecision = onSitePermissionDecision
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




/** Explicit user action: share the URL they are looking at. */
private fun shareLink(context: Context, url: String, title: String?) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, url)
        if (!title.isNullOrBlank()) {
            putExtra(Intent.EXTRA_SUBJECT, title)
        }
    }
    context.startActivity(
        Intent.createChooser(intent, context.getString(R.string.share_link_chooser))
    )
}

private fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("VaultTab", text))
}
