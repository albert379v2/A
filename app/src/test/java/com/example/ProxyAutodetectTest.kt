package com.example

import com.example.browser.DetectedProxyExit
import com.example.browser.ProxyAutodetectRules
import com.example.data.ProfileLocale
import com.example.data.ProxyConfig
import com.example.data.ProxyType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyAutodetectTest {

    @Test
    fun localeMappingForClearCountries() {
        assertEquals(ProfileLocale.EN_US, ProxyAutodetectRules.localeForCountry("US"))
        assertEquals(ProfileLocale.ES_MX, ProxyAutodetectRules.localeForCountry("MX"))
        assertEquals(ProfileLocale.ES_ES, ProxyAutodetectRules.localeForCountry("es"))
        assertEquals(ProfileLocale.PT_BR, ProxyAutodetectRules.localeForCountry("BR"))
        assertEquals(ProfileLocale.FR_FR, ProxyAutodetectRules.localeForCountry("FR"))
        assertEquals(ProfileLocale.ES_MX, ProxyAutodetectRules.localeForCountry("CO"))
    }

    @Test
    fun localeMappingLeavesAmbiguousCountriesAlone() {
        assertNull(ProxyAutodetectRules.localeForCountry("CH"))
        assertNull(ProxyAutodetectRules.localeForCountry("CA"))
        assertNull(ProxyAutodetectRules.localeForCountry(""))
        assertNull(ProxyAutodetectRules.localeForCountry("JP"))
    }

    @Test
    fun applyFillsTimezoneAndSuggestedLocale() {
        val update = ProxyAutodetectRules.applyToForm(
            currentTimezoneOverride = "",
            currentLocale = ProfileLocale.ES_MX,
            detected = DetectedProxyExit(
                ip = "203.0.113.10",
                country = "United States",
                countryCode = "US",
                city = "Los Angeles",
                timezone = "America/Los_Angeles"
            )
        )
        assertEquals("America/Los_Angeles", update.timezoneOverride)
        assertEquals(ProfileLocale.EN_US, update.locale)
        assertTrue(update.localeSuggested)
        assertTrue(update.message.contains("Los Angeles"))
        assertTrue(update.message.contains("America/Los_Angeles"))
    }

    @Test
    fun applyKeepsFieldsWhenExitHasNoTimezoneOrClearLocale() {
        val update = ProxyAutodetectRules.applyToForm(
            currentTimezoneOverride = "America/Mexico_City",
            currentLocale = ProfileLocale.ES_ES,
            detected = DetectedProxyExit(
                ip = "203.0.113.20",
                country = "Switzerland",
                countryCode = "CH",
                city = "Zurich",
                timezone = ""
            )
        )
        assertEquals("America/Mexico_City", update.timezoneOverride)
        assertEquals(ProfileLocale.ES_ES, update.locale)
        assertFalse(update.localeSuggested)
        assertTrue(update.message.contains("quedó como estaba"))
    }

    @Test
    fun autodetectRequiresCompleteProxy() {
        assertFalse(
            ProxyAutodetectRules.canAutodetect(ProxyConfig(type = ProxyType.DIRECT))
        )
        assertFalse(
            ProxyAutodetectRules.canAutodetect(
                ProxyConfig(type = ProxyType.SOCKS5, host = "", port = 0)
            )
        )
        assertFalse(
            ProxyAutodetectRules.canAutodetect(
                ProxyConfig(type = ProxyType.HTTP, host = "proxy.example", port = 0)
            )
        )
        assertTrue(
            ProxyAutodetectRules.canAutodetect(
                ProxyConfig(type = ProxyType.SOCKS5, host = "proxy.example", port = 1080)
            )
        )
    }
}
