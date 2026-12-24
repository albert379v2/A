package com.example.browser

import com.example.data.ProxyConfig
import com.example.data.ProxyType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Queries a lightweight JSON IP-intelligence endpoint directly through the target profile's
 * proxy socket (HTTP, HTTPS, SOCKS5, or DIRECT) without mutating global java.net.Authenticator
 * state and without leaking the device's real IP outside the profile proxy.
 */
object IpQualityClient {

    private const val CONNECT_TIMEOUT_MS = 7000
    private const val READ_TIMEOUT_MS = 8000
    private const val MAX_RESPONSE_BYTES = 32 * 1024

    suspend fun fetch(config: ProxyConfig): Result<FastIpSnapshot> = withContext(Dispatchers.IO) {
        // Fail closed: a profile that asks for a proxy but has an incomplete
        // configuration must never be checked over a direct connection, or the
        // report would present the device's real IP as the profile's IP.
        if (config.isInvalid) {
            return@withContext Result.failure(
                IllegalStateException(
                    "Configuración de proxy inválida: verifica Host y Puerto. " +
                        "No se consultó la IP para no exponer la conexión directa."
                )
            )
        }
        // HTTPS only: ip-api.com's free endpoint is HTTP-only, so it is no
        // longer used; ipwho.is serves the same data over TLS.
        // Latency is the median of up to 3 timed requests through the same
        // proxy route; the first successful snapshot is the one reported.
        // Extra samples that fail are ignored rather than failing the check.
        var snapshot: FastIpSnapshot? = null
        val latencies = mutableListOf<Long>()
        var firstError: Throwable? = null
        repeat(3) {
            val startMs = System.currentTimeMillis()
            val attempt = runCatching {
                val body = httpGetViaProxy(
                    config = config,
                    host = "ipwho.is",
                    port = 443,
                    path = "/",
                    useTls = true
                )
                parseIpWhoJson(body, System.currentTimeMillis() - startMs)
            }
            attempt.onSuccess { snap ->
                latencies.add(System.currentTimeMillis() - startMs)
                if (snapshot == null) snapshot = snap
            }.onFailure { err ->
                if (firstError == null) firstError = err
            }
            if (snapshot == null) return@repeat
        }
        val ipWhoResult = snapshot?.let { snap ->
            Result.success(
                snap.copy(
                    latencyMs = SessionHealthEvaluator.medianLatencyMs(latencies),
                    latencySampleCount = latencies.size
                )
            )
        } ?: Result.failure(firstError ?: IllegalStateException("Sin respuesta de ipwho.is"))
        if (ipWhoResult.isSuccess) {
            return@withContext ipWhoResult
        }

        val err = ipWhoResult.exceptionOrNull()
        val msg = when (err) {
            is UnknownHostException -> "No se pudo resolver el host del proxy o del servicio IP."
            is SocketTimeoutException -> "Tiempo de espera agotado al consultar la IP por el proxy."
            else -> err?.localizedMessage?.take(120) ?: "No se pudo obtener información de la IP."
        }
        Result.failure(Exception(msg, err))
    }

    /**
     * Single exit lookup through the given proxy, for the profile form's
     * "Autodetectar desde el proxy". Unlike [fetch] it takes one sample
     * instead of a latency median, and it refuses direct or incomplete
     * configs: autodetect must never query from the device's real IP.
     *
     * Sources are tried in order, first success wins, all over HTTPS through
     * the proxy (same order IncogNav used, minus its clear-HTTP source,
     * which was already removed from the health check in PR #6):
     * ipwho.is, worker.freeipapi.app, ipapi.co.
     */
    suspend fun fetchExit(config: ProxyConfig): Result<DetectedProxyExit> =
        withContext(Dispatchers.IO) {
            if (!ProxyAutodetectRules.canAutodetect(config)) {
                return@withContext Result.failure(
                    IllegalStateException(
                        "Completa el proxy (tipo, host y puerto) para autodetectar. " +
                            "No se hizo ninguna conexión."
                    )
                )
            }
            val sources: List<Pair<String, (String) -> DetectedProxyExit>> = listOf(
                "ipwho.is" to { body ->
                    val snap = parseIpWhoJson(body, latencyMs = 0L)
                    DetectedProxyExit(snap.ip, snap.country, snap.countryCode, snap.city, snap.timezone)
                },
                "worker.freeipapi.app" to { body -> parseFreeIpApiJson(body) },
                "ipapi.co" to { body -> parseIpApiCoJson(body) }
            )
            val paths = mapOf(
                "ipwho.is" to "/",
                "worker.freeipapi.app" to "/",
                "ipapi.co" to "/json/"
            )
            var lastError: Throwable? = null
            for ((host, parser) in sources) {
                val attempt = runCatching {
                    val body = httpGetViaProxy(
                        config = config,
                        host = host,
                        port = 443,
                        path = paths.getValue(host),
                        useTls = true
                    )
                    parser(body)
                }
                attempt.onSuccess { return@withContext Result.success(it) }
                lastError = attempt.exceptionOrNull()
            }
            val err = lastError
            val msg = when (err) {
                is UnknownHostException ->
                    "No se pudo resolver el host del proxy o de los servicios IP."
                is SocketTimeoutException ->
                    "Tiempo de espera agotado al consultar la salida por el proxy. " +
                        "Verifica que el proxy esté activo."
                else -> err?.localizedMessage?.take(140)
                    ?: "No se pudo consultar la salida por el proxy."
            }
            Result.failure(Exception(msg, err))
        }

