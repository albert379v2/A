package com.example.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Un proxy guardado en el banco, reutilizable entre perfiles.
 *
 * Es una copia independiente: usarlo en un perfil copia sus datos al
 * perfil, y borrarlo del banco no afecta a los perfiles que ya lo usan.
 * Las contraseñas se guardan localmente sin cifrar, igual que en los
 * perfiles (decisión del usuario); la UI avisa al importar/exportar que
 * el texto contiene credenciales y nunca muestra la contraseña en lista.
 */
@Entity(
    tableName = "saved_proxies",
    indices = [
        Index(
            value = ["proxyType", "host", "port", "username"],
            unique = true
        )
    ]
)
data class SavedProxyEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val label: String = "",
    val proxyType: String = ProxyType.HTTP.name,
    val host: String = "",
    val port: Int = 0,
    val username: String = "",
    val password: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun toProxyConfig(): ProxyConfig = ProxyConfig(
        type = ProxyType.fromString(proxyType),
        host = host,
        port = port,
        username = username,
        password = password
    )

    fun displayLabel(): String =
        label.ifBlank { "${ProxyType.fromString(proxyType).displayName} $host:$port" }
}

@Dao
interface ProxyBankDao {
    @Query("SELECT * FROM saved_proxies ORDER BY label ASC, host ASC, port ASC")
    fun observeAll(): Flow<List<SavedProxyEntity>>

    @Query("SELECT * FROM saved_proxies ORDER BY label ASC, host ASC, port ASC")
    suspend fun getAllSync(): List<SavedProxyEntity>

    @Query(
        "SELECT * FROM saved_proxies WHERE proxyType = :proxyType AND host = :host " +
            "AND port = :port AND username = :username LIMIT 1"
    )
    suspend fun findDuplicate(
        proxyType: String,
        host: String,
        port: Int,
        username: String
    ): SavedProxyEntity?

    /** Devuelve -1 si ya existía un duplicado (índice único). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entry: SavedProxyEntity): Long

    @Query(
        "UPDATE saved_proxies SET label = :label, proxyType = :proxyType, " +
            "host = :host, port = :port, username = :username, " +
            "password = :password, updatedAt = :updatedAt WHERE id = :id"
    )
    suspend fun update(
        id: Long,
        label: String,
        proxyType: String,
        host: String,
        port: Int,
        username: String,
        password: String,
        updatedAt: Long
    ): Int

    @Query("DELETE FROM saved_proxies WHERE id = :id")
    suspend fun deleteById(id: Long): Int
}

/** Campos del formulario de perfil que rellena elegir un proxy del banco. */
data class ProxyFormFields(
    val type: ProxyType,
    val host: String,
    val portText: String,
    val username: String,
    val password: String
)

data class ProxyImportError(val lineNumber: Int, val reason: String)

data class ProxyImportPreview(
    val valid: List<SavedProxyEntity> = emptyList(),
    val duplicates: Int = 0,
    val errors: List<ProxyImportError> = emptyList()
)

/**
 * Lógica pura del banco: parser de importación, duplicados, exportar y
 * rellenar el formulario. Sin Android ni Room en tiempo de ejecución para
 * poder probarla con tests unitarios simples.
 */
object ProxyBankRules {

    fun duplicateKey(type: ProxyType, host: String, port: Int, username: String): String =
        "${type.name}|${host.lowercase()}|$port|$username"

    fun duplicateKey(entry: SavedProxyEntity): String = duplicateKey(
        ProxyType.fromString(entry.proxyType), entry.host, entry.port, entry.username
    )

    /** Elegir del banco solo rellena el formulario; no guarda el perfil. */
    fun formFieldsFrom(entry: SavedProxyEntity): ProxyFormFields {
        val config = entry.toProxyConfig()
        return ProxyFormFields(
            type = config.type,
            host = config.host,
            portText = if (config.port > 0) config.port.toString() else "",
            username = config.username,
            password = config.password
        )
    }

