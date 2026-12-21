package com.example.browser

import android.util.Log
import com.example.data.ProxyConfig
import com.example.data.ProxyType
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Local loopback (127.0.0.1) HTTP proxy relay for upstream HTTP/HTTPS proxies.
 *
 * Benefits:
 * 1. Injects Proxy-Authorization directly on every upstream CONNECT/HTTP request.
 * 2. When an upstream Squid/ACL proxy returns 403 ERR_ACCESS_DENIED on a domain name
 *    (like `CONNECT duckduckgo.com:443`) while allowing IPv4 literals, transparently
 *    resolves the domain's A record via DNS-over-HTTPS (1.1.1.1) routed THROUGH the
 *    same upstream proxy (zero ISP DNS leak) and retries `CONNECT <ipv4>:<port>`.
 *    GeckoView still performs full end-to-end TLS handshake with the original SNI and
 *    validates the real website certificate.
 */
class LocalProxyRelay(
    private val ipv4ResolverOverride: ((ProxyConfig, String) -> String?)? = null
) {

    companion object {
        private const val TAG = "LocalProxyRelay"
        private const val UPSTREAM_CONNECT_TIMEOUT_MS = 8000
        private const val UPSTREAM_READ_TIMEOUT_MS = 10000
        private const val MAX_HEADER_BYTES = 32 * 1024
        private const val IPV4_CACHE_TTL_MS = 5 * 60 * 1000L
        private const val DOH_PORT = 443
    }

    private data class UpstreamKey(
        val type: ProxyType,
        val host: String,
        val port: Int,
        val username: String,
        val password: String
    ) {
        fun toProxyConfig(): ProxyConfig = ProxyConfig(
            type = type,
            host = host,
            port = port,
            username = username,
            password = password
        )
    }

    private data class CachedIp(
        val ip: String,
        val expiresAtMs: Long
    )

    private class RelayInstance(
        val key: UpstreamKey,
        val serverSocket: ServerSocket
    ) {
        val port: Int = serverSocket.localPort
        val ipv4FallbackCache = ConcurrentHashMap<String, CachedIp>()
        @Volatile
        var running: Boolean = true
    }

    private val relays = ConcurrentHashMap<UpstreamKey, RelayInstance>()
    private val acceptExecutor = Executors.newCachedThreadPool()
    private val ioExecutor = Executors.newCachedThreadPool()

    /**
     * Returns the local 127.0.0.1 relay port for an HTTP/HTTPS proxy config,
     * starting a loopback ServerSocket lazily if one does not exist yet.
     */
    fun ensureRelayPort(config: ProxyConfig): Int? {
        if (!config.isConfigured) return null
        if (config.type != ProxyType.HTTP && config.type != ProxyType.HTTPS) return null
        val cleanHost = ProxyConfig.normalizeHost(config.host)
        if (cleanHost.isEmpty() || config.port !in 1..65535) return null

        val key = UpstreamKey(
            type = config.type,
            host = cleanHost,
            port = config.port,
            username = config.username.trim(),
            password = config.password
        )

        relays[key]?.let { existing ->
            if (existing.running && !existing.serverSocket.isClosed) {
                return existing.port
            }
        }

        synchronized(relays) {
            relays[key]?.let { existing ->
                if (existing.running && !existing.serverSocket.isClosed) {
                    return existing.port
                }
            }
            return try {
                val loopback = InetAddress.getByName("127.0.0.1")
                val server = ServerSocket(0, 64, loopback)
                val instance = RelayInstance(key, server)
                relays[key] = instance
                acceptExecutor.execute { acceptLoop(instance) }
                instance.port
            } catch (e: IOException) {
                Log.e(TAG, "Failed to bind local loopback proxy relay", e)
                null
            }
        }
    }

    private fun acceptLoop(instance: RelayInstance) {
        while (instance.running && !instance.serverSocket.isClosed) {
            val client = try {
                instance.serverSocket.accept()
            } catch (_: IOException) {
                break
            }
            ioExecutor.execute {
                handleClient(instance, client)
            }
        }
    }

    private fun handleClient(instance: RelayInstance, client: Socket) {
        client.use { clientSock ->
            try {
                clientSock.soTimeout = UPSTREAM_READ_TIMEOUT_MS
                val clientIn = BufferedInputStream(clientSock.getInputStream())
                val clientOut = clientSock.getOutputStream()

                val headerBytes = readHttpHeaderBlock(clientIn) ?: return
                val headerText = String(headerBytes, Charsets.ISO_8859_1)
                val lines = headerText.split("\r\n")
                val requestLine = lines.firstOrNull()?.trim().orEmpty()
                if (requestLine.isEmpty()) return

                val parts = requestLine.split(' ')
                if (parts.size < 3) return
                val method = parts[0].uppercase()
                val target = parts[1]

                if (method == "CONNECT") {
                    handleConnect(instance, clientIn, clientOut, target, clientSock)
                } else {
                    handlePlainHttp(instance, clientIn, clientOut, lines, clientSock)
                }
            } catch (_: Exception) {
                // Client disconnected or upstream failed; socket closed by use{}
            }
        }
    }

    private fun handleConnect(
        instance: RelayInstance,
        clientIn: InputStream,
        clientOut: OutputStream,
        rawTarget: String,
        clientSock: Socket
    ) {
        val (host, port) = parseHostPort(rawTarget, defaultPort = 443) ?: run {
            sendSimpleError(clientOut, 400, "Bad Request")
            return
        }
        val config = instance.key.toProxyConfig()
        val lowerHost = host.lowercase()
        val isIp = isIpLiteral(host)

        // Check if this domain already required IPv4 fallback recently
        val cachedEntry = if (!isIp) instance.ipv4FallbackCache[lowerHost] else null
        val cachedIp = if (cachedEntry != null && cachedEntry.expiresAtMs > System.currentTimeMillis()) {
            cachedEntry.ip
        } else {
            if (cachedEntry != null) instance.ipv4FallbackCache.remove(lowerHost)
            null
        }

        val firstConnectTarget = if (cachedIp != null) "$cachedIp:$port" else "$host:$port"
        var attempt = openConnectTunnel(config, firstConnectTarget)

        // If upstream rejected the hostname with 403 (e.g. Squid dstdomain ERR_ACCESS_DENIED),
        // resolve the IPv4 via DoH (1.1.1.1 / 8.8.8.8) THROUGH the same upstream proxy and retry by IPv4.
        if (attempt != null && attempt.statusCode == 403 && cachedIp == null && !isIp) {
            val resolvedIp = ipv4ResolverOverride?.invoke(config, host)
                ?: resolveIpv4ViaProxyDoh(config, host)
            if (!resolvedIp.isNullOrBlank()) {
                val ipAttempt = openConnectTunnel(config, "$resolvedIp:$port")
                if (ipAttempt != null && ipAttempt.statusCode == 200) {
                    attempt.socket?.close()
                    instance.ipv4FallbackCache[lowerHost] = CachedIp(
                        ip = resolvedIp,
                        expiresAtMs = System.currentTimeMillis() + IPV4_CACHE_TTL_MS
                    )
                    attempt = ipAttempt
                } else {
                    ipAttempt?.socket?.close()
                }
            }
        }

        if (attempt == null) {
            sendSimpleError(clientOut, 502, "Bad Gateway")
            return
        }

        val upstreamSock = attempt.socket
        if (attempt.statusCode == 200 && upstreamSock != null) {
            upstreamSock.use { up ->
                // Clear timeouts during active bidirectional TLS tunneling
                clientSock.soTimeout = 0
                up.soTimeout = 0
                clientOut.write("HTTP/1.1 200 Connection established\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                clientOut.flush()
                val upIn = attempt.upstreamInput ?: up.getInputStream()
                relayBidirectional(clientIn, clientOut, upIn, up.getOutputStream())
            }
        } else {
            // Forward the upstream error response back to GeckoView
            try {
                clientOut.write(attempt.rawResponseBytes)
                clientOut.flush()
            } finally {
                upstreamSock?.close()
            }
        }
    }

    private fun handlePlainHttp(
        instance: RelayInstance,
        clientIn: InputStream,
        clientOut: OutputStream,
        requestLines: List<String>,
        clientSock: Socket
    ) {
        val config = instance.key.toProxyConfig()
        val upstreamSock = openUpstreamSocket(config) ?: run {
            sendSimpleError(clientOut, 502, "Bad Gateway")
            return
        }
        upstreamSock.use { up ->
            clientSock.soTimeout = 0
            up.soTimeout = 0

            val rebuilt = StringBuilder()
            var hasProxyAuth = false
            requestLines.forEachIndexed { idx, line ->
                if (idx == 0) {
                    rebuilt.append(line).append("\r\n")
                } else if (line.isNotEmpty()) {
                    val lower = line.lowercase()
                    if (lower.startsWith("proxy-authorization:")) {
                        hasProxyAuth = true
                    }
                    rebuilt.append(line).append("\r\n")
                }
            }
            if (!hasProxyAuth) {
                config.toBasicAuthHeader()?.let { auth ->
                    rebuilt.append("Proxy-Authorization: ").append(auth).append("\r\n")
                }
            }
            rebuilt.append("\r\n")

            val upOut = up.getOutputStream()
            upOut.write(rebuilt.toString().toByteArray(Charsets.ISO_8859_1))
            upOut.flush()

            relayBidirectional(clientIn, clientOut, up.getInputStream(), upOut)
        }
    }

    private data class ConnectAttempt(
        val socket: Socket?,
        val upstreamInput: InputStream?,
        val statusCode: Int,
        val responseHeaders: String,
        val bodySnippet: String,
        val rawResponseBytes: ByteArray
    )

    private fun openConnectTunnel(config: ProxyConfig, targetHostPort: String): ConnectAttempt? {
        val upSock = openUpstreamSocket(config) ?: return null
        return try {
            val req = StringBuilder().apply {
                append("CONNECT ").append(targetHostPort).append(" HTTP/1.1\r\n")
                append("Host: ").append(targetHostPort).append("\r\n")
                append("Proxy-Connection: keep-alive\r\n")
                config.toBasicAuthHeader()?.let { auth ->
                    append("Proxy-Authorization: ").append(auth).append("\r\n")
                }
                append("\r\n")
            }.toString()

            val out = upSock.getOutputStream()
            out.write(req.toByteArray(Charsets.ISO_8859_1))
            out.flush()

            val input = BufferedInputStream(upSock.getInputStream())
            val headerBytes = readHttpHeaderBlock(input)
            if (headerBytes == null) {
                upSock.close()
                return null
            }
            val headerText = String(headerBytes, Charsets.ISO_8859_1)
            val statusLine = headerText.substringBefore("\r\n")
            val code = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: 0

            if (code == 200) {
                return ConnectAttempt(
                    socket = upSock,
                    upstreamInput = input,
                    statusCode = 200,
                    responseHeaders = headerText,
                    bodySnippet = "",
                    rawResponseBytes = headerBytes
                )
            }

            // Read bounded error body if present so upstream error messages remain intact
            val bodyBytes = readOptionalErrorBody(input, headerText)
            val combined = ByteArray(headerBytes.size + bodyBytes.size)
            System.arraycopy(headerBytes, 0, combined, 0, headerBytes.size)
            System.arraycopy(bodyBytes, 0, combined, headerBytes.size, bodyBytes.size)
            val snippet = String(bodyBytes, Charsets.ISO_8859_1).take(300)
            upSock.close()
            ConnectAttempt(
                socket = null,
                upstreamInput = null,
                statusCode = code,
                responseHeaders = headerText,
                bodySnippet = snippet,
                rawResponseBytes = combined
            )
        } catch (_: Exception) {
            runCatching { upSock.close() }
            null
        }
    }

    /**
     * Resolves an IPv4 A record via DNS-over-HTTPS (1.1.1.1 or 8.8.8.8)
     * routed strictly THROUGH the upstream proxy so the phone's local ISP never sees the query.
     */
    private fun resolveIpv4ViaProxyDoh(config: ProxyConfig, hostname: String): String? {
        val dohEndpoints = listOf(
            "1.1.1.1" to "/dns-query",
            "8.8.8.8" to "/resolve"
        )
        for ((dohIp, dohPath) in dohEndpoints) {
            val found = querySingleDoh(config, dohIp, dohPath, hostname)
            if (!found.isNullOrBlank()) return found
        }
        return null
    }

    private fun querySingleDoh(
        config: ProxyConfig,
        dohIp: String,
        dohPath: String,
        hostname: String
    ): String? {
        val tunnelAttempt = openConnectTunnel(config, "$dohIp:$DOH_PORT") ?: return null
        val tunnelSock = tunnelAttempt.socket
        if (tunnelAttempt.statusCode != 200 || tunnelSock == null) {
            tunnelSock?.close()
            return null
        }

        return try {
            val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val sslSock = sslFactory.createSocket(tunnelSock, dohIp, DOH_PORT, true) as SSLSocket
            sslSock.use { s ->
                s.soTimeout = 5000
                s.startHandshake()
                val verified = HttpsURLConnection.getDefaultHostnameVerifier().verify(dohIp, s.session)
                if (!verified) {
                    return null
                }

                val encodedName = URLEncoder.encode(hostname, "UTF-8")
                val dohReq = buildString {
                    append("GET ").append(dohPath).append("?name=").append(encodedName).append("&type=A HTTP/1.1\r\n")
                    append("Host: ").append(dohIp).append("\r\n")
                    append("Accept: application/dns-json\r\n")
                    append("Connection: close\r\n\r\n")
                }
                val out = s.getOutputStream()
                out.write(dohReq.toByteArray(Charsets.ISO_8859_1))
                out.flush()

                val input = BufferedInputStream(s.getInputStream())
                val headerBytes = readHttpHeaderBlock(input) ?: return null
                val headerText = String(headerBytes, Charsets.ISO_8859_1)
                val statusLine = headerText.substringBefore("\r\n")
                if (statusLine.split(' ').getOrNull(1)?.toIntOrNull() != 200) return null

                val bodyBytes = readOptionalErrorBody(input, headerText, maxBytes = 8192)
                val jsonText = String(bodyBytes, Charsets.UTF_8).trim()
                val json = JSONObject(jsonText)
                val answers = json.optJSONArray("Answer") ?: return null
                for (i in 0 until answers.length()) {
                    val ans = answers.optJSONObject(i) ?: continue
                    if (ans.optInt("type", -1) == 1) {
                        val ip = ans.optString("data", "").trim()
                        if (isIpv4Literal(ip)) {
                            return ip
                        }
                    }
                }
                null
            }
        } catch (_: Exception) {
            runCatching { tunnelSock.close() }
            null
        }
    }

    private fun openUpstreamSocket(config: ProxyConfig): Socket? {
        return try {
            val raw = Socket()
            raw.connect(InetSocketAddress(config.host, config.port), UPSTREAM_CONNECT_TIMEOUT_MS)
            raw.soTimeout = UPSTREAM_READ_TIMEOUT_MS
            if (config.type == ProxyType.HTTPS) {
                val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                factory.createSocket(raw, config.host, config.port, true)
            } else {
                raw
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun relayBidirectional(
        clientIn: InputStream,
        clientOut: OutputStream,
        upstreamIn: InputStream,
        upstreamOut: OutputStream
    ) {
        val future = ioExecutor.submit {
            try {
                pipeBytes(clientIn, upstreamOut)
            } catch (_: Exception) {
            }
        }
        try {
            pipeBytes(upstreamIn, clientOut)
        } catch (_: Exception) {
        } finally {
            future.cancel(true)
        }
    }

    private fun pipeBytes(input: InputStream, output: OutputStream) {
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            output.write(buf, 0, n)
            output.flush()
        }
    }

    private fun readHttpHeaderBlock(input: InputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        var state = 0
        while (out.size() < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b == -1) return null
            out.write(b)
            state = when (state) {
                0 -> if (b == '\r'.code) 1 else 0
                1 -> if (b == '\n'.code) 2 else if (b == '\r'.code) 1 else 0
                2 -> if (b == '\r'.code) 3 else 0
                3 -> if (b == '\n'.code) return out.toByteArray() else if (b == '\r'.code) 1 else 0
                else -> 0
            }
        }
        return null
    }

    private fun readOptionalErrorBody(
        input: InputStream,
        headerText: String,
        maxBytes: Int = 4096
    ): ByteArray {
        val contentLength = Regex("(?im)^content-length:\\s*(\\d+)")
            .find(headerText)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: -1
        val isChunked = Regex("(?im)^transfer-encoding:.*chunked").containsMatchIn(headerText)

        return try {
            val out = ByteArrayOutputStream()
            when {
                contentLength > 0 -> {
                    val target = minOf(contentLength, maxBytes)
                    val buf = ByteArray(1024)
                    var total = 0
                    while (total < target) {
                        val n = input.read(buf, 0, minOf(buf.size, target - total))
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        total += n
                    }
                }
                isChunked -> {
                    while (out.size() < maxBytes) {
                        val sizeLine = readLineAscii(input)?.trim()?.substringBefore(';') ?: break
                        val chunkSize = sizeLine.toIntOrNull(16) ?: break
                        if (chunkSize == 0) break
                        val toRead = minOf(chunkSize, maxBytes - out.size())
                        val buf = ByteArray(1024)
                        var read = 0
                        while (read < toRead) {
                            val n = input.read(buf, 0, minOf(buf.size, toRead - read))
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            read += n
                        }
                        // Skip trailing chunk CRLF if we consumed the full chunk
                        if (read == chunkSize) {
                            readLineAscii(input)
                        } else {
                            break
                        }
                    }
                }
                else -> {
                    val buf = ByteArray(1024)
                    while (out.size() < maxBytes) {
                        val n = input.read(buf, 0, minOf(buf.size, maxBytes - out.size()))
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                }
            }
            out.toByteArray()
        } catch (_: Exception) {
            ByteArray(0)
        }
    }

    private fun readLineAscii(input: InputStream): String? {
        val sb = StringBuilder()
        while (sb.length < 256) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString()
            if (b != '\r'.code) sb.append(b.toChar())
        }
        return sb.toString()
    }

    private fun parseHostPort(target: String, defaultPort: Int): Pair<String, Int>? {
        val trimmed = target.trim()
        if (trimmed.isEmpty()) return null
        return if (trimmed.startsWith("[")) {
            val close = trimmed.indexOf(']')
            if (close <= 1) return null
            val host = trimmed.substring(1, close)
            val after = trimmed.substring(close + 1)
            val port = if (after.startsWith(":")) after.substring(1).toIntOrNull() ?: defaultPort else defaultPort
            host to port
        } else {
            val colon = trimmed.lastIndexOf(':')
            if (colon > 0) {
                val host = trimmed.substring(0, colon)
                val port = trimmed.substring(colon + 1).toIntOrNull() ?: defaultPort
                host to port
            } else {
                trimmed to defaultPort
            }
        }
    }

    private fun isIpv4Literal(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            val n = part.toIntOrNull()
            n != null && n in 0..255 && part == n.toString()
        }
    }

    private fun isIpLiteral(host: String): Boolean =
        isIpv4Literal(host) || host.contains(':')

    private fun sendSimpleError(out: OutputStream, code: Int, reason: String) {
        try {
            val resp = "HTTP/1.1 $code $reason\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
            out.write(resp.toByteArray(Charsets.ISO_8859_1))
            out.flush()
        } catch (_: Exception) {
        }
    }
}