    /** freeipapi worker shape: ipAddress/countryName/countryCode/cityName/timeZone. */
    private fun parseFreeIpApiJson(body: String): DetectedProxyExit {
        val json = JSONObject(body)
        val ip = json.optString("ipAddress").ifBlank { json.optString("ip") }.trim()
        if (ip.isEmpty()) throw IllegalStateException("Respuesta de freeipapi sin IP")
        return DetectedProxyExit(
            ip = ip,
            country = json.optString("countryName").trim(),
            countryCode = json.optString("countryCode").trim(),
            city = json.optString("cityName").trim(),
            timezone = json.optString("timeZone").trim()
        )
    }

    /** ipapi.co shape: ip/country_name/country_code/city/timezone. */
    private fun parseIpApiCoJson(body: String): DetectedProxyExit {
        val json = JSONObject(body)
        if (json.optBoolean("error", false)) {
            throw IllegalStateException(
                json.optString("reason", "ipapi.co rechazó la consulta")
            )
        }
        val ip = json.optString("ip").trim()
        if (ip.isEmpty()) throw IllegalStateException("Respuesta de ipapi.co sin IP")
        return DetectedProxyExit(
            ip = ip,
            country = json.optString("country_name").trim(),
            countryCode = json.optString("country_code").trim(),
            city = json.optString("city").trim(),
            timezone = json.optString("timezone").trim()
        )
    }

    private fun parseIpWhoJson(body: String, latencyMs: Long): FastIpSnapshot {
        val json = JSONObject(body)
        if (json.has("success") && !json.optBoolean("success", true)) {
            throw IllegalStateException(json.optString("message", "ipwho.is rechazó la consulta"))
        }
        val ip = json.optString("ip").trim()
        if (ip.isEmpty()) throw IllegalStateException("Respuesta de ipwho.is sin IP")
        val tzObj = json.optJSONObject("timezone")
        val connObj = json.optJSONObject("connection")
        val secObj = json.optJSONObject("security")
        val hosting = secObj?.let { if (it.has("hosting")) it.optBoolean("hosting") else null }
        val proxy = secObj?.let {
            if (it.has("proxy") || it.has("vpn") || it.has("tor")) {
                it.optBoolean("proxy") || it.optBoolean("vpn") || it.optBoolean("tor")
            } else null
        }
        return FastIpSnapshot(
            ip = ip,
            country = json.optString("country").trim(),
            countryCode = json.optString("country_code").trim(),
            city = json.optString("city").trim(),
            isp = connObj?.optString("isp").orEmpty().ifBlank { connObj?.optString("org").orEmpty() }.trim(),
            asn = connObj?.optInt("asn", 0)?.takeIf { it > 0 }?.let { "AS$it" }.orEmpty(),
            timezone = tzObj?.optString("id").orEmpty().trim(),
            offsetSeconds = tzObj?.let { if (it.has("offset")) it.optInt("offset") else null },
            isHosting = hosting,
            isProxy = proxy,
            isMobile = null,
            latencyMs = latencyMs,
            source = "ipwho.is"
        )
    }

