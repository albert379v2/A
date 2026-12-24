package com.example.browser

import com.example.data.ProxyConfig
import com.example.data.ProxyType
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Fetches a single web resource (an image from the context menu) through
 * the profile's own proxy socket, mirroring IpQualityClient's tunnels.
 *
 * GeckoWebExecutor is deliberately NOT used: it has no tab/context
 * attribution, so the proxy extension could not route the request
 * through this profile (and VaultTab cancels unattributed requests
 * when proxy profiles exist). A direct fetch is equally unacceptable:
 * saving an image from a proxy tab must never leak the real IP.
 *
 * Fail-closed: an incomplete proxy configuration throws before any
 * socket is opened. Redirects stay on http/https and go through the
 * same proxy. No cookies are sent, so images behind a login may fail;
 * the caller reports that instead of retrying direct.
 */
object ProxyResourceFetcher {

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val MAX_REDIRECTS = 5
    private const val MAX_BYTES = 25 * 1024 * 1024

    class FetchedResource(
        val bytes: ByteArray,
        val contentType: String?,
        val finalUri: String
    )

    /** Blocking; call from a background thread. */
    fun fetch(config: ProxyConfig, uri: String, referer: String?): FetchedResource {
        if (config.isInvalid) {
            throw IllegalStateException(
                "Configuración de proxy inválida: verifica Host y Puerto. " +
                    "No se descargó la imagen para no exponer la conexión directa."
            )
        }
        var current = uri
        repeat(MAX_REDIRECTS + 1) { hop ->
            val response = fetchOnce(config, current, referer)
            val location = response.headers["location"]
            if (response.status in 300..399 && !location.isNullOrBlank()) {
                if (hop == MAX_REDIRECTS) {
                    throw IllegalStateException("Demasiadas redirecciones al guardar la imagen.")
                }
                val next = URI(current).resolve(location.trim()).toString()
                if (classifyLinkUri(next) != LinkUriKind.WEB) {
                    throw IllegalStateException(
                        "La imagen redirige a un enlace externo y no se siguió."
                    )
                }
                current = next
            } else {
                if (response.status !in 200..299) {
                    throw IllegalStateException(
                        "El servidor respondió HTTP ${response.status} al guardar la imagen."
                    )
                }
                return FetchedResource(
                    bytes = response.body,
                    contentType = response.headers["content-type"],
                    finalUri = current
                )
            }
        }
        throw IllegalStateException("No se pudo guardar la imagen.")
    }

    private class RawResponse(
        val status: Int,
        val headers: Map<String, String>,
        val body: ByteArray
    )

