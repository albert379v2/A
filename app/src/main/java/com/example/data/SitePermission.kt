package com.example.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * Decisión recordada de un permiso de sitio ("permitir siempre" o
 * "bloquear") para UN contenedor.
 *
 * La clave de aislamiento es [contextId] + [origin] + [permission]:
 * permitir la ubicación a un sitio en un perfil jamás la permite en
 * otro perfil, igual que cookies e historial. Las pestañas hijas
 * comparten contenedor con su origen, así que comparten decisiones.
 * "Permitir una vez" no se guarda aquí.
 */
@Entity(
    tableName = "site_permissions",
    indices = [
        Index(value = ["contextId", "origin", "permission"], unique = true)
    ]
)
data class SitePermissionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val contextId: String,
    val origin: String,
    /** SitePermissionKind.key: geolocation, camera, microphone, ... */
    val permission: String,
    val allowed: Boolean,
    val updatedAt: Long
)

@Dao
interface SitePermissionDao {
    @Query(
        "SELECT allowed FROM site_permissions " +
            "WHERE contextId = :contextId AND origin = :origin " +
            "AND permission = :permission LIMIT 1"
    )
    suspend fun getAllowed(
        contextId: String,
        origin: String,
        permission: String
    ): Boolean?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: SitePermissionEntity): Long

    @Query("DELETE FROM site_permissions WHERE contextId = :contextId")
    suspend fun deleteByContext(contextId: String): Int
}
