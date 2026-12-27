package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.CancellationException

/**
 * Qué cuenta como error real de base de datos para la UI.
 *
 * Ojo: CancellationException hereda de IllegalStateException, así que un
 * catch genérico de IllegalStateException atrapa también la cancelación
 * normal de una corrutina (p. ej. una búsqueda que se cancela al teclear
 * la siguiente letra) y la disfraza de "base de datos no disponible".
 * La cancelación nunca es un error de base de datos: se relanza siempre.
 */
object DatabaseErrorRules {
    fun isDatabaseError(e: Throwable): Boolean =
        e is IllegalStateException && e !is CancellationException
}

/**
 * Base de datos de perfiles. La versión actual es la 9 y las migraciones
 * conocidas cubren 2 -> 3 -> 4 -> 5 -> 6 -> 7 -> 8 -> 9 (la 2 fue la primera
 * versión en el repo; la 5 agregó history_entries, historial por
 * contenedor, la 6 site_permissions, decisiones de permisos por
 * contenedor+origen, la 7 saved_proxies, el banco de proxies
 * reutilizables, y la 8 la organización de la lista: carpeta, etiquetas,
 * estado y fijado por perfil, y la 9 el editor por secciones: nota,
 * URL de inicio, buscador y guardar historial por perfil).
 *
 * NO se usa fallback destructivo: si un salto de esquema no tiene migración,
 * Room lanza IllegalStateException al abrir y los datos quedan intactos en
 * disco. La UI muestra ese error en vez de borrar perfiles y proxies.
 *
 * Cómo agregar la próxima migración (p. ej. 9 -> 10):
 * 1. Cambia la entidad y sube `version` a 10.
 * 2. Escribe MIGRATION_9_10 con el SQL que transforma el esquema 9 en el 10
 *    sin perder filas (ALTER TABLE ... ADD COLUMN ... DEFAULT ..., o
 *    recrear la tabla copiando datos si el cambio es mayor).
 * 3. Agrega MIGRATION_9_10 a [ALL_MIGRATIONS].
 * 4. Compila: Room exporta el esquema nuevo a
 *    app/schemas/com.example.data.BrowserDatabase/10.json. El CI lo commitea
 *    automáticamente tras mergear a main (PR #14); no hay que compilar
 *    localmente.
 * 5. Agrega un caso en BrowserDatabaseMigrationTest que abra una base de la
 *    versión anterior con datos y verifique que sobreviven.
 */
@Database(
    entities = [
        TabProfileEntity::class,
        HistoryEntryEntity::class,
        SitePermissionEntity::class,
        SavedProxyEntity::class
    ],
    version = 9,
    exportSchema = true
)
abstract class BrowserDatabase : RoomDatabase() {
    abstract fun tabProfileDao(): TabProfileDao
    abstract fun historyDao(): HistoryDao
    abstract fun sitePermissionDao(): SitePermissionDao
    abstract fun proxyBankDao(): ProxyBankDao

    companion object {
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tab_profiles ADD COLUMN timezoneOverride TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tab_profiles ADD COLUMN cachedHealthJson TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE tab_profiles ADD COLUMN cachedHealthAt INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Historial por contenedor (contextId). Tabla nueva: los
                // perfiles y proxies existentes no se tocan.
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `history_entries` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`contextId` TEXT NOT NULL, `url` TEXT NOT NULL, " +
                        "`title` TEXT NOT NULL, `visitedAt` INTEGER NOT NULL, " +
                        "`visitCount` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS " +
                        "`index_history_entries_contextId_url` " +
                        "ON `history_entries` (`contextId`, `url`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS " +
                        "`index_history_entries_contextId_visitedAt` " +
                        "ON `history_entries` (`contextId`, `visitedAt`)"
                )
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Decisiones de permisos de sitio por contenedor+origen.
                // Tabla nueva: perfiles, proxies e historial no se tocan.
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `site_permissions` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`contextId` TEXT NOT NULL, `origin` TEXT NOT NULL, " +
                        "`permission` TEXT NOT NULL, `allowed` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS " +
                        "`index_site_permissions_contextId_origin_permission` " +
                        "ON `site_permissions` (`contextId`, `origin`, `permission`)"
                )
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Banco de proxies reutilizables. Tabla nueva: perfiles,
                // historial y permisos no se tocan.
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `saved_proxies` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`label` TEXT NOT NULL, `proxyType` TEXT NOT NULL, " +
                        "`host` TEXT NOT NULL, `port` INTEGER NOT NULL, " +
                        "`username` TEXT NOT NULL, `password` TEXT NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS " +
                        "`index_saved_proxies_proxyType_host_port_username` " +
                        "ON `saved_proxies` (`proxyType`, `host`, `port`, `username`)"
                )
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Organización de la lista de perfiles: columnas nuevas con
                // default vacío/sin fijar. Perfiles, proxies, historial,
                // permisos y banco quedan intactos.
                db.execSQL(
                    "ALTER TABLE tab_profiles ADD COLUMN folderName TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "ALTER TABLE tab_profiles ADD COLUMN tagsCsv TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "ALTER TABLE tab_profiles ADD COLUMN statusLabel TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "ALTER TABLE tab_profiles ADD COLUMN isPinned INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Editor por secciones: nota, URL de inicio, buscador y
                // guardar historial. Defaults = comportamiento anterior
                // (sin nota, inicio en DuckDuckGo, historial guardado).
                db.execSQL(
                    "ALTER TABLE tab_profiles ADD COLUMN note TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "ALTER TABLE tab_profiles ADD COLUMN startUrl TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "ALTER TABLE tab_profiles ADD COLUMN searchEngine TEXT NOT NULL DEFAULT 'DUCKDUCKGO'"
                )
                db.execSQL(
                    "ALTER TABLE tab_profiles ADD COLUMN saveHistory INTEGER NOT NULL DEFAULT 1"
                )
            }
        }

        /** Todas las migraciones conocidas, en orden. Sin fallback destructivo. */
        val ALL_MIGRATIONS: Array<Migration> = arrayOf(
            MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5,
            MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9
        )

        @Volatile
        private var INSTANCE: BrowserDatabase? = null

        fun getInstance(context: Context): BrowserDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    BrowserDatabase::class.java,
                    "vault_tab_profiles.db"
                )
                    .addMigrations(*ALL_MIGRATIONS)
                    // Sin fallbackToDestructiveMigration a propósito: un
                    // salto sin migración debe fallar de forma visible y
                    // conservar los datos, nunca borrar perfiles/proxies.
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
