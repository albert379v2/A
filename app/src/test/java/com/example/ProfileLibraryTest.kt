package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.BrowserDatabase
import com.example.data.NewTabProfileConfig
import com.example.data.ProfileLibraryRules
import com.example.data.ProfileStorageManager
import com.example.data.TabProfileRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Marcadores y sesiones anteriores por contenedor: aislamiento por
 * contextId, deduplicación, cap de 5 sesiones, toggle de historial
 * apagado sin instantáneas y borrado con el último perfil.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProfileLibraryTest {

    private lateinit var db: BrowserDatabase
    private lateinit var storageManager: ProfileStorageManager
    private lateinit var repository: TabProfileRepository

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, BrowserDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        storageManager = ProfileStorageManager(context)
        storageManager.profilesRootDir.deleteRecursively()
        repository = TabProfileRepository(
            db.tabProfileDao(),
            storageManager,
            db.historyDao(),
            db.sitePermissionDao(),
            db.proxyBankDao(),
            db.bookmarkDao(),
            db.profileSessionDao()
        )
    }

    @After
    fun tearDown() {
        db.close()
        storageManager.profilesRootDir.deleteRecursively()
    }

    @Test
    fun bookmarksAreIsolatedPerContainerAndDeduplicate() = runTest {
        val tabA = repository.createNewTab()!!
        val tabB = repository.createNewTab()!!
        val child = repository.createChildTab(tabA, "https://example.com/hija")!!

        assertTrue(repository.addBookmark(tabA.id, "https://example.com/a", "Ejemplo A"))
        // Duplicado en el mismo contenedor: no entra dos veces.
        assertFalse(repository.addBookmark(tabA.id, "https://example.com/a", "Otra vez"))
        // No http(s): no se marca.
        assertFalse(repository.addBookmark(tabA.id, "about:blank", ""))
        assertTrue(repository.addBookmark(tabB.id, "https://example.com/b", "Ejemplo B"))

        val bookmarksA = repository.observeBookmarks(tabA.contextId).first()
        assertEquals(1, bookmarksA.size)
        assertEquals("Ejemplo A", bookmarksA[0].title)
        // La hija comparte contenedor: ve los marcadores del origen.
        assertEquals(
            bookmarksA.map { it.url },
            repository.observeBookmarks(child.contextId).first().map { it.url }
        )
        // Aislamiento: el otro contenedor solo ve lo suyo.
        val bookmarksB = repository.observeBookmarks(tabB.contextId).first()
        assertEquals(listOf("https://example.com/b"), bookmarksB.map { it.url })

        repository.deleteBookmark(bookmarksA[0].id)
        assertTrue(repository.observeBookmarks(tabA.contextId).first().isEmpty())
    }

    @Test
    fun archivingSavesSessionSnapshotCappedAtFive() = runTest {
        val tab = repository.createNewTab()!!

        // Archivar guarda la página recordada como sesión anterior.
        repository.updateNavigationState(tab.id, url = "https://example.com/1", title = "Uno")
        repository.closeTab(tab.id, wipeData = false)
        var sessions = repository.observeSessions(tab.contextId).first()
        assertEquals(1, sessions.size)
        assertEquals("https://example.com/1", sessions[0].url)
        assertEquals("Uno", sessions[0].title)

        // Archivar la misma página otra vez no duplica la instantánea.
        repository.restoreArchivedProfile(tab.id)
        repository.closeTab(tab.id, wipeData = false)
        assertEquals(1, repository.observeSessions(tab.contextId).first().size)

        // Páginas distintas: se poda a las 5 más recientes.
        for (i in 2..7) {
            repository.restoreArchivedProfile(tab.id)
            repository.updateNavigationState(
                tab.id,
                url = "https://example.com/$i",
                title = "Página $i"
            )
            repository.closeTab(tab.id, wipeData = false)
        }
        sessions = repository.observeSessions(tab.contextId).first()
        assertEquals(ProfileLibraryRules.MAX_SESSIONS_PER_PROFILE, sessions.size)
        assertEquals("https://example.com/7", sessions[0].url)
        assertFalse(sessions.any { it.url == "https://example.com/1" })

        repository.deleteSession(sessions[0].id)
        assertEquals(4, repository.observeSessions(tab.contextId).first().size)
        repository.clearSessions(tab.contextId)
        assertTrue(repository.observeSessions(tab.contextId).first().isEmpty())
    }

    @Test
    fun saveHistoryOffDoesNotSaveSessionSnapshot() = runTest {
        val tab = repository.createNewTabWithConfig(
            NewTabProfileConfig(label = "Sin historial", saveHistory = false)
        )!!
        repository.updateNavigationState(tab.id, url = "https://example.com/x", title = "X")
        repository.closeTab(tab.id, wipeData = false)
        assertTrue(repository.observeSessions(tab.contextId).first().isEmpty())
    }

    @Test
    fun deletingLastProfileClearsBookmarksAndSessions() = runTest {
        val source = repository.createNewTab()!!
        val child = repository.createChildTab(source, "https://example.com/hija")!!
        repository.addBookmark(source.id, "https://example.com/a", "A")
        repository.updateNavigationState(
            source.id,
            url = "https://example.com/a",
            title = "A"
        )
        repository.closeTab(source.id, wipeData = false)
        assertEquals(1, repository.observeSessions(source.contextId).first().size)

        // Borrar la hija no borra nada: el origen sigue en el contenedor.
        repository.closeTab(child.id, wipeData = true)
        assertEquals(1, repository.observeBookmarks(source.contextId).first().size)
        assertEquals(1, repository.observeSessions(source.contextId).first().size)

        // Borrar el último perfil (en disco) sí limpia el contenedor.
        repository.deleteArchivedProfile(source.id)
        assertTrue(repository.observeBookmarks(source.contextId).first().isEmpty())
        assertTrue(repository.observeSessions(source.contextId).first().isEmpty())
    }
}
