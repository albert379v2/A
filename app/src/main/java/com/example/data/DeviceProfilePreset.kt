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
        displayName = "Nativo (Firefox GeckoView real)",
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
    PIXEL_8_PRO(
        displayName = "Pixel 8 Pro · Firefox 143 (Android 14)",
        shortBadge = "Pixel 8 Pro",
        userAgent = "Mozilla/5.0 (Android 14; Mobile; rv:143.0) Gecko/143.0 Firefox/143.0",
        platform = "",
        hardwareConcurrency = 8,
        deviceMemoryGb = 0,
        webglVendor = "ARM",
        webglRenderer = "Mali-G715 Immortalis MC10",
        screenWidth = 412,
        screenHeight = 915,
        pixelRatio = 3.0f
    ),
    GALAXY_S24_ULTRA(
        displayName = "Galaxy S24 Ultra · Firefox 143 (Android 14)",
        shortBadge = "Galaxy S24U",
        userAgent = "Mozilla/5.0 (Android 14; Mobile; rv:143.0) Gecko/143.0 Firefox/143.0",
        platform = "",
        hardwareConcurrency = 8,
        deviceMemoryGb = 0,
        webglVendor = "Qualcomm",
        webglRenderer = "Adreno (TM) 750",
        screenWidth = 384,
        screenHeight = 854,
        pixelRatio = 3.0f
    ),
    XIAOMI_14(
        displayName = "Xiaomi 14 · Firefox 143 (Android 14)",
        shortBadge = "Xiaomi 14",
        userAgent = "Mozilla/5.0 (Android 14; Mobile; rv:143.0) Gecko/143.0 Firefox/143.0",
        platform = "",
        hardwareConcurrency = 8,
        deviceMemoryGb = 0,
        webglVendor = "Qualcomm",
        webglRenderer = "Adreno (TM) 750",
        screenWidth = 400,
        screenHeight = 888,
        pixelRatio = 3.0f
    ),
    ONEPLUS_12(
        displayName = "OnePlus 12 · Firefox 143 (Android 15)",
        shortBadge = "OnePlus 12",
        userAgent = "Mozilla/5.0 (Android 15; Mobile; rv:143.0) Gecko/143.0 Firefox/143.0",
        platform = "",
        hardwareConcurrency = 8,
        deviceMemoryGb = 0,
        webglVendor = "Qualcomm",
        webglRenderer = "Adreno (TM) 750",
        screenWidth = 412,
        screenHeight = 919,
        pixelRatio = 3.5f
    ),
    PIXEL_9_PRO(
        displayName = "Pixel 9 Pro · Firefox 143 (Android 15)",
        shortBadge = "Pixel 9 Pro",
        userAgent = "Mozilla/5.0 (Android 15; Mobile; rv:143.0) Gecko/143.0 Firefox/143.0",
        platform = "",
        hardwareConcurrency = 8,
        deviceMemoryGb = 0,
        webglVendor = "ARM",
        webglRenderer = "Mali-G715",
        screenWidth = 412,
        screenHeight = 924,
        pixelRatio = 3.0f
    ),
    REDMI_NOTE_13(
        displayName = "Redmi Note 13 · Firefox 143 (Android 13)",
        shortBadge = "Redmi Note 13",
        userAgent = "Mozilla/5.0 (Android 13; Mobile; rv:143.0) Gecko/143.0 Firefox/143.0",
        platform = "",
        hardwareConcurrency = 6,
        deviceMemoryGb = 0,
        webglVendor = "Qualcomm",
        webglRenderer = "Adreno (TM) 610",
        screenWidth = 393,
        screenHeight = 873,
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
        webglRenderer = "Adreno (TM) 730",
        screenWidth = 412,
        screenHeight = 915,
        pixelRatio = 2.75f
    );

    companion object {
        fun fromString(value: String): DevicePreset {
            if (value.equals("IPHONE_15_PRO", ignoreCase = true)) {
                return PIXEL_9_PRO
            }
            return entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: NATIVE
        }

        fun randomPhonePreset(): DevicePreset {
            val pool = listOf(
                PIXEL_8_PRO,
                GALAXY_S24_ULTRA,
                XIAOMI_14,
                ONEPLUS_12,
                PIXEL_9_PRO,
                REDMI_NOTE_13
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
    val devicePreset: DevicePreset = DevicePreset.PIXEL_8_PRO,
    val customUserAgent: String = "",
    val locale: ProfileLocale = ProfileLocale.ES_ES,
    val antiFingerprint: Boolean = true,
    val blockWebRtc: Boolean = true,
    val proxyConfig: ProxyConfig = ProxyConfig(),
    val fingerprintSeed: Int = Random.nextInt(10000, 999999)
)
