package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.BrowserDatabase
import com.example.data.NewTabProfileConfig
import com.example.data.ProfileLocale
import com.example.data.ProfileOrganization
import com.example.data.ProfileStorageManager
import com.example.data.ProxyConfig
import com.example.data.ProxyType
import com.example.data.TabProfileEntity
import com.example.data.TabProfileRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Organización de la lista (carpetas/etiquetas/estado/fijado) y clonado
 * de perfiles con contenedor independiente.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProfileOrganizationTest {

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

    private fun profile(
        id: String,
        label: String,
        folder: String = "",
        tags: String = "",
        status: String = "",
        pinned: Boolean = false,
        sortOrder: Int = 0
    ) = TabProfileEntity(
        id = id,
        slotNumber = sortOrder + 1,
        label = label,
        currentUrl = "https://example.com",
        pageTitle = "Example",
        contextId = "ctx-$id",
        profileDirName = id,
        folderName = folder,
        tagsCsv = tags,
        statusLabel = status,
        isPinned = pinned,
        sortOrder = sortOrder
    )

    @Test
    fun tagsAndFolderNormalize() {
        assertEquals(
            listOf("trabajo", "US"),
            ProfileOrganization.parseTags(" trabajo, US ,trabajo,, ")
        )
        assertEquals("a, b", ProfileOrganization.formatTags("a,b,a"))
        assertEquals(
            ProfileOrganization.MAX_TAGS,
            ProfileOrganization.parseTags("1,2,3,4,5,6,7,8").size
        )
        assertEquals("Mis perfiles", ProfileOrganization.normalizeFolder("  Mis   perfiles "))
        assertEquals("Listo", ProfileOrganization.normalizeStatus(" listo "))
        assertEquals("", ProfileOrganization.normalizeStatus("inventado"))
        assertEquals("Copia de Facebook", ProfileOrganization.cloneLabel("Facebook"))
        assertEquals(
            "Copia de Facebook",
            ProfileOrganization.cloneLabel("Copia de Facebook")
        )
    }

    @Test
    fun filterByFolderAndSearchAndPinnedFirst() {
        val profiles = listOf(
            profile("1", "Facebook", folder = "Social", tags = "trabajo", sortOrder = 0),
            profile("2", "Google", folder = "Social", status = "Listo", sortOrder = 1),
            profile("3", "Banco", tags = "finanzas", pinned = true, sortOrder = 2),
            profile("4", "Noticias", folder = "Lectura", sortOrder = 3)
        )
        assertEquals(listOf("Lectura", "Social"), ProfileOrganization.foldersOf(profiles))
        assertEquals(
            listOf("1", "2"),
            ProfileOrganization.filterProfiles(profiles, "", "social").map { it.id }
        )
        assertEquals(
            listOf("3"),
            ProfileOrganization.filterProfiles(profiles, "", "").map { it.id }
        )
        // Busca en nombre, etiqueta y estado.
        assertEquals(
            listOf("1"),
            ProfileOrganization.filterProfiles(profiles, "trabajo", null).map { it.id }
        )
        assertEquals(
            listOf("2"),
            ProfileOrganization.filterProfiles(profiles, "listo", null).map { it.id }
        )
        assertEquals(
            listOf("4"),
            ProfileOrganization.filterProfiles(profiles, "noti", null).map { it.id }
        )
        // Fijado primero, el resto conserva su orden.
        assertEquals(
            listOf("3", "1", "2", "4"),
            ProfileOrganization.sortPinnedFirst(profiles).map { it.id }
        )
    }

    @Test
    fun cloneCopiesConfigWithIndependentContainer() = runTest {
        val source = repository.createNewTabWithConfig(
            NewTabProfileConfig(
                label = "Facebook",
                isIncognito = true,
                locale = ProfileLocale.EN_US,
                timezoneOverride = "America/Monterrey",
                proxyConfig = ProxyConfig(
                    type = ProxyType.SOCKS5,
                    host = "10.0.0.9",
                    port = 1080,
                    username = "userA",
                    password = "secret"
                )
            )
        )!!
        repository.updateOrganization(
            tabId = source.id,
            folderName = "Social",
            tagsInput = "trabajo, US",
            statusLabel = "Listo",
            isPinned = true
        )
        repository.recordHistoryVisit(source.id, "https://example.com/privado")

        val clone = repository.cloneProfile(source)!!

        // Configuración copiada.
        assertEquals("Copia de Facebook", clone.label)
        assertEquals("SOCKS5", clone.proxyType)
        assertEquals("10.0.0.9", clone.proxyHost)
        assertEquals(1080, clone.proxyPort)
        assertEquals("userA", clone.proxyUsername)
        assertEquals("America/Monterrey", clone.timezoneOverride)
        assertEquals(ProfileLocale.EN_US.code, clone.localeCode)
        assertTrue(clone.isIncognito)
        assertEquals("Social", clone.folderName)
        assertEquals("trabajo, US", clone.tagsCsv)
        assertEquals("Listo", clone.statusLabel)

        // Identidad independiente: contenedor, directorio y semilla nuevos,
        // en disco, sin fijar y sin la sesión/historial del origen.
        assertNotEquals(source.id, clone.id)
        assertNotEquals(source.contextId, clone.contextId)
        assertNotEquals(source.profileDirName, clone.profileDirName)
        assertEquals(false, clone.isOpen)
        assertEquals(false, clone.isPinned)
        assertEquals(TabProfileRepository.DEFAULT_HOME_URL, clone.currentUrl)
        assertEquals("", clone.cachedHealthJson)
        assertTrue(repository.observeHistory(clone.contextId).first().isEmpty())
        assertEquals(1, repository.observeHistory(source.contextId).first().size)

        // El origen no se tocó.
        val freshSource = repository.getProfileById(source.id)!!
        assertEquals("Facebook", freshSource.label)
        assertTrue(freshSource.isPinned)
    }

    @Test
    fun updateOrganizationNormalizesAndPersists() = runTest {
        val tab = repository.createNewTab()!!
        val updated = repository.updateOrganization(
            tabId = tab.id,
            folderName = "  Social ",
            tagsInput = "a, b, a",
            statusLabel = "en pausa",
            isPinned = true
        )!!
        assertEquals("Social", updated.folderName)
        assertEquals("a, b", updated.tagsCsv)
        assertEquals("En pausa", updated.statusLabel)
        assertTrue(updated.isPinned)
    }
}
