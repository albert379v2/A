package com.example.data

import kotlin.random.Random

enum class DevicePreset(
    val displayName: String,
    val shortBadge: String,
    val userAgent: String,
    val platform: String,
    val hardwareConcurrency: Int,
    val deviceMemoryGb: Int,
    val webglVendor: String,
    val webglRenderer: String,
    val screenWidth: Int,
    val screenHeight: Int,
    val pixelRatio: Float
) {
    NATIVE(
        displayName = "Nativo (Snapdragon 870 · Firefox real)",
        shortBadge = "Nativo",
        userAgent = "",
        platform = "",
        hardwareConcurrency = 0,
        deviceMemoryGb = 0,
        webglVendor = "",
        webglRenderer = "",
        screenWidth = 0,
        screenHeight = 0,
        pixelRatio = 0f
    ),
    POCO_F3(
        displayName = "POCO F3 · SD 870 · Firefox 143 (Android 13)",
        shortBadge = "POCO F3",
        userAgent = "Mozilla/5.0 (Android 13; Mobile; rv:143.0) Gecko/143.0 Firefox/143.0",
        platform = "",
        hardwareConcurrency = 8,
        deviceMemoryGb = 0,
        webglVendor = "Qualcomm",
        webglRenderer = "Adreno (TM) 650",
        screenWidth = 393,
        screenHeight = 873,
        pixelRatio = 2.75f
    ),
    POCO_F4(
        displayName = "POCO F4 · SD 870 · Firefox 143 (Android 14)",
        shortBadge = "POCO F4",
        userAgent = "Mozilla/5.0 (Android 14; Mobile; rv:143.0) Gecko/143.0 Firefox/143.0",
        platform = "",
        hardwareConcurrency = 8,
        deviceMemoryGb = 0,
        webglVendor = "Qualcomm",
        webglRenderer = "Adreno (TM) 650",
        screenWidth = 393,
        screenHeight = 873,
        pixelRatio = 3.0f
    ),
    XIAOMI_12X(
        displayName = "Xiaomi 12X · SD 870 · Firefox 143 (Android 13)",
        shortBadge = "Xiaomi 12X",
        userAgent = "Mozilla/5.0 (Android 13; Mobile; rv:143.0) Gecko/143.0 Firefox/143.0",
        platform = "",
        hardwareConcurrency = 8,
        deviceMemoryGb = 0,
        webglVendor = "Qualcomm",
        webglRenderer = "Adreno (TM) 650",
        screenWidth = 360,
        screenHeight = 800,
        pixelRatio = 3.0f
    ),
    ONEPLUS_9R(
        displayName = "OnePlus 9R · SD 870 · Firefox 143 (Android 14)",
        shortBadge = "OnePlus 9R",
        userAgent = "Mozilla/5.0 (Android 14; Mobile; rv:143.0) Gecko/143.0 Firefox/143.0",
        platform = "",
        hardwareConcurrency = 8,
        deviceMemoryGb = 0,
        webglVendor = "Qualcomm",
        webglRenderer = "Adreno (TM) 650",
        screenWidth = 412,
        screenHeight = 915,
        pixelRatio = 2.625f
    ),
    REALME_GT_NEO2(
        displayName = "Realme GT Neo2 · SD 870 · Firefox 143 (Android 13)",
        shortBadge = "GT Neo2",
        userAgent = "Mozilla/5.0 (Android 13; Mobile; rv:143.0) Gecko/143.0 Firefox/143.0",
        platform = "",
        hardwareConcurrency = 8,
        deviceMemoryGb = 0,
        webglVendor = "Qualcomm",
        webglRenderer = "Adreno (TM) 650",
        screenWidth = 384,
        screenHeight = 854,
        pixelRatio = 2.8125f
    ),
    MOTO_EDGE_20_PRO(
        displayName = "Moto Edge 20 Pro · SD 870 · Firefox 143 (Android 12)",
        shortBadge = "Edge 20 Pro",
        userAgent = "Mozilla/5.0 (Android 12; Mobile; rv:143.0) Gecko/143.0 Firefox/143.0",
        platform = "",
        hardwareConcurrency = 8,
        deviceMemoryGb = 0,
        webglVendor = "Qualcomm",
        webglRenderer = "Adreno (TM) 650",
        screenWidth = 412,
        screenHeight = 915,
        pixelRatio = 2.75f
    ),
    CUSTOM(
        displayName = "User-Agent personalizado",
        shortBadge = "Custom UA",
        userAgent = "",
        platform = "",
        hardwareConcurrency = 8,
        deviceMemoryGb = 0,
        webglVendor = "Qualcomm",
        webglRenderer = "Adreno (TM) 650",
        screenWidth = 393,
        screenHeight = 873,
        pixelRatio = 2.75f
    );

    companion object {
        fun fromString(value: String): DevicePreset {
            return when (value.uppercase()) {
                "PIXEL_8_PRO" -> POCO_F3
                "PIXEL_9_PRO", "IPHONE_15_PRO" -> POCO_F4
                "XIAOMI_14" -> XIAOMI_12X
                "ONEPLUS_12" -> ONEPLUS_9R
                "GALAXY_S24_ULTRA" -> REALME_GT_NEO2
                "REDMI_NOTE_13" -> MOTO_EDGE_20_PRO
                else -> entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: NATIVE
            }
        }

        fun randomPhonePreset(): DevicePreset {
            val pool = listOf(
                POCO_F3,
                POCO_F4,
                XIAOMI_12X,
                ONEPLUS_9R,
                REALME_GT_NEO2,
                MOTO_EDGE_20_PRO
            )
            return pool[Random.nextInt(pool.size)]
        }
    }
}

enum class ProfileLocale(val code: String, val acceptLanguageHeader: String, val displayLabel: String) {
    ES_ES("es-ES", "es-ES,es;q=0.9,en;q=0.8", "Español (ES)"),
    ES_MX("es-MX", "es-MX,es;q=0.9,en;q=0.8", "Español (MX)"),
    EN_US("en-US", "en-US,en;q=0.9", "English (US)"),
    PT_BR("pt-BR", "pt-BR,pt;q=0.9,en;q=0.8", "Português (BR)"),
    FR_FR("fr-FR", "fr-FR,fr;q=0.9,en;q=0.8", "Français (FR)");

    companion object {
        fun fromCode(code: String): ProfileLocale =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: ES_ES
    }
}

data class NewTabProfileConfig(
    val label: String,
    val initialUrl: String = TabProfileRepository.DEFAULT_HOME_URL,
    val isIncognito: Boolean = false,
    val devicePreset: DevicePreset = DevicePreset.POCO_F3,
    val customUserAgent: String = "",
    val locale: ProfileLocale = ProfileLocale.ES_ES,
    val timezoneOverride: String = "",
    val antiFingerprint: Boolean = true,
    val blockWebRtc: Boolean = true,
    val proxyConfig: ProxyConfig = ProxyConfig(),
    val fingerprintSeed: Int = Random.nextInt(10000, 999999),
    // Editor por secciones: organización + ajustes nuevos. Defaults =
    // perfil sin organizar, DuckDuckGo y guardar historial, como antes.
    val note: String = "",
    val folderName: String = "",
    val tagsInput: String = "",
    val statusLabel: String = "",
    val isPinned: Boolean = false,
    val startUrl: String = "",
    val searchEngine: SearchEngine = SearchEngine.DUCKDUCKGO,
    val saveHistory: Boolean = true
)
