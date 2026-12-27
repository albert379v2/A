package com.example.browser

import org.mozilla.geckoview.WebRequestError

internal fun normalizeInputToUrl(
    input: String,
    searchEngine: com.example.data.SearchEngine =
        com.example.data.SearchEngine.DUCKDUCKGO
): String {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return searchEngine.homeUrl
    if (trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true) ||
        trimmed.startsWith("about:", ignoreCase = true)
    ) {
        return trimmed
    }
    val looksLikeDomain = !trimmed.contains(' ') &&
        (trimmed.contains('.') || trimmed.startsWith("localhost", ignoreCase = true))
    return if (looksLikeDomain) {
        "https://$trimmed"
    } else {
        searchEngine.searchUrl(trimmed)
    }
}

internal fun describeLoadError(error: WebRequestError, hasProxy: Boolean): Pair<String, String> {
    return when (error.code) {
        WebRequestError.ERROR_PROXY_CONNECTION_REFUSED ->
            "Conexión rechazada por el proxy" to
                "El servidor proxy no aceptó la conexión. Verifica el Host, el Puerto y que el proxy esté activo (o prueba si es SOCKS5 en vez de HTTP)."
        WebRequestError.ERROR_UNKNOWN_PROXY_HOST ->
            "No se encontró el servidor proxy" to
                "No se pudo resolver la dirección del proxy. Revisa que no tenga espacios ni errores de escritura."
        WebRequestError.ERROR_NET_TIMEOUT ->
            "Tiempo de espera agotado" to if (hasProxy) {
                "El proxy tardó demasiado en responder. Puede estar caído, saturado o requerir credenciales/whitelist de IP."
            } else {
                "La página tardó demasiado en responder. Revisa tu conexión a internet."
            }
        WebRequestError.ERROR_NET_RESET, WebRequestError.ERROR_NET_INTERRUPT ->
            "Conexión interrumpida" to if (hasProxy) {
                "El proxy cerró la conexión antes de cargar la página. Revisa usuario/contraseña (HTTP 407) o si el puerto corresponde a HTTPS/SOCKS5."
            } else {
                "La conexión con el sitio se interrumpió."
            }
        WebRequestError.ERROR_SECURITY_SSL, WebRequestError.ERROR_SECURITY_BAD_CERT ->
            "Error de certificado SSL/TLS" to
                "No se pudo establecer una conexión segura. Si usas un proxy HTTPS, verifica su certificado o prueba con tipo HTTP."
        WebRequestError.ERROR_UNKNOWN_HOST ->
            "No se encontró el sitio web" to
                "No se pudo resolver el dominio solicitado."
        WebRequestError.ERROR_UNKNOWN ->
            if (hasProxy) {
                "El proxy rechazó la conexión" to
                    "El servidor proxy devolvió un rechazo (por ejemplo HTTP 403 por IP fuera de whitelist, credenciales faltantes o plan inactivo). Pulsa \"Probar proxy\" en Editar perfil para ver el detalle."
            } else {
                "No se pudo cargar la página" to
                    "Comprueba la dirección web y tu conexión a internet."
            }
        else ->
            "No se pudo cargar la página" to if (hasProxy) {
                "Hubo un fallo al conectar a través del proxy configurado. Usa \"Probar proxy\" en Editar perfil para diagnosticarlo."
            } else {
                "Comprueba la dirección web y tu conexión a internet."
            }
    }
}

internal fun escapeHtml(text: String): String =
    text.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

/**
 * Picks a safe file name for a download whose body Gecko already fetched
 * (through the tab's proxy). Prefers Content-Disposition, then the URL
 * path, then a generic name with an extension guessed from the MIME type.
 * The result never contains path separators or leading dots, so it cannot
 * escape the Downloads collection.
 */
internal fun downloadFileName(
    contentDisposition: String?,
    uri: String?,
    contentType: String?
): String {
    val fromHeader = contentDisposition?.let { header ->
        // RFC 5987 filename*=UTF-8''name%20x.pdf wins over plain filename=
        val star = Regex("""filename\*\s*=\s*[^']*'[^']*'([^;]+)""", RegexOption.IGNORE_CASE)
            .find(header)?.groupValues?.get(1)?.trim()?.trim('"')
        val plain = Regex("""filename\s*=\s*"?([^";]+)"?""", RegexOption.IGNORE_CASE)
            .find(header)?.groupValues?.get(1)?.trim()
        (star ?: plain)?.let { decodePercent(it) }
    }
    val fromUri = uri
        ?.substringBefore('?')
        ?.substringBefore('#')
        ?.trimEnd('/')
        ?.substringAfterLast('/')
        ?.let { decodePercent(it) }
        ?.takeIf { it.contains('.') }
    val raw = fromHeader?.takeIf { it.isNotBlank() }
        ?: fromUri?.takeIf { it.isNotBlank() }
        ?: "descarga" + extensionForMimeType(contentType)
    return sanitizeDownloadFileName(raw)
}

internal fun sanitizeDownloadFileName(raw: String): String {
    val cleaned = raw
        .substringAfterLast('/')
        .substringAfterLast('\\')
        .replace(Regex("[\\u0000-\\u001F\\u007F<>:\"/\\\\|?*]"), "_")
        .trim()
        .trim('.')
        .trim()
    val base = cleaned.ifBlank { "descarga" }
    return if (base.length > 120) {
        val dot = base.lastIndexOf('.')
        if (dot > 0 && base.length - dot <= 10) {
            base.substring(0, 120 - (base.length - dot)) + base.substring(dot)
        } else {
            base.substring(0, 120)
        }
    } else {
        base
    }
}

private fun decodePercent(value: String): String = try {
    java.net.URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
} catch (_: Exception) {
    value
}

private fun extensionForMimeType(contentType: String?): String =
    when (contentType?.substringBefore(';')?.trim()?.lowercase()) {
        "application/pdf" -> ".pdf"
        "application/zip" -> ".zip"
        "application/json" -> ".json"
        "text/plain" -> ".txt"
        "text/html" -> ".html"
        "image/png" -> ".png"
        "image/jpeg" -> ".jpg"
        "image/gif" -> ".gif"
        "image/webp" -> ".webp"
        "audio/mpeg" -> ".mp3"
        "video/mp4" -> ".mp4"
        else -> ""
    }
