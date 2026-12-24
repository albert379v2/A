package com.example.data

import android.content.Context

/**
 * Modo GLOBAL de protección de huella. Las preferencias nativas de
 * Gecko son del runtime completo, no por pestaña ni contenedor, así
 * que el selector es global y los modos son excluyentes: nunca se
 * activa la protección nativa y la actual al mismo tiempo.
 *
 * [CURRENT] es el default y reproduce exactamente el comportamiento
 * anterior a este selector, para que actualizar la app no cambie
 * nada. Volver a [CURRENT] revierte el experimento por completo.
 */
enum class FingerprintProtectionMode(val storageValue: String) {
    CURRENT("current"),
    NATIVE_GECKO("native_gecko"),
    NONE("none");

    /** La protección que ya existía (extensión, por perfil). */
    val useExistingProtection: Boolean get() = this == CURRENT

    /** La protección nativa de Gecko (privacy.fingerprintingProtection). */
    val useNativeProtection: Boolean get() = this == NATIVE_GECKO

    companion object {
        val DEFAULT = CURRENT

        /** Valor desconocido o ausente cae a [DEFAULT], nunca a otro modo. */
        fun fromStorage(value: String?): FingerprintProtectionMode =
            entries.firstOrNull { it.storageValue == value } ?: DEFAULT
    }
}

/**
 * Valores de las preferencias nativas de huella para cada modo.
 * Lógica pura para poder probarla sin Gecko.
 *
 * En [FingerprintProtectionMode.CURRENT] los valores son idénticos a
 * los que la app ya aplicaba antes del selector (protección nativa
 * apagada y sus overrides de canvas desactivados), porque en ese
 * modo manda la protección existente. En
 * [FingerprintProtectionMode.NATIVE_GECKO] se enciende
 * privacy.fingerprintingProtection, también en navegación privada
 * (pbmode, porque los perfiles son contenedores privados), y se
 * limpian los overrides que desactivaban piezas suyas. En
 * [FingerprintProtectionMode.NONE] todo queda apagado y sin
 * overrides, como línea base de comparación.
 * privacy.resistFingerprinting.pbmode se mantiene apagado en los
 * tres modos: es el modo duro de Firefox y no forma parte de esta
 * comparación.
 */
data class NativeFingerprintPrefs(
    val fingerprintingProtection: Boolean,
    val fingerprintingProtectionPbmode: Boolean,
    val baselineFingerprintingProtection: Boolean,
    val overrides: String
)

object FingerprintModeRules {
    private const val DISABLED_CANVAS_OVERRIDES =
        "-CanvasRandomization,-CanvasImageExtractionPrompt," +
            "-CanvasExtractionBeforeUserInputIsBlocked," +
            "-CanvasExtractionFromThirdPartiesIsBlocked"

    fun nativePrefs(mode: FingerprintProtectionMode): NativeFingerprintPrefs =
        when (mode) {
            FingerprintProtectionMode.CURRENT -> NativeFingerprintPrefs(
                fingerprintingProtection = false,
                fingerprintingProtectionPbmode = false,
                baselineFingerprintingProtection = false,
                overrides = DISABLED_CANVAS_OVERRIDES
            )
            FingerprintProtectionMode.NATIVE_GECKO -> NativeFingerprintPrefs(
                fingerprintingProtection = true,
                fingerprintingProtectionPbmode = true,
                baselineFingerprintingProtection = true,
                overrides = ""
            )
            FingerprintProtectionMode.NONE -> NativeFingerprintPrefs(
                fingerprintingProtection = false,
                fingerprintingProtectionPbmode = false,
                baselineFingerprintingProtection = false,
                overrides = ""
            )
        }

    /**
     * La protección existente de un perfil solo se sincroniza a la
     * extensión en modo [FingerprintProtectionMode.CURRENT]. En los
     * otros modos se apaga sin tocar la configuración guardada del
     * perfil, así que volver a CURRENT la restaura tal cual.
     */
    fun existingProtectionEnabled(
        mode: FingerprintProtectionMode,
        profileEnabled: Boolean
    ): Boolean = mode.useExistingProtection && profileEnabled
}

/** Persistencia mínima del modo global en SharedPreferences. */
object FingerprintModeStore {
    private const val PREFS_NAME = "vaulttab_settings"
    private const val KEY_MODE = "fingerprint_protection_mode"

    fun load(context: Context): FingerprintProtectionMode {
        val value = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_MODE, null)
        return FingerprintProtectionMode.fromStorage(value)
    }

    fun save(context: Context, mode: FingerprintProtectionMode) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MODE, mode.storageValue)
            .apply()
    }
}
