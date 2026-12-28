package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.browser.CachedHealthBundle
import com.example.browser.CheckMyIpSnapshot
import com.example.browser.FastIpSnapshot
import com.example.browser.IpQualityClient
import com.example.browser.ProxyAutodetectRules
import com.example.browser.SessionHealthEvaluator
import com.example.browser.SessionHealthReport
import com.example.browser.TabLiveState
import com.example.data.BrowserDatabase
import com.example.data.DatabaseErrorRules
import com.example.data.BookmarkEntity
import com.example.data.HistoryEntryEntity
import com.example.data.ProfileSessionEntity
import com.example.data.BatchAutodetectOutcome
import com.example.data.BatchProxyPlan
import com.example.data.NewTabProfileConfig
import com.example.data.ProfileTemplateEntity
import com.example.data.ProfileTemplateRules
import com.example.data.ProxyAssignmentMode
import com.example.data.ProfileLocale
import com.example.data.ProfileStorageManager
import com.example.data.ProxyConfig
import com.example.data.SavedProxyEntity
import com.example.data.TabProfileEntity
import com.example.data.TabProfileRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Progreso/resumen de una creación en lote desde plantilla. */
data class BatchProgressState(
    val templateName: String,
    val done: Int = 0,
    val total: Int = 0,
    val lastLabel: String = "",
    val running: Boolean = true,
    val summary: String = ""
)

class BrowserViewModel(application: Application) : AndroidViewModel(application) {

    private val database = BrowserDatabase.getInstance(application)
    private val storageManager = ProfileStorageManager(application)
    val repository = TabProfileRepository(
        database.tabProfileDao(),
        storageManager,
        database.historyDao(),
        database.sitePermissionDao(),
        database.proxyBankDao(),
        database.bookmarkDao(),
        database.profileSessionDao(),
        database.profileTemplateDao()
    )

    private val activeTabIdFlow = MutableStateFlow<String?>(null)
    private val launchedTabIdsFlow = MutableStateFlow<Set<String>>(emptySet())
    private val showTabGridFlow = MutableStateFlow(true)
    private val liveStatesFlow = MutableStateFlow<Map<String, TabLiveState>>(emptyMap())
    private val thumbnailsFlow = MutableStateFlow<Map<String, Bitmap>>(emptyMap())
    // Pestañas activas dormidas por ahorro de memoria: sin sesión Gecko
    // viva, pero no archivadas. Despiertan al seleccionarse.
    private val suspendedTabIdsFlow = MutableStateFlow<Set<String>>(emptySet())
    private val editingTabFlow = MutableStateFlow<TabProfileEntity?>(null)
    private val renamingTabFlow = MutableStateFlow<TabProfileEntity?>(null)
    private val closingTabFlow = MutableStateFlow<TabProfileEntity?>(null)
    private val newTabSetupSlotFlow = MutableStateFlow<Int?>(null)
    private val findInPageFlow = MutableStateFlow(FindInPageState())
    private val statusMessageFlow = MutableStateFlow<String?>(null)
    private val initializedFlow = MutableStateFlow(false)
    private val databaseErrorFlow = MutableStateFlow<String?>(null)

    // Serializes navigation persistence in event order: location/title
    // callbacks fire rapidly and each used to launch an unordered
    // coroutine, so an older URL could land in Room after a newer one.
    // Callbacks arrive on the main thread, launches queue in order, and
    // the Mutex (FIFO) keeps that order through the suspending writes.
    private val navigationWriteMutex = Mutex()

    // Historial del contenedor activo para la pantalla de historial.
    // Siempre filtrado por el contextId del perfil actual; jamás se
    // mezclan contenedores. Sin sugerencias al teclear en la omnibox:
    // el usuario no las usa y su búsqueda cancelable disparaba la falsa
    // alarma de base de datos (ver DatabaseErrorRules).
    private val historyProfileFlow = MutableStateFlow<TabProfileEntity?>(null)
    val historyProfile: StateFlow<TabProfileEntity?> = historyProfileFlow.asStateFlow()
    private val historyEntriesFlow = MutableStateFlow<List<HistoryEntryEntity>>(emptyList())
    val historyEntries: StateFlow<List<HistoryEntryEntity>> = historyEntriesFlow.asStateFlow()
    // Marcadores y sesiones anteriores del mismo contenedor, para la
    // misma pantalla de historial.
    private val bookmarksFlow = MutableStateFlow<List<BookmarkEntity>>(emptyList())
    val bookmarks: StateFlow<List<BookmarkEntity>> = bookmarksFlow.asStateFlow()
    private val sessionsFlow = MutableStateFlow<List<ProfileSessionEntity>>(emptyList())
    val previousSessions: StateFlow<List<ProfileSessionEntity>> = sessionsFlow.asStateFlow()
    private var historyObserveJob: Job? = null

