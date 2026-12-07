package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.BrowserDatabase
import com.example.data.ProfileStorageManager
import com.example.data.ProxyConfig
import com.example.data.ProxyType
import com.example.data.TabProfileRepository
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: BrowserDatabase
    private lateinit var storageManager: ProfileStorageManager
    private lateinit var repository: TabProfileRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, BrowserDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        storageManager = ProfileStorageManager(context)
        storageManager.profilesRootDir.deleteRecursively()
        repository = TabProfileRepository(db.tabProfileDao(), storageManager)
    }

    @After
    fun tearDown() {
        db.close()
        storageManager.profilesRootDir.deleteRecursively()
    }

    @Test
    fun appNameMatchesVaultTab() {
        assertEquals("VaultTab", context.getString(R.string.app_name))
    }

    @Test
    fun enforcesStrictTenTabMaximumAndIsolatedFolders() = runTest {
        val createdIds = mutableListOf<String>()
        repeat(10) { idx ->
            val tab = repository.createNewTab()
            assertNotNull("Tab ${idx + 1} should be created", tab)
            createdIds.add(tab!!.id)
            assertTrue(
                "Physical profile folder should exist",
                storageManager.getProfileDirectory(tab.profileDirName).exists()
            )
        }
        assertEquals(10, createdIds.distinct().size)

        // 11th tab must be rejected strictly
        val eleventh = repository.createNewTab()
        assertNull("11th simultaneous tab must be blocked", eleventh)
    }

    @Test
    fun persistsLabelAndProxyPerTabAndSupportsKeepOrWipeOnClose() = runTest {
        val tab1 = repository.createNewTab()!!
        val tab2 = repository.createNewTab()!!

        repository.updateTabConfiguration(
            tabId = tab1.id,
            label = "Cuenta VIP",
            proxyConfig = ProxyConfig(
                type = ProxyType.SOCKS5,
                host = "192.168.1.50",
                port = 1080,
                username = "userA",
                password = "secret"
            )
        )

        val fetched1 = db.tabProfileDao().getProfileById(tab1.id)!!
        val fetched2 = db.tabProfileDao().getProfileById(tab2.id)!!

        assertEquals("Cuenta VIP", fetched1.label)
        assertEquals(ProxyType.SOCKS5, fetched1.toProxyConfig().type)
        assertEquals("192.168.1.50", fetched1.proxyHost)
        assertEquals(1080, fetched1.proxyPort)
        assertEquals(ProxyType.DIRECT, fetched2.toProxyConfig().type)

        // Close tab 1 keeping data
        repository.closeTab(tab1.id, wipeData = false)
        assertTrue(storageManager.getProfileDirectory(tab1.profileDirName).exists())
        assertFalse(db.tabProfileDao().getProfileById(tab1.id)!!.isOpen)

        // Close tab 2 wiping data
        repository.closeTab(tab2.id, wipeData = true)
        assertFalse(storageManager.getProfileDirectory(tab2.profileDirName).exists())
        assertNull(db.tabProfileDao().getProfileById(tab2.id))
    }

    @Test
    fun persistsDeviceSpoofIncognitoLocaleAndProxyOnNewTabConfig() = runTest {
        val created = repository.createNewTabWithConfig(
            com.example.data.NewTabProfileConfig(
                label = "Pixel VIP",
                initialUrl = "browserleaks.com",
                isIncognito = true,
                devicePreset = com.example.data.DevicePreset.PIXEL_9_PRO,
                locale = com.example.data.ProfileLocale.EN_US,
                antiFingerprint = true,
                blockWebRtc = true,
                proxyConfig = ProxyConfig(
                    type = ProxyType.HTTP,
                    host = "10.0.0.5",
                    port = 8080
                )
            )
        )!!

        assertTrue(created.isIncognito)
        assertEquals("https://browserleaks.com", created.currentUrl)
        assertEquals(com.example.data.DevicePreset.PIXEL_9_PRO, created.toDevicePreset())
        assertTrue(created.resolvedUserAgent().contains("Firefox/143.0"))
        assertTrue(created.resolvedUserAgent().contains("Gecko/143.0"))
        assertEquals("en-US", created.localeCode)
        assertTrue(created.antiFingerprint)
        assertTrue(created.blockWebRtc)
        assertEquals(ProxyType.HTTP, created.toProxyConfig().type)
        assertEquals("10.0.0.5", created.proxyHost)
    }

    @Test
    fun persistsFullProfileEditsAfterTabCreation() = runTest {
        val created = repository.createNewTab()!!

        val updated = repository.updateFullTabConfiguration(
            tabId = created.id,
            config = com.example.data.NewTabProfileConfig(
                label = "Perfil Editado",
                isIncognito = true,
                devicePreset = com.example.data.DevicePreset.GALAXY_S24_ULTRA,
                locale = com.example.data.ProfileLocale.EN_US,
                antiFingerprint = false,
                blockWebRtc = false,
                proxyConfig = ProxyConfig(
                    type = ProxyType.SOCKS5,
                    host = "127.0.0.1",
                    port = 9050
                ),
                fingerprintSeed = 777111
            )
        )!!

        assertEquals("Perfil Editado", updated.label)
        assertTrue(updated.isIncognito)
        assertEquals(com.example.data.DevicePreset.GALAXY_S24_ULTRA, updated.toDevicePreset())
        assertEquals("en-US", updated.localeCode)
        assertFalse(updated.antiFingerprint)
        assertFalse(updated.blockWebRtc)
        assertEquals(ProxyType.SOCKS5, updated.toProxyConfig().type)
        assertEquals(9050, updated.proxyPort)
        assertEquals(777111, updated.fingerprintSeed)
    }
}