    private fun httpGetViaProxy(
        config: ProxyConfig,
        host: String,
        port: Int,
        path: String,
        useTls: Boolean
    ): String {
        if (config.isInvalid) {
            throw IllegalStateException(
                "Configuración de proxy inválida: verifica Host y Puerto."
            )
        }
        val socket: Socket = when {
            config.type == ProxyType.DIRECT -> {
                val raw = Socket()
                raw.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
                raw.soTimeout = READ_TIMEOUT_MS
                if (useTls) wrapTls(raw, host, port) else raw
            }
            config.type == ProxyType.HTTP || config.type == ProxyType.HTTPS -> {
                val raw = Socket()
                raw.connect(InetSocketAddress(config.host, config.port), CONNECT_TIMEOUT_MS)
                raw.soTimeout = READ_TIMEOUT_MS
                val proxySocket = if (config.type == ProxyType.HTTPS) {
                    wrapTls(raw, config.host, config.port)
                } else {
                    raw
                }
                if (useTls) {
                    sendHttpConnect(proxySocket, config, host, port)
                    wrapTls(proxySocket, host, port)
                } else {
                    return sendHttpGetOverHttpProxy(proxySocket, config, host, port, path)
                }
            }
            config.type == ProxyType.SOCKS5 -> {
                val sock = openSocks5Tunnel(config, host, port)
                if (useTls) wrapTls(sock, host, port) else sock
            }
            else -> throw IllegalStateException("Tipo de proxy no soportado")
        }

        socket.use { s ->
            val req = buildString {
                append("GET ").append(path).append(" HTTP/1.1\r\n")
                append("Host: ").append(host).append("\r\n")
                append("User-Agent: Mozilla/5.0 (Android 14; Mobile; rv:143.0) Gecko/143.0 Firefox/143.0\r\n")
                append("Accept: application/json\r\n")
                append("Connection: close\r\n\r\n")
            }
            val out = s.getOutputStream()
            out.write(req.toByteArray(Charsets.ISO_8859_1))
            out.flush()
            return readHttpResponseBody(s)
        }
    }

    private fun sendHttpGetOverHttpProxy(
        proxySocket: Socket,
        config: ProxyConfig,
        host: String,
        port: Int,
        path: String
    ): String {
        proxySocket.use { s ->
            val targetUrl = if (port == 80) "http://$host$path" else "http://$host:$port$path"
            val req = buildString {
                append("GET ").append(targetUrl).append(" HTTP/1.1\r\n")
                append("Host: ").append(host).append("\r\n")
                append("User-Agent: Mozilla/5.0 (Android 14; Mobile; rv:143.0) Gecko/143.0 Firefox/143.0\r\n")
                append("Accept: application/json\r\n")
                config.toBasicAuthHeader()?.let { auth ->
                    append("Proxy-Authorization: ").append(auth).append("\r\n")
                }
                append("Connection: close\r\n\r\n")
            }
            val out = s.getOutputStream()
            out.write(req.toByteArray(Charsets.ISO_8859_1))
            out.flush()
            return readHttpResponseBody(s)
        }
    }

    private fun sendHttpConnect(socket: Socket, config: ProxyConfig, host: String, port: Int) {
        val req = buildString {
            append("CONNECT ").append(host).append(":").append(port).append(" HTTP/1.1\r\n")
            append("Host: ").append(host).append(":").append(port).append("\r\n")
            config.toBasicAuthHeader()?.let { auth ->
                append("Proxy-Authorization: ").append(auth).append("\r\n")
            }
            append("\r\n")
        }
        val out = socket.getOutputStream()
        out.write(req.toByteArray(Charsets.ISO_8859_1))
        out.flush()

        val input = BufferedInputStream(socket.getInputStream())
        val headersText = readUntilHeaderEnd(input)
        val statusLine = headersText.lineSequence().firstOrNull().orEmpty().trim()
        val code = statusLine.split(' ').getOrNull(1)?.toIntOrNull()
        if (code != 200) {
            socket.close()
            throw IllegalStateException("Proxy rechazó túnel CONNECT ($statusLine)")
        }
    }

