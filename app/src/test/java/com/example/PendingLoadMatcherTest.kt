package com.example

import com.example.browser.PendingLoadMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Regresión del bug en dispositivo: al abrir un perfil SOCKS5 nuevo, la
 * carga inicial de duckduckgo.com quedaba en blanco con "No se pudo
 * atribuir la petición a una pestaña", y navegar tecleando igual. La
 * petición principal pasa por dos listeners de la extensión que resuelven
 * la atribución por separado; el match destructivo dejaba al segundo sin
 * entrada y sin vínculo tabId/cookieStore todavía.
 */
class PendingLoadMatcherTest {

    @Test
    fun initialLoadMatchesWithAndWithoutTrailingSlash() {
        val matcher = PendingLoadMatcher()
        matcher.expect("ctx-1", "https://duckduckgo.com", nowMs = 1_000)
        assertEquals("ctx-1", matcher.match("https://duckduckgo.com/", nowMs = 1_100))
    }

    @Test
    fun secondListenerOfSameRequestGetsSameContextWithinGrace() {
        val matcher = PendingLoadMatcher()
        matcher.expect("ctx-1", "https://duckduckgo.com", nowMs = 1_000)
        // webRequest.onBeforeRequest resuelve primero...
        assertEquals("ctx-1", matcher.match("https://duckduckgo.com/", nowMs = 1_100))
        // ...y proxy.onRequest después, sin vínculo tabId todavía.
        assertEquals("ctx-1", matcher.match("https://duckduckgo.com/", nowMs = 1_400))
    }

    @Test
    fun graceExpiresAndUnattributedStaysBlocked() {
        val matcher = PendingLoadMatcher()
        matcher.expect("ctx-1", "https://duckduckgo.com", nowMs = 1_000)
        assertEquals("ctx-1", matcher.match("https://duckduckgo.com/", nowMs = 1_100))
        assertNull(
            matcher.match(
                "https://duckduckgo.com/",
                nowMs = 1_100 + PendingLoadMatcher.DEFAULT_GRACE_MS + 1
            )
        )
    }

    @Test
    fun twoProfilesSameUrlConsumeInFifoOrder() {
        val matcher = PendingLoadMatcher()
        matcher.expect("ctx-a", "https://duckduckgo.com", nowMs = 1_000)
        matcher.expect("ctx-b", "https://duckduckgo.com", nowMs = 1_050)
        assertEquals("ctx-a", matcher.match("https://duckduckgo.com/", nowMs = 1_100))
        // La segunda carga prefiere su entrada libre antes que la gracia
        // de la primera: no se cruzan los proxies.
        assertEquals("ctx-b", matcher.match("https://duckduckgo.com/", nowMs = 1_200))
    }

    @Test
    fun differentUrlOrOriginDoesNotMatch() {
        val matcher = PendingLoadMatcher()
        matcher.expect("ctx-1", "https://duckduckgo.com", nowMs = 1_000)
        assertNull(matcher.match("https://html.duckduckgo.com/", nowMs = 1_100))
        assertNull(matcher.match("https://www.duckduckgo.com/", nowMs = 1_100))
        assertNull(matcher.match("http://duckduckgo.com/", nowMs = 1_100))
    }

    @Test
    fun searchQueryAndFragmentNormalize() {
        val matcher = PendingLoadMatcher()
        matcher.expect("ctx-1", "https://duckduckgo.com/?q=hola#top", nowMs = 1_000)
        assertEquals(
            "ctx-1",
            matcher.match("https://duckduckgo.com/?q=hola", nowMs = 1_100)
        )
    }

    @Test
    fun expiredEntryDoesNotMatch() {
        val matcher = PendingLoadMatcher()
        matcher.expect("ctx-1", "https://duckduckgo.com", nowMs = 1_000)
        assertNull(
            matcher.match(
                "https://duckduckgo.com/",
                nowMs = 1_000 + PendingLoadMatcher.DEFAULT_TTL_MS + 1
            )
        )
    }

    @Test
    fun normalizeUrlKeepsNonDefaultPortAndPath() {
        assertEquals(
            "https://example.com:8443/ruta?x=1",
            PendingLoadMatcher.normalizeUrl("HTTPS://Example.COM:8443/ruta?x=1#frag")
        )
        assertEquals(
            "https://duckduckgo.com/",
            PendingLoadMatcher.normalizeUrl("https://duckduckgo.com")
        )
        assertEquals(
            "https://duckduckgo.com/",
            PendingLoadMatcher.normalizeUrl("https://duckduckgo.com:443/")
        )
    }
}