    // Banco de proxies reutilizables (copias independientes de perfiles).
    val savedProxies: StateFlow<List<SavedProxyEntity>> =
        repository.savedProxies.guardDatabaseErrors().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )
    private val showProxyBankFlow = MutableStateFlow(false)
    val showProxyBank: StateFlow<Boolean> = showProxyBankFlow.asStateFlow()

    fun openProxyBank() {
        showProxyBankFlow.value = true
    }

    fun dismissProxyBank() {
        showProxyBankFlow.value = false
    }

    fun saveProxyToBank(entry: SavedProxyEntity, isEdit: Boolean) {
        viewModelScope.launch {
            val ok = if (isEdit) {
                repository.updateSavedProxy(entry)
            } else {
                repository.addSavedProxy(entry)
            }
            statusMessageFlow.value = if (ok) {
                "Proxy guardado en el banco"
            } else {
                "Ya existe ese proxy en el banco (mismo tipo, host, puerto y usuario)"
            }
        }
    }

    fun importProxiesToBank(entries: List<SavedProxyEntity>) {
        viewModelScope.launch {
            val inserted = repository.importSavedProxies(entries)
            statusMessageFlow.value =
                "Importados $inserted proxy(s) al banco"
        }
    }

    fun deleteProxyFromBank(entry: SavedProxyEntity) {
        viewModelScope.launch {
            repository.deleteSavedProxy(entry.id)
            statusMessageFlow.value =
                "Proxy eliminado del banco; los perfiles que lo usan no se tocan"
        }
    }

    // Plantillas de perfil y creación en lote. Los perfiles del lote
    // nacen en disco; el autodetect consulta la salida SOLO a través del
    // proxy asignado a cada uno (IpQualityClient.fetchExit), nunca
    // directo, y un fallo no bloquea el resto del lote.
    val profileTemplates: StateFlow<List<ProfileTemplateEntity>> =
        repository.profileTemplates.guardDatabaseErrors().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )
    private val showTemplatesFlow = MutableStateFlow(false)
    val showTemplates: StateFlow<Boolean> = showTemplatesFlow.asStateFlow()
    private val batchStateFlow = MutableStateFlow<BatchProgressState?>(null)
    val batchState: StateFlow<BatchProgressState?> = batchStateFlow.asStateFlow()
    private var batchJob: Job? = null

    fun openTemplates() {
        showTemplatesFlow.value = true
    }

    fun dismissTemplates() {
        if (batchStateFlow.value?.running == true) return
        showTemplatesFlow.value = false
        batchStateFlow.value = null
    }

    fun dismissBatchResult() {
        batchStateFlow.value = null
    }

    /** Guarda la configuración del perfil como plantilla con ese nombre. */
    fun saveTemplateFromProfile(tab: TabProfileEntity, templateName: String) {
        viewModelScope.launch {
            val saved = repository.saveTemplateFromProfile(tab, templateName)
            statusMessageFlow.value = if (saved != null) {
                "Plantilla \"${saved.name}\" guardada desde \"${tab.label}\""
            } else {
                "No se pudo guardar la plantilla"
            }
        }
    }

    fun deleteTemplate(template: ProfileTemplateEntity) {
        viewModelScope.launch {
            repository.deleteTemplate(template.id)
            statusMessageFlow.value =
                "Plantilla \"${template.name}\" eliminada; " +
                    "los perfiles creados desde ella no se tocan"
        }
    }

    fun createProfilesBatch(
        template: ProfileTemplateEntity,
        count: Int,
        namePattern: String,
        mode: ProxyAssignmentMode,
        sameProxy: SavedProxyEntity?,
        autodetect: Boolean
    ) {
        if (batchJob?.isActive == true) return
        val plan = ProfileTemplateRules.planProxies(
            count = count,
            mode = mode,
            bank = savedProxies.value,
            sameProxy = sameProxy
        )
        if (plan is BatchProxyPlan.Error) {
            // Banco insuficiente o datos inválidos: no se crea nada.
            batchStateFlow.value = BatchProgressState(
                templateName = template.name,
                running = false,
                summary = plan.message
            )
            return
        }
        val assignments = (plan as BatchProxyPlan.Ready).assignments
        batchStateFlow.value = BatchProgressState(
            templateName = template.name,
            total = assignments.size
        )
        batchJob = viewModelScope.launch {
            try {
                val result = repository.createProfilesFromTemplate(
                    template = template,
                    namePattern = namePattern,
                    assignments = assignments,
                    autodetect = if (autodetect) {
                        { proxy ->
                            IpQualityClient.fetchExit(proxy).map { exit ->
                                BatchAutodetectOutcome(
                                    timezoneOverride = exit.timezone,
                                    locale = ProxyAutodetectRules
                                        .localeForCountry(exit.countryCode)
                                )
                            }
                        }
                    } else {
                        null
                    },
                    onProgress = { done, total, label ->
                        batchStateFlow.value = BatchProgressState(
                            templateName = template.name,
                            done = done,
                            total = total,
                            lastLabel = label
                        )
                    }
                )
                val summary = buildString {
                    append(
                        "Creados ${result.createdLabels.size} perfiles en " +
                            "disco desde \"${template.name}\"."
                    )
                    if (result.autodetectFailedLabels.isNotEmpty()) {
                        append(
                            " El autodetect falló en " +
                                result.autodetectFailedLabels.joinToString(", ") +
                                ": nacieron con la zona/idioma de la plantilla."
                        )
                    }
                }
                batchStateFlow.value = BatchProgressState(
                    templateName = template.name,
                    done = result.createdLabels.size,
                    total = assignments.size,
                    running = false,
                    summary = summary
                )
                statusMessageFlow.value = summary
            } catch (e: CancellationException) {
                val done = batchStateFlow.value?.done ?: 0
                val summary =
                    "Lote cancelado: quedaron creados $done de " +
                        "${assignments.size} perfiles en disco."
                batchStateFlow.value = BatchProgressState(
                    templateName = template.name,
                    done = done,
                    total = assignments.size,
                    running = false,
                    summary = summary
                )
                statusMessageFlow.value = summary
            }
        }
    }

    fun cancelProfilesBatch() {
        batchJob?.cancel()
    }

    private val sessionHealthReportFlow = MutableStateFlow<SessionHealthReport?>(null)
    val sessionHealthReport: StateFlow<SessionHealthReport?> = sessionHealthReportFlow.asStateFlow()
    private var openHealthProfileId: String? = null
    private var sessionHealthProfile: TabProfileEntity? = null
    private val activeHealthJobs = HashMap<String, Job>()
    private val autoCheckedProfileIds = HashSet<String>()
    private val liveReportByProfile = HashMap<String, SessionHealthReport>()

    private data class NavigationSlices(
        val activeTabId: String?,
        val launchedTabIds: Set<String>,
        val showTabGrid: Boolean,
        val liveStates: Map<String, TabLiveState>,
        val thumbnails: Map<String, Bitmap>,
        val suspendedTabIds: Set<String>
    )

    private data class ModalSlices(
        val editingTab: TabProfileEntity?,
        val renamingTab: TabProfileEntity?,
        val closingTab: TabProfileEntity?,
        val newTabSetupSlot: Int?,
        val findInPage: FindInPageState,
        val statusMessage: String?,
        val initialized: Boolean,
        val databaseError: String?
    )

    private val navigationSlicesFlow = combine(
        combine(
            activeTabIdFlow,
            launchedTabIdsFlow,
            showTabGridFlow,
            liveStatesFlow,
            thumbnailsFlow
        ) { a, launched, g, l, t -> NavigationSlices(a, launched, g, l, t, emptySet()) },
        suspendedTabIdsFlow
    ) { nav, suspended -> nav.copy(suspendedTabIds = suspended) }

    private val modalSlicesFlow = combine(
        combine(editingTabFlow, renamingTabFlow, closingTabFlow, newTabSetupSlotFlow) { e, r, c, n ->
            Quad(e, r, c, n)
        },
        combine(findInPageFlow, statusMessageFlow, initializedFlow, databaseErrorFlow) { f, s, i, e ->
            Quad(f, s, i, e)
        }
    ) { dialogs, extras ->
        ModalSlices(
            editingTab = dialogs.first,
            renamingTab = dialogs.second,
            closingTab = dialogs.third,
            newTabSetupSlot = dialogs.fourth,
            findInPage = extras.first,
            statusMessage = extras.second,
            initialized = extras.third,
            databaseError = extras.fourth
        )
    }

    private data class Quad<A, B, C, D>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D
    )

    // Sin fallback destructivo, un salto de esquema sin migración hace que
    // Room lance IllegalStateException al abrir. Se captura aquí y en el
    // init para mostrar un error visible: los datos quedan en disco, la app
    // no crashea en bucle y nada se borra.
    private fun <T> Flow<List<T>>.guardDatabaseErrors(): Flow<List<T>> = catch { e ->
        // La cancelación no es un error de base de datos: se relanza.
        if (DatabaseErrorRules.isDatabaseError(e)) {
            onDatabaseError(e as IllegalStateException)
            emit(emptyList())
        } else {
            throw e
        }
    }

    private fun onDatabaseError(e: IllegalStateException) {
        if (databaseErrorFlow.value == null) {
            databaseErrorFlow.value =
                "No se pudo abrir la base de datos de perfiles. " +
                    "Tus perfiles y proxies NO se borraron: quedaron guardados en el dispositivo. " +
                    "Actualiza la app a una versión que incluya la migración necesaria " +
                    "y no borres los datos de la app.\n\nDetalle: ${e.message}"
            initializedFlow.value = true
        }
    }

    val uiState: StateFlow<BrowserUiState> = combine(
        repository.openTabs.guardDatabaseErrors(),
        repository.archivedProfiles.guardDatabaseErrors(),
        navigationSlicesFlow,
        modalSlicesFlow
    ) { openTabs, archived, nav, modal ->
        val resolvedActiveId = nav.activeTabId?.takeIf { id -> openTabs.any { it.id == id } }
        BrowserUiState(
            openTabs = openTabs,
            archivedProfiles = archived,
            activeTabId = resolvedActiveId,
            launchedTabIds = nav.launchedTabIds.filter { id -> openTabs.any { it.id == id } }.toSet(),
            showTabGrid = nav.showTabGrid || resolvedActiveId == null || openTabs.isEmpty(),
            liveStates = nav.liveStates,
            thumbnails = nav.thumbnails,
            suspendedTabIds = nav.suspendedTabIds
                .filter { id -> openTabs.any { it.id == id } }.toSet(),
            editingTab = modal.editingTab,
            renamingTab = modal.renamingTab,
            closingTabConfirmation = modal.closingTab,
            newTabSetupSuggestedSlot = modal.newTabSetupSlot,
            findInPage = modal.findInPage,
            statusMessage = modal.statusMessage,
            isInitialized = modal.initialized,
            databaseError = modal.databaseError
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = BrowserUiState()
    )

    init {
        viewModelScope.launch {
            try {
                repository.loadExistingProfiles()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalStateException) {
                onDatabaseError(e)
                return@launch
            }
            // Miniaturas bajo demanda: no precargar todos los Bitmap al
            // arrancar. Se cargan de disco cuando la cuadrícula se
            // muestra (ensureThumbnailsLoaded) y se sueltan ante
            // presión de memoria (releaseThumbnails).
            // Do not auto-start any profile: always display the profile menu on launch.
            activeTabIdFlow.value = null
            showTabGridFlow.value = true
            initializedFlow.value = true
        }
    }

    fun selectTab(tabId: String) {
        activeTabIdFlow.value = tabId
        launchedTabIdsFlow.update { it + tabId }
        showTabGridFlow.value = false
        findInPageFlow.value = FindInPageState()
    }

    fun setTabGridVisible(visible: Boolean) {
        showTabGridFlow.value = visible
        if (visible) {
            findInPageFlow.value = FindInPageState()
        }
    }

    fun onTabSuspended(tabId: String) {
        suspendedTabIdsFlow.update { it + tabId }
    }

    fun onTabLive(tabId: String) {
        suspendedTabIdsFlow.update { it - tabId }
    }

    /**
     * Carga de disco solo las miniaturas que faltan, al mostrar la
     * cuadrícula. La caché en memoria queda acotada a las pestañas
     * abiertas (máx. 10) y decodificada a tamaño de tarjeta.
     */
    fun ensureThumbnailsLoaded(tabs: List<TabProfileEntity>) {
        val missing = tabs.filter { it.id !in thumbnailsFlow.value }
        if (missing.isEmpty()) return
        viewModelScope.launch {
            val loaded = HashMap<String, Bitmap>()
            missing.forEach { tab ->
                repository.loadThumbnail(tab.profileDirName)?.let { bmp ->
                    loaded[tab.id] = bmp
                }
            }
            if (loaded.isNotEmpty()) {
                thumbnailsFlow.update { current ->
                    (current + loaded).filterKeys { id ->
                        tabs.any { it.id == id } || id in current
                    }
                }
            }
        }
    }

    /** Suelta las miniaturas en memoria ante presión de memoria. */
    fun releaseThumbnails() {
        thumbnailsFlow.value = emptyMap()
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
            launchedTabIdsFlow.update { it + created.id }
            showTabGridFlow.value = false
            findInPageFlow.value = FindInPageState()
            onCreated(created)
        }
    }

    /**
     * Opens a child tab when the USER asks for one (long-press menu ->
     * "Abrir en pestaña hija"). The child shares the source profile's
     * context and proxy (see TabProfileRepository.createChildTab) and
     * becomes the active tab; the caller then ensures its session.
     * [onCreated] receives null when it must be refused (tab limit or
     * source gone). Pages asking for a window on their own
     * (target="_blank" / window.open()) no longer come through here:
     * Option B loads those in the current tab (see
     * GeckoEngineManager.onNewSession).
     */
    fun openChildTab(
        sourceTabId: String,
        uri: String,
        onCreated: (TabProfileEntity?) -> Unit
    ) {
        viewModelScope.launch {
            val source = repository.getProfileById(sourceTabId)
            if (source == null) {
                onCreated(null)
                return@launch
            }
            val child = repository.createChildTab(source, uri)
            if (child == null) {
                statusMessageFlow.value =
                    getApplication<Application>().getString(R.string.tab_limit_reached)
                onCreated(null)
                return@launch
            }
            activeTabIdFlow.value = child.id
            launchedTabIdsFlow.update { it + child.id }
            showTabGridFlow.value = false
            findInPageFlow.value = FindInPageState()
            onCreated(child)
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

    /**
     * Clona el perfil en un contenedor nuevo e independiente (sin sesión
     * ni historial del origen). El clon queda en disco; abrirlo respeta
     * el límite de pestañas como cualquier restauración.
     */
    fun cloneProfile(tab: TabProfileEntity) {
        viewModelScope.launch {
            val clone = repository.cloneProfile(tab)
            statusMessageFlow.value = if (clone != null) {
                "Perfil clonado como \"${clone.label}\" en disco: " +
                    "contenedor nuevo, sin la sesión del original"
            } else {
                "No se pudo clonar: el perfil ya no existe"
            }
        }
    }

    /** Carpeta/etiquetas/estado/fijado desde la lista de perfiles. */
    fun saveOrganization(
        tabId: String,
        folderName: String,
        tagsInput: String,
        statusLabel: String,
        isPinned: Boolean
    ) {
        viewModelScope.launch {
            repository.updateOrganization(
                tabId = tabId,
                folderName = folderName,
                tagsInput = tagsInput,
                statusLabel = statusLabel,
                isPinned = isPinned
            )
        }
    }

    fun clearActiveTabData(tab: TabProfileEntity, onCleared: () -> Unit) {
        viewModelScope.launch {
            repository.clearHistoryForTab(tab)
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

    fun openHistory(tab: TabProfileEntity) {
        historyProfileFlow.value = tab
        historyObserveJob?.cancel()
        historyObserveJob = viewModelScope.launch {
            launch {
                repository.observeHistory(tab.contextId)
                    .catch { e ->
                        // Cancelar la observación (cerrar el historial) no es
                        // un error de base de datos.
                        if (DatabaseErrorRules.isDatabaseError(e)) {
                            onDatabaseError(e as IllegalStateException)
                        } else {
                            throw e
                        }
                    }
                    .collect { historyEntriesFlow.value = it }
            }
            launch {
                repository.observeBookmarks(tab.contextId)
                    .collect { bookmarksFlow.value = it }
            }
            launch {
                repository.observeSessions(tab.contextId)
                    .collect { sessionsFlow.value = it }
            }
        }
    }

    fun dismissHistory() {
        historyObserveJob?.cancel()
        historyProfileFlow.value = null
        historyEntriesFlow.value = emptyList()
        bookmarksFlow.value = emptyList()
        sessionsFlow.value = emptyList()
    }

    /** Marca la página actual en el contenedor de la pestaña. */
    fun addBookmark(tab: TabProfileEntity, url: String, title: String) {
        viewModelScope.launch {
            val added = repository.addBookmark(tab.id, url, title)
            statusMessageFlow.value = if (added) {
                "Marcador guardado en \"${tab.label}\""
            } else {
                "Esa página ya está en los marcadores de \"${tab.label}\""
            }
        }
    }

    fun deleteBookmark(bookmarkId: Long) {
        viewModelScope.launch { repository.deleteBookmark(bookmarkId) }
    }

    fun deletePreviousSession(sessionId: Long) {
        viewModelScope.launch { repository.deleteSession(sessionId) }
    }

    fun clearPreviousSessionsForCurrentProfile() {
        val profile = historyProfileFlow.value ?: return
        viewModelScope.launch {
            repository.clearSessions(profile.contextId)
            statusMessageFlow.value =
                "Sesiones anteriores de \"${profile.label}\" eliminadas"
        }
    }

    fun deleteHistoryEntry(entryId: Long) {
        viewModelScope.launch { repository.deleteHistoryEntry(entryId) }
    }

    fun clearHistoryForCurrentProfile() {
        val profile = historyProfileFlow.value ?: return
        viewModelScope.launch {
            repository.clearHistory(profile.contextId)
            statusMessageFlow.value = "Historial de \"${profile.label}\" eliminado"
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

    fun showStatusMessage(message: String) {
        statusMessageFlow.value = message
    }

    fun consumeStatusMessage() {
        statusMessageFlow.value = null
    }

    /**
     * Decisiones recordadas de permisos de sitio, por contenedor+origen.
     * Null = sin decisión guardada: hay que preguntar (deny-by-default).
     */
    suspend fun storedSitePermissions(
        contextId: String,
        origin: String,
        permissionKeys: List<String>
    ): Map<String, Boolean?> = permissionKeys.associateWith { key ->
        runCatching {
            repository.storedSitePermission(contextId, origin, key)
        }.getOrNull()
    }

    fun rememberSitePermissions(
        contextId: String,
        origin: String,
        permissionKeys: List<String>,
        allowed: Boolean
    ) {
        viewModelScope.launch {
            permissionKeys.forEach { key ->
                runCatching {
                    repository.rememberSitePermission(contextId, origin, key, allowed)
                }
            }
        }
    }

    /**
     * Runs a single background health check the first time a profile is
     * started (when no cached snapshot exists in Room). It is announced
     * with a snackbar: the check sends diagnostic traffic through the
     * profile's own proxy, and the user should know it happened.
     * Subsequent opens reuse the cache (marked stale past its TTL).
     */
    fun ensureInitialHealthCheckIfNeeded(
        profile: TabProfileEntity,
        runBackgroundCheck: suspend (TabProfileEntity) -> Result<CheckMyIpSnapshot>
    ) {
        if (profile.cachedHealthJson.isNotBlank()) return
        if (autoCheckedProfileIds.contains(profile.id)) return
        if (activeHealthJobs[profile.id]?.isActive == true) return
        autoCheckedProfileIds.add(profile.id)
        statusMessageFlow.value =
            "Verificando la IP de \"${profile.label}\" por su proxy (diagnóstico inicial)…"
        launchHealthCheck(profile = profile, openDialog = false, runBackgroundCheck = runBackgroundCheck)
    }

    /**
     * Opens the Session Health dialog showing saved cached values immediately without
     * firing extra network requests. Only launches a check if the profile has never been
     * analyzed yet (and no check is already running for it).
     */
    fun openSessionHealth(
        profile: TabProfileEntity,
        runBackgroundCheck: suspend (TabProfileEntity) -> Result<CheckMyIpSnapshot>
    ) {
        openHealthProfileId = profile.id
        sessionHealthProfile = profile

        // If an initial/manual check is already running for this profile, attach to its live state
        if (activeHealthJobs[profile.id]?.isActive == true) {
            sessionHealthReportFlow.value = liveReportByProfile[profile.id]
                ?: SessionHealthEvaluator.buildReport(
                    profile = profile,
                    fastIp = null,
                    fastError = null,
                    isLoadingFast = true,
                    checkMyIp = null,
                    checkMyIpError = null,
                    isLoadingCheckMyIp = true,
                    checkMyIpStatusText = "Leyendo checkmyip.com…"
                )
            return
        }

        // Load saved snapshot from Room (always prefer fresh DB copy)
        viewModelScope.launch {
            val latest = repository.getProfileById(profile.id) ?: profile
            val sameConfig = latest.proxyType == profile.proxyType &&
                latest.proxyHost == profile.proxyHost &&
                latest.proxyPort == profile.proxyPort &&
                latest.proxyUsername == profile.proxyUsername &&
                latest.proxyPassword == profile.proxyPassword &&
                latest.localeCode == profile.localeCode &&
                latest.timezoneOverride == profile.timezoneOverride &&
                latest.devicePreset == profile.devicePreset &&
                latest.antiFingerprint == profile.antiFingerprint &&
                latest.blockWebRtc == profile.blockWebRtc
            val effective = if (sameConfig) latest else profile
            sessionHealthProfile = effective

            val cached = if (sameConfig) {
                CachedHealthBundle.fromJsonString(effective.cachedHealthJson)
            } else {
                null
            }

            if (cached != null) {
                val report = SessionHealthEvaluator.buildReport(
                    profile = effective,
                    fastIp = cached.fastIp,
                    fastError = cached.fastError,
                    isLoadingFast = false,
                    checkMyIp = cached.checkMyIp,
                    checkMyIpError = cached.checkMyIpError,
                    isLoadingCheckMyIp = false,
                    checkMyIpStatusText = "",
                    checkedAtMillis = effective.cachedHealthAt.takeIf { it > 0L } ?: cached.checkedAtMillis,
                    isFromCache = true
                )
                liveReportByProfile[effective.id] = report
                if (openHealthProfileId == effective.id) {
                    sessionHealthReportFlow.value = report
                }
            } else {
                launchHealthCheck(
                    profile = effective,
                    openDialog = true,
                    runBackgroundCheck = runBackgroundCheck
                )
            }
        }
    }

    fun startSessionHealthCheck(
        profile: TabProfileEntity,
        runBackgroundCheck: suspend (TabProfileEntity) -> Result<CheckMyIpSnapshot>
    ) {
        launchHealthCheck(
            profile = profile,
            openDialog = true,
            runBackgroundCheck = runBackgroundCheck
        )
    }

    private fun launchHealthCheck(
        profile: TabProfileEntity,
        openDialog: Boolean,
        runBackgroundCheck: suspend (TabProfileEntity) -> Result<CheckMyIpSnapshot>
    ) {
        activeHealthJobs[profile.id]?.cancel()
        if (openDialog) {
            openHealthProfileId = profile.id
            sessionHealthProfile = profile
        }

        var fastIp: FastIpSnapshot? = null
        var fastError: String? = null
        var isLoadingFast = true
        var checkMyIp: CheckMyIpSnapshot? = null
        var checkMyIpError: String? = null
        var isLoadingCheckMyIp = true

        var healthJob: Job? = null

        fun publish(isFromCache: Boolean = false, timestamp: Long = System.currentTimeMillis()) {
            // A cancelled (superseded) check must not publish over the newer
            // report; its blocking socket reads ignore cancellation, so the
            // guard has to live here, at publish time.
            if (healthJob?.isCancelled == true) return
            val currentProfile = if (sessionHealthProfile?.id == profile.id) {
                sessionHealthProfile ?: profile
            } else {
                profile
            }
            val report = SessionHealthEvaluator.buildReport(
                profile = currentProfile,
                fastIp = fastIp,
                fastError = fastError,
                isLoadingFast = isLoadingFast,
                checkMyIp = checkMyIp,
                checkMyIpError = checkMyIpError,
                isLoadingCheckMyIp = isLoadingCheckMyIp,
                checkMyIpStatusText = if (isLoadingCheckMyIp) "Leyendo checkmyip.com…" else "",
                checkedAtMillis = timestamp,
                isFromCache = isFromCache
            )
            liveReportByProfile[profile.id] = report
            if (openHealthProfileId == profile.id) {
                sessionHealthReportFlow.value = report
            }
        }

        publish()

        healthJob = viewModelScope.launch {
            val fastJob = launch {
                val res = IpQualityClient.fetch(profile.toProxyConfig())
                isLoadingFast = false
                res.onSuccess { snap ->
                    fastIp = snap
                }.onFailure { err ->
                    fastError = err.message ?: "No se pudo consultar la IP."
                }
                publish()
            }

            val bgJob = launch {
                val res = runBackgroundCheck(profile)
                isLoadingCheckMyIp = false
                res.onSuccess { snap ->
                    checkMyIp = snap
                }.onFailure { err ->
                    checkMyIpError = err.message ?: "Lectura en segundo plano no disponible."
                }
                publish()
            }

            fastJob.join()
            bgJob.join()

            val checkedAt = System.currentTimeMillis()
            if (healthJob?.isCancelled != true && (fastIp != null || checkMyIp != null)) {
                val bundle = CachedHealthBundle(
                    fastIp = fastIp,
                    fastError = fastError,
                    checkMyIp = checkMyIp,
                    checkMyIpError = checkMyIpError,
                    checkedAtMillis = checkedAt
                )
                val saved = repository.saveCachedHealth(
                    tabId = profile.id,
                    healthJson = bundle.toJsonString(),
                    checkedAtMillis = checkedAt
                )
                if (saved != null) {
                    if (sessionHealthProfile?.id == saved.id) {
                        sessionHealthProfile = saved
                    }
                    if (editingTabFlow.value?.id == saved.id) {
                        editingTabFlow.value = saved
                    }
                }
            }
            if (healthJob?.isCancelled == true) return@launch
            publish(isFromCache = false, timestamp = checkedAt)
        }
        activeHealthJobs[profile.id] = healthJob!!
    }

    fun dismissSessionHealth() {
        // Keep any in-progress initial background check running so it finishes and saves to cache
        openHealthProfileId = null
        sessionHealthReportFlow.value = null
        sessionHealthProfile = null
    }

    fun getCurrentSessionHealthProfile(): TabProfileEntity? = sessionHealthProfile

    fun alignSessionProfileWithIp(
        timezone: String?,
        locale: ProfileLocale?,
        onUpdated: (TabProfileEntity) -> Unit,
        runBackgroundCheck: suspend (TabProfileEntity) -> Result<CheckMyIpSnapshot>
    ) {
        val current = sessionHealthProfile ?: return
        viewModelScope.launch {
            val updated = repository.updateTimezoneAndLocale(
                tabId = current.id,
                timezoneOverride = timezone,
                locale = locale
            ) ?: return@launch
            sessionHealthProfile = updated
            if (editingTabFlow.value?.id == updated.id) {
                editingTabFlow.value = updated
            }
            onUpdated(updated)
            val details = buildList {
                if (!timezone.isNullOrBlank()) add("zona $timezone")
                if (locale != null) add("idioma ${locale.code}")
            }.joinToString(" e ")
            statusMessageFlow.value = if (details.isNotBlank()) {
                "Perfil alineado ($details)"
            } else {
                "Perfil alineado con la IP"
            }
            launchHealthCheck(
                profile = updated,
                openDialog = true,
                runBackgroundCheck = runBackgroundCheck
            )
        }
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
        onClosed: (
            closed: TabProfileEntity,
            hasRemainingProfiles: Boolean,
            contextStillUsed: Boolean
        ) -> Unit
    ) {
        viewModelScope.launch {
            val closed = repository.closeTab(tabId, wipeData)
            closingTabFlow.value = null
            if (closed != null) {
                launchedTabIdsFlow.update { it - tabId }
                if (wipeData) {
                    thumbnailsFlow.update { it - tabId }
                    liveStatesFlow.update { it - tabId }
                }
                if (activeTabIdFlow.value == tabId) {
                    activeTabIdFlow.value = null
                    showTabGridFlow.value = true
                }
                val hasRemainingProfiles = repository.getAllContextIds().isNotEmpty()
                // Child tabs share the source contextId: wiping it while a
                // sibling remains would destroy the sibling's session data
                // and proxy rules, so the caller must skip the wipe then.
                val contextStillUsed =
                    repository.hasOtherProfileWithContext(closed.contextId, closed.id)
                onClosed(closed, hasRemainingProfiles, contextStillUsed)
            }
        }
    }

    fun restoreArchivedProfile(tabId: String, onRestored: (TabProfileEntity) -> Unit) {
        viewModelScope.launch {
            val restored = repository.restoreArchivedProfile(tabId)
            if (restored == null) {
                // Casi siempre es el límite de pestañas abiertas: decirlo
                // en vez de que el botón play no haga nada visible.
                statusMessageFlow.value =
                    getApplication<Application>().getString(R.string.tab_limit_reached)
                return@launch
            }
            repository.loadThumbnail(restored.profileDirName)?.let { bmp ->
                thumbnailsFlow.update { it + (restored.id to bmp) }
            }
            activeTabIdFlow.value = restored.id
            launchedTabIdsFlow.update { it + restored.id }
            showTabGridFlow.value = false
            onRestored(restored)
        }
    }

    fun deleteArchivedProfile(
        tabId: String,
        onDeleted: (
            deleted: TabProfileEntity,
            hasRemainingProfiles: Boolean,
            contextStillUsed: Boolean
        ) -> Unit
    ) {
        viewModelScope.launch {
            val deleted = repository.deleteArchivedProfile(tabId)
            launchedTabIdsFlow.update { it - tabId }
            thumbnailsFlow.update { it - tabId }
            liveStatesFlow.update { it - tabId }
            if (deleted != null) {
                val hasRemainingProfiles = repository.getAllContextIds().isNotEmpty()
                val contextStillUsed =
                    repository.hasOtherProfileWithContext(deleted.contextId, deleted.id)
                onDeleted(deleted, hasRemainingProfiles, contextStillUsed)
            }
        }
    }

    fun onLocationChanged(tabId: String, url: String) {
        liveStatesFlow.update { map ->
            val prev = map[tabId] ?: TabLiveState()
            map + (tabId to prev.copy(url = url))
        }
        viewModelScope.launch {
            navigationWriteMutex.withLock {
                repository.updateNavigationState(tabId, url = url)
                // Mismo Mutex que la navegación: orden de eventos y sin
                // pisar escrituras. También en incógnito (contenedor
                // aislado que recuerda su estado); borrable desde Historial.
                repository.recordHistoryVisit(tabId, url)
            }
        }
    }

    fun onTitleChanged(tabId: String, title: String) {
        val currentUrl = liveStatesFlow.value[tabId]?.url.orEmpty()
        liveStatesFlow.update { map ->
            val prev = map[tabId] ?: TabLiveState()
            map + (tabId to prev.copy(title = title))
        }
        viewModelScope.launch {
            navigationWriteMutex.withLock {
                repository.updateNavigationState(tabId, title = title)
                repository.updateHistoryTitle(tabId, currentUrl, title)
            }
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






