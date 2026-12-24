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
 * Una visita del historial de UN contenedor.
 *
 * La clave de aislamiento es [contextId], no el id de la pestaña: las
 * pestañas hijas (target="_blank") comparten contenedor, cookies y proxy
 * con su origen, así que comparten también historial. Perfiles distintos
 * tienen contextId distinto y su historial jamás se mezcla.
 *
 * En VaultTab "incógnito" es un contenedor aislado que recuerda
 * miniatura/URL/título para identificar el perfil (decisión del usuario),
 * así que también registra historial, con borrado fácil desde el menú.
 */
@Entity(
    tableName = "history_entries",
    indices = [
        Index(value = ["contextId", "url"], unique = true),
        Index(value = ["contextId", "visitedAt"])
    ]
)
data class HistoryEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val contextId: String,
    val url: String,
    val title: String = "",
    val visitedAt: Long,
    val visitCount: Int = 1
)

@Dao
interface HistoryDao {
    @Query(
        "SELECT * FROM history_entries WHERE contextId = :contextId " +
            "ORDER BY visitedAt DESC LIMIT :limit"
    )
    fun observeHistory(contextId: String, limit: Int): Flow<List<HistoryEntryEntity>>

    /** Solo coincidencias del contenedor pedido; nunca de otros perfiles. */
    @Query(
        "SELECT * FROM history_entries WHERE contextId = :contextId AND (" +
            "title LIKE '%' || :query || '%' ESCAPE '\\' OR " +
            "url LIKE '%' || :query || '%' ESCAPE '\\') " +
            "ORDER BY visitedAt DESC LIMIT :limit"
    )
    suspend fun searchHistory(
        contextId: String,
        query: String,
        limit: Int
    ): List<HistoryEntryEntity>

    @Query(
        "SELECT * FROM history_entries WHERE contextId = :contextId AND url = :url LIMIT 1"
    )
    suspend fun getByContextAndUrl(contextId: String, url: String): HistoryEntryEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entry: HistoryEntryEntity): Long

    @Query(
        "UPDATE history_entries SET title = CASE WHEN :title != '' THEN :title ELSE title END, " +
            "visitedAt = :visitedAt, visitCount = visitCount + :countDelta WHERE id = :id"
    )
    suspend fun updateVisit(id: Long, title: String, visitedAt: Long, countDelta: Int): Int

    @Query(
        "UPDATE history_entries SET title = :title " +
            "WHERE contextId = :contextId AND url = :url"
    )
    suspend fun updateTitle(contextId: String, url: String, title: String): Int

    @Query("DELETE FROM history_entries WHERE id = :id")
    suspend fun deleteById(id: Long): Int

    @Query("DELETE FROM history_entries WHERE contextId = :contextId")
    suspend fun deleteByContext(contextId: String): Int

    /** Poda a las [limit] entradas más recientes del contenedor. */
    @Query(
        "DELETE FROM history_entries WHERE contextId = :contextId AND id NOT IN (" +
            "SELECT id FROM history_entries WHERE contextId = :contextId " +
            "ORDER BY visitedAt DESC LIMIT :limit)"
    )
    suspend fun prune(contextId: String, limit: Int): Int
}

/** Reglas puras del historial, probables sin Android. */
object HistoryRules {
    const val MAX_ENTRIES_PER_PROFILE = 500
    const val SUGGESTION_LIMIT = 6

    // onLocationChange puede dispararse varias veces seguidas para la
    // misma URL (redirecciones, fragmentos): dentro de esta ventana se
    // actualiza fecha/título sin inflar el conteo de visitas.
    const val BURST_WINDOW_MS = 10_000L

    fun isRecordableUrl(url: String): Boolean {
        val trimmed = url.trim()
        return trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
    }

    fun shouldCountVisit(lastVisitedAt: Long, now: Long): Boolean =
        now - lastVisitedAt >= BURST_WINDOW_MS

    /** Escapa comodines LIKE para que la búsqueda sea literal. */
    fun escapeLikeQuery(raw: String): String = buildString {
        for (c in raw.trim()) {
            if (c == '\\' || c == '%' || c == '_') append('\\')
            append(c)
        }
    }
}
