package com.example.data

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

    fun summaryLabel(): String =
        if (!isConfigured) {
            "Directo"
        } else {
            "${type.displayName} $host:$port"
        }
}
