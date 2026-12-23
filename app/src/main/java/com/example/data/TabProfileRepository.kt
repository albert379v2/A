package com.example.data

import android.graphics.Bitmap
import kotlinx.coroutines.flow.Flow
import java.io.File

class TabProfileRepository(
    private val dao: TabProfileDao,
    val storageManager: ProfileStorageManager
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
        val normalizedUrl = config.initialUrl.trim().let { raw ->
            when {
                raw.isEmpty() -> DEFAULT_HOME_URL
                raw.startsWith("http://", ignoreCase = true) ||
                    raw.startsWith("https://", ignoreCase = true) -> raw
                else -> "https://$raw"
            }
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
        val child = source.copy(
            id = tabId,
            slotNumber = nextSlot,
            currentUrl = initialUrl.trim().ifEmpty { DEFAULT_HOME_URL },
            pageTitle = if (source.isIncognito) "Incógnito · Nueva pestaña" else "Nueva pestaña",
            profileDirName = tabId,
            isOpen = true,
            sortOrder = (openTabs.maxOfOrNull { it.sortOrder } ?: 0) + 1,
            lastAccessedAt = System.currentTimeMillis(),
            cachedHealthJson = "",
            cachedHealthAt = 0L
        )
        storageManager.ensureProfileDirectory(child.profileDirName, child.contextId)
        dao.upsert(child)
        return child
    }

    /** True if another profile row still uses [contextId] (child tabs share it). */
    suspend fun hasOtherProfileWithContext(contextId: String, excludeTabId: String): Boolean =
        dao.getAllProfilesSync().any { it.id != excludeTabId && it.contextId == contextId }

    suspend fun updateNavigationState(
        tabId: String,
        url: String? = null,
        title: String? = null
    ) {
        val current = dao.getProfileById(tabId) ?: return
        val updated = current.copy(
            currentUrl = url?.takeIf { it.isNotBlank() && it != "about:blank" } ?: current.currentUrl,
            pageTitle = title?.takeIf { it.isNotBlank() } ?: current.pageTitle,
            lastAccessedAt = System.currentTimeMillis()
        )
        dao.upsert(updated)
    }

    suspend fun updateTabConfiguration(
        tabId: String,
        label: String,
        proxyConfig: ProxyConfig
    ): TabProfileEntity? {
        val current = dao.getProfileById(tabId) ?: return null
        val sanitizedLabel = label.trim().ifEmpty { current.label }
        val updated = current.copy(
            label = sanitizedLabel,
            proxyType = proxyConfig.type.name,
            proxyHost = proxyConfig.host.trim(),
            proxyPort = proxyConfig.port.coerceIn(0, 65535),
            proxyUsername = proxyConfig.username.trim(),
            proxyPassword = proxyConfig.password,
            lastAccessedAt = System.currentTimeMillis()
        )
        dao.upsert(updated)
        return updated
    }

    suspend fun updateFullTabConfiguration(
        tabId: String,
        config: NewTabProfileConfig
    ): TabProfileEntity? {
        val current = dao.getProfileById(tabId) ?: return null
        val sanitizedLabel = config.label.trim().ifEmpty { current.label }
        val updated = current.copy(
            label = sanitizedLabel,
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
            lastAccessedAt = System.currentTimeMillis()
        )
        dao.upsert(updated)
        return updated
    }

    suspend fun updateTimezoneAndLocale(
        tabId: String,
        timezoneOverride: String?,
        locale: ProfileLocale?
    ): TabProfileEntity? {
        val current = dao.getProfileById(tabId) ?: return null
        val updated = current.copy(
            timezoneOverride = timezoneOverride?.trim() ?: current.timezoneOverride,
            localeCode = locale?.code ?: current.localeCode,
            lastAccessedAt = System.currentTimeMillis()
        )
        dao.upsert(updated)
        return updated
    }

    suspend fun saveCachedHealth(
        tabId: String,
        healthJson: String,
        checkedAtMillis: Long
    ): TabProfileEntity? {
        val current = dao.getProfileById(tabId) ?: return null
        val updated = current.copy(
            cachedHealthJson = healthJson,
            cachedHealthAt = checkedAtMillis
        )
        dao.upsert(updated)
        return updated
    }

    suspend fun getProfileById(tabId: String): TabProfileEntity? = dao.getProfileById(tabId)

    suspend fun closeTab(tabId: String, wipeData: Boolean): TabProfileEntity? {
        val profile = dao.getProfileById(tabId) ?: return null
        if (wipeData) {
            dao.deleteById(tabId)
            storageManager.deleteProfileDirectory(profile.profileDirName)
        } else {
            dao.upsert(profile.copy(isOpen = false, lastAccessedAt = System.currentTimeMillis()))
        }
        return profile
    }

    suspend fun restoreArchivedProfile(tabId: String): TabProfileEntity? {
        if (dao.countOpenTabs() >= MAX_OPEN_TABS) return null
        val profile = dao.getProfileById(tabId) ?: return null
        val openTabs = dao.getOpenTabsSync()
        val restored = profile.copy(
            isOpen = true,
            sortOrder = (openTabs.maxOfOrNull { it.sortOrder } ?: 0) + 1,
            lastAccessedAt = System.currentTimeMillis()
        )
        storageManager.ensureProfileDirectory(restored.profileDirName, restored.contextId)
        dao.upsert(restored)
        return restored
    }

    suspend fun deleteArchivedProfile(tabId: String): TabProfileEntity? {
        val profile = dao.getProfileById(tabId) ?: return null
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
        val sanitized = newLabel.trim().ifEmpty { current.label }
        val updated = current.copy(
            label = sanitized,
            lastAccessedAt = System.currentTimeMillis()
        )
        dao.upsert(updated)
        return updated
    }

    suspend fun clearTabTransientFiles(profileDirName: String, contextId: String) {
        storageManager.clearProfileTransientData(profileDirName, contextId)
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

    fun getProfileDirectory(profileDirName: String): File =
        storageManager.getProfileDirectory(profileDirName)
}