    /**
     * Parsea el texto pegado, una línea por proxy. Formatos:
     * host:puerto, host:puerto:usuario:contraseña,
     * usuario:contraseña@host:puerto y cualquiera con esquema
     * http:// https:// socks5:// delante. Sin esquema se usa [defaultType].
     * Líneas vacías y comentarios con # se ignoran. Nada se guarda aquí:
     * devuelve la vista previa para confirmar.
     */
    fun parseImport(
        text: String,
        defaultType: ProxyType,
        existing: List<SavedProxyEntity> = emptyList(),
        now: Long = System.currentTimeMillis()
    ): ProxyImportPreview {
        if (defaultType == ProxyType.DIRECT) {
            return ProxyImportPreview(
                errors = listOf(
                    ProxyImportError(0, "Elige un tipo por defecto (HTTP, HTTPS o SOCKS5).")
                )
            )
        }
        val seen = existing.map { duplicateKey(it) }.toMutableSet()
        val valid = mutableListOf<SavedProxyEntity>()
        val errors = mutableListOf<ProxyImportError>()
        var duplicates = 0

        text.lines().forEachIndexed { index, rawLine ->
            val lineNumber = index + 1
            var line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed

            var type = defaultType
            val schemeMatch = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*)://").find(line)
            if (schemeMatch != null) {
                type = when (schemeMatch.groupValues[1].lowercase()) {
                    "http" -> ProxyType.HTTP
                    "https" -> ProxyType.HTTPS
                    "socks5", "socks" -> ProxyType.SOCKS5
                    else -> {
                        errors += ProxyImportError(
                            lineNumber,
                            "Esquema no soportado: ${schemeMatch.groupValues[1]}://"
                        )
                        return@forEachIndexed
                    }
                }
                line = line.substring(schemeMatch.value.length)
            }
            // Ruta o query pegada por accidente: no forma parte del proxy.
            line = line.substringBefore('/').substringBefore('?').trim()
            if (line.isEmpty() || line.contains(' ')) {
                errors += ProxyImportError(lineNumber, "Formato no reconocido.")
                return@forEachIndexed
            }

            var username = ""
            var password = ""
            var hostPort = line
            val atIdx = line.lastIndexOf('@')
            if (atIdx >= 0) {
                val creds = line.substring(0, atIdx)
                hostPort = line.substring(atIdx + 1)
                val colon = creds.indexOf(':')
                if (colon >= 0) {
                    username = creds.substring(0, colon)
                    password = creds.substring(colon + 1)
                } else {
                    username = creds
                }
            }

            val host: String
            val port: Int
            if (hostPort.startsWith("[")) {
                // [IPv6]:puerto o [IPv6]:puerto:usuario:contraseña
                val close = hostPort.indexOf(']')
                if (close <= 0) {
                    errors += ProxyImportError(lineNumber, "Host IPv6 mal formado.")
                    return@forEachIndexed
                }
                host = hostPort.substring(1, close)
                val rest = hostPort.substring(close + 1).removePrefix(":")
                val parts = rest.split(":")
                port = parts.firstOrNull()?.toIntOrNull() ?: -1
                if (atIdx < 0 && parts.size >= 3) {
                    username = parts[1]
                    password = parts.drop(2).joinToString(":")
                } else if (atIdx < 0 && parts.size == 2) {
                    errors += ProxyImportError(
                        lineNumber,
                        "Falta la contraseña: usa host:puerto:usuario:contraseña."
                    )
                    return@forEachIndexed
                }
            } else {
                val parts = hostPort.split(":")
                when {
                    parts.size == 2 -> {
                        host = parts[0]
                        port = parts[1].toIntOrNull() ?: -1
                    }
                    parts.size >= 4 && atIdx < 0 -> {
                        host = parts[0]
                        port = parts[1].toIntOrNull() ?: -1
                        username = parts[2]
                        password = parts.drop(3).joinToString(":")
                    }
                    parts.size == 3 && atIdx < 0 -> {
                        errors += ProxyImportError(
                            lineNumber,
                            "Falta la contraseña: usa host:puerto:usuario:contraseña."
                        )
                        return@forEachIndexed
                    }
                    else -> {
                        errors += ProxyImportError(lineNumber, "Formato no reconocido.")
                        return@forEachIndexed
                    }
                }
            }

            if (host.isBlank() || host.contains(' ')) {
                errors += ProxyImportError(lineNumber, "Host vacío o no válido.")
                return@forEachIndexed
            }
            if (port !in 1..65535) {
                errors += ProxyImportError(lineNumber, "Puerto no válido (1-65535).")
                return@forEachIndexed
            }

            val key = duplicateKey(type, host, port, username)
            if (!seen.add(key)) {
                duplicates++
                return@forEachIndexed
            }
            valid += SavedProxyEntity(
                label = "",
                proxyType = type.name,
                host = host,
                port = port,
                username = username,
                password = password,
                createdAt = now,
                updatedAt = now
            )
        }
        return ProxyImportPreview(valid = valid, duplicates = duplicates, errors = errors)
    }

    /**
     * Exporta como texto, una línea por proxy, en un formato que el propio
     * importador entiende. Contiene credenciales: la UI avisa antes.
     */
    fun exportText(entries: List<SavedProxyEntity>): String =
        entries.joinToString("\n") { entry ->
            val scheme = when (ProxyType.fromString(entry.proxyType)) {
                ProxyType.HTTPS -> "https"
                ProxyType.SOCKS5 -> "socks5"
                else -> "http"
            }
            val hostPart = if (entry.host.contains(':')) "[${entry.host}]" else entry.host
            val creds = if (entry.username.isNotBlank()) {
                if (entry.password.isNotBlank()) {
                    "${entry.username}:${entry.password}@"
                } else {
                    "${entry.username}@"
                }
            } else {
                ""
            }
            "$scheme://$creds$hostPart:${entry.port}"
        }
}
