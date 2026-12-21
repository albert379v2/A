package com.example.browser

import com.example.data.ProxyConfig
import com.example.data.ProxyType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLSocketFactory

data class ProxyTestResult(
    val ok: Boolean,
    val message: String
)

/**
 * Performs a real socket / HTTP CONNECT handshake test against the configured proxy
 * so users can immediately diagnose wrong host, closed port, timeout, or HTTP 407 auth errors.
 */
object ProxyTester {
    private const val CONNECT_TIMEOUT_MS = 6000
    private const val READ_TIMEOUT_MS = 6000
    private const val IP_CHECK_HOST = "api.ipify.org"
    private const val IP_CHECK_TARGET = "api.ipify.org:443"
    private const val USER_AGENT =
        "Mozilla/5.0 (Android 14; Mobile; rv:143.0) Gecko/143.0 Firefox/143.0"
    private const val CHROME_UA =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private data class HttpAttemptResult(
        val statusLine: String,
        val code: Int?,
        val detail: String,
        val body: String
    )

    suspend fun test(config: ProxyConfig): ProxyTestResult = withContext(Dispatchers.IO) {
        if (!config.isConfigured) {
            return@withContext ProxyTestResult(
                ok = false,
                message = "Proxy incompleto: verifica Host y Puerto."
            )
        }

        val startMs = System.currentTimeMillis()
        try {
            when (config.type) {
                ProxyType.DIRECT -> ProxyTestResult(true, "Conexión directa lista.")
                ProxyType.HTTP -> testHttpOrHttpsProxy(config, useTls = false, startMs = startMs)
                ProxyType.HTTPS -> testHttpOrHttpsProxy(config, useTls = true, startMs = startMs)
                ProxyType.SOCKS5 -> testSocks5Proxy(config, startMs = startMs)
            }
        } catch (e: UnknownHostException) {
            ProxyTestResult(false, "No se pudo resolver el host \"${config.host}\".")
        } catch (e: SocketTimeoutException) {
            ProxyTestResult(false, "Tiempo de espera agotado al conectar con ${config.host}:${config.port}.")
        } catch (e: Exception) {
            val detail = e.localizedMessage?.take(90) ?: e.javaClass.simpleName
            ProxyTestResult(false, "Error de conexión: $detail")
        }
    }

    private fun testHttpOrHttpsProxy(
        config: ProxyConfig,
        useTls: Boolean,
        startMs: Long
    ): ProxyTestResult {
        // 1. Test a neutral target first (api.ipify.org:443)
        val ipifyRes = sendProxyRequest(
            config = config,
            useTls = useTls,
            target = IP_CHECK_TARGET,
            useMinimalHeaders = false,
            plainHttpGet = false
        )
        val latency = System.currentTimeMillis() - startMs

        if (ipifyRes.statusLine.isEmpty()) {
            return ProxyTestResult(
                false,
                "El proxy cerró la conexión sin responder (${latency} ms). Verifica si es SOCKS5 o HTTPS."
            )
        }

        if (ipifyRes.code == 200) {
            // Neutral target works — verify if DuckDuckGo requires IPv4 relay due to Squid ACL
            val ddgDiag = buildTargetDiagnosis(config, useTls, "duckduckgo.com", 443)
            if (ddgDiag != null) {
                val note = if (ddgDiag.contains("IPv4(") && ddgDiag.contains(")=200")) {
                    "Proxy OK (${latency} ms). Tu proxy bloquea duckduckgo.com por dominio (403) pero acepta su IPv4 (200); VaultTab usará el puente IPv4 vía DoH automáticamente."
                } else {
                    "Proxy OK (${latency} ms) · $ddgDiag"
                }
                return ProxyTestResult(true, note)
            }
            return ProxyTestResult(true, "Proxy ${config.type.displayName} conectado OK (${latency} ms).")
        }

        // 2. If 403, try minimal CONNECT headers (some proxies reject Proxy-Connection or User-Agent)
        if (ipifyRes.code == 403) {
            val minimalRes = runCatching {
                sendProxyRequest(
                    config = config,
                    useTls = useTls,
                    target = IP_CHECK_TARGET,
                    useMinimalHeaders = true,
                    plainHttpGet = false
                )
            }.getOrNull()
            if (minimalRes != null && minimalRes.code == 200) {
                return ProxyTestResult(
                    true,
                    "Proxy conectado con cabeceras mínimas (${latency} ms)."
                )
            }

            // 3. Test plain HTTP GET through proxy to check if only HTTPS CONNECT is blocked
            val plainRes = runCatching {
                sendProxyRequest(
                    config = config,
                    useTls = useTls,
                    target = IP_CHECK_TARGET,
                    useMinimalHeaders = false,
                    plainHttpGet = true
                )
            }.getOrNull()
            if (plainRes != null && plainRes.code == 200) {
                val exitIp = plainRes.body.trim().take(45)
                val ipInfo = if (exitIp.isNotBlank()) " (IP proxy: $exitIp)" else ""
                return ProxyTestResult(
                    false,
                    "El proxy responde en HTTP plano$ipInfo, pero bloquea túneles HTTPS (CONNECT → 403)."
                )
            }
        }

        val myPublicIp = fetchDirectPublicIp()
        val ipPart = if (myPublicIp.isNotBlank()) " | Tu IP actual: $myPublicIp" else ""
        val serverPart = if (ipifyRes.detail.isNotBlank()) " | Servidor: ${ipifyRes.detail}" else ""
        return when (ipifyRes.code) {
            407 -> ProxyTestResult(
                false,
                "Error 407 (${ipifyRes.statusLine})$ipPart$serverPart"
            )
            403 -> ProxyTestResult(
                false,
                "Error 403 (${ipifyRes.statusLine})$ipPart$serverPart"
            )
            else -> ProxyTestResult(
                false,
                "Respuesta: ${ipifyRes.statusLine}$ipPart$serverPart"
            )
        }
    }

