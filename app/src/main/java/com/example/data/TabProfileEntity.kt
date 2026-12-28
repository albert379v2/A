package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "tab_profiles")
data class TabProfileEntity(
    @PrimaryKey val id: String,
    val slotNumber: Int,
    val label: String,
    val currentUrl: String,
    val pageTitle: String,
    val contextId: String,
    val profileDirName: String,
    val proxyType: String = ProxyType.DIRECT.name,
    val proxyHost: String = "",
    val proxyPort: Int = 0,
    val proxyUsername: String = "",
    val proxyPassword: String = "",
    val isIncognito: Boolean = false,
    val devicePreset: String = DevicePreset.NATIVE.name,
    val customUserAgent: String = "",
    val localeCode: String = ProfileLocale.ES_ES.code,
    val timezoneOverride: String = "",
    val antiFingerprint: Boolean = true,
    val blockWebRtc: Boolean = true,
    val fingerprintSeed: Int = 424242,
    val isOpen: Boolean = true,
    val sortOrder: Int = 0,
    val lastAccessedAt: Long = System.currentTimeMillis(),
    val cachedHealthJson: String = "",
    val cachedHealthAt: Long = 0L,
    // Organización de la lista de perfiles (rediseño PR 1): carpeta libre
    // opcional, etiquetas separadas por comas, estado corto y fijado.
    // Solo presentación/orden; no afectan contenedor, proxy ni sesión.
    val folderName: String = "",
    val tagsCsv: String = "",
    val statusLabel: String = "",
    val isPinned: Boolean = false,
    // Editor por secciones (rediseño PR 2): nota libre, URL de inicio
    // (vacía = página del buscador), buscador del omnibox y si se
    // registra historial nuevo. Defaults = comportamiento anterior.
    val note: String = "",
    val startUrl: String = "",
    val searchEngine: String = SearchEngine.DUCKDUCKGO.name,
    val saveHistory: Boolean = true
) {
    fun toProxyConfig(): ProxyConfig = ProxyConfig(
        type = ProxyType.fromString(proxyType),
        host = proxyHost,
        port = proxyPort,
        username = proxyUsername,
        password = proxyPassword
    )

    fun toDevicePreset(): DevicePreset = DevicePreset.fromString(devicePreset)

    fun toProfileLocale(): ProfileLocale = ProfileLocale.fromCode(localeCode)

    fun toSearchEngine(): SearchEngine = SearchEngine.fromString(searchEngine)

    fun resolvedUserAgent(): String {
        val preset = toDevicePreset()
        return when (preset) {
            DevicePreset.NATIVE -> ""
            DevicePreset.CUSTOM -> customUserAgent.trim()
            else -> preset.userAgent
        }
    }
}
