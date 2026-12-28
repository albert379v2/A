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
        repository = TabProfileRepository(db.tabProfileDao(), storageManager, db.historyDao())
    }

    @After
    fun tearDown() {
        db.close()
        storageManager.profilesRootDir.deleteRecursively()
    }

    @Test
    fun appNameMatchesVaultTab() {
        // En debug el nombre es "VaultTab Prueba 2" (sufijo .test2 para
        // instalar junto a las versiones actuales); en release, "VaultTab".
        assertTrue(context.getString(R.string.app_name).startsWith("VaultTab"))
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
                label = "POCO VIP",
                initialUrl = "browserleaks.com",
                isIncognito = true,
                devicePreset = com.example.data.DevicePreset.POCO_F4,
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
        assertEquals(com.example.data.DevicePreset.POCO_F4, created.toDevicePreset())
        assertEquals("Adreno (TM) 650", created.toDevicePreset().webglRenderer)
        assertEquals(8, created.toDevicePreset().hardwareConcurrency)
        assertTrue(created.resolvedUserAgent().contains("Firefox/143.0"))
        assertTrue(created.resolvedUserAgent().contains("Gecko/143.0"))
        assertEquals("en-US", created.localeCode)
        assertTrue(created.antiFingerprint)
        assertTrue(created.blockWebRtc)
        assertEquals(ProxyType.HTTP, created.toProxyConfig().type)
        assertEquals("10.0.0.5", created.proxyHost)

        // Legacy preset names from earlier builds map cleanly to SD 870 presets
        assertEquals(com.example.data.DevicePreset.POCO_F3, com.example.data.DevicePreset.fromString("PIXEL_8_PRO"))
        assertEquals(com.example.data.DevicePreset.ONEPLUS_9R, com.example.data.DevicePreset.fromString("ONEPLUS_12"))
    }

    @Test
    fun persistsFullProfileEditsAfterTabCreation() = runTest {
        val created = repository.createNewTab()!!

        val updated = repository.updateFullTabConfiguration(
            tabId = created.id,
            config = com.example.data.NewTabProfileConfig(
                label = "Perfil Editado",
                isIncognito = true,
                devicePreset = com.example.data.DevicePreset.REALME_GT_NEO2,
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
        assertEquals(com.example.data.DevicePreset.REALME_GT_NEO2, updated.toDevicePreset())
        assertEquals("en-US", updated.localeCode)
        assertFalse(updated.antiFingerprint)
        assertFalse(updated.blockWebRtc)
        assertEquals(ProxyType.SOCKS5, updated.toProxyConfig().type)
        assertEquals(9050, updated.proxyPort)
        assertEquals(777111, updated.fingerprintSeed)
    }

    @Test
    fun recreatesSlotWithUniqueContextIdAndPurgesGeckoStorageFolders() = runTest {
        val first = repository.createNewTab()!!
        val firstSafeId = storageManager.toGeckoSafeContextId(first.contextId)

        // Simulate GeckoView writing origin-attributed storage and doomed cache files on disk
        val mozillaProfile = java.io.File(context.filesDir, "mozilla/test.default/storage/default")
        val targetOriginDir = java.io.File(
            mozillaProfile,
            "https+++example.com^geckoViewSessionContextId=$firstSafeId"
        ).apply { mkdirs() }
        java.io.File(targetOriginDir, "idb.sqlite").writeBytes(ByteArray(4096))

        val doomedCacheDir = java.io.File(context.cacheDir, "cache2/doomed").apply { mkdirs() }
        java.io.File(doomedCacheDir, "entry1").writeBytes(ByteArray(2048))

        // Wipe first tab and purge disk artifacts
        repository.closeTab(first.id, wipeData = true)
        val freed = repository.purgeContextDiskArtifacts(first.contextId, wipeCaches = true)

        assertTrue("Purge should reclaim disk bytes", freed >= 6144L)
        assertFalse("Origin folder for deleted context must be removed", targetOriginDir.exists())
        assertFalse("Doomed cache folder must be removed", doomedCacheDir.exists())

        // Recreating a tab in slot 1 must assign a fresh unique contextId
        val second = repository.createNewTab()!!
        assertEquals(first.slotNumber, second.slotNumber)
        assertFalse(
            "Reused slot must receive a distinct contextId to avoid cross-contamination",
            first.contextId == second.contextId
        )
    }

    @Test
    fun parsesProxyUrlAndCredentialsAndEncodesBasicAuthHeader() {
        val fullUrl = ProxyConfig.parseInput(
            selectedType = ProxyType.SOCKS5,
            rawHost = "HTTP://alice:s3cr3t@23.23.1.2:8080/path",
            rawPortText = "",
            rawUsername = "",
            rawPassword = ""
        ).getOrThrow()

        assertEquals(ProxyType.HTTP, fullUrl.type)
        assertEquals("23.23.1.2", fullUrl.host)
        assertEquals(8080, fullUrl.port)
        assertEquals("alice", fullUrl.username)
        assertEquals("s3cr3t", fullUrl.password)
        assertEquals("Basic YWxpY2U6czNjcjN0", fullUrl.toBasicAuthHeader())

        val hostPort = ProxyConfig.parseInput(
            selectedType = ProxyType.HTTP,
            rawHost = "23.23.1.2:3128",
            rawPortText = "",
            rawUsername = "bob",
            rawPassword = "pw"
        ).getOrThrow()

        assertEquals("23.23.1.2", hostPort.host)
        assertEquals(3128, hostPort.port)
        assertEquals("bob", hostPort.username)
        assertEquals("pw", hostPort.password)

        assertTrue(
            ProxyConfig.parseInput(ProxyType.HTTP, "", "8080", "", "").isFailure
        )
        assertTrue(
            ProxyConfig.parseInput(ProxyType.HTTP, "23.23.1.2", "99999", "", "").isFailure
        )
        assertNull(
            ProxyConfig(type = ProxyType.HTTP, host = "23.23.1.2", port = 8080).toBasicAuthHeader()
        )
    }

    @Test
    fun loadExistingProfilesDoesNotAutoCreateProfileOnEmptyDatabase() = runTest {
        val existing = repository.loadExistingProfiles()
        assertTrue("Empty DB must stay empty on startup menu", existing.isEmpty())
    }

    @Test
    fun sessionHealthDetectsTimezoneMismatchParsesCheckMyIpAndAlignsProfile() = runTest {
        val created = repository.createNewTabWithConfig(
            com.example.data.NewTabProfileConfig(
                label = "Test Salud",
                locale = com.example.data.ProfileLocale.ES_MX,
                antiFingerprint = true,
                blockWebRtc = true
            )
        )!!

        val fastIp = com.example.browser.FastIpSnapshot(
            ip = "192.198.113.231",
            country = "United States",
            countryCode = "US",
            city = "Buffalo",
            isp = "B2 Net Solutions Inc.",
            timezone = "America/New_York",
            isHosting = true,
            isProxy = false,
            source = "ip-api.com"
        )

        val checkMyIpJson = org.json.JSONObject().apply {
            put("overallScore", 80)
            put("overallLabel", "Buena")
            put("ipScore", 85)
            put("ipLabel", "Buena")
            put("browserScore", 72)
            put("browserLabel", "Regular")
            put("ip", "192.198.113.231")
            put("ipTimezone", "America/New_York")
            put("vpnProxyStatus", "No detectado")
            put("dnsLeakStatus", "Sin fuga")
            put("webrtcStatus", "No disponible")
            put("blacklistStatus", "Limpia")
            put("tzMatchStatus", "No coincide")
            put("fingerprintBits", "~52 bits")
        }
        val parsed = com.example.browser.SessionHealthEvaluator.parseCheckMyIpPayload(checkMyIpJson)
        assertNotNull(parsed)
        assertEquals(80, parsed!!.overallScore)
        assertEquals("Limpia", parsed.blacklistStatus)

        val mismatchReport = com.example.browser.SessionHealthEvaluator.buildReport(
            profile = created,
            fastIp = fastIp,
            fastError = null,
            isLoadingFast = false,
            checkMyIp = parsed,
            checkMyIpError = null,
            isLoadingCheckMyIp = false,
            checkMyIpStatusText = "",
            deviceTimezone = "America/Mexico_City"
        )
        assertTrue(mismatchReport.canAlignWithIp)
        assertEquals("America/New_York", mismatchReport.recommendedTimezone)
        assertEquals(com.example.data.ProfileLocale.EN_US, mismatchReport.recommendedLocale)
        // Honest score: derived only from verified checks, never from
        // checkmyip's own 80/85/72. Verified: vpn/dns/webrtc/blacklist/
        // ip-cross GOOD, timezone/locale WARNING, fingerprint UNKNOWN
        // -> 6/7 = 85 overall, IP subset 4/4 = 100, browser 2/3 = 66.
        assertEquals(85, mismatchReport.overallScore)
        assertEquals(100, mismatchReport.ipScore)
        assertEquals(66, mismatchReport.browserScore)
        assertEquals(7, mismatchReport.checksVerified)
        assertEquals(8, mismatchReport.checksTotal)
        assertEquals(
            com.example.browser.IpCrossCheck.MATCH,
            mismatchReport.ipCrossCheck
        )

        val bundle = com.example.browser.CachedHealthBundle(
            fastIp = fastIp,
            checkMyIp = parsed,
            checkedAtMillis = 123456789L
        )
        val saved = repository.saveCachedHealth(created.id, bundle.toJsonString(), 123456789L)!!
        assertEquals(123456789L, saved.cachedHealthAt)
        val decoded = com.example.browser.CachedHealthBundle.fromJsonString(saved.cachedHealthJson)
        assertNotNull(decoded)
        assertEquals(80, decoded!!.checkMyIp?.overallScore)
        assertEquals(72, decoded.checkMyIp?.browserScore)
        assertEquals("192.198.113.231", decoded.fastIp?.ip)

        val aligned = repository.updateTimezoneAndLocale(
            tabId = created.id,
            timezoneOverride = mismatchReport.recommendedTimezone,
            locale = mismatchReport.recommendedLocale
        )!!
        assertEquals("America/New_York", aligned.timezoneOverride)
        assertEquals("en-US", aligned.localeCode)

        val alignedReport = com.example.browser.SessionHealthEvaluator.buildReport(
            profile = aligned,
            fastIp = fastIp,
            fastError = null,
            isLoadingFast = false,
            checkMyIp = parsed,
            checkMyIpError = null,
            isLoadingCheckMyIp = false,
            checkMyIpStatusText = "",
            deviceTimezone = "America/Mexico_City"
        )
        assertFalse(alignedReport.canAlignWithIp)
        assertNull(alignedReport.tzMismatchLabel)
    }
}
