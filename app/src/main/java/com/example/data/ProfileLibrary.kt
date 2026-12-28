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
 * Marcadores y sesiones anteriores de UN contenedor.
 *
 * Como el historial, la clave de aislamiento es [contextId]: las pestañas
 * hijas comparten contenedor con su origen y comparten marcadores y
 * sesiones; perfiles distintos jamás ven los de otro. Borrar el último
 * perfil de un contenedor borra también estas filas.
 *
 * Una "sesión anterior" es solo una instantánea de la página principal
 * recordada (fecha, título y URL) al archivar el perfil. No se serializa
 * el SessionState de Gecko ni cookies: restaurar abre esa URL en el
 * perfil, por su proxy y con el flujo fail-closed de siempre.
 */
@Entity(
    tableName = "bookmarks",
    indices = [
        Index(value = ["contextId", "url"], unique = true),
        Index(value = ["contextId", "createdAt"])
    ]
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val contextId: String,
    val url: String,
    val title: String = "",
    val createdAt: Long
)

@Dao
interface BookmarkDao {
    @Query(
        "SELECT * FROM bookmarks WHERE contextId = :contextId " +
            "ORDER BY createdAt DESC"
    )
    fun observeBookmarks(contextId: String): Flow<List<BookmarkEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(bookmark: BookmarkEntity): Long

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun deleteById(id: Long): Int

    @Query("DELETE FROM bookmarks WHERE contextId = :contextId")
    suspend fun deleteByContext(contextId: String): Int
}

@Entity(
    tableName = "profile_sessions",
    indices = [Index(value = ["contextId", "closedAt"])]
)
data class ProfileSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val contextId: String,
    val url: String,
    val title: String = "",
    val closedAt: Long
)

@Dao
interface ProfileSessionDao {
    @Query(
        "SELECT * FROM profile_sessions WHERE contextId = :contextId " +
            "ORDER BY closedAt DESC LIMIT :limit"
    )
    fun observeSessions(contextId: String, limit: Int): Flow<List<ProfileSessionEntity>>

    @Query(
        "SELECT * FROM profile_sessions WHERE contextId = :contextId " +
            "ORDER BY closedAt DESC LIMIT 1"
    )
    suspend fun latest(contextId: String): ProfileSessionEntity?

    @Insert
    suspend fun insert(session: ProfileSessionEntity): Long

    @Query(
        "UPDATE profile_sessions SET title = :title, closedAt = :closedAt WHERE id = :id"
    )
    suspend fun touch(id: Long, title: String, closedAt: Long): Int

    @Query("DELETE FROM profile_sessions WHERE id = :id")
    suspend fun deleteById(id: Long): Int

    @Query("DELETE FROM profile_sessions WHERE contextId = :contextId")
    suspend fun deleteByContext(contextId: String): Int

    /** Poda a las [limit] sesiones más recientes del contenedor. */
    @Query(
        "DELETE FROM profile_sessions WHERE contextId = :contextId AND id NOT IN (" +
            "SELECT id FROM profile_sessions WHERE contextId = :contextId " +
            "ORDER BY closedAt DESC LIMIT :limit)"
    )
    suspend fun prune(contextId: String, limit: Int): Int
}

/** Reglas puras de marcadores/sesiones, probables sin Android. */
object ProfileLibraryRules {
    /** Instantáneas guardadas por contenedor, como el historial de sesiones de GoLogin. */
    const val MAX_SESSIONS_PER_PROFILE = 5

    fun isBookmarkableUrl(url: String): Boolean = HistoryRules.isRecordableUrl(url)
}
