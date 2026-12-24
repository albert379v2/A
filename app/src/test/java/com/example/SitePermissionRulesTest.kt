package com.example

import com.example.browser.ContentPermissionAction
import com.example.browser.SitePermissionDecision
import com.example.browser.SitePermissionKind
import com.example.browser.SitePermissionRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.mozilla.geckoview.GeckoSession

/**
 * Reglas puras de permisos de sitio: origen normalizado, deny-by-default
 * y clasificación de permisos de contenido de Gecko.
 */
class SitePermissionRulesTest {

    @Test
    fun originNormalizesSchemeHostAndDefaultPort() {
        assertEquals(
            "https://example.com",
            SitePermissionRules.originOf("https://EXAMPLE.com:443/ruta?q=1")
        )
        assertEquals(
            "http://example.com",
            SitePermissionRules.originOf("http://example.com:80/")
        )
        assertEquals(
            "https://example.com:8443",
            SitePermissionRules.originOf("https://example.com:8443/")
        )
        // http y https son orígenes distintos: decisiones separadas.
        assertEquals(
            "http://example.com",
            SitePermissionRules.originOf("http://example.com/")
        )
    }

    @Test
    fun originRejectsNonWebSchemes() {
        assertNull(SitePermissionRules.originOf("about:blank"))
        assertNull(SitePermissionRules.originOf("data:text/html,hola"))
        assertNull(SitePermissionRules.originOf("blob:https://example.com/id"))
        assertNull(SitePermissionRules.originOf("file:///sdcard/x.html"))
        assertNull(SitePermissionRules.originOf(null))
        assertNull(SitePermissionRules.originOf(""))
        assertNull(SitePermissionRules.originOf("no es una uri"))
    }

    @Test
    fun hostIsReadableForDialogs() {
        assertEquals(
            "example.com",
            SitePermissionRules.hostOf("https://example.com:8443/login")
        )
    }

    @Test
    fun denyByDefaultWithoutStoredDecision() {
        assertEquals(
            SitePermissionDecision.PROMPT,
            SitePermissionRules.decide(null)
        )
        assertEquals(
            SitePermissionDecision.ALLOW,
            SitePermissionRules.decide(true)
        )
        assertEquals(
            SitePermissionDecision.DENY,
            SitePermissionRules.decide(false)
        )
    }

    @Test
    fun groupedDecisionBlocksIfAnyStoredDeny() {
        // Cámara permitida siempre + micrófono bloqueado = bloquear todo.
        assertEquals(
            SitePermissionDecision.DENY,
            SitePermissionRules.decideAll(
                mapOf(
                    SitePermissionKind.CAMERA to true,
                    SitePermissionKind.MICROPHONE to false
                )
            )
        )
        assertEquals(
            SitePermissionDecision.ALLOW,
            SitePermissionRules.decideAll(
                mapOf(
                    SitePermissionKind.CAMERA to true,
                    SitePermissionKind.MICROPHONE to true
                )
            )
        )
        // Uno sin decisión: preguntar una sola vez por el grupo.
        assertEquals(
            SitePermissionDecision.PROMPT,
            SitePermissionRules.decideAll(
                mapOf(
                    SitePermissionKind.CAMERA to true,
                    SitePermissionKind.MICROPHONE to null
                )
            )
        )
        assertEquals(
            SitePermissionDecision.PROMPT,
            SitePermissionRules.decideAll(emptyMap())
        )
    }

    @Test
    fun contentPermissionsClassification() {
        // Constantes de Gecko: se inlinean en compilación, sin cargar
        // clases de Android en el test JVM.
        fun field(name: String): Int = when (name) {
            "PERMISSION_GEOLOCATION" ->
                GeckoSession.PermissionDelegate.PERMISSION_GEOLOCATION
            "PERMISSION_DESKTOP_NOTIFICATION" ->
                GeckoSession.PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION
            "PERMISSION_AUTOPLAY_INAUDIBLE" ->
                GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE
            "PERMISSION_MEDIA_KEY_SYSTEM_ACCESS" ->
                GeckoSession.PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS
            "PERMISSION_TRACKING" ->
                GeckoSession.PermissionDelegate.PERMISSION_TRACKING
            else -> error("constante no mapeada: $name")
        }

        // Preguntar al usuario.
        assertEquals(
            ContentPermissionAction.PROMPT,
            SitePermissionRules.contentAction(field("PERMISSION_GEOLOCATION"))
        )
        assertEquals(
            ContentPermissionAction.PROMPT,
            SitePermissionRules.contentAction(
                field("PERMISSION_DESKTOP_NOTIFICATION")
            )
        )
        assertEquals(
            SitePermissionKind.GEOLOCATION,
            SitePermissionRules.kindForContentPermission(
                field("PERMISSION_GEOLOCATION")
            )
        )
        assertEquals(
            SitePermissionKind.NOTIFICATIONS,
            SitePermissionRules.kindForContentPermission(
                field("PERMISSION_DESKTOP_NOTIFICATION")
            )
        )

        // Autoplay y DRM en silencio para no romper el video normal.
        assertEquals(
            ContentPermissionAction.ALLOW_SILENT,
            SitePermissionRules.contentAction(
                field("PERMISSION_AUTOPLAY_INAUDIBLE")
            )
        )
        assertEquals(
            ContentPermissionAction.ALLOW_SILENT,
            SitePermissionRules.contentAction(
                field("PERMISSION_MEDIA_KEY_SYSTEM_ACCESS")
            )
        )

        // Tracking y desconocidos: denegar en silencio (deny-by-default).
        assertEquals(
            ContentPermissionAction.DENY_SILENT,
            SitePermissionRules.contentAction(field("PERMISSION_TRACKING"))
        )
        assertEquals(
            ContentPermissionAction.DENY_SILENT,
            SitePermissionRules.contentAction(9999)
        )
        assertNull(SitePermissionRules.kindForContentPermission(9999))
    }

    @Test
    fun kindKeysRoundTrip() {
        SitePermissionKind.entries.forEach { kind ->
            assertEquals(kind, SitePermissionKind.fromKey(kind.key))
        }
        assertNull(SitePermissionKind.fromKey("desconocido"))
    }
}
