package com.example.data

import android.graphics.Bitmap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import java.io.File

class TabProfileRepository(
    private val dao: TabProfileDao,
    val storageManager: ProfileStorageManager,
    private val historyDao: HistoryDao,
    // Opcional para no romper construcciones existentes en tests; la app
    // siempre lo pasa. Sin él, los permisos no se recuerdan (se pregunta
    // cada vez, deny-by-default).
    private val sitePermissionDao: SitePermissionDao? = null,
    // Opcional como sitePermissionDao: la app siempre lo pasa.
    private val proxyBankDao: ProxyBankDao? = null
) {
    companion object {
        const val MAX_OPEN_TABS = 10
        const val DEFAULT_HOME_URL = "https://duckduckgo.com"
    }

    val openTabs: Flow<List<TabProfileEntity>> = dao.observeOpenTabs()
    val archivedProfiles: Flow<List<TabProfileEntity>> = dao.observeArchivedProfiles()

    suspend fun loadExistingProfiles(): List<TabProfileEntity> {
        val existingOpen = dao.getOpenTabsSync()
        existingOpen.forEach { profile ->
            storageManager.ensureProfileDirectory(profile.profileDirName, profile.contextId)
        }
        purgeContextDiskArtifacts(targetContextId = null, wipeCaches = false)
        return existingOpen
    }

    suspend fun ensureInitialTab(): List<TabProfileEntity> {
        val existingOpen = loadExistingProfiles()
        if (existingOpen.isNotEmpty()) {
            return existingOpen
        }
        val created = createNewTab()
        return if (created != null) listOf(created) else emptyList()
    }

    suspend fun suggestNextSlotNumber(): Int {
        val allProfiles = dao.getAllProfilesSync()
        val usedSlots = allProfiles.map { it.slotNumber }.toSet()
        return (1..Int.MAX_VALUE).first { it !in usedSlots }
    }

    suspend fun createNewTab(initialUrl: String = DEFAULT_HOME_URL): TabProfileEntity? {
        val nextSlot = suggestNextSlotNumber()
        return createNewTabWithConfig(
            NewTabProfileConfig(
                label = "Contenedor $nextSlot",
                initialUrl = initialUrl
            )
        )
    }

    suspend fun createNewTabWithConfig(config: NewTabProfileConfig): TabProfileEntity? {
        val openTabs = dao.getOpenTabsSync()
        if (openTabs.size >= MAX_OPEN_TABS) return null

        val nextSlot = suggestNextSlotNumber()
        val tabId = "tab_$nextSlot"
        val uniqueSuffix = java.lang.Long.toString(System.currentTimeMillis(), 36) +
            kotlin.random.Random.nextInt(100, 999).toString(36)
        val uniqueContextId = "ctx_${nextSlot}_$uniqueSuffix"
        // URL de inicio del editor; si está vacía se respeta la URL
        // inicial heredada y, en su defecto, la página del buscador.
        val normalizedStartUrl = ProfileSettingsRules.normalizeStartUrl(config.startUrl)
        val normalizedUrl = when {
            normalizedStartUrl.isNotEmpty() -> normalizedStartUrl
            config.initialUrl.isNotBlank() ->
                ProfileSettingsRules.normalizeStartUrl(config.initialUrl)
            else -> config.searchEngine.homeUrl
        }

        val profile = TabProfileEntity(
            id = tabId,
            slotNumber = nextSlot,
            label = config.label.trim().ifEmpty { "Contenedor $nextSlot" },
            currentUrl = normalizedUrl,
            pageTitle = if (config.isIncognito) "Incógnito · Nueva pestaña" else "Nueva pestaña",
            contextId = uniqueContextId,
            profileDirName = tabId,
            proxyType = config.proxyConfig.type.name,
            proxyHost = config.proxyConfig.host.trim(),
            proxyPort = config.proxyConfig.port.coerceIn(0, 65535),
            proxyUsername = config.proxyConfig.username.trim(),
            proxyPassword = config.proxyConfig.password,
            isIncognito = config.isIncognito,
            devicePreset = config.devicePreset.name,
            customUserAgent = config.customUserAgent.trim(),
            localeCode = config.locale.code,
            timezoneOverride = config.timezoneOverride.trim(),
            antiFingerprint = config.antiFingerprint,
            blockWebRtc = config.blockWebRtc,
            fingerprintSeed = config.fingerprintSeed,
            folderName = ProfileOrganization.normalizeFolder(config.folderName),
            tagsCsv = ProfileOrganization.formatTags(config.tagsInput),
            statusLabel = ProfileOrganization.normalizeStatus(config.statusLabel),
            isPinned = config.isPinned,
            note = ProfileSettingsRules.normalizeNote(config.note),
            startUrl = normalizedStartUrl,
            searchEngine = config.searchEngine.name,
            saveHistory = config.saveHistory,
            isOpen = true,
            sortOrder = (openTabs.maxOfOrNull { it.sortOrder } ?: 0) + 1,
            lastAccessedAt = System.currentTimeMillis()
        )
        storageManager.ensureProfileDirectory(profile.profileDirName, profile.contextId)
        dao.upsert(profile)
        return profile
    }

    /**
     * Creates a child tab for target="_blank" / window.open(): a new tab
     * row that SHARES the source profile's contextId, proxy and device /
     * locale / timezone settings, so the new window keeps the same
     * container, cookies and routing as its opener instead of falling
     * into a different (possibly direct) profile. Only identity fields
     * (id, slot, thumbnail directory) are new. Returns null at the tab
     * limit; callers must then refuse the window, never reuse a tab from
     * another profile.
     */
    suspend fun createChildTab(source: TabProfileEntity, initialUrl: String): TabProfileEntity? {
        val openTabs = dao.getOpenTabsSync()
        if (openTabs.size >= MAX_OPEN_TABS) return null

        val nextSlot = suggestNextSlotNumber()
        val tabId = "tab_$nextSlot"
        // Re-read the source row: the caller may hold a stale snapshot, and
        // the child must inherit the proxy/config as currently stored.
        val freshSource = dao.getProfileById(source.id) ?: source
        val child = freshSource.copy(
            id = tabId,
            slotNumber = nextSlot,
            currentUrl = initialUrl.trim().ifEmpty { DEFAULT_HOME_URL },
            pageTitle = if (freshSource.isIncognito) "Incógnito · Nueva pestaña" else "Nueva pestaña",
            profileDirName = tabId,
            isOpen = true,
            sortOrder = (openTabs.maxOfOrNull { it.sortOrder } ?: 0) + 1,
            lastAccessedAt = System.currentTimeMillis(),
            cachedHealthJson = "",
            cachedHealthAt = 0L,
            // Hereda carpeta/etiquetas/estado del origen, pero no el
            // fijado: fijar es del perfil, no de cada pestaña hija.
            isPinned = false
        )
        storageManager.ensureProfileDirectory(child.profileDirName, child.contextId)
        dao.upsert(child)
        return child
    }

    /**
     * Clona un perfil: copia su configuración (proxy, dispositivo,
     * idioma, zona, incógnito, carpeta/etiquetas/estado) en un contenedor
     * NUEVO e independiente, con semilla nueva y sin fijar. No comparte
     * cookies, historial ni permisos con el origen y no clona la sesión
     * iniciada: al abrirlo arranca en la página de inicio, como un perfil
     * recién creado. Queda en disco (isOpen = false) para no consumir un
     * lugar del límite de pestañas abiertas; se abre con play/restaurar,
     * que sí respeta ese límite.
     */
    suspend fun cloneProfile(source: TabProfileEntity): TabProfileEntity? {
        // Re-read: el clon copia la configuración tal como está guardada.
        val freshSource = dao.getProfileById(source.id) ?: return null
        val nextSlot = suggestNextSlotNumber()
        val tabId = "tab_$nextSlot"
        val uniqueSuffix = java.lang.Long.toString(System.currentTimeMillis(), 36) +
            kotlin.random.Random.nextInt(100, 999).toString(36)
        val clone = freshSource.copy(
            id = tabId,
            slotNumber = nextSlot,
            label = ProfileOrganization.cloneLabel(freshSource.label),
            // El clon abre en la URL de inicio del origen (o su buscador),
            // no en la página que el origen tenga abierta.
            currentUrl = ProfileSettingsRules.resolveStartUrl(
                freshSource.startUrl,
                freshSource.toSearchEngine()
            ),
            pageTitle = if (freshSource.isIncognito) {
                "Incógnito · Nueva pestaña"
            } else {
                "Nueva pestaña"
            },
            contextId = "ctx_${nextSlot}_$uniqueSuffix",
            profileDirName = tabId,
            fingerprintSeed = kotlin.random.Random.nextInt(10000, 999999),
            isOpen = false,
            sortOrder = 0,
            lastAccessedAt = System.currentTimeMillis(),
            cachedHealthJson = "",
            cachedHealthAt = 0L,
            isPinned = false
        )
        storageManager.ensureProfileDirectory(clone.profileDirName, clone.contextId)
        dao.upsert(clone)
        return clone
    }

    /** Guarda carpeta/etiquetas/estado/fijado normalizados. */
    suspend fun updateOrganization(
        tabId: String,
        folderName: String,
        tagsInput: String,
        statusLabel: String,
        isPinned: Boolean
    ): TabProfileEntity? {
        val rows = dao.updateOrganization(
            id = tabId,
            folderName = ProfileOrganization.normalizeFolder(folderName),
            tagsCsv = ProfileOrganization.formatTags(tagsInput),
            statusLabel = ProfileOrganization.normalizeStatus(statusLabel),
            isPinned = isPinned
        )
        if (rows == 0) return null
        return dao.getProfileById(tabId)
    }

    /** True if another profile row still uses [contextId] (child tabs share it). */
    suspend fun hasOtherProfileWithContext(contextId: String, excludeTabId: String): Boolean =
        dao.getAllProfilesSync().any { it.id != excludeTabId && it.contextId == contextId }

    suspend fun updateNavigationState(
        tabId: String,
        url: String? = null,
        title: String? = null
    ) {
        // Partial atomic UPDATE: only navigation columns change, so this
        // can never revert a concurrent proxy/config or health write.
        dao.updateNavigationState(
            id = tabId,
            url = url?.takeIf { it.isNotBlank() && it != "about:blank" },
            title = title?.takeIf { it.isNotBlank() },
            lastAccessedAt = System.currentTimeMillis()
        )
    }

    suspend fun updateTabConfiguration(
        tabId: String,
        label: String,
        proxyConfig: ProxyConfig
    ): TabProfileEntity? {
        val current = dao.getProfileById(tabId) ?: return null
        val rows = dao.updateTabConfiguration(
            id = tabId,
            label = label.trim().ifEmpty { current.label },
            proxyType = proxyConfig.type.name,
            proxyHost = proxyConfig.host.trim(),
            proxyPort = proxyConfig.port.coerceIn(0, 65535),
            proxyUsername = proxyConfig.username.trim(),
            proxyPassword = proxyConfig.password,
            lastAccessedAt = System.currentTimeMillis()
        )
        if (rows == 0) return null
        return dao.getProfileById(tabId)
    }

    suspend fun updateFullTabConfiguration(
        tabId: String,
        config: NewTabProfileConfig
    ): TabProfileEntity? {
        val current = dao.getProfileById(tabId) ?: return null
        val rows = dao.updateFullTabConfiguration(
            id = tabId,
            label = config.label.trim().ifEmpty { current.label },
            proxyType = config.proxyConfig.type.name,
            proxyHost = config.proxyConfig.host.trim(),
            proxyPort = config.proxyConfig.port.coerceIn(0, 65535),
            proxyUsername = config.proxyConfig.username.trim(),
            proxyPassword = config.proxyConfig.password,
            isIncognito = config.isIncognito,
            devicePreset = config.devicePreset.name,
            customUserAgent = config.customUserAgent.trim(),
            localeCode = config.locale.code,
            timezoneOverride = config.timezoneOverride.trim(),
            antiFingerprint = config.antiFingerprint,
            blockWebRtc = config.blockWebRtc,
            fingerprintSeed = config.fingerprintSeed,
            note = ProfileSettingsRules.normalizeNote(config.note),
            folderName = ProfileOrganization.normalizeFolder(config.folderName),
            tagsCsv = ProfileOrganization.formatTags(config.tagsInput),
            statusLabel = ProfileOrganization.normalizeStatus(config.statusLabel),
            isPinned = config.isPinned,
            startUrl = ProfileSettingsRules.normalizeStartUrl(config.startUrl),
            searchEngine = config.searchEngine.name,
            saveHistory = config.saveHistory,
            lastAccessedAt = System.currentTimeMillis()
        )
        if (rows == 0) return null
        return dao.getProfileById(tabId)
    }

    suspend fun updateTimezoneAndLocale(
        tabId: String,
        timezoneOverride: String?,
        locale: ProfileLocale?
    ): TabProfileEntity? {
        val rows = dao.updateTimezoneAndLocale(
            id = tabId,
            timezoneOverride = timezoneOverride?.trim(),
            localeCode = locale?.code,
            lastAccessedAt = System.currentTimeMillis()
        )
        if (rows == 0) return null
        return dao.getProfileById(tabId)
    }

    suspend fun saveCachedHealth(
        tabId: String,
        healthJson: String,
        checkedAtMillis: Long
    ): TabProfileEntity? {
        val rows = dao.updateCachedHealth(tabId, healthJson, checkedAtMillis)
        if (rows == 0) return null
        return dao.getProfileById(tabId)
    }

    suspend fun getProfileById(tabId: String): TabProfileEntity? = dao.getProfileById(tabId)

    suspend fun closeTab(tabId: String, wipeData: Boolean): TabProfileEntity? {
        val profile = dao.getProfileById(tabId) ?: return null
        if (wipeData) {
            // El historial es del contenedor: solo se borra si ninguna
            // pestaña hermana sigue usando ese contextId.
            if (!hasOtherProfileWithContext(profile.contextId, profile.id)) {
                historyDao.deleteByContext(profile.contextId)
                sitePermissionDao?.deleteByContext(profile.contextId)
            }
            dao.deleteById(tabId)
            storageManager.deleteProfileDirectory(profile.profileDirName)
        } else {
            dao.updateIsOpen(tabId, isOpen = false, lastAccessedAt = System.currentTimeMillis())
        }
        return profile
    }

    suspend fun restoreArchivedProfile(tabId: String): TabProfileEntity? {
        if (dao.countOpenTabs() >= MAX_OPEN_TABS) return null
        val profile = dao.getProfileById(tabId) ?: return null
        val openTabs = dao.getOpenTabsSync()
        val rows = dao.restoreProfile(
            id = tabId,
            sortOrder = (openTabs.maxOfOrNull { it.sortOrder } ?: 0) + 1,
            lastAccessedAt = System.currentTimeMillis()
        )
        if (rows == 0) return null
        val restored = dao.getProfileById(tabId) ?: return null
        storageManager.ensureProfileDirectory(restored.profileDirName, restored.contextId)
        return restored
    }

    suspend fun deleteArchivedProfile(tabId: String): TabProfileEntity? {
        val profile = dao.getProfileById(tabId) ?: return null
        if (!hasOtherProfileWithContext(profile.contextId, profile.id)) {
            historyDao.deleteByContext(profile.contextId)
            sitePermissionDao?.deleteByContext(profile.contextId)
        }
        dao.deleteById(tabId)
        storageManager.deleteProfileDirectory(profile.profileDirName)
        return profile
    }

    suspend fun saveThumbnail(profileDirName: String, bitmap: Bitmap): Bitmap =
        storageManager.saveThumbnail(profileDirName, bitmap)

    suspend fun loadThumbnail(profileDirName: String): Bitmap? =
        storageManager.loadThumbnail(profileDirName)

    suspend fun renameTab(tabId: String, newLabel: String): TabProfileEntity? {
        val current = dao.getProfileById(tabId) ?: return null
        val rows = dao.updateLabel(
            id = tabId,
            label = newLabel.trim().ifEmpty { current.label },
            lastAccessedAt = System.currentTimeMillis()
        )
        if (rows == 0) return null
        return dao.getProfileById(tabId)
    }

    suspend fun clearTabTransientFiles(profileDirName: String, contextId: String) {
        storageManager.clearProfileTransientData(profileDirName, contextId)
    }

    // --- Historial por contenedor ---------------------------------------
    // Clave de aislamiento: contextId. Las pestañas hijas comparten
    // contenedor con su origen, así que comparten historial; perfiles
    // distintos jamás ven el historial de otro. También se registra en
    // perfiles incógnito (contenedor aislado que recuerda su estado para
    // identificarlo), con borrado fácil desde el menú Historial.

    fun observeHistory(contextId: String): Flow<List<HistoryEntryEntity>> =
        historyDao.observeHistory(contextId, HistoryRules.MAX_ENTRIES_PER_PROFILE)


    /**
     * Registra una visita http(s) sin duplicar la URL: si ya existe en el
     * contenedor actualiza fecha/título y suma visita solo fuera de la
     * ventana de ráfaga. Debe llamarse serializado (el ViewModel usa el
     * mismo Mutex que la navegación) para no pisar escrituras.
     */
    suspend fun recordHistoryVisit(tabId: String, url: String) {
        if (!HistoryRules.isRecordableUrl(url)) return
        val profile = dao.getProfileById(tabId) ?: return
        // Interruptor del editor: apagado = no se registra nada nuevo.
        // El historial anterior no se borra; eso sigue siendo la acción
        // explícita de la pantalla de historial.
        if (!profile.saveHistory) return
        val now = System.currentTimeMillis()
        val existing = historyDao.getByContextAndUrl(profile.contextId, url)
        if (existing == null) {
            val inserted = historyDao.insert(
                HistoryEntryEntity(
                    contextId = profile.contextId,
                    url = url,
                    title = "",
                    visitedAt = now,
                    visitCount = 1
                )
            )
            if (inserted != -1L) {
                historyDao.prune(profile.contextId, HistoryRules.MAX_ENTRIES_PER_PROFILE)
            }
        } else {
            historyDao.updateVisit(
                id = existing.id,
                title = "",
                visitedAt = now,
                countDelta = if (HistoryRules.shouldCountVisit(existing.visitedAt, now)) 1 else 0
            )
        }
    }

    suspend fun updateHistoryTitle(tabId: String, url: String, title: String) {
        if (!HistoryRules.isRecordableUrl(url) || title.isBlank()) return
        val profile = dao.getProfileById(tabId) ?: return
        if (!profile.saveHistory) return
        historyDao.updateTitle(profile.contextId, url, title.trim())
    }

    suspend fun deleteHistoryEntry(entryId: Long) {
        historyDao.deleteById(entryId)
    }

    /** Borrado explícito desde la pantalla de historial del contenedor. */
    suspend fun clearHistory(contextId: String) {
        historyDao.deleteByContext(contextId)
    }

    /**
     * Limpiar datos de la pestaña también borra el historial, salvo que una
     * pestaña hermana comparta el contenedor (su historial es el mismo).
     */
    suspend fun clearHistoryForTab(tab: TabProfileEntity) {
        if (!hasOtherProfileWithContext(tab.contextId, tab.id)) {
            historyDao.deleteByContext(tab.contextId)
            // Limpiar datos del contenedor también olvida los permisos
            // recordados: la próxima petición vuelve a preguntar.
            sitePermissionDao?.deleteByContext(tab.contextId)
        }
    }

    /**
     * Decisión recordada de un permiso para contenedor+origen, o null si
     * no hay ninguna (hay que preguntar; deny-by-default).
     */
    suspend fun storedSitePermission(
        contextId: String,
        origin: String,
        permissionKey: String
    ): Boolean? = sitePermissionDao?.getAllowed(contextId, origin, permissionKey)

    /** Guarda "permitir siempre" / "bloquear" para contenedor+origen. */
    suspend fun rememberSitePermission(
        contextId: String,
        origin: String,
        permissionKey: String,
        allowed: Boolean
    ) {
        sitePermissionDao?.upsert(
            SitePermissionEntity(
                contextId = contextId,
                origin = origin,
                permission = permissionKey,
                allowed = allowed,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun getAllContextIds(): Set<String> =
        dao.getAllProfilesSync().map { it.contextId }.toSet()

    suspend fun purgeContextDiskArtifacts(
        targetContextId: String?,
        wipeCaches: Boolean
    ): Long {
        val activeContexts = getAllContextIds()
        return storageManager.purgeContextDiskArtifacts(
            targetContextId = targetContextId,
            activeContextIds = activeContexts,
            wipeCaches = wipeCaches
        )
    }

    // --- Banco de proxies ---------------------------------------------
    // Copias independientes de los perfiles: borrar del banco no afecta
    // a perfiles que ya usan ese proxy.

    val savedProxies: Flow<List<SavedProxyEntity>> =
        proxyBankDao?.observeAll() ?: flowOf(emptyList())

    /** Guarda uno nuevo; false si ya existía un duplicado. */
    suspend fun addSavedProxy(entry: SavedProxyEntity): Boolean {
        val dao = proxyBankDao ?: return false
        val now = System.currentTimeMillis()
        return dao.insert(
            entry.copy(id = 0, createdAt = now, updatedAt = now)
        ) != -1L
    }

    /** Importa la vista previa confirmada; devuelve cuántos entraron. */
    suspend fun importSavedProxies(entries: List<SavedProxyEntity>): Int {
        val dao = proxyBankDao ?: return 0
        var inserted = 0
        entries.forEach { entry ->
            if (dao.insert(entry.copy(id = 0)) != -1L) inserted++
        }
        return inserted
    }

    suspend fun updateSavedProxy(entry: SavedProxyEntity): Boolean {
        val dao = proxyBankDao ?: return false
        // Si la edición choca con otro duplicado, el índice único lanza;
        // se reporta como no guardado en vez de crashear.
        return try {
            dao.update(
                id = entry.id,
                label = entry.label,
                proxyType = entry.proxyType,
                host = entry.host,
                port = entry.port,
                username = entry.username,
                password = entry.password,
                updatedAt = System.currentTimeMillis()
            ) > 0
        } catch (e: android.database.sqlite.SQLiteConstraintException) {
            false
        }
    }

    suspend fun deleteSavedProxy(id: Long) {
        proxyBankDao?.deleteById(id)
    }

    fun getProfileDirectory(profileDirName: String): File =
        storageManager.getProfileDirectory(profileDirName)
}


