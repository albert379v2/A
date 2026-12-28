package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TabProfileDao {
    @Query("SELECT * FROM tab_profiles WHERE isOpen = 1 ORDER BY sortOrder ASC")
    fun observeOpenTabs(): Flow<List<TabProfileEntity>>

    @Query("SELECT * FROM tab_profiles WHERE isOpen = 0 ORDER BY lastAccessedAt DESC")
    fun observeArchivedProfiles(): Flow<List<TabProfileEntity>>

    @Query("SELECT * FROM tab_profiles WHERE isOpen = 1 ORDER BY sortOrder ASC")
    suspend fun getOpenTabsSync(): List<TabProfileEntity>

    @Query("SELECT * FROM tab_profiles")
    suspend fun getAllProfilesSync(): List<TabProfileEntity>

    @Query("SELECT * FROM tab_profiles WHERE id = :id LIMIT 1")
    suspend fun getProfileById(id: String): TabProfileEntity?

    @Query("SELECT COUNT(*) FROM tab_profiles WHERE isOpen = 1")
    suspend fun countOpenTabs(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: TabProfileEntity)

    // --- Partial updates -------------------------------------------------
    // Each query touches ONLY its own columns, atomically in SQLite.
    // A navigation write can therefore never revert a proxy/config edit
    // (or cached health) that landed while it was in flight, and vice
    // versa -- the old read-copy-upsert of the whole entity could.
    // All return the number of rows updated (0 = profile was deleted).

    /** Null [url]/[title] keeps the stored value. */
    @Query(
        "UPDATE tab_profiles SET " +
            "currentUrl = COALESCE(:url, currentUrl), " +
            "pageTitle = COALESCE(:title, pageTitle), " +
            "lastAccessedAt = :lastAccessedAt " +
            "WHERE id = :id"
    )
    suspend fun updateNavigationState(
        id: String,
        url: String?,
        title: String?,
        lastAccessedAt: Long
    ): Int

    @Query(
        "UPDATE tab_profiles SET cachedHealthJson = :healthJson, " +
            "cachedHealthAt = :checkedAtMillis WHERE id = :id"
    )
    suspend fun updateCachedHealth(id: String, healthJson: String, checkedAtMillis: Long): Int

    @Query(
        "UPDATE tab_profiles SET label = :label, proxyType = :proxyType, " +
            "proxyHost = :proxyHost, proxyPort = :proxyPort, " +
            "proxyUsername = :proxyUsername, proxyPassword = :proxyPassword, " +
            "lastAccessedAt = :lastAccessedAt WHERE id = :id"
    )
    suspend fun updateTabConfiguration(
        id: String,
        label: String,
        proxyType: String,
        proxyHost: String,
        proxyPort: Int,
        proxyUsername: String,
        proxyPassword: String,
        lastAccessedAt: Long
    ): Int

    @Query(
        "UPDATE tab_profiles SET label = :label, proxyType = :proxyType, " +
            "proxyHost = :proxyHost, proxyPort = :proxyPort, " +
            "proxyUsername = :proxyUsername, proxyPassword = :proxyPassword, " +
            "isIncognito = :isIncognito, devicePreset = :devicePreset, " +
            "customUserAgent = :customUserAgent, localeCode = :localeCode, " +
            "timezoneOverride = :timezoneOverride, " +
            "antiFingerprint = :antiFingerprint, blockWebRtc = :blockWebRtc, " +
            "fingerprintSeed = :fingerprintSeed, note = :note, " +
            "folderName = :folderName, tagsCsv = :tagsCsv, " +
            "statusLabel = :statusLabel, isPinned = :isPinned, " +
            "startUrl = :startUrl, searchEngine = :searchEngine, " +
            "saveHistory = :saveHistory, " +
            "lastAccessedAt = :lastAccessedAt WHERE id = :id"
    )
    suspend fun updateFullTabConfiguration(
        id: String,
        label: String,
        proxyType: String,
        proxyHost: String,
        proxyPort: Int,
        proxyUsername: String,
        proxyPassword: String,
        isIncognito: Boolean,
        devicePreset: String,
        customUserAgent: String,
        localeCode: String,
        timezoneOverride: String,
        antiFingerprint: Boolean,
        blockWebRtc: Boolean,
        fingerprintSeed: Int,
        note: String,
        folderName: String,
        tagsCsv: String,
        statusLabel: String,
        isPinned: Boolean,
        startUrl: String,
        searchEngine: String,
        saveHistory: Boolean,
        lastAccessedAt: Long
    ): Int

    /** Null [timezoneOverride]/[localeCode] keeps the stored value. */
    @Query(
        "UPDATE tab_profiles SET " +
            "timezoneOverride = COALESCE(:timezoneOverride, timezoneOverride), " +
            "localeCode = COALESCE(:localeCode, localeCode), " +
            "lastAccessedAt = :lastAccessedAt WHERE id = :id"
    )
    suspend fun updateTimezoneAndLocale(
        id: String,
        timezoneOverride: String?,
        localeCode: String?,
        lastAccessedAt: Long
    ): Int

    @Query(
        "UPDATE tab_profiles SET label = :label, " +
            "lastAccessedAt = :lastAccessedAt WHERE id = :id"
    )
    suspend fun updateLabel(id: String, label: String, lastAccessedAt: Long): Int

    @Query(
        "UPDATE tab_profiles SET isOpen = :isOpen, " +
            "lastAccessedAt = :lastAccessedAt WHERE id = :id"
    )
    suspend fun updateIsOpen(id: String, isOpen: Boolean, lastAccessedAt: Long): Int

    @Query(
        "UPDATE tab_profiles SET isOpen = 1, sortOrder = :sortOrder, " +
            "lastAccessedAt = :lastAccessedAt WHERE id = :id"
    )
    suspend fun restoreProfile(id: String, sortOrder: Int, lastAccessedAt: Long): Int

    /**
     * Organización de la lista (carpeta/etiquetas/estado/fijado). No toca
     * lastAccessedAt: organizar no debe reordenar los perfiles en disco.
     */
    @Query(
        "UPDATE tab_profiles SET folderName = :folderName, " +
            "tagsCsv = :tagsCsv, statusLabel = :statusLabel, " +
            "isPinned = :isPinned WHERE id = :id"
    )
    suspend fun updateOrganization(
        id: String,
        folderName: String,
        tagsCsv: String,
        statusLabel: String,
        isPinned: Boolean
    ): Int

    @Query("DELETE FROM tab_profiles WHERE id = :id")
    suspend fun deleteById(id: String)
}
