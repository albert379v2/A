package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.BrowserDatabase
import com.example.data.ProfileStorageManager
import com.example.data.ProxyConfig
import com.example.data.ProxyType
import com.example.data.TabProfileRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Regression tests for the read-copy-upsert race: navigation, cached
 * health and profile configuration writes used to rewrite the whole
 * entity, so a stale in-flight write could revert a newer edit (e.g. a
 * proxy change). Partial atomic UPDATEs must keep each writer inside
 * its own columns.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TabProfilePartialUpdatesTest {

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
    fun navigationAndHealthWritesDoNotRevertProxyEdit() = runTest {
        val tab = repository.createNewTab()!!

        repository.updateTabConfiguration(
            tabId = tab.id,
            label = "Con proxy",
            proxyConfig = ProxyConfig(
                type = ProxyType.SOCKS5,
                host = "10.0.0.9",
                port = 1080,
                username = "userA"
            )
        )
        // High-frequency writers that used to upsert the whole entity.
        repository.updateNavigationState(tab.id, url = "https://example.com/a")
        repository.updateNavigationState(tab.id, title = "Example A")
        repository.saveCachedHealth(tab.id, """{"ok":true}""", 123456L)

        val fetched = db.tabProfileDao().getProfileById(tab.id)!!
        assertEquals("Con proxy", fetched.label)
        assertEquals(ProxyType.SOCKS5, fetched.toProxyConfig().type)
        assertEquals("10.0.0.9", fetched.proxyHost)
        assertEquals(1080, fetched.proxyPort)
        assertEquals("https://example.com/a", fetched.currentUrl)
        assertEquals("Example A", fetched.pageTitle)
        assertEquals(123456L, fetched.cachedHealthAt)
    }

    @Test
    fun configEditDoesNotRevertNavigationOrHealth() = runTest {
        val tab = repository.createNewTab()!!

        repository.updateNavigationState(
            tab.id,
            url = "https://example.com/b",
            title = "Example B"
        )
        repository.saveCachedHealth(tab.id, """{"ok":true}""", 999L)
        repository.updateTabConfiguration(
            tabId = tab.id,
            label = "Editado",
            proxyConfig = ProxyConfig(type = ProxyType.HTTP, host = "10.0.0.1", port = 8080)
        )
        repository.updateTimezoneAndLocale(tab.id, "America/New_York", null)

        val fetched = db.tabProfileDao().getProfileById(tab.id)!!
        assertEquals("https://example.com/b", fetched.currentUrl)
        assertEquals("Example B", fetched.pageTitle)
        assertEquals(999L, fetched.cachedHealthAt)
        assertEquals("Editado", fetched.label)
        assertEquals("America/New_York", fetched.timezoneOverride)
    }

    @Test
    fun titleOnlyAndUrlOnlyWritesKeepTheOtherField() = runTest {
        val tab = repository.createNewTab()!!

        repository.updateNavigationState(tab.id, url = "https://example.com/c")
        repository.updateNavigationState(tab.id, title = "Solo título")
        var fetched = db.tabProfileDao().getProfileById(tab.id)!!
        assertEquals("https://example.com/c", fetched.currentUrl)
        assertEquals("Solo título", fetched.pageTitle)

        // Blank / about:blank URLs must not erase the stored URL.
        repository.updateNavigationState(tab.id, url = "about:blank")
        fetched = db.tabProfileDao().getProfileById(tab.id)!!
        assertEquals("https://example.com/c", fetched.currentUrl)
    }

    @Test
    fun concurrentWritersKeepEachOthersColumns() = runTest {
        val tab = repository.createNewTab()!!

        val jobs = (1..20).map { i ->
            async {
                repository.updateNavigationState(tab.id, url = "https://example.com/$i")
                repository.saveCachedHealth(tab.id, """{"i":$i}""", i.toLong())
                repository.updateTabConfiguration(
                    tabId = tab.id,
                    label = "Concurrente",
                    proxyConfig = ProxyConfig(
                        type = ProxyType.SOCKS5,
                        host = "10.0.0.9",
                        port = 1080
                    )
                )
            }
        }
        jobs.awaitAll()

        val fetched = db.tabProfileDao().getProfileById(tab.id)
        assertNotNull(fetched)
        // Whichever writer landed last per column, no column may revert
        // to the pre-edit defaults.
        assertEquals("Concurrente", fetched!!.label)
        assertEquals(ProxyType.SOCKS5, fetched.toProxyConfig().type)
        assertEquals("10.0.0.9", fetched.proxyHost)
        assertEquals(true, fetched.currentUrl.startsWith("https://example.com/"))
        assertEquals(true, fetched.cachedHealthAt in 1L..20L)
    }

    @Test
    fun updatesOnDeletedProfileReturnNull() = runTest {
        val tab = repository.createNewTab()!!
        repository.closeTab(tab.id, wipeData = true)

        assertEquals(
            null,
            repository.updateTabConfiguration(tab.id, "X", ProxyConfig())
        )
        assertEquals(null, repository.saveCachedHealth(tab.id, "{}", 1L))
        assertEquals(null, repository.renameTab(tab.id, "X"))
    }
}
