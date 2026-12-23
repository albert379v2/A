package com.example.browser

import org.mozilla.geckoview.WebRequestError

internal fun normalizeInputToUrl(input: String): String {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return "https://duckduckgo.com"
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
        val encoded = java.net.URLEncoder.encode(trimmed, "UTF-8")
        "https://duckduckgo.com/?q=$encoded"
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
