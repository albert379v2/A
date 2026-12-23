package com.example.data

import android.util.Base64

enum class ProxyType(val displayName: String, val scheme: String) {
    DIRECT("Directo", "direct"),
    HTTP("HTTP", "http"),
    HTTPS("HTTPS", "https"),
    SOCKS5("SOCKS5", "socks");

    companion object {
        fun fromString(value: String): ProxyType =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: DIRECT
    }
}

data class ProxyConfig(
    val type: ProxyType = ProxyType.DIRECT,
    val host: String = "",
    val port: Int = 0,
    val username: String = "",
    val password: String = ""
) {
    val isConfigured: Boolean
        get() = type != ProxyType.DIRECT && host.isNotBlank() && port in 1..65535

    /** True when the profile asks for a proxy, even if host/port are missing or invalid. */
    val requiresProxy: Boolean
        get() = type != ProxyType.DIRECT

    /** Proxy requested but unusable: must fail closed, never fall back to direct. */
    val isInvalid: Boolean
        get() = requiresProxy && !isConfigured

    fun summaryLabel(): String =
        if (!isConfigured) {
            "Directo"
        } else {
            "${type.displayName} $host:$port"
        }

    fun toBasicAuthHeader(): String? {
        if (username.isBlank()) return null
        val raw = "$username:$password".toByteArray(Charsets.UTF_8)
        return "Basic " + Base64.encodeToString(raw, Base64.NO_WRAP)
    }

    companion object {
        fun normalizeHost(rawHost: String): String {
            var cleaned = rawHost.trim()
            if (cleaned.isEmpty()) return ""
            cleaned = cleaned.replaceFirst(
                Regex("^(https?|socks5|socks4|socks)://", RegexOption.IGNORE_CASE),
                ""
            )
            val slashIdx = cleaned.indexOf('/')
            if (slashIdx >= 0) {
                cleaned = cleaned.substring(0, slashIdx)
            }
            return cleaned.trim()
        }

        /**
         * Parses user input supporting plain host + port as well as pasted
         * `http://host:port`, `host:port`, or `user:pass@host:port` formats.
         */
        fun parseInput(
            selectedType: ProxyType,
            rawHost: String,
            rawPortText: String,
            rawUsername: String,
            rawPassword: String
        ): Result<ProxyConfig> {
            if (selectedType == ProxyType.DIRECT) {
                return Result.success(ProxyConfig(type = ProxyType.DIRECT))
            }

            var workingHost = rawHost.trim()
            if (workingHost.isEmpty()) {
                return Result.failure(IllegalArgumentException("Ingresa un Host o IP válido para el proxy."))
            }

            var workingType = selectedType
            val lower = workingHost.lowercase()
            when {
                lower.startsWith("socks5://") || lower.startsWith("socks://") -> {
                    workingType = ProxyType.SOCKS5
                }
                lower.startsWith("https://") -> {
                    workingType = ProxyType.HTTPS
                }
                lower.startsWith("http://") -> {
                    workingType = ProxyType.HTTP
                }
            }

            workingHost = normalizeHost(workingHost)

            var workingUser = rawUsername.trim()
            var workingPass = rawPassword

            // Extract embedded user:pass@ if pasted into host field
            val atIdx = workingHost.lastIndexOf('@')
            if (atIdx >= 0) {
                val credsPart = workingHost.substring(0, atIdx)
                workingHost = workingHost.substring(atIdx + 1).trim()
                val colonCredIdx = credsPart.indexOf(':')
                if (workingUser.isEmpty()) {
                    if (colonCredIdx >= 0) {
                        workingUser = credsPart.substring(0, colonCredIdx).trim()
                        if (workingPass.isEmpty()) {
                            workingPass = credsPart.substring(colonCredIdx + 1)
                        }
                    } else {
                        workingUser = credsPart.trim()
                    }
                }
            }

            var parsedPort = rawPortText.trim().toIntOrNull() ?: 0

            // Extract embedded :port (supports IPv4 / domain and bracketed [IPv6]:port)
            if (workingHost.startsWith("[")) {
                val closeBracket = workingHost.indexOf(']')
                if (closeBracket > 0) {
                    val after = workingHost.substring(closeBracket + 1)
                    if (after.startsWith(":")) {
                        val embeddedPort = after.substring(1).toIntOrNull()
                        if (parsedPort == 0 && embeddedPort != null) {
                            parsedPort = embeddedPort
                        }
                    }
                    workingHost = workingHost.substring(1, closeBracket).trim()
                }
            } else {
                val colonIdx = workingHost.lastIndexOf(':')
                if (colonIdx > 0 && workingHost.indexOf(':') == colonIdx) {
                    val embeddedPort = workingHost.substring(colonIdx + 1).toIntOrNull()
                    if (embeddedPort != null) {
                        if (parsedPort == 0) {
                            parsedPort = embeddedPort
                        }
                        workingHost = workingHost.substring(0, colonIdx).trim()
                    }
                }
            }

            if (workingHost.isEmpty() || workingHost.contains(' ')) {
                return Result.failure(IllegalArgumentException("El Host o IP del proxy no es válido."))
            }
            if (parsedPort !in 1..65535) {
                return Result.failure(IllegalArgumentException("Ingresa un puerto válido entre 1 y 65535."))
            }

            return Result.success(
                ProxyConfig(
                    type = workingType,
                    host = workingHost,
                    port = parsedPort,
                    username = workingUser,
                    password = workingPass
                )
            )
        }
    }
}

