package com.example

import com.example.data.ProxyConfig
import com.example.data.ProxyType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyConfigTest {

    @Test
    fun directProfileDoesNotRequireProxy() {
        val config = ProxyConfig(type = ProxyType.DIRECT)
        assertFalse(config.requiresProxy)
        assertFalse(config.isInvalid)
        assertFalse(config.isConfigured)
    }

    @Test
    fun configuredProxyIsValid() {
        val config = ProxyConfig(type = ProxyType.SOCKS5, host = "127.0.0.1", port = 1080)
        assertTrue(config.requiresProxy)
        assertTrue(config.isConfigured)
        assertFalse(config.isInvalid)
    }

    @Test
    fun httpsProxyWithMissingHostIsInvalidNotDirect() {
        // Regression: the health check must treat this as invalid and refuse
        // to connect, never as a direct profile.
        val config = ProxyConfig(type = ProxyType.HTTPS, host = "", port = 443)
        assertTrue(config.requiresProxy)
        assertTrue(config.isInvalid)
    }

    @Test
    fun proxyWithMissingHostOrPortIsInvalidNotDirect() {
        val noHost = ProxyConfig(type = ProxyType.HTTP, host = "", port = 8080)
        val noPort = ProxyConfig(type = ProxyType.HTTPS, host = "proxy.example", port = 0)
        val badPort = ProxyConfig(type = ProxyType.SOCKS5, host = "proxy.example", port = 70000)
        listOf(noHost, noPort, badPort).forEach { config ->
            assertTrue(config.requiresProxy)
            assertFalse(config.isConfigured)
            assertTrue(config.isInvalid)
        }
    }
}

