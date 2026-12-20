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
    private const val TEST_TARGET = "duckduckgo.com:443"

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
                append("CONNECT $TEST_TARGET HTTP/1.1\r\n")
                append("Host: $TEST_TARGET\r\n")
                append("Proxy-Connection: keep-alive\r\n")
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
            val latency = System.currentTimeMillis() - startMs

            if (statusLine.isEmpty()) {
                return ProxyTestResult(
                    false,
                    "El proxy cerró la conexión sin responder (${latency} ms). Verifica si es SOCKS5 o HTTPS."
                )
            }

            val code = statusLine.split(' ').getOrNull(1)?.toIntOrNull()
            return when (code) {
                200 -> ProxyTestResult(true, "Proxy ${config.type.displayName} conectado OK (${latency} ms).")
                407 -> ProxyTestResult(
                    false,
                    "Error 407: usuario o contraseña incorrectos (o requiere autenticación)."
                )
                403 -> ProxyTestResult(
                    false,
                    "Error 403: el proxy rechazó la conexión (revisa whitelist de IP o permisos)."
                )
                else -> ProxyTestResult(false, "Respuesta inesperada del proxy: $statusLine")
            }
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