    private fun fetchOnce(config: ProxyConfig, uri: String, referer: String?): RawResponse {
        val parsed = URI(uri)
        val scheme = parsed.scheme?.lowercase()
        require(scheme == "http" || scheme == "https") { "Esquema no soportado: $scheme" }
        val host = parsed.host ?: throw IllegalStateException("URL de imagen sin host.")
        val useTls = scheme == "https"
        val port = if (parsed.port > 0) parsed.port else if (useTls) 443 else 80
        val path = buildString {
            append(parsed.rawPath?.ifEmpty { "/" } ?: "/")
            parsed.rawQuery?.let { append('?').append(it) }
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
                    return requestOverHttpProxy(proxySocket, config, uri, host, referer)
                }
            }
            config.type == ProxyType.SOCKS5 -> {
                val sock = openSocks5Tunnel(config, host, port)
                if (useTls) wrapTls(sock, host, port) else sock
            }
            else -> throw IllegalStateException("Tipo de proxy no soportado")
        }

        socket.use { s ->
            writeRequest(s, path, host, referer, proxyAuth = null)
            return readResponse(s)
        }
    }

    private fun requestOverHttpProxy(
        proxySocket: Socket,
        config: ProxyConfig,
        absoluteUri: String,
        host: String,
        referer: String?
    ): RawResponse {
        proxySocket.use { s ->
            writeRequest(s, absoluteUri, host, referer, proxyAuth = config.toBasicAuthHeader())
            return readResponse(s)
        }
    }

    private fun writeRequest(
        socket: Socket,
        requestTarget: String,
        host: String,
        referer: String?,
        proxyAuth: String?
    ) {
        val req = buildString {
            append("GET ").append(requestTarget).append(" HTTP/1.1\r\n")
            append("Host: ").append(host).append("\r\n")
            append(
                "User-Agent: Mozilla/5.0 (Android 14; Mobile; rv:143.0) " +
                    "Gecko/143.0 Firefox/143.0\r\n"
            )
            append("Accept: image/avif,image/webp,image/png,image/jpeg,image/*,*/*;q=0.8\r\n")
            if (!referer.isNullOrBlank() && classifyLinkUri(referer) == LinkUriKind.WEB) {
                append("Referer: ").append(referer).append("\r\n")
            }
            proxyAuth?.let { append("Proxy-Authorization: ").append(it).append("\r\n") }
            append("Connection: close\r\n\r\n")
        }
        val out = socket.getOutputStream()
        out.write(req.toByteArray(Charsets.ISO_8859_1))
        out.flush()
    }

    private fun readResponse(socket: Socket): RawResponse {
        val input = BufferedInputStream(socket.getInputStream())
        val rawHeaders = readUntilHeaderEnd(input)
        val lines = rawHeaders.split("\r\n")
        val status = lines.firstOrNull()?.split(' ')?.getOrNull(1)?.toIntOrNull() ?: 0
        val headers = HashMap<String, String>()
        lines.drop(1).forEach { line ->
            val idx = line.indexOf(':')
            if (idx > 0) {
                headers[line.substring(0, idx).trim().lowercase()] =
                    line.substring(idx + 1).trim()
            }
        }
        val body = when {
            headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true ->
                readChunkedBody(input)
            else -> {
                val length = headers["content-length"]?.toLongOrNull()
                if (length != null && length > MAX_BYTES) {
                    throw IllegalStateException("La imagen es demasiado grande para guardarla.")
                }
                readBodyBytes(input, length)
            }
        }
        return RawResponse(status, headers, body)
    }

    private fun readBodyBytes(input: BufferedInputStream, length: Long?): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var remaining = length ?: Long.MAX_VALUE
        while (remaining > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
            if (n <= 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_BYTES) {
                throw IllegalStateException("La imagen es demasiado grande para guardarla.")
            }
            remaining -= n
        }
        return out.toByteArray()
    }

    private fun readChunkedBody(input: BufferedInputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readAsciiLine(input) ?: break
            val chunkSize = sizeLine.substringBefore(';').trim().toIntOrNull(16) ?: break
            if (chunkSize == 0) {
                // Trailer headers end with a blank line; body is complete.
                break
            }
            var remaining = chunkSize
            val buf = ByteArray(minOf(16 * 1024, chunkSize))
            while (remaining > 0) {
                val n = input.read(buf, 0, minOf(buf.size, remaining))
                if (n <= 0) throw IllegalStateException("Descarga de imagen interrumpida.")
                out.write(buf, 0, n)
                if (out.size() > MAX_BYTES) {
                    throw IllegalStateException("La imagen es demasiado grande para guardarla.")
                }
                remaining -= n
            }
            // CRLF after each chunk.
            readExact(input, 2)
        }
        return out.toByteArray()
    }

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val out = ByteArrayOutputStream()
        while (out.size() < 8192) {
            val b = input.read()
            if (b < 0) return if (out.size() == 0) null else out.toString("ISO_8859_1")
            if (b == '\n'.code) break
            if (b != '\r'.code) out.write(b)
        }
        return out.toString("ISO_8859_1")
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
        // Note: bytes buffered past the CONNECT headers would be lost;
        // proxies do not send origin bytes before the client speaks.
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

        // CONNECT with domain name: DNS resolves at the proxy, not on device.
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
            throw IllegalStateException(
                "SOCKS5 rechazó conexión al destino (código ${replyHead[1].toInt() and 0xFF})"
            )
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
        // Verify the certificate belongs to the host we asked for.
        val params = ssl.sslParameters
        params.endpointIdentificationAlgorithm = "HTTPS"
        ssl.sslParameters = params
        ssl.startHandshake()
        return ssl
    }

    private fun readUntilHeaderEnd(input: BufferedInputStream): String {
        val out = ByteArrayOutputStream()
        var state = 0
        while (out.size() < 65_536) {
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
