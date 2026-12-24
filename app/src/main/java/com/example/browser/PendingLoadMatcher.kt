package com.example.browser

import java.net.URI

/**
 * Atribución de la primera petición de una carga a su contenedor.
 *
 * Antes de cargar, Kotlin registra la URL esperada ([expect]); cuando la
 * extensión pregunta a qué pestaña pertenece una petición que aún no se
 * puede vincular por tabId/cookieStore, [match] busca esa URL exacta.
 *
 * La misma petición principal pasa por DOS listeners de la extensión
 * (webRequest.onBeforeRequest y proxy.onRequest), y cada uno resuelve la
 * atribución por separado. Si el primer match consumiera la entrada de
 * forma destructiva, el segundo listener dependería de que el vínculo
 * tabId -> contenedor ya se hubiera guardado, una carrera que en
 * dispositivo real bloqueó la carga legítima de la única pestaña abierta
 * ("No se pudo atribuir la petición a una pestaña").
 *
 * Por eso el match NO es destructivo del todo:
 * - Se prefiere siempre una entrada aún no usada (FIFO entre perfiles que
 *   cargan la misma URL a la vez: cada carga consume la suya).
 * - Una entrada ya usada puede volver a coincidir dentro de una ventana
 *   corta de gracia, para que el segundo listener de la MISMA petición
 *   reciba el mismo contenedor.
 * - Fuera de la gracia, o sin coincidencia exacta de URL normalizada, no
 *   hay match: lo no atribuible sigue bloqueado (fail-closed). Nunca se
 *   adivina la pestaña activa.
 *
 * Lógica pura y sincronizada internamente; el reloj se inyecta en cada
 * llamada para poder probarla sin Android.
 */
class PendingLoadMatcher(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val graceMs: Long = DEFAULT_GRACE_MS
) {
    data class Entry(
        val contextId: String,
        val url: String,
        val expiresAtMs: Long,
        var consumedAtMs: Long? = null
    )

    private val entries = mutableListOf<Entry>()

    @Synchronized
    fun expect(contextId: String, url: String, nowMs: Long) {
        if (contextId.isBlank() || url.isBlank()) return
        pruneLocked(nowMs)
        entries.add(Entry(contextId, url, nowMs + ttlMs))
    }

    /**
     * Contenedor dueño de [url], o null si ninguna carga registrada
     * coincide. Marca la entrada como usada la primera vez; dentro de la
     * gracia devuelve el mismo contenedor sin extender la ventana.
     */
    @Synchronized
    fun match(url: String, nowMs: Long): String? {
        if (url.isBlank()) return null
        pruneLocked(nowMs)
        val normalized = normalizeUrl(url)
        val unused = entries.firstOrNull {
            it.consumedAtMs == null && normalizeUrl(it.url) == normalized
        }
        if (unused != null) {
            unused.consumedAtMs = nowMs
            return unused.contextId
        }
        val recent = entries.firstOrNull {
            val consumedAt = it.consumedAtMs
            consumedAt != null && nowMs - consumedAt <= graceMs &&
                normalizeUrl(it.url) == normalized
        }
        return recent?.contextId
    }

    /** Entradas vivas para sincronizar con la extensión. */
    @Synchronized
    fun snapshot(nowMs: Long): List<Entry> {
        pruneLocked(nowMs)
        return entries.map { it.copy() }
    }

    private fun pruneLocked(nowMs: Long) {
        entries.removeAll { it.expiresAtMs < nowMs }
    }

    companion object {
        const val DEFAULT_TTL_MS = 30_000L
        const val DEFAULT_GRACE_MS = 5_000L

        /**
         * Normalización conservadora para comparar la URL registrada con
         * la de la petición: esquema y host en minúsculas, puerto por
         * defecto fuera, ruta vacía como "/", sin fragmento (la petición
         * nunca lo lleva). NO equipara www con el dominio pelado ni
         * http con https: son orígenes distintos.
         */
        fun normalizeUrl(raw: String): String {
            val trimmed = raw.trim()
            val uri = try {
                URI(trimmed)
            } catch (e: Exception) {
                return trimmed.trimEnd('/')
            }
            val scheme = uri.scheme?.lowercase() ?: return trimmed.trimEnd('/')
            val host = uri.host?.lowercase() ?: return trimmed.trimEnd('/')
            val port = uri.port
            val isDefaultPort = (scheme == "https" && port == 443) ||
                (scheme == "http" && port == 80)
            val portPart = if (port == -1 || isDefaultPort) "" else ":$port"
            val path = uri.rawPath?.ifEmpty { "/" } ?: "/"
            val queryPart = uri.rawQuery?.let { "?$it" } ?: ""
            return "$scheme://$host$portPart$path$queryPart"
        }
    }
}
