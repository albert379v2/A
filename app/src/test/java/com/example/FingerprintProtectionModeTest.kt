package com.example

import com.example.data.FingerprintModeRules
import com.example.data.FingerprintProtectionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FingerprintProtectionModeTest {

    @Test
    fun defaultIsCurrentSoUpdatingChangesNothing() {
        assertEquals(
            FingerprintProtectionMode.CURRENT,
            FingerprintProtectionMode.DEFAULT
        )
        assertEquals(
            FingerprintProtectionMode.CURRENT,
            FingerprintProtectionMode.fromStorage(null)
        )
    }

    @Test
    fun unknownStoredValueFallsBackToCurrent() {
        assertEquals(
            FingerprintProtectionMode.CURRENT,
            FingerprintProtectionMode.fromStorage("modo_inventado")
        )
        assertEquals(
            FingerprintProtectionMode.CURRENT,
            FingerprintProtectionMode.fromStorage("")
        )
    }

    @Test
    fun storedValuesRoundTrip() {
        for (mode in FingerprintProtectionMode.entries) {
            assertEquals(
                mode,
                FingerprintProtectionMode.fromStorage(mode.storageValue)
            )
        }
    }

    @Test
    fun modesAreMutuallyExclusive() {
        for (mode in FingerprintProtectionMode.entries) {
            assertFalse(
                "Nunca ambos a la vez: $mode",
                mode.useExistingProtection && mode.useNativeProtection
            )
        }
        assertTrue(FingerprintProtectionMode.CURRENT.useExistingProtection)
        assertFalse(FingerprintProtectionMode.CURRENT.useNativeProtection)
        assertTrue(FingerprintProtectionMode.NATIVE_GECKO.useNativeProtection)
        assertFalse(FingerprintProtectionMode.NATIVE_GECKO.useExistingProtection)
        assertFalse(FingerprintProtectionMode.NONE.useExistingProtection)
        assertFalse(FingerprintProtectionMode.NONE.useNativeProtection)
    }

    @Test
    fun currentModeKeepsPreviousNativePrefsExactly() {
        val prefs = FingerprintModeRules.nativePrefs(
            FingerprintProtectionMode.CURRENT
        )
        assertFalse(prefs.fingerprintingProtection)
        assertFalse(prefs.fingerprintingProtectionPbmode)
        assertFalse(prefs.baselineFingerprintingProtection)
        assertEquals(
            "-CanvasRandomization,-CanvasImageExtractionPrompt," +
                "-CanvasExtractionBeforeUserInputIsBlocked," +
                "-CanvasExtractionFromThirdPartiesIsBlocked",
            prefs.overrides
        )
    }

    @Test
    fun nativeModeTurnsOnGeckoProtectionAndClearsOverrides() {
        val prefs = FingerprintModeRules.nativePrefs(
            FingerprintProtectionMode.NATIVE_GECKO
        )
        assertTrue(prefs.fingerprintingProtection)
        assertTrue(prefs.fingerprintingProtectionPbmode)
        assertTrue(prefs.baselineFingerprintingProtection)
        assertEquals("", prefs.overrides)
    }

    @Test
    fun noneModeIsABaselineWithEverythingOff() {
        val prefs = FingerprintModeRules.nativePrefs(
            FingerprintProtectionMode.NONE
        )
        assertFalse(prefs.fingerprintingProtection)
        assertFalse(prefs.fingerprintingProtectionPbmode)
        assertFalse(prefs.baselineFingerprintingProtection)
        assertEquals("", prefs.overrides)
    }

    @Test
    fun existingProtectionOnlyRunsInCurrentMode() {
        assertTrue(
            FingerprintModeRules.existingProtectionEnabled(
                FingerprintProtectionMode.CURRENT,
                profileEnabled = true
            )
        )
        assertFalse(
            FingerprintModeRules.existingProtectionEnabled(
                FingerprintProtectionMode.CURRENT,
                profileEnabled = false
            )
        )
        assertFalse(
            FingerprintModeRules.existingProtectionEnabled(
                FingerprintProtectionMode.NATIVE_GECKO,
                profileEnabled = true
            )
        )
        assertFalse(
            FingerprintModeRules.existingProtectionEnabled(
                FingerprintProtectionMode.NONE,
                profileEnabled = true
            )
        )
    }
}