    suspend fun diagnoseTarget(config: ProxyConfig, uri: String): String = withContext(Dispatchers.IO) {
        if (!config.isConfigured || config.type == ProxyType.SOCKS5) return@withContext ""
        val parsed = runCatching { java.net.URI(uri) }.getOrNull() ?: return@withContext ""
        val host = parsed.host?.takeIf { it.isNotBlank() } ?: return@withContext ""
        val port = if (parsed.port > 0) parsed.port else if (parsed.scheme.equals("http", true)) 80 else 443
        val useTls = config.type == ProxyType.HTTPS
        buildTargetDiagnosis(config, useTls, host, port) ?: ""
    }

    private fun buildTargetDiagnosis(
        config: ProxyConfig,
        useTls: Boolean,
        host: String,
        port: Int
    ): String? {
        val target = "$host:$port"
        val baseRes = runCatching {
            sendProxyRequest(
                config = config,
                useTls = useTls,
                target = target,
                useMinimalHeaders = false,
                plainHttpGet = false
            )
        }.getOrNull() ?: return null

        if (baseRes.code == 200) return null

        val findings = mutableListOf<String>()
        findings.add("Firefox=${baseRes.code ?: baseRes.statusLine.ifBlank { "sin respuesta" }}")

        runCatching {
            sendProxyRequest(
                config = config,
                useTls = useTls,
                target = target,
                useMinimalHeaders = false,
                plainHttpGet = false,
                customUserAgent = CHROME_UA
            )
        }.getOrNull()?.let { findings.add("Chrome=${it.code ?: it.statusLine}") }

        runCatching {
            sendProxyRequest(
                config = config,
                useTls = useTls,
                target = target,
                useMinimalHeaders = true,
                plainHttpGet = false
            )
        }.getOrNull()?.let { findings.add("SinUA=${it.code ?: it.statusLine}") }

        runCatching {
            sendProxyRequest(
                config = config,
                useTls = useTls,
                target = target,
                useMinimalHeaders = true,
                plainHttpGet = false,
                httpVersion = "HTTP/1.0"
            )
        }.getOrNull()?.let { findings.add("HTTP/1.0=${it.code ?: it.statusLine}") }

        if (!host.startsWith("www.", ignoreCase = true)) {
            runCatching {
                sendProxyRequest(
                    config = config,
                    useTls = useTls,
                    target = "www.$host:$port",
                    useMinimalHeaders = false,
                    plainHttpGet = false
                )
            }.getOrNull()?.let { findings.add("www=${it.code ?: it.statusLine}") }
        }

        val ipv4 = runCatching {
            java.net.InetAddress.getAllByName(host)
                .firstOrNull { it is java.net.Inet4Address }
                ?.hostAddress
        }.getOrNull()
        if (!ipv4.isNullOrBlank()) {
            runCatching {
                sendProxyRequest(
                    config = config,
                    useTls = useTls,
                    target = "$ipv4:$port",
                    useMinimalHeaders = false,
                    plainHttpGet = false
                )
            }.getOrNull()?.let { findings.add("IPv4($ipv4)=${it.code ?: it.statusLine}") }
        }

        val statusPart = if (baseRes.statusLine.isNotBlank()) "Respuesta: ${baseRes.statusLine} | " else ""
        val detailPart = if (baseRes.detail.isNotBlank()) " | Detalle: ${baseRes.detail}" else ""
        return "${statusPart}${findings.joinToString(", ")}$detailPart"
    }

