package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.BrowserDatabase
import com.example.data.NewTabProfileConfig
import com.example.data.ProfileSettingsRules
import com.example.data.ProfileStorageManager
import com.example.data.ProxyConfig
import com.example.data.ProxyType
import com.example.data.SearchEngine
import com.example.data.TabProfileEntity
import com.example.data.TabProfileRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Editor por secciones: buscador -> URL, URL de inicio, aviso de proxy
 * en uso y el interruptor de guardar historial.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProfileSettingsTest {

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
    fun searchEngineBuildsEncodedSearchUrls() {
        assertEquals(
            "https://duckduckgo.com/?q=hola+mundo",
            SearchEngine.DUCKDUCKGO.searchUrl("hola mundo")
        )
        assertEquals(
            "https://www.google.com/search?q=hola+mundo",
            SearchEngine.GOOGLE.searchUrl("hola mundo")
        )
        assertEquals(
            "https://www.bing.com/search?q=a%26b",
            SearchEngine.BING.searchUrl("a&b")
        )
        assertEquals(
            "https://search.brave.com/search?q=hola",
            SearchEngine.BRAVE.searchUrl("hola")
        )
        // Valor desconocido en la base: DuckDuckGo, como antes.
        assertEquals(SearchEngine.DUCKDUCKGO, SearchEngine.fromString("otro"))
    }

    @Test
    fun startUrlDefaultsToSearchHome() {
        assertEquals("", ProfileSettingsRules.normalizeStartUrl("  "))
        assertEquals(
            "https://example.com",
            ProfileSettingsRules.normalizeStartUrl("example.com")
        )
        assertEquals(
            "https://duckduckgo.com",
            ProfileSettingsRules.resolveStartUrl("", SearchEngine.DUCKDUCKGO)
        )
        assertEquals(
            "https://www.google.com",
            ProfileSettingsRules.resolveStartUrl("", SearchEngine.GOOGLE)
        )
        assertEquals(
            "https://example.com/inicio",
            ProfileSettingsRules.resolveStartUrl(
                "example.com/inicio", SearchEngine.GOOGLE
            )
        )
    }

    @Test
    fun proxyInUseCountsOtherProfilesOnly() {
        fun profile(id: String, host: String, user: String) = TabProfileEntity(
            id = id,
            slotNumber = 1,
            label = id,
            currentUrl = "https://example.com",
            pageTitle = "",
            contextId = "ctx-$id",
            profileDirName = id,
            proxyType = ProxyType.SOCKS5.name,
            proxyHost = host,
            proxyPort = 1080,
            proxyUsername = user
        )
        val profiles = listOf(
            profile("a", "proxy.example.com", "user1"),
            profile("b", "PROXY.example.com", "user1"),
            profile("c", "proxy.example.com", "otro"),
            profile("d", "otro.example.com", "user1")
        )
        val candidate = ProxyConfig(
            type = ProxyType.SOCKS5,
            host = "proxy.example.com",
            port = 1080,
            username = "user1"
        )
        assertEquals(
            2,
            ProfileSettingsRules.proxyInUseCount(profiles, candidate, null)
        )
        // Editando el perfil "a": no cuenta contra sí mismo.
        assertEquals(
            1,
            ProfileSettingsRules.proxyInUseCount(profiles, candidate, "a")
        )
        // Directo nunca avisa.
        assertEquals(
            0,
            ProfileSettingsRules.proxyInUseCount(
                profiles, ProxyConfig(type = ProxyType.DIRECT), null
            )
        )
    }

    @Test
    fun createAndCloneUseStartUrlAndSearchEngine() = runTest {
        val created = repository.createNewTabWithConfig(
            NewTabProfileConfig(
                label = "Con inicio",
                startUrl = "example.com/inicio",
                searchEngine = SearchEngine.GOOGLE,
                note = "  nota   de prueba ",
                folderName = "Trabajo",
                tagsInput = "us, ventas",
                statusLabel = "Listo",
                isPinned = true
            )
        )!!
        assertEquals("https://example.com/inicio", created.currentUrl)
        assertEquals("https://example.com/inicio", created.startUrl)
        assertEquals(SearchEngine.GOOGLE, created.toSearchEngine())
        assertEquals("nota de prueba", created.note)
        assertEquals("Trabajo", created.folderName)
        assertEquals("us, ventas", created.tagsCsv)
        assertEquals("Listo", created.statusLabel)
        assertTrue(created.isPinned)

        // El clon abre en la URL de inicio, no en la página del origen.
        repository.updateNavigationState(created.id, url = "https://example.com/otra")
        val clone = repository.cloneProfile(created)!!
        assertEquals("https://example.com/inicio", clone.currentUrl)
        assertEquals(SearchEngine.GOOGLE, clone.toSearchEngine())
    }

    @Test
    fun saveHistoryOffStopsRecordingWithoutDeletingOld() = runTest {
        val tab = repository.createNewTab()!!
        repository.recordHistoryVisit(tab.id, "https://example.com/antes")
        assertEquals(1, repository.observeHistory(tab.contextId).first().size)

        val updated = repository.updateFullTabConfiguration(
            tab.id,
            NewTabProfileConfig(label = tab.label, saveHistory = false)
        )!!
        assertEquals(false, updated.saveHistory)

        repository.recordHistoryVisit(tab.id, "https://example.com/despues")
        repository.updateHistoryTitle(tab.id, "https://example.com/despues", "No")
        val history = repository.observeHistory(tab.contextId).first()
        // Lo anterior sigue; nada nuevo se registró.
        assertEquals(1, history.size)
        assertEquals("https://example.com/antes", history[0].url)
    }
}
