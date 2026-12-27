package com.example.data

/**
 * Organización de la lista de perfiles (carpetas, etiquetas, estado y
 * fijados), como lógica pura y probada sin Android.
 *
 * Es solo presentación: ninguna de estas funciones toca contenedor,
 * proxy, historial ni sesión. Las etiquetas se guardan como texto
 * separado por comas en la fila del perfil ([TabProfileEntity.tagsCsv])
 * para no crear una tabla extra por una lista corta editable.
 */
object ProfileOrganization {

    /** Estados cortos ofrecidos en la UI; "" significa sin estado. */
    val STATUS_OPTIONS: List<String> = listOf("", "Nuevo", "Listo", "En pausa")

    const val MAX_TAGS = 6
    const val MAX_TAG_LENGTH = 24
    const val MAX_FOLDER_LENGTH = 40

    /** " trabajo, US ,trabajo,, " -> ["trabajo", "US"] (sin duplicados). */
    fun parseTags(tagsCsv: String): List<String> =
        tagsCsv.split(',')
            .map { it.trim().take(MAX_TAG_LENGTH) }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .take(MAX_TAGS)

    /** Normaliza lo tecleado por el usuario a la forma guardada. */
    fun formatTags(rawInput: String): String = parseTags(rawInput).joinToString(", ")

    fun normalizeFolder(raw: String): String =
        raw.trim().replace(Regex("\\s+"), " ").take(MAX_FOLDER_LENGTH)

    /** Estado válido del conjunto corto; cualquier otro queda sin estado. */
    fun normalizeStatus(raw: String): String =
        STATUS_OPTIONS.firstOrNull { it.equals(raw.trim(), ignoreCase = true) } ?: ""

    /** Carpetas existentes (sin la vacía), en orden alfabético. */
    fun foldersOf(profiles: List<TabProfileEntity>): List<String> =
        profiles.map { it.folderName.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .sortedBy { it.lowercase() }

    /**
     * Filtra por carpeta exacta (null = todas, "" = sin carpeta) y por
     * texto libre contra nombre, carpeta, estado y etiquetas.
     */
    fun filterProfiles(
        profiles: List<TabProfileEntity>,
        query: String,
        folder: String?
    ): List<TabProfileEntity> {
        val needle = query.trim().lowercase()
        return profiles.filter { profile ->
            val inFolder = when (folder) {
                null -> true
                "" -> profile.folderName.isBlank()
                else -> profile.folderName.equals(folder, ignoreCase = true)
            }
            if (!inFolder) return@filter false
            if (needle.isEmpty()) return@filter true
            profile.label.lowercase().contains(needle) ||
                profile.folderName.lowercase().contains(needle) ||
                profile.statusLabel.lowercase().contains(needle) ||
                parseTags(profile.tagsCsv).any { it.lowercase().contains(needle) }
        }
    }

    /** Fijados primero; dentro de cada grupo se respeta el orden dado. */
    fun sortPinnedFirst(profiles: List<TabProfileEntity>): List<TabProfileEntity> =
        profiles.sortedByDescending { it.isPinned }

    /** Nombre del clon: "Copia de X", sin apilar "Copia de Copia de…". */
    fun cloneLabel(sourceLabel: String): String {
        val base = sourceLabel.trim().ifEmpty { "Perfil" }
        return if (base.startsWith("Copia de ", ignoreCase = true)) base
        else "Copia de $base"
    }
}
