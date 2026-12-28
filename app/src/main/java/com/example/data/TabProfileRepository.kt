package com.example.data

import android.graphics.Bitmap
import kotlinx.coroutines.ensureActive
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
    private val proxyBankDao: ProxyBankDao? = null,
    // Opcionales como los anteriores: la app siempre los pasa. Sin ellos
    // no hay marcadores ni sesiones anteriores (listas vacías).
    private val bookmarkDao: BookmarkDao? = null,
    private val profileSessionDao: ProfileSessionDao? = null,
    // Opcional como los anteriores: la app siempre lo pasa. Sin él no
    // hay plantillas (lista vacía y guardar no hace nada).
    private val profileTemplateDao: ProfileTemplateDao? = null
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

        val profile = profileFromConfig(
            config = config,
            slotNumber = suggestNextSlotNumber(),
            isOpen = true,
            sortOrder = (openTabs.maxOfOrNull { it.sortOrder } ?: 0) + 1
        )
        storageManager.ensureProfileDirectory(profile.profileDirName, profile.contextId)
        dao.upsert(profile)
        return profile
    }

    /**
     * Fila de perfil nuevo desde una configuración: identidad propia
     * (id por slot, contextId único, directorio propio) y campos
     * normalizados igual que en el editor. No guarda nada: quien llama
     * crea el directorio y hace upsert. [isOpen] false = queda en disco
     * sin consumir límite de pestañas (clon y lote).
     */
    private fun profileFromConfig(
        config: NewTabProfileConfig,
        slotNumber: Int,
        isOpen: Boolean,
        sortOrder: Int
    ): TabProfileEntity {
        val tabId = "tab_$slotNumber"
        val uniqueSuffix = java.lang.Long.toString(System.currentTimeMillis(), 36) +
            kotlin.random.Random.nextInt(100, 999).toString(36)
        // URL de inicio del editor; si está vacía se respeta la URL
        // inicial heredada y, en su defecto, la página del buscador.
        val normalizedStartUrl = ProfileSettingsRules.normalizeStartUrl(config.startUrl)
        val normalizedUrl = when {
            normalizedStartUrl.isNotEmpty() -> normalizedStartUrl
            config.initialUrl.isNotBlank() ->
                ProfileSettingsRules.normalizeStartUrl(config.initialUrl)
            else -> config.searchEngine.homeUrl
        }
        return TabProfileEntity(
            id = tabId,
            slotNumber = slotNumber,
            label = config.label.trim().ifEmpty { "Contenedor $slotNumber" },
            currentUrl = normalizedUrl,
            pageTitle = if (config.isIncognito) "Incógnito · Nueva pestaña" else "Nueva pestaña",
            contextId = "ctx_${slotNumber}_$uniqueSuffix",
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
            isOpen = isOpen,
            sortOrder = sortOrder,
            lastAccessedAt = System.currentTimeMillis()
        )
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
            // pestaña hermana sigue usando ese contextId. Marcadores y
            // sesiones anteriores siguen la misma regla.
            if (!hasOtherProfileWithContext(profile.contextId, profile.id)) {
                historyDao.deleteByContext(profile.contextId)
                sitePermissionDao?.deleteByContext(profile.contextId)
                bookmarkDao?.deleteByContext(profile.contextId)
                profileSessionDao?.deleteByContext(profile.contextId)
            }
            dao.deleteById(tabId)
            storageManager.deleteProfileDirectory(profile.profileDirName)
        } else {
            // Archivar guarda una instantánea de sesión anterior (página
            // principal recordada), salvo que guardar historial esté
            // apagado en el perfil.
            recordSessionSnapshot(profile)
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
            bookmarkDao?.deleteByContext(profile.contextId)
            profileSessionDao?.deleteByContext(profile.contextId)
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
            // Las sesiones anteriores son historial: se van con él. Los
            // marcadores no: limpiar datos no es borrar el perfil.
            profileSessionDao?.deleteByContext(tab.contextId)
            // Limpiar datos del contenedor también olvida los permisos
            // recordados: la próxima petición vuelve a preguntar.
            sitePermissionDao?.deleteByContext(tab.contextId)
        }
    }


    // --- Marcadores y sesiones anteriores por contenedor ---------------
    // Misma clave de aislamiento que el historial: contextId. La hija
    // comparte con su origen; otro perfil jamás los ve.

    fun observeBookmarks(contextId: String): Flow<List<BookmarkEntity>> =
        bookmarkDao?.observeBookmarks(contextId) ?: flowOf(emptyList())

    /**
     * Agrega la página como marcador del contenedor del perfil.
     * Devuelve false si la URL no es http(s) o ya estaba marcada.
     */
    suspend fun addBookmark(tabId: String, url: String, title: String): Boolean {
        val bookmarks = bookmarkDao ?: return false
        if (!ProfileLibraryRules.isBookmarkableUrl(url)) return false
        val profile = dao.getProfileById(tabId) ?: return false
        return bookmarks.insert(
            BookmarkEntity(
                contextId = profile.contextId,
                url = url.trim(),
                title = title.trim(),
                createdAt = System.currentTimeMillis()
            )
        ) != -1L
    }

    suspend fun deleteBookmark(bookmarkId: Long) {
        bookmarkDao?.deleteById(bookmarkId)
    }

    fun observeSessions(contextId: String): Flow<List<ProfileSessionEntity>> =
        profileSessionDao?.observeSessions(
            contextId,
            ProfileLibraryRules.MAX_SESSIONS_PER_PROFILE
        ) ?: flowOf(emptyList())

    /**
     * Instantánea de sesión anterior al archivar: fecha, título y URL
     * principal recordados. No serializa SessionState ni cookies;
     * restaurar abre esa URL en el perfil. Si guardar historial está
     * apagado no se guarda nada nuevo. Archivar dos veces la misma
     * página solo actualiza la fecha de la última instantánea.
     */
    suspend fun recordSessionSnapshot(profile: TabProfileEntity): Boolean {
        val sessions = profileSessionDao ?: return false
        if (!profile.saveHistory) return false
        val url = profile.currentUrl.trim()
        if (!ProfileLibraryRules.isBookmarkableUrl(url)) return false
        val now = System.currentTimeMillis()
        val latest = sessions.latest(profile.contextId)
        if (latest != null && latest.url == url) {
            sessions.touch(latest.id, profile.pageTitle.trim(), now)
        } else {
            sessions.insert(
                ProfileSessionEntity(
                    contextId = profile.contextId,
                    url = url,
                    title = profile.pageTitle.trim(),
                    closedAt = now
                )
            )
            sessions.prune(
                profile.contextId,
                ProfileLibraryRules.MAX_SESSIONS_PER_PROFILE
            )
        }
        return true
    }

    suspend fun deleteSession(sessionId: Long) {
        profileSessionDao?.deleteById(sessionId)
    }

    /** Borrado explícito de todas las sesiones anteriores del contenedor. */
    suspend fun clearSessions(contextId: String) {
        profileSessionDao?.deleteByContext(contextId)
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

    // --- Plantillas de perfil y creación en lote -----------------------
    // La plantilla es solo configuración base con nombre: sin proxy,
    // semilla, contenedor ni sesión. Cada perfil del lote nace en disco
    // (isOpen = false) con identidad propia y no consume el límite de
    // pestañas abiertas; abrirlo respeta ese límite como cualquier
    // restauración.

    val profileTemplates: Flow<List<ProfileTemplateEntity>> =
        profileTemplateDao?.observeAll() ?: flowOf(emptyList())

    /**
     * Guarda la plantilla; si ya existe una con ese nombre la actualiza
     * (guardar dos veces con el mismo nombre es "reemplazar la base").
     * Devuelve la plantilla guardada o null sin DAO/nombre vacío.
     */
    suspend fun saveTemplate(
        template: ProfileTemplateEntity
    ): ProfileTemplateEntity? {
        val dao = profileTemplateDao ?: return null
        val name = ProfileTemplateRules.normalizeTemplateName(template.name)
        if (name.isEmpty()) return null
        val now = System.currentTimeMillis()
        val normalized = template.copy(
            name = name,
            note = ProfileSettingsRules.normalizeNote(template.note),
            folderName = ProfileOrganization.normalizeFolder(template.folderName),
            tagsCsv = ProfileOrganization.formatTags(template.tagsCsv),
            statusLabel = ProfileOrganization.normalizeStatus(template.statusLabel),
            startUrl = ProfileSettingsRules.normalizeStartUrl(template.startUrl),
            updatedAt = now
        )
        val existing = dao.getByName(name)
        return if (existing == null) {
            val id = dao.insert(normalized.copy(id = 0, createdAt = now))
            if (id == -1L) null else dao.getByName(name)
        } else {
            dao.update(
                id = existing.id,
                namePattern = normalized.namePattern,
                devicePreset = normalized.devicePreset,
                customUserAgent = normalized.customUserAgent,
                localeCode = normalized.localeCode,
                timezoneOverride = normalized.timezoneOverride,
                isIncognito = normalized.isIncognito,
                antiFingerprint = normalized.antiFingerprint,
                blockWebRtc = normalized.blockWebRtc,
                note = normalized.note,
                folderName = normalized.folderName,
                tagsCsv = normalized.tagsCsv,
                statusLabel = normalized.statusLabel,
                startUrl = normalized.startUrl,
                searchEngine = normalized.searchEngine,
                saveHistory = normalized.saveHistory,
                proxyAssignmentMode = normalized.proxyAssignmentMode,
                sameProxyId = normalized.sameProxyId,
                updatedAt = now
            )
            dao.getByName(name)
        }
    }

    /** Guarda la configuración de un perfil existente como plantilla. */
    suspend fun saveTemplateFromProfile(
        profile: TabProfileEntity,
        templateName: String
    ): ProfileTemplateEntity? {
        // Re-read: la plantilla copia la configuración tal como está
        // guardada, no una foto vieja de la lista.
        val fresh = dao.getProfileById(profile.id) ?: return null
        return saveTemplate(
            ProfileTemplateRules.templateFromProfile(fresh, templateName)
        )
    }

    suspend fun deleteTemplate(templateId: Long) {
        profileTemplateDao?.deleteById(templateId)
    }

    /**
     * Crea [assignments].size perfiles en disco desde la plantilla, en
     * orden y uno por uno. [assignments] ya viene validado por
     * [ProfileTemplateRules.planProxies] (null = directo): aquí no se
     * decide el reparto ni se crea nada si el plan era error.
     *
     * Si [autodetect] no es null y el perfil lleva proxy, se consulta la
     * salida a través de ESE proxy (la función que pasa el ViewModel
     * nunca conecta directo) y se aplican zona/idioma detectados. Si
     * falla, el perfil se crea igual con lo de la plantilla y su nombre
     * queda en [BatchCreateResult.autodetectFailedLabels]: un proxy
     * caído no bloquea todo el lote.
     *
     * Cancelar la corrutina detiene el lote entre perfiles; los ya
     * creados quedan creados (el progreso ya lo contó).
     */
    suspend fun createProfilesFromTemplate(
        template: ProfileTemplateEntity,
        namePattern: String,
        assignments: List<ProxyConfig?>,
        autodetect: (suspend (ProxyConfig) -> Result<BatchAutodetectOutcome>)? = null,
        onProgress: (done: Int, total: Int, label: String) -> Unit = { _, _, _ -> }
    ): BatchCreateResult {
        require(assignments.isNotEmpty()) { "El lote no puede estar vacío." }
        require(assignments.size <= ProfileTemplateRules.MAX_BATCH_SIZE) {
            "Máximo ${ProfileTemplateRules.MAX_BATCH_SIZE} perfiles por lote."
        }
        val usedSeeds = dao.getAllProfilesSync()
            .map { it.fingerprintSeed }
            .toMutableSet()
        val created = mutableListOf<String>()
        val autodetectFailed = mutableListOf<String>()

        assignments.forEachIndexed { index, proxy ->
            kotlinx.coroutines.currentCoroutineContext()
                .ensureActive()
            val label = ProfileTemplateRules.labelFor(namePattern, index + 1)
            var timezone = template.timezoneOverride
            var locale = template.toProfileLocale()
            if (autodetect != null && proxy != null && proxy.isConfigured) {
                val detected = autodetect(proxy)
                val outcome = detected.getOrNull()
                if (outcome == null) {
                    autodetectFailed += label
                } else {
                    if (outcome.timezoneOverride.isNotBlank()) {
                        timezone = outcome.timezoneOverride
                    }
                    outcome.locale?.let { locale = it }
                }
            }
            var seed = kotlin.random.Random.nextInt(10000, 999999)
            while (!usedSeeds.add(seed)) {
                seed = kotlin.random.Random.nextInt(10000, 999999)
            }
            val config = ProfileTemplateRules.configFor(
                template = template,
                label = label,
                proxy = proxy,
                fingerprintSeed = seed,
                timezoneOverride = timezone,
                locale = locale
            )
            val profile = profileFromConfig(
                config = config,
                slotNumber = suggestNextSlotNumber(),
                isOpen = false,
                sortOrder = 0
            )
            storageManager.ensureProfileDirectory(
                profile.profileDirName,
                profile.contextId
            )
            dao.upsert(profile)
            created += profile.label
            onProgress(created.size, assignments.size, profile.label)
        }
        return BatchCreateResult(
            createdLabels = created,
            autodetectFailedLabels = autodetectFailed
        )
    }

    fun getProfileDirectory(profileDirName: String): File =
        storageManager.getProfileDirectory(profileDirName)
}