    private fun sendProxyRequest(
        config: ProxyConfig,
        useTls: Boolean,
        target: String,
        useMinimalHeaders: Boolean,
        plainHttpGet: Boolean,
        customUserAgent: String = USER_AGENT,
        httpVersion: String = "HTTP/1.1"
    ): HttpAttemptResult {
        val rawSocket = Socket()
        rawSocket.connect(InetSocketAddress(config.host, config.port), CONNECT_TIMEOUT_MS)
        rawSocket.soTimeout = READ_TIMEOUT_MS

        val socket: Socket = if (useTls) {
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            factory.createSocket(rawSocket, config.host, config.port, true)
        } else {
            rawSocket
        }

        socket.use { s ->
            val req = StringBuilder().apply {
                if (plainHttpGet) {
                    append("GET http://$IP_CHECK_HOST/?format=text $httpVersion\r\n")
                    append("Host: $IP_CHECK_HOST\r\n")
                    append("User-Agent: $customUserAgent\r\n")
                    append("Connection: close\r\n")
                } else {
                    append("CONNECT $target $httpVersion\r\n")
                    append("Host: $target\r\n")
                    if (!useMinimalHeaders) {
                        append("User-Agent: $customUserAgent\r\n")
                        append("Proxy-Connection: keep-alive\r\n")
                    }
                }
                config.toBasicAuthHeader()?.let { auth ->
                    append("Proxy-Authorization: $auth\r\n")
                }
                append("\r\n")
            }.toString()

            val out = s.getOutputStream()
            out.write(req.toByteArray(Charsets.ISO_8859_1))
            out.flush()

            val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.ISO_8859_1))
            val statusLine = reader.readLine()?.trim().orEmpty()
            val code = statusLine.split(' ').getOrNull(1)?.toIntOrNull()
            if (code == 200 && !plainHttpGet) {
                return HttpAttemptResult(statusLine, code, "", "")
            }

