package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Base de datos de perfiles. La versión actual es la 5 y las migraciones
 * conocidas cubren 2 -> 3 -> 4 -> 5 (la 2 fue la primera versión en el repo;
 * la 5 agregó history_entries, historial por contenedor).
 *
 * NO se usa fallback destructivo: si un salto de esquema no tiene migración,
 * Room lanza IllegalStateException al abrir y los datos quedan intactos en
 * disco. La UI muestra ese error en vez de borrar perfiles y proxies.
 *
 * Cómo agregar la próxima migración (p. ej. 5 -> 6):
 * 1. Cambia la entidad y sube `version` a 6.
 * 2. Escribe MIGRATION_5_6 con el SQL que transforma el esquema 5 en el 6
 *    sin perder filas (ALTER TABLE ... ADD COLUMN ... DEFAULT ..., o
 *    recrear la tabla copiando datos si el cambio es mayor).
 * 3. Agrega MIGRATION_5_6 a [ALL_MIGRATIONS].
 * 4. Compila: Room exporta el esquema nuevo a
 *    app/schemas/com.example.data.BrowserDatabase/6.json; commitea ese JSON
 *    junto con el cambio (y el 4.json/5.json si aún no están en el repo).
 * 5. Agrega un caso en BrowserDatabaseMigrationTest que abra una base de la
 *    versión anterior con datos y verifique que sobreviven.
 */
@Database(
    entities = [TabProfileEntity::class, HistoryEntryEntity::class],
    version = 5,
    exportSchema = true
)
abstract class BrowserDatabase : RoomDatabase() {
    abstract fun tabProfileDao(): TabProfileDao
    abstract fun historyDao(): HistoryDao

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

        /** Todas las migraciones conocidas, en orden. Sin fallback destructivo. */
        val ALL_MIGRATIONS: Array<Migration> =
            arrayOf(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)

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
