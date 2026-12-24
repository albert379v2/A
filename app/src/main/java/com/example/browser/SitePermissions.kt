package com.example.browser

import org.mozilla.geckoview.GeckoSession
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Permisos de sitio que VaultTab pregunta al usuario.
 *
 * La memoria es por contenedor + origen + permiso (ver
 * data/SitePermission.kt): permitir la ubicación en un perfil jamás la
 * permite en otro, igual que cookies e historial. Las pestañas hijas
 * comparten contenedor con su origen, así que comparten decisiones.
 */
enum class SitePermissionKind(
    val key: String,
    /** Cómo se nombra en el diálogo, en español. */
    val label: String,
    /** Permisos Android runtime que deben estar concedidos para usarlo. */
    val androidPermissions: List<String>
) {
    GEOLOCATION(
        key = "geolocation",
        label = "tu ubicación",
        androidPermissions = listOf(
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.ACCESS_COARSE_LOCATION"
        )
    ),
    NOTIFICATIONS(
        key = "notifications",
        label = "enviarte notificaciones",
        androidPermissions = listOf("android.permission.POST_NOTIFICATIONS")
    ),
    CAMERA(
        key = "camera",
        label = "tu cámara",
        androidPermissions = listOf("android.permission.CAMERA")
    ),
    MICROPHONE(
        key = "microphone",
        label = "tu micrófono",
        androidPermissions = listOf("android.permission.RECORD_AUDIO")
    ),
    PERSISTENT_STORAGE(
        key = "persistent_storage",
        label = "guardar datos de forma persistente",
        androidPermissions = emptyList()
    ),
    XR(
        key = "xr",
        label = "realidad virtual/aumentada (WebXR)",
        androidPermissions = emptyList()
    );

    companion object {
        fun fromKey(key: String): SitePermissionKind? =
            entries.firstOrNull { it.key == key }
    }
}

/** Qué hacer con una petición según la decisión guardada. */
enum class SitePermissionDecision { ALLOW, DENY, PROMPT }

/** Cómo tratar un permiso de contenido de Gecko antes de preguntar. */
enum class ContentPermissionAction { PROMPT, ALLOW_SILENT, DENY_SILENT }

/** Reglas puras de permisos de sitio, probables sin Android. */
object SitePermissionRules {

    /**
     * Origen normalizado "esquema://host[:puerto]" de una URI http(s),
     * o null si no es un sitio web (about:, data:, blob:, file:...).
     * El puerto por defecto se omite para que https://ejemplo.com y
     * https://ejemplo.com:443 compartan decisión.
     */
    fun originOf(uri: String?): String? {
        if (uri.isNullOrBlank()) return null
        val parsed = runCatching { URI(uri.trim()) }.getOrNull() ?: return null
        val scheme = parsed.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = parsed.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        val port = parsed.port
        val isDefaultPort = port == -1 ||
            (scheme == "https" && port == 443) ||
            (scheme == "http" && port == 80)
        return if (isDefaultPort) "$scheme://$host" else "$scheme://$host:$port"
    }

    /** Host legible para mostrar en diálogos (sin esquema ni puerto). */
    fun hostOf(uri: String?): String? =
        originOf(uri)?.substringAfter("://")?.substringBefore(':')

    /**
     * Deny-by-default: sin decisión guardada se pregunta; nunca se
     * concede en silencio un permiso que el usuario no aprobó.
     */
    fun decide(storedAllowed: Boolean?): SitePermissionDecision = when (storedAllowed) {
        true -> SitePermissionDecision.ALLOW
        false -> SitePermissionDecision.DENY
        null -> SitePermissionDecision.PROMPT
    }

    /**
     * Decisión para una petición que puede agrupar varios permisos
     * (cámara + micrófono): si alguno está bloqueado guardado, se
     * bloquea todo; si todos están permitidos guardados, se permite;
     * en cualquier otro caso se pregunta una sola vez.
     */
    fun decideAll(stored: Map<SitePermissionKind, Boolean?>): SitePermissionDecision = when {
        stored.values.any { it == false } -> SitePermissionDecision.DENY
        stored.isNotEmpty() && stored.values.all { it == true } ->
            SitePermissionDecision.ALLOW
        else -> SitePermissionDecision.PROMPT
    }

    /** Permiso preguntable que corresponde a un PERMISSION_* de Gecko. */
    fun kindForContentPermission(permission: Int): SitePermissionKind? = when (permission) {
        GeckoSession.PermissionDelegate.PERMISSION_GEOLOCATION ->
            SitePermissionKind.GEOLOCATION
        GeckoSession.PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION ->
            SitePermissionKind.NOTIFICATIONS
        GeckoSession.PermissionDelegate.PERMISSION_PERSISTENT_STORAGE ->
            SitePermissionKind.PERSISTENT_STORAGE
        GeckoSession.PermissionDelegate.PERMISSION_XR -> SitePermissionKind.XR
        else -> null
    }

    /**
     * Clasificación de permisos de contenido:
     * - Preguntar: ubicación, notificaciones, almacenamiento
     *   persistente y WebXR.
     * - Permitir en silencio: autoplay (con y sin sonido) y acceso a
     *   claves DRM; sin esto el video normal se rompe y preguntar en
     *   cada página sería ruido.
     * - Denegar en silencio: tracking (desactivaría la protección
     *   anti-rastreo del contenedor), acceso de terceros a cookies de
     *   primera parte y cualquier permiso futuro desconocido
     *   (deny-by-default).
     */
    fun contentAction(permission: Int): ContentPermissionAction = when {
        kindForContentPermission(permission) != null -> ContentPermissionAction.PROMPT
        permission == GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE ||
            permission == GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE ||
            permission == GeckoSession.PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS ->
            ContentPermissionAction.ALLOW_SILENT
        else -> ContentPermissionAction.DENY_SILENT
    }
}

/**
 * Una petición de permiso esperando respuesta del usuario.
 *
 * [onDecision] se invoca una sola vez con el resultado por permiso y
 * si la decisión debe recordarse para este contenedor+origen.
 * Cerrar el diálogo sin elegir ([dismiss]) deniega sin recordar:
 * deny-by-default.
 */
class SitePermissionRequest(
    val tabId: String,
    val contextId: String,
    val origin: String,
    val kinds: List<SitePermissionKind>,
    private val onDecision: (allowed: Boolean, remember: Boolean) -> Unit
) {
    private val completed = AtomicBoolean(false)

    val host: String
        get() = SitePermissionRules.hostOf(origin) ?: origin

    /** "tu cámara y tu micrófono" para el texto del diálogo. */
    val kindsLabel: String
        get() = kinds.map { it.label }.let { labels ->
            when (labels.size) {
                0 -> ""
                1 -> labels[0]
                else -> labels.dropLast(1).joinToString(", ") +
                    " y " + labels.last()
            }
        }

    private fun complete(allowed: Boolean, remember: Boolean) {
        if (completed.compareAndSet(false, true)) {
            onDecision(allowed, remember)
        }
    }

    fun allowOnce() = complete(allowed = true, remember = false)

    fun allowAlways() = complete(allowed = true, remember = true)

    /** Bloquear recordando la decisión para este contenedor+origen. */
    fun block() = complete(allowed = false, remember = true)

    /** Cerrar sin elegir: deniega esta vez y no recuerda nada. */
    fun dismiss() = complete(allowed = false, remember = false)
}