            s.soTimeout = 1500
            val (detail, body) = readProxyErrorDetail(reader)
            return HttpAttemptResult(statusLine, code, detail, body)
        }
    }

    private fun readProxyErrorDetail(reader: BufferedReader): Pair<String, String> {
        return try {
            var contentLength = -1
            var isChunked = false
            val notableHeaders = mutableListOf<String>()
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val name = line.substring(0, colon).trim().lowercase()
                    val value = line.substring(colon + 1).trim()
                    when (name) {
                        "content-length" -> contentLength = value.toIntOrNull() ?: -1
                        "transfer-encoding" -> if (value.contains("chunked", ignoreCase = true)) {
                            isChunked = true
                        }
                        "x-squid-error", "proxy-authenticate", "server", "x-proxy-error", "www-authenticate" -> {
                            if (notableHeaders.size < 2 && value.isNotBlank()) {
                                notableHeaders.add("${line.substring(0, colon).trim()}: ${value.take(60)}")
                            }
                        }
                    }
                }
            }

            val rawBody = when {
                contentLength > 0 -> {
                    val toRead = minOf(contentLength, 400)
                    val buf = CharArray(toRead)
                    var readTotal = 0
                    while (readTotal < toRead) {
                        val n = reader.read(buf, readTotal, toRead - readTotal)
                        if (n <= 0) break
                        readTotal += n
                    }
                    String(buf, 0, readTotal)
                }
                isChunked -> {
                    val sizeLine = reader.readLine()?.trim()?.substringBefore(';') ?: ""
                    val chunkSize = sizeLine.toIntOrNull(16) ?: 0
                    if (chunkSize > 0) {
                        val toRead = minOf(chunkSize, 400)
                        val buf = CharArray(toRead)
                        var readTotal = 0
                        while (readTotal < toRead) {
                            val n = reader.read(buf, readTotal, toRead - readTotal)
                            if (n <= 0) break
                            readTotal += n
                        }
                        String(buf, 0, readTotal)
                    } else {
                        ""
                    }
                }
                else -> {
                    if (reader.ready()) {
                        val buf = CharArray(300)
                        val n = reader.read(buf, 0, buf.size)
                        if (n > 0) String(buf, 0, n) else ""
                    } else {
                        ""
                    }
                }
            }

            val cleanBody = rawBody
                .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("<[^>]*>"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(140)

            val detail = when {
                cleanBody.isNotBlank() && notableHeaders.isNotEmpty() ->
                    "$cleanBody (${notableHeaders.joinToString("; ")})"
                cleanBody.isNotBlank() -> cleanBody
                notableHeaders.isNotEmpty() -> notableHeaders.joinToString("; ")
                else -> ""
            }
            detail to cleanBody
        } catch (_: Exception) {
            "" to ""
        }
    }

    private fun fetchDirectPublicIp(): String {
        return try {
            val conn = (java.net.URL("https://$IP_CHECK_HOST/?format=text").openConnection() as java.net.HttpURLConnection).apply {
                connectTimeout = 2500
                readTimeout = 2500
                requestMethod = "GET"
            }
            conn.inputStream.bufferedReader().use { it.readLine()?.trim().orEmpty() }.take(45)
        } catch (_: Exception) {
            ""
        }
    }

    private fun testSocks5Proxy(config: ProxyConfig, startMs: Long): ProxyTestResult {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(config.host, config.port), CONNECT_TIMEOUT_MS)
            socket.soTimeout = READ_TIMEOUT_MS

            val out = socket.getOutputStream()
            val input = socket.getInputStream()

            val hasAuth = config.username.isNotBlank()
            val greeting = if (hasAuth) {
                byteArrayOf(0x05, 0x02, 0x00, 0x02)
            } else {
                byteArrayOf(0x05, 0x01, 0x00)
            }
            out.write(greeting)
            out.flush()

            val reply = ByteArray(2)
            if (input.read(reply) != 2 || reply[0].toInt() != 0x05) {
                return ProxyTestResult(
                    false,
                    "No responde como proxy SOCKS5. Verifica si es HTTP/HTTPS."
                )
            }

            when (reply[1].toInt() and 0xFF) {
                0x00 -> {
                    val latency = System.currentTimeMillis() - startMs
                    return ProxyTestResult(true, "Proxy SOCKS5 conectado OK (${latency} ms).")
                }
                0x02 -> {
                    if (!hasAuth) {
                        return ProxyTestResult(false, "El proxy SOCKS5 exige usuario y contraseña.")
                    }
                    val userBytes = config.username.toByteArray(Charsets.UTF_8)
                    val passBytes = config.password.toByteArray(Charsets.UTF_8)
                    val authPacket = ByteArray(3 + userBytes.size + passBytes.size)
                    authPacket[0] = 0x01
                    authPacket[1] = userBytes.size.toByte()
                    System.arraycopy(userBytes, 0, authPacket, 2, userBytes.size)
                    authPacket[2 + userBytes.size] = passBytes.size.toByte()
                    System.arraycopy(passBytes, 0, authPacket, 3 + userBytes.size, passBytes.size)
                    out.write(authPacket)
                    out.flush()

                    val authReply = ByteArray(2)
                    if (input.read(authReply) != 2 || authReply[1].toInt() != 0x00) {
                        return ProxyTestResult(false, "SOCKS5 rechazó usuario o contraseña.")
                    }
                    val latency = System.currentTimeMillis() - startMs
                    return ProxyTestResult(true, "Proxy SOCKS5 autenticado OK (${latency} ms).")
                }
                0xFF -> return ProxyTestResult(false, "El proxy SOCKS5 rechazó el método de autenticación.")
                else -> return ProxyTestResult(false, "Respuesta SOCKS5 inesperada (${reply[1].toInt()}).")
            }
        }
    }
}
