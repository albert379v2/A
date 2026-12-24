package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.BrowserDatabase
import com.example.data.HistoryRules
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
 * Historial por contenedor: se registra por contextId, no se mezcla entre
 * perfiles, deduplica la misma URL y se borra con el perfil/limpieza.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HistoryProfileTest {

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
        repository = TabProfileRepository(db.tabProfileDao(), storageManager, db.historyDao())
    }

    @After
    fun tearDown() {
        db.close()
        storageManager.profilesRootDir.deleteRecursively()
    }

    @Test
    fun historyIsIsolatedPerContainerAndDeduplicates() = runTest {
        val tabA = repository.createNewTab()!!
        val tabB = repository.createNewTab()!!

        repository.recordHistoryVisit(tabA.id, "https://example.com/a")
        repository.recordHistoryVisit(tabA.id, "https://example.com/a")
        repository.updateHistoryTitle(tabA.id, "https://example.com/a", "Ejemplo A")
        repository.recordHistoryVisit(tabB.id, "https://example.com/b")
        // No http(s): no se registra.
        repository.recordHistoryVisit(tabA.id, "about:blank")
        repository.recordHistoryVisit(tabA.id, "tel:+521234567890")

        val historyA = repository.observeHistory(tabA.contextId).first()
        assertEquals(1, historyA.size)
        assertEquals("Ejemplo A", historyA[0].title)
        // Ráfaga inmediata: una sola visita contada.
        assertEquals(1, historyA[0].visitCount)

        // Sugerencias: solo del contenedor pedido.
        assertEquals(1, repository.searchHistory(tabA.contextId, "ejemplo").size)
        assertTrue(repository.searchHistory(tabB.contextId, "ejemplo").isEmpty())
        assertEquals(1, repository.searchHistory(tabB.contextId, "example").size)
    }

    @Test
    fun childTabSharesHistoryAndDeletingLastProfileClearsIt() = runTest {
        val source = repository.createNewTab()!!
        val child = repository.createChildTab(source, "https://example.com/hija")!!
        assertEquals(source.contextId, child.contextId)

        repository.recordHistoryVisit(child.id, "https://example.com/hija")
        assertEquals(
            1,
            repository.observeHistory(source.contextId).first().size
        )

        // Borrar la hija no borra el historial: la origen sigue usando el
        // contenedor.
        repository.closeTab(child.id, wipeData = true)
        assertEquals(
            1,
            repository.observeHistory(source.contextId).first().size
        )

        // Borrar el último perfil del contenedor sí lo borra.
        repository.closeTab(source.id, wipeData = true)
        assertTrue(repository.observeHistory(source.contextId).first().isEmpty())
    }

    @Test
    fun clearTabHistoryRespectsSiblingContainer() = runTest {
        val source = repository.createNewTab()!!
        val child = repository.createChildTab(source, "https://example.com/x")!!
        repository.recordHistoryVisit(source.id, "https://example.com/x")

        repository.clearHistoryForTab(child)
        assertEquals(1, repository.observeHistory(source.contextId).first().size)

        repository.closeTab(child.id, wipeData = true)
        repository.clearHistoryForTab(source)
        assertTrue(repository.observeHistory(source.contextId).first().isEmpty())
    }

    @Test
    fun rulesArePureAndLiteral() {
        assertTrue(HistoryRules.isRecordableUrl("https://example.com"))
        assertTrue(HistoryRules.isRecordableUrl("HTTP://example.com"))
        assertFalse(HistoryRules.isRecordableUrl("about:blank"))
        assertFalse(HistoryRules.isRecordableUrl("intent://x"))
        assertFalse(HistoryRules.shouldCountVisit(1_000L, 1_000L + 5_000L))
        assertTrue(HistoryRules.shouldCountVisit(1_000L, 1_000L + 10_000L))
        assertEquals("100\\%\\_\\\\", HistoryRules.escapeLikeQuery(" 100%_\\ "))
    }
}
