package com.example

import com.example.data.ProxyBankRules
import com.example.data.ProxyType
import com.example.data.SavedProxyEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyBankTest {

    @Test
    fun parsesAllCommonFormats() {
        val preview = ProxyBankRules.parseImport(
            text = """
                10.0.0.1:8080
                10.0.0.2:3128:userA:secretA
                userB:secretB@10.0.0.3:1080
                socks5://userC:secretC@10.0.0.4:1080
                https://10.0.0.5:8443
                # comentario ignorado

                http://10.0.0.6:8080/ruta
            """.trimIndent(),
            defaultType = ProxyType.HTTP,
            now = 1000L
        )
        assertEquals(6, preview.valid.size)
        assertEquals(0, preview.duplicates)
        assertTrue(preview.errors.isEmpty())
        assertEquals(ProxyType.HTTP, ProxyType.fromString(preview.valid[0].proxyType))
        assertEquals("userA", preview.valid[1].username)
        assertEquals("secretB", preview.valid[2].password)
        assertEquals(ProxyType.SOCKS5, ProxyType.fromString(preview.valid[3].proxyType))
        assertEquals(ProxyType.HTTPS, ProxyType.fromString(preview.valid[4].proxyType))
        assertEquals("10.0.0.6", preview.valid[5].host)
    }

    @Test
    fun defaultTypeAppliesOnlyWithoutScheme() {
        val preview = ProxyBankRules.parseImport(
            "10.0.0.1:1080\nhttp://10.0.0.2:8080",
            defaultType = ProxyType.SOCKS5
        )
        assertEquals(ProxyType.SOCKS5, ProxyType.fromString(preview.valid[0].proxyType))
        assertEquals(ProxyType.HTTP, ProxyType.fromString(preview.valid[1].proxyType))
    }

    @Test
    fun invalidLinesReportLineAndReason() {
        val preview = ProxyBankRules.parseImport(
            text = """
                10.0.0.1:99999
                sin-puerto
                10.0.0.2:8080:soloUsuario
                ftp://10.0.0.3:21
                10.0.0.4:8080
            """.trimIndent(),
            defaultType = ProxyType.HTTP
        )
        assertEquals(1, preview.valid.size)
        assertEquals(listOf(1, 2, 3, 4), preview.errors.map { it.lineNumber })
        assertTrue(preview.errors.all { it.reason.isNotBlank() })
    }

    @Test
    fun duplicatesWithinTextAndAgainstBankAreCounted() {
        val existing = listOf(
            SavedProxyEntity(
                proxyType = ProxyType.HTTP.name,
                host = "10.0.0.1",
                port = 8080,
                username = "userA"
            )
        )
        val preview = ProxyBankRules.parseImport(
            text = """
                10.0.0.1:8080:userA:otraClave
                10.0.0.2:8080
                http://10.0.0.2:8080
                10.0.0.2:8080:otroUsuario:clave
            """.trimIndent(),
            defaultType = ProxyType.HTTP,
            existing = existing
        )
        // La primera ya está en el banco y la tercera repite la segunda.
        // Mismo host/puerto con otro usuario NO es duplicado.
        assertEquals(2, preview.valid.size)
        assertEquals(2, preview.duplicates)
    }

    @Test
    fun selectingFromBankOnlyFillsFormFields() {
        val entry = SavedProxyEntity(
            id = 7,
            label = "US",
            proxyType = ProxyType.SOCKS5.name,
            host = "10.0.0.9",
            port = 1080,
            username = "userA",
            password = "secretA"
        )
        val fields = ProxyBankRules.formFieldsFrom(entry)
        assertEquals(ProxyType.SOCKS5, fields.type)
        assertEquals("10.0.0.9", fields.host)
        assertEquals("1080", fields.portText)
        assertEquals("userA", fields.username)
        assertEquals("secretA", fields.password)
    }

    @Test
    fun exportRoundTripsThroughImport() {
        val entries = listOf(
            SavedProxyEntity(
                proxyType = ProxyType.SOCKS5.name,
                host = "10.0.0.9",
                port = 1080,
                username = "userA",
                password = "secretA"
            ),
            SavedProxyEntity(
                proxyType = ProxyType.HTTP.name,
                host = "proxy.example.com",
                port = 8080
            )
        )
        val exported = ProxyBankRules.exportText(entries)
        val preview = ProxyBankRules.parseImport(exported, ProxyType.HTTPS)
        assertEquals(2, preview.valid.size)
        assertTrue(preview.errors.isEmpty())
        assertEquals("userA", preview.valid[0].username)
        assertEquals(ProxyType.HTTP, ProxyType.fromString(preview.valid[1].proxyType))
    }
}
