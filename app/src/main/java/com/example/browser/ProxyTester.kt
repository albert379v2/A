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
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

data class ProxyTestResult(
    val ok: Boolean,
    val message: String
)

/**
 * Direct on-demand proxy connectivity test for HTTP, HTTPS, and SOCKS5 proxies.
 * Surfaces exact upstream status codes, server error details (e.g. Squid ACL / Authorized IP),
 * and round-trip latency without modifying browser traffic.
 */
object ProxyTester {
    private const val CONNECT_TIMEOUT_MS = 6000
    private const val READ_TIMEOUT_MS = 6000
    private const val TEST_TARGET = "api.ipify.org:443"
    private const val DDG_TARGET = "duckduckgo.com:443"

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

    private data class ConnectReply(
        val statusLine: String,
        val code: Int?,
        val detail: String
    )

    private fun testHttpOrHttpsProxy(
        config: ProxyConfig,
        useTls: Boolean,
        startMs: Long
    ): ProxyTestResult {
        val reply = sendConnect(config, useTls, TEST_TARGET)
        val latency = System.currentTimeMillis() - startMs

        if (reply.statusLine.isEmpty()) {
            return ProxyTestResult(
                false,
                "El proxy cerró la conexión sin responder (${latency} ms). Verifica si es SOCKS5 o HTTPS."
            )
        }

        if (reply.code == 200) {
            // A CONNECT 200 alone does not prove egress: open a second
            // tunnel, complete TLS to the target with hostname
            // verification and require a real HTTP response through it.
            val egressOk = runCatching {
                openHttpTunnel(config, useTls, TEST_TARGET).use { tunnel ->
                    verifyHttpsEgress(tunnel, TEST_TARGET.substringBefore(':'))
                }
            }.getOrDefault(false)
            if (!egressOk) {
                return ProxyTestResult(
                    false,
                    "El proxy aceptó el túnel pero no se pudo verificar la salida HTTPS a $TEST_TARGET."
                )
            }
            val ddgReply = runCatching { sendConnect(config, useTls, DDG_TARGET) }.getOrNull()
            if (ddgReply != null && ddgReply.code != 200 && ddgReply.code != null) {
                val suffix = if (ddgReply.detail.isNotBlank()) " · ${ddgReply.detail}" else ""
                return ProxyTestResult(
                    true,
                    "Proxy ${config.type.displayName} conectado OK (${latency} ms). El servidor proxy respondió ${ddgReply.code} solo a duckduckgo.com$suffix"
                )
            }
            return ProxyTestResult(true, "Proxy ${config.type.displayName} conectado OK (${latency} ms).")
        }

        val suffix = if (reply.detail.isNotBlank()) " · ${reply.detail}" else ""
        return when (reply.code) {
            407 -> ProxyTestResult(
                false,
                "Error 407: usuario o contraseña incorrectos (o faltan credenciales).$suffix"
            )
            403 -> ProxyTestResult(
                false,
                "Error 403: el proxy rechazó la conexión (revisa IP autorizada o credenciales).$suffix"
            )
            else -> ProxyTestResult(
                false,
                "Respuesta del proxy: ${reply.statusLine}$suffix"
            )
        }
    }

