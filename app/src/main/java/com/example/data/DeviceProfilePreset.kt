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
        displayName = "Nativo (Dispositivo real)",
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
        displayName = "Google Pixel 8 Pro (Android 14)",
        shortBadge = "Pixel 8 Pro",
        userAgent = "Mozilla/5.0 (Linux; Android 14; Pixel 8 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.135 Mobile Safari/537.36",
        platform = "Linux armv81",
        hardwareConcurrency = 8,
        deviceMemoryGb = 12,
        webglVendor = "ARM",
        webglRenderer = "Mali-G715 Immortalis MC10",
        screenWidth = 412,
        screenHeight = 915,
        pixelRatio = 3.0f
    ),
    GALAXY_S24_ULTRA(
        displayName = "Samsung Galaxy S24 Ultra (Android 14)",
        shortBadge = "Galaxy S24U",
        userAgent = "Mozilla/5.0 (Linux; Android 14; SM-S928B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.135 Mobile Safari/537.36",
        platform = "Linux armv81",
        hardwareConcurrency = 8,
        deviceMemoryGb = 12,
        webglVendor = "Qualcomm",
        webglRenderer = "Adreno (TM) 750",
        screenWidth = 384,
        screenHeight = 854,
        pixelRatio = 3.0f
    ),
    XIAOMI_14(
        displayName = "Xiaomi 14 (Android 14)",
        shortBadge = "Xiaomi 14",
        userAgent = "Mozilla/5.0 (Linux; Android 14; 23127PN0CG) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.135 Mobile Safari/537.36",
        platform = "Linux armv81",
        hardwareConcurrency = 8,
        deviceMemoryGb = 12,
        webglVendor = "Qualcomm",
        webglRenderer = "Adreno (TM) 750",
        screenWidth = 400,
        screenHeight = 888,
        pixelRatio = 3.0f
    ),
    ONEPLUS_12(
        displayName = "OnePlus 12 (Android 14)",
        shortBadge = "OnePlus 12",
        userAgent = "Mozilla/5.0 (Linux; Android 14; CPH2581) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.135 Mobile Safari/537.36",
        platform = "Linux armv81",
        hardwareConcurrency = 8,
        deviceMemoryGb = 16,
        webglVendor = "Qualcomm",
        webglRenderer = "Adreno (TM) 750",
        screenWidth = 412,
        screenHeight = 919,
        pixelRatio = 3.5f
    ),
    IPHONE_15_PRO(
        displayName = "Apple iPhone 15 Pro (iOS 17.6)",
        shortBadge = "iPhone 15 Pro",
        userAgent = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.6 Mobile/15E148 Safari/604.1",
        platform = "iPhone",
        hardwareConcurrency = 6,
        deviceMemoryGb = 6,
        webglVendor = "Apple Inc.",
        webglRenderer = "Apple GPU",
        screenWidth = 393,
        screenHeight = 852,
        pixelRatio = 3.0f
    ),
    CUSTOM(
        displayName = "User-Agent personalizado",
        shortBadge = "Custom UA",
        userAgent = "",
        platform = "Linux armv81",
        hardwareConcurrency = 8,
        deviceMemoryGb = 8,
        webglVendor = "Qualcomm",
        webglRenderer = "Adreno (TM) 730",
        screenWidth = 412,
        screenHeight = 915,
        pixelRatio = 2.75f
    );

    companion object {
        fun fromString(value: String): DevicePreset =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: NATIVE

        fun randomPhonePreset(): DevicePreset {
            val pool = listOf(PIXEL_8_PRO, GALAXY_S24_ULTRA, XIAOMI_14, ONEPLUS_12, IPHONE_15_PRO)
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
