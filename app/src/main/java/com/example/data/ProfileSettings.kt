package com.example.data

/**
 * Motor de búsqueda por perfil. Solo cambia a dónde va una búsqueda del
 * omnibox (y la página de inicio cuando no hay URL de inicio propia);
 * la búsqueda sigue saliendo por el proxy del perfil y no hay
 * sugerencias al teclear.
 */
enum class SearchEngine(
    val displayName: String,
    val homeUrl: String,
    private val searchUrlTemplate: String
) {
    DUCKDUCKGO(
        displayName = "DuckDuckGo",
        homeUrl = "https://duckduckgo.com",
        searchUrlTemplate = "https://duckduckgo.com/?q=%s"
    ),
    GOOGLE(
        displayName = "Google",
        homeUrl = "https://www.google.com",
        searchUrlTemplate = "https://www.google.com/search?q=%s"
    ),
    BING(
        displayName = "Bing",
        homeUrl = "https://www.bing.com",
        searchUrlTemplate = "https://www.bing.com/search?q=%s"
    ),
    BRAVE(
        displayName = "Brave",
        homeUrl = "https://search.brave.com",
        searchUrlTemplate = "https://search.brave.com/search?q=%s"
    );

    fun searchUrl(query: String): String =
        searchUrlTemplate.format(java.net.URLEncoder.encode(query, "UTF-8"))

    companion object {
        fun fromString(value: String): SearchEngine =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
                ?: DUCKDUCKGO
    }
}

/**
 * Reglas puras del editor por secciones: URL de inicio y aviso de proxy
 * en uso. Sin Android, probadas en ProfileSettingsTest.
 */
object ProfileSettingsRules {

    const val MAX_NOTE_LENGTH = 280

    fun normalizeNote(raw: String): String =
        raw.trim().replace(Regex("\\s+"), " ").take(MAX_NOTE_LENGTH)

    /**
     * URL de inicio guardada: vacía = usar la página del buscador.
     * Sin esquema se asume https, como al crear el perfil.
     */
    fun normalizeStartUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return if (
            trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    /** A dónde abre un perfil nuevo/clon: su URL de inicio o el buscador. */
    fun resolveStartUrl(startUrl: String, engine: SearchEngine): String =
        normalizeStartUrl(startUrl).ifEmpty { engine.homeUrl }

    /**
     * Cuántos OTROS perfiles ya usan este proxy (mismo tipo, host, puerto
     * y usuario; la contraseña no distingue identidad). Directo = 0.
     * Compartir proxy entre perfiles no se bloquea, solo se avisa.
     */
    fun proxyInUseCount(
        profiles: List<TabProfileEntity>,
        candidate: ProxyConfig,
        excludeProfileId: String?
    ): Int {
        if (!candidate.isConfigured) return 0
        return profiles.count { profile ->
            profile.id != excludeProfileId &&
                profile.proxyType.equals(candidate.type.name, ignoreCase = true) &&
                profile.proxyHost.equals(candidate.host.trim(), ignoreCase = true) &&
                profile.proxyPort == candidate.port &&
                profile.proxyUsername == candidate.username.trim()
        }
    }
}