    /** Opens a CONNECT tunnel and returns the live socket on HTTP 200. */
    private fun openHttpTunnel(
        config: ProxyConfig,
        useTls: Boolean,
        target: String
    ): Socket {
        val rawSocket = Socket()
        rawSocket.connect(InetSocketAddress(config.host, config.port), CONNECT_TIMEOUT_MS)
        rawSocket.soTimeout = READ_TIMEOUT_MS

        val socket: Socket = if (useTls) {
            wrapTls(rawSocket, config.host, config.port)
        } else {
            rawSocket
        }
        val req = buildString {
            append("CONNECT ").append(target).append(" HTTP/1.1\r\n")
            append("Host: ").append(target).append("\r\n")
            append("Proxy-Connection: keep-alive\r\n")
            config.toBasicAuthHeader()?.let { auth ->
                append("Proxy-Authorization: ").append(auth).append("\r\n")
            }
            append("\r\n")
        }
        val out = socket.getOutputStream()
        out.write(req.toByteArray(Charsets.ISO_8859_1))
        out.flush()
        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.ISO_8859_1))
        val statusLine = reader.readLine()?.trim().orEmpty()
        val code = statusLine.split(' ').getOrNull(1)?.toIntOrNull()
        if (code != 200) {
            socket.close()
            throw IllegalStateException("CONNECT rechazado ($statusLine)")
        }
        return socket
    }

    private fun wrapTls(raw: Socket, host: String, port: Int): SSLSocket {
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val ssl = factory.createSocket(raw, host, port, true) as SSLSocket
        // Verify the certificate belongs to the host before sending
        // credentials or trusting the response over this socket.
        val params = ssl.sslParameters
        params.endpointIdentificationAlgorithm = "HTTPS"
        ssl.sslParameters = params
        ssl.soTimeout = READ_TIMEOUT_MS
        ssl.startHandshake()
        return ssl
    }

    /**
     * Completes TLS to [host] over an already-tunneled socket and requires
     * an HTTP 200 from a real GET, proving end-to-end egress through the
     * proxy instead of trusting the proxy's own greeting/CONNECT reply.
     */
    private fun verifyHttpsEgress(tunnel: Socket, host: String): Boolean {
        val ssl = wrapTls(tunnel, host, 443)
        val out = ssl.getOutputStream()
        out.write(
            ("GET / HTTP/1.1\r\nHost: $host\r\n" +
                "User-Agent: VaultTab-ProxyTest\r\nConnection: close\r\n\r\n")
                .toByteArray(Charsets.ISO_8859_1)
        )
        out.flush()
        val reader = BufferedReader(InputStreamReader(ssl.getInputStream(), Charsets.ISO_8859_1))
        val statusLine = reader.readLine()?.trim().orEmpty()
        return statusLine.split(' ').getOrNull(1)?.toIntOrNull() == 200
    }

    private fun sendConnect(
        config: ProxyConfig,
        useTls: Boolean,
        target: String
    ): ConnectReply {
        val rawSocket = Socket()
        rawSocket.connect(InetSocketAddress(config.host, config.port), CONNECT_TIMEOUT_MS)
        rawSocket.soTimeout = READ_TIMEOUT_MS

        val socket: Socket = if (useTls) {
            wrapTls(rawSocket, config.host, config.port)
        } else {
            rawSocket
        }

        socket.use { s ->
            val req = buildString {
                append("CONNECT ").append(target).append(" HTTP/1.1\r\n")
                append("Host: ").append(target).append("\r\n")
                append("Proxy-Connection: keep-alive\r\n")
                config.toBasicAuthHeader()?.let { auth ->
                    append("Proxy-Authorization: ").append(auth).append("\r\n")
                }
                append("\r\n")
            }

            val out = s.getOutputStream()
            out.write(req.toByteArray(Charsets.ISO_8859_1))
            out.flush()

            val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.ISO_8859_1))
            val statusLine = reader.readLine()?.trim().orEmpty()
            val code = statusLine.split(' ').getOrNull(1)?.toIntOrNull()
            if (code == 200 || statusLine.isEmpty()) {
                return ConnectReply(statusLine, code, "")
            }

            s.soTimeout = 1200
            val detail = readErrorDetail(reader)
            return ConnectReply(statusLine, code, detail)
        }
    }

    private fun readErrorDetail(reader: BufferedReader): String {
        return try {
            var contentLength = -1
            val headers = mutableListOf<String>()
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val key = line.substring(0, colon).trim()
                    val lower = key.lowercase()
                    val value = line.substring(colon + 1).trim()
                    if (lower == "content-length") {
                        contentLength = value.toIntOrNull() ?: -1
                    } else if (lower == "server" || lower == "x-squid-error" || lower == "proxy-authenticate") {
                        if (value.isNotBlank() && headers.size < 2) {
                            headers.add("$key: ${value.take(60)}")
                        }
                    }
                }
            }

            val body = if (contentLength > 0) {
                val toRead = minOf(contentLength, 600)
                val buf = CharArray(toRead)
                var read = 0
                while (read < toRead) {
                    val n = reader.read(buf, read, toRead - read)
                    if (n <= 0) break
                    read += n
                }
                String(buf, 0, read)
                    .replace(Regex("<!--[\\s\\S]*?-->"), " ")
                    .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
                    .replace(Regex("<[^>]*>"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                    .take(160)
            } else {
                ""
            }

            when {
                body.isNotBlank() && headers.isNotEmpty() -> "$body (${headers.joinToString("; ")})"
                body.isNotBlank() -> body
                headers.isNotEmpty() -> headers.joinToString("; ")
                else -> ""
            }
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
                    return verifySocks5Egress(socket, startMs, authenticated = false)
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
                    return verifySocks5Egress(socket, startMs, authenticated = true)
                }
                0xFF -> return ProxyTestResult(false, "El proxy SOCKS5 rechazó el método de autenticación.")
                else -> return ProxyTestResult(false, "Respuesta SOCKS5 inesperada (${reply[1].toInt()}).")
            }
        }
    }

    /**
     * A SOCKS5 greeting/auth success alone proves nothing about egress:
     * CONNECT to a real HTTPS target by domain name (remote DNS through
     * the proxy), then require TLS + HTTP 200 through the tunnel.
     */
    private fun verifySocks5Egress(
        socket: Socket,
        startMs: Long,
        authenticated: Boolean
    ): ProxyTestResult {
        val host = TEST_TARGET.substringBefore(':')
        val port = TEST_TARGET.substringAfter(':').toInt()
        val out = socket.getOutputStream()
        val input = socket.getInputStream()
        val hostBytes = host.toByteArray(Charsets.UTF_8)
        val connectReq = ByteArray(7 + hostBytes.size)
        connectReq[0] = 0x05
        connectReq[1] = 0x01 // CONNECT
        connectReq[2] = 0x00
        connectReq[3] = 0x03 // DOMAINNAME: proxy resolves DNS
        connectReq[4] = hostBytes.size.toByte()
        System.arraycopy(hostBytes, 0, connectReq, 5, hostBytes.size)
        connectReq[5 + hostBytes.size] = ((port shr 8) and 0xFF).toByte()
        connectReq[6 + hostBytes.size] = (port and 0xFF).toByte()
        out.write(connectReq)
        out.flush()

        val replyHead = readExact(input, 4)
        if (replyHead[0].toInt() != 0x05 || replyHead[1].toInt() != 0x00) {
            return ProxyTestResult(
                false,
                "SOCKS5 saludó bien pero rechazó CONNECT a $TEST_TARGET " +
                    "(código ${replyHead[1].toInt() and 0xFF})."
            )
        }
        val toSkip = when (replyHead[3].toInt() and 0xFF) {
            0x01 -> 4 + 2
            0x04 -> 16 + 2
            0x03 -> (readExact(input, 1)[0].toInt() and 0xFF) + 2
            else -> 0
        }
        if (toSkip > 0) readExact(input, toSkip)

        val egressOk = runCatching { verifyHttpsEgress(socket, host) }.getOrDefault(false)
        val latency = System.currentTimeMillis() - startMs
        return if (egressOk) {
            ProxyTestResult(
                true,
                "Proxy SOCKS5 ${if (authenticated) "autenticado y " else ""}" +
                    "verificado con salida HTTPS a $host OK (${latency} ms)."
            )
        } else {
            ProxyTestResult(
                false,
                "SOCKS5 aceptó CONNECT pero no se pudo verificar la salida HTTPS a $host."
            )
        }
    }

    private fun readExact(input: java.io.InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var read = 0
        while (read < count) {
            val n = input.read(buf, read, count - read)
            if (n <= 0) throw IllegalStateException("Conexión cerrada prematuramente por el proxy")
            read += n
        }
        return buf
    }
}
