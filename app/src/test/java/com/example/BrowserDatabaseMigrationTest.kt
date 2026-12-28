package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.BrowserDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Migraciones seguras: sin fallback destructivo, los saltos conocidos
 * (2 -> 3 -> 4 -> 5 -> 6 -> 7 -> 8 -> 9 -> 10 -> 11) conservan los perfiles y un salto sin
 * migración falla sin borrar datos. La versión 2 fue la primera en el
 * repo; la 3 agregó timezoneOverride, la 4 el health cacheado, la 5
 * history_entries, la 6 site_permissions, la 7 el banco de proxies y la
 * 8 la organización de la lista (carpeta/etiquetas/estado/fijado), la
 * 9 el editor por secciones (nota/URL de inicio/buscador/historial), la
 * 10 los marcadores y sesiones anteriores por contenedor y la 11 las
 * plantillas de perfil.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BrowserDatabaseMigrationTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    // Esquema v2 tal como lo creaba Room (entidad sin timezoneOverride ni
    // columnas de health).
    private val createV2Table = """
        CREATE TABLE IF NOT EXISTS `tab_profiles` (
            `id` TEXT NOT NULL, `slotNumber` INTEGER NOT NULL,
            `label` TEXT NOT NULL, `currentUrl` TEXT NOT NULL,
            `pageTitle` TEXT NOT NULL, `contextId` TEXT NOT NULL,
            `profileDirName` TEXT NOT NULL, `proxyType` TEXT NOT NULL,
            `proxyHost` TEXT NOT NULL, `proxyPort` INTEGER NOT NULL,
            `proxyUsername` TEXT NOT NULL, `proxyPassword` TEXT NOT NULL,
            `isIncognito` INTEGER NOT NULL, `devicePreset` TEXT NOT NULL,
            `customUserAgent` TEXT NOT NULL, `localeCode` TEXT NOT NULL,
            `antiFingerprint` INTEGER NOT NULL, `blockWebRtc` INTEGER NOT NULL,
            `fingerprintSeed` INTEGER NOT NULL, `isOpen` INTEGER NOT NULL,
            `sortOrder` INTEGER NOT NULL, `lastAccessedAt` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
        )
    """.trimIndent()

    private fun createRawDatabase(name: String, userVersion: Int): File {
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()
        if (file.exists()) file.delete()
        val raw = SQLiteDatabase.openOrCreateDatabase(file, null)
        raw.execSQL(createV2Table)
        raw.execSQL(
            "INSERT INTO tab_profiles VALUES (" +
                "'tab-1', 1, 'Perfil US', 'https://example.com', 'Example', " +
                "'ctx-1', 'profile_1', 'SOCKS5', '10.0.0.9', 1080, 'userA', 'secret', " +
                "0, 'NATIVE', '', 'es-ES', 1, 1, 424242, 1, 0, 123456)"
        )
        raw.version = userVersion
        raw.close()
        return file
    }

    @Test
    fun migrationsCoverKnownVersionsContiguously() {
        val jumps = BrowserDatabase.ALL_MIGRATIONS.map { it.startVersion to it.endVersion }
        assertEquals(listOf(2 to 3, 3 to 4, 4 to 5, 5 to 6, 6 to 7, 7 to 8, 8 to 9, 9 to 10, 10 to 11), jumps)
    }

    @Test
    fun upgradeFromV2PreservesProfilesAndProxy() = runTest {
        createRawDatabase("migration-v2.db", userVersion = 2)
        val db = Room.databaseBuilder(context, BrowserDatabase::class.java, "migration-v2.db")
            .addMigrations(*BrowserDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val profile = db.tabProfileDao().getProfileById("tab-1")
            assertTrue(profile != null)
            assertEquals("Perfil US", profile!!.label)
            assertEquals("SOCKS5", profile.proxyType)
            assertEquals("10.0.0.9", profile.proxyHost)
            assertEquals(1080, profile.proxyPort)
            assertEquals("https://example.com", profile.currentUrl)
            // Columnas agregadas por las migraciones llegan con su default.
            assertEquals("", profile.timezoneOverride)
            assertEquals("", profile.cachedHealthJson)
            assertEquals(0L, profile.cachedHealthAt)
            // Organización (7 -> 8): llega vacía y sin fijar.
            assertEquals("", profile.folderName)
            assertEquals("", profile.tagsCsv)
            assertEquals("", profile.statusLabel)
            assertEquals(false, profile.isPinned)
            // Editor por secciones (8 -> 9): defaults de antes.
            assertEquals("", profile.note)
            assertEquals("", profile.startUrl)
            assertEquals("DUCKDUCKGO", profile.searchEngine)
            assertEquals(true, profile.saveHistory)
            // Marcadores/sesiones (9 -> 10): tablas nuevas, vacías y
            // utilizables tras actualizar conservando el perfil.
            assertTrue(db.bookmarkDao().observeBookmarks("ctx-1").first().isEmpty())
            assertTrue(
                db.profileSessionDao().observeSessions("ctx-1", 5).first().isEmpty()
            )
            db.bookmarkDao().insert(
                com.example.data.BookmarkEntity(
                    contextId = "ctx-1",
                    url = "https://example.com",
                    title = "Example",
                    createdAt = 1L
                )
            )
            assertEquals(1, db.bookmarkDao().observeBookmarks("ctx-1").first().size)
            // Plantillas (10 -> 11): tabla nueva, vacía y utilizable.
            assertTrue(db.profileTemplateDao().observeAll().first().isEmpty())
            db.profileTemplateDao().insert(
                com.example.data.ProfileTemplateEntity(name = "Base")
            )
            assertEquals(1, db.profileTemplateDao().observeAll().first().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun upgradeFromV4PreservesProfilesAndAddsHistory() = runTest {
        // Base v4: tabla v2 + columnas de 3 y 4, con un perfil guardado.
        val file = context.getDatabasePath("migration-v4.db")
        file.parentFile?.mkdirs()
        if (file.exists()) file.delete()
        val raw = SQLiteDatabase.openOrCreateDatabase(file, null)
        raw.execSQL(createV2Table)
        raw.execSQL(
            "ALTER TABLE tab_profiles ADD COLUMN timezoneOverride TEXT NOT NULL DEFAULT ''"
        )
        raw.execSQL(
            "ALTER TABLE tab_profiles ADD COLUMN cachedHealthJson TEXT NOT NULL DEFAULT ''"
        )
        raw.execSQL(
            "ALTER TABLE tab_profiles ADD COLUMN cachedHealthAt INTEGER NOT NULL DEFAULT 0"
        )
        raw.execSQL(
            "INSERT INTO tab_profiles VALUES (" +
                "'tab-1', 1, 'Perfil US', 'https://example.com', 'Example', " +
                "'ctx-1', 'profile_1', 'SOCKS5', '10.0.0.9', 1080, 'userA', 'secret', " +
                "0, 'NATIVE', '', 'es-ES', 1, 1, 424242, 1, 0, 123456, '', '', 0)"
        )
        raw.version = 4
        raw.close()

        val db = Room.databaseBuilder(context, BrowserDatabase::class.java, "migration-v4.db")
            .addMigrations(*BrowserDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val profile = db.tabProfileDao().getProfileById("tab-1")
            assertTrue(profile != null)
            assertEquals("Perfil US", profile!!.label)
            assertEquals("10.0.0.9", profile.proxyHost)
            // La tabla nueva existe y acepta historial del contenedor.
            val rowId = db.historyDao().insert(
                com.example.data.HistoryEntryEntity(
                    contextId = "ctx-1",
                    url = "https://example.com",
                    title = "Example",
                    visitedAt = 999L,
                    visitCount = 1
                )
            )
            assertTrue(rowId > 0)
            val found = db.historyDao().observeHistory("ctx-1", 10).first()
            assertEquals(1, found.size)
            // Aislamiento: otro contenedor no ve esa entrada.
            assertTrue(db.historyDao().observeHistory("ctx-otro", 10).first().isEmpty())
            // La migración 5 -> 6 agregó site_permissions: la decisión es
            // por contenedor+origen y no se filtra a otro perfil.
            db.sitePermissionDao().upsert(
                com.example.data.SitePermissionEntity(
                    contextId = "ctx-1",
                    origin = "https://example.com",
                    permission = "geolocation",
                    allowed = true,
                    updatedAt = 1000L
                )
            )
            assertEquals(
                true,
                db.sitePermissionDao().getAllowed(
                    "ctx-1", "https://example.com", "geolocation"
                )
            )
            assertEquals(
                null,
                db.sitePermissionDao().getAllowed(
                    "ctx-otro", "https://example.com", "geolocation"
                )
            )
            assertEquals(
                null,
                db.sitePermissionDao().getAllowed(
                    "ctx-1", "https://otro.example", "geolocation"
                )
            )
        } finally {
            db.close()
        }
    }

    @Test
    fun upgradePreservesProfilesAndAddsProxyBank() = runTest {
        // Desde v2 hasta la actual: el perfil sobrevive y la tabla del
        // banco (6 -> 7) existe, acepta proxies y rechaza duplicados.
        createRawDatabase("migration-bank.db", userVersion = 2)
        val db = Room.databaseBuilder(context, BrowserDatabase::class.java, "migration-bank.db")
            .addMigrations(*BrowserDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val profile = db.tabProfileDao().getProfileById("tab-1")
            assertTrue(profile != null)
            assertEquals("10.0.0.9", profile!!.proxyHost)
            val entry = com.example.data.SavedProxyEntity(
                label = "US",
                proxyType = "SOCKS5",
                host = "10.0.0.9",
                port = 1080,
                username = "userA",
                password = "secret"
            )
            assertTrue(db.proxyBankDao().insert(entry) > 0)
            // Duplicado exacto: índice único, insert ignorado.
            assertEquals(-1L, db.proxyBankDao().insert(entry))
            val all = db.proxyBankDao().getAllSync()
            assertEquals(1, all.size)
            assertEquals("US", all[0].label)
        } finally {
            db.close()
        }
    }

    @Test
    fun uncoveredJumpFailsWithoutDeletingData() {
        val file = createRawDatabase("migration-v1.db", userVersion = 1)
        val db = Room.databaseBuilder(context, BrowserDatabase::class.java, "migration-v1.db")
            .addMigrations(*BrowserDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            // Sin fallback destructivo: abrir debe fallar, no recrear vacío.
            assertThrows(IllegalStateException::class.java) {
                db.openHelper.writableDatabase
            }
        } finally {
            db.close()
        }
        // Los datos siguen en disco, en la versión original.
        val raw = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
        try {
            assertEquals(1, raw.version)
            raw.rawQuery("SELECT label, proxyHost FROM tab_profiles WHERE id = 'tab-1'", null)
                .use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("Perfil US", cursor.getString(0))
                    assertEquals("10.0.0.9", cursor.getString(1))
                }
        } finally {
            raw.close()
        }
    }

    @Test
    fun cancellationIsNotADatabaseError() {
        // La falsa alarma en dispositivo: cancelar una corrutina lanzaba
        // "StandaloneCoroutine was cancelled" y, como CancellationException
        // hereda de IllegalStateException, se mostraba el diálogo bloqueante
        // de base de datos. La cancelación nunca cuenta como error de BD.
        assertTrue(
            !com.example.data.DatabaseErrorRules.isDatabaseError(
                CancellationException("StandaloneCoroutine was cancelled")
            )
        )
        assertTrue(
            com.example.data.DatabaseErrorRules.isDatabaseError(
                IllegalStateException("Room cannot verify the data integrity")
            )
        )
        assertTrue(
            !com.example.data.DatabaseErrorRules.isDatabaseError(
                IllegalArgumentException("otro error")
            )
        )
    }
}