    private fun openSocks5Tunnel(config: ProxyConfig, host: String, port: Int): Socket {
        val socket = Socket()
        socket.connect(InetSocketAddress(config.host, config.port), CONNECT_TIMEOUT_MS)
        socket.soTimeout = READ_TIMEOUT_MS
        val out = socket.getOutputStream()
        val input = socket.getInputStream()

        val hasAuth = config.username.isNotBlank()
        out.write(if (hasAuth) byteArrayOf(0x05, 0x02, 0x00, 0x02) else byteArrayOf(0x05, 0x01, 0x00))
        out.flush()

        val methodReply = readExact(input, 2)
        if (methodReply[0].toInt() != 0x05) {
            socket.close()
            throw IllegalStateException("Respuesta SOCKS5 inválida")
        }
        when (methodReply[1].toInt() and 0xFF) {
            0x00 -> Unit
            0x02 -> {
                if (!hasAuth) {
                    socket.close()
                    throw IllegalStateException("El proxy SOCKS5 requiere credenciales")
                }
                val u = config.username.toByteArray(Charsets.UTF_8)
                val p = config.password.toByteArray(Charsets.UTF_8)
                val pkt = ByteArray(3 + u.size + p.size)
                pkt[0] = 0x01
                pkt[1] = u.size.toByte()
                System.arraycopy(u, 0, pkt, 2, u.size)
                pkt[2 + u.size] = p.size.toByte()
                System.arraycopy(p, 0, pkt, 3 + u.size, p.size)
                out.write(pkt)
                out.flush()
                val authReply = readExact(input, 2)
                if (authReply[1].toInt() != 0x00) {
                    socket.close()
                    throw IllegalStateException("Credenciales SOCKS5 rechazadas")
                }
            }
            else -> {
                socket.close()
                throw IllegalStateException("Método de autenticación SOCKS5 no soportado")
            }
        }

        // Send CONNECT with domain name (remote DNS via proxy)
        val hostBytes = host.toByteArray(Charsets.UTF_8)
        val connectReq = ByteArray(7 + hostBytes.size)
        connectReq[0] = 0x05
        connectReq[1] = 0x01 // CONNECT
        connectReq[2] = 0x00
        connectReq[3] = 0x03 // DOMAINNAME
        connectReq[4] = hostBytes.size.toByte()
        System.arraycopy(hostBytes, 0, connectReq, 5, hostBytes.size)
        connectReq[5 + hostBytes.size] = ((port shr 8) and 0xFF).toByte()
        connectReq[6 + hostBytes.size] = (port and 0xFF).toByte()
        out.write(connectReq)
        out.flush()

        val replyHead = readExact(input, 4)
        if (replyHead[1].toInt() != 0x00) {
            socket.close()
            throw IllegalStateException("SOCKS5 rechazó conexión al destino (código ${replyHead[1].toInt() and 0xFF})")
        }
        val toSkip = when (replyHead[3].toInt() and 0xFF) {
            0x01 -> 4 + 2 // IPv4 + port
            0x04 -> 16 + 2 // IPv6 + port
            0x03 -> (readExact(input, 1)[0].toInt() and 0xFF) + 2
            else -> 0
        }
        if (toSkip > 0) readExact(input, toSkip)
        return socket
    }

    private fun wrapTls(raw: Socket, host: String, port: Int): SSLSocket {
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val ssl = factory.createSocket(raw, host, port, true) as SSLSocket
        ssl.soTimeout = READ_TIMEOUT_MS
        // Verify the certificate actually belongs to the host we asked for;
        // without this any valid cert for another domain would be accepted.
        val params = ssl.sslParameters
        params.endpointIdentificationAlgorithm = "HTTPS"
        ssl.sslParameters = params
        ssl.startHandshake()
        return ssl
    }

    private fun readHttpResponseBody(socket: Socket): String {
        val input = BufferedInputStream(socket.getInputStream())
        val rawHeaders = readUntilHeaderEnd(input)
        val lines = rawHeaders.split("\r\n")
        val statusLine = lines.firstOrNull().orEmpty()
        val code = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: 0
        val isChunked = lines.any {
            it.startsWith("transfer-encoding:", ignoreCase = true) &&
                it.contains("chunked", ignoreCase = true)
        }

        val bodyBytes = ByteArrayOutputStream()
        val buf = ByteArray(2048)
        var total = 0
        while (total < MAX_RESPONSE_BYTES) {
            val n = input.read(buf, 0, minOf(buf.size, MAX_RESPONSE_BYTES - total))
            if (n <= 0) break
            bodyBytes.write(buf, 0, n)
            total += n
        }
        val rawBody = bodyBytes.toString("UTF-8")
        val decodedBody = if (isChunked) decodeChunkedBody(rawBody) else rawBody
        if (code !in 200..299) {
            throw IllegalStateException("Servicio IP respondió HTTP $code")
        }
        return decodedBody.trim()
    }

    private fun decodeChunkedBody(input: String): String {
        val sb = StringBuilder()
        var idx = 0
        while (idx < input.length) {
            val crlf = input.indexOf("\r\n", idx)
            if (crlf < 0) break
            val sizeHex = input.substring(idx, crlf).substringBefore(';').trim()
            val chunkSize = sizeHex.toIntOrNull(16) ?: break
            if (chunkSize == 0) break
            val start = crlf + 2
            val end = (start + chunkSize).coerceAtMost(input.length)
            sb.append(input, start, end)
            idx = end + 2
        }
        return if (sb.isNotEmpty()) sb.toString() else input
    }

    private fun readUntilHeaderEnd(input: BufferedInputStream): String {
        val out = ByteArrayOutputStream()
        var state = 0
        while (out.size() < 16_384) {
            val b = input.read()
            if (b < 0) break
            out.write(b)
            state = when (state) {
                0 -> if (b == '\r'.code) 1 else 0
                1 -> if (b == '\n'.code) 2 else if (b == '\r'.code) 1 else 0
                2 -> if (b == '\r'.code) 3 else 0
                3 -> if (b == '\n'.code) break else if (b == '\r'.code) 1 else 0
                else -> 0
            }
        }
        return out.toString("ISO_8859_1")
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

