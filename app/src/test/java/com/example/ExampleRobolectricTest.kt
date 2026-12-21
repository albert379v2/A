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
    fun localProxyRelayFallsBackToIpv4OnSquid403AndInjectsAuth() {
        val receivedRequests = java.util.Collections.synchronizedList(mutableListOf<String>())
        val mockSquid = java.net.ServerSocket(0, 10, java.net.InetAddress.getByName("127.0.0.1"))
        val serverThread = Thread {
            repeat(2) {
                runCatching {
                    mockSquid.accept().use { sock ->
                        val reader = java.io.BufferedReader(
                            java.io.InputStreamReader(sock.getInputStream(), Charsets.ISO_8859_1)
                        )
                        val reqLines = mutableListOf<String>()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            reqLines.add(line)
                        }
                        val fullReq = reqLines.joinToString("\n")
                        receivedRequests.add(fullReq)
                        val out = sock.getOutputStream()
                        if (reqLines.firstOrNull()?.startsWith("CONNECT duckduckgo.com:443") == true) {
                            val resp = "HTTP/1.1 403 Forbidden\r\n" +
                                "Server: squid/5.5\r\n" +
                                "X-Squid-Error: ERR_ACCESS_DENIED 0\r\n" +
                                "Content-Length: 0\r\n\r\n"
                            out.write(resp.toByteArray(Charsets.ISO_8859_1))
                            out.flush()
                        } else if (reqLines.firstOrNull()?.startsWith("CONNECT 52.250.42.157:443") == true) {
                            out.write("HTTP/1.1 200 Connection established\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                            out.flush()
                            out.write("HELLO_TUNNEL".toByteArray(Charsets.ISO_8859_1))
                            out.flush()
                        }
                    }
                }
            }
        }
        serverThread.isDaemon = true
        serverThread.start()

        try {
            val relay = com.example.browser.LocalProxyRelay(
                ipv4ResolverOverride = { _, host ->
                    if (host == "duckduckgo.com") "52.250.42.157" else null
                }
            )
            val upstream = ProxyConfig(
                type = ProxyType.HTTP,
                host = "127.0.0.1",
                port = mockSquid.localPort,
                username = "u1",
                password = "p1"
            )
            val relayPort = relay.ensureRelayPort(upstream)!!

            java.net.Socket("127.0.0.1", relayPort).use { client ->
                client.soTimeout = 3000
                val out = client.getOutputStream()
                out.write("CONNECT duckduckgo.com:443 HTTP/1.1\r\nHost: duckduckgo.com:443\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                out.flush()

                val reader = java.io.BufferedReader(java.io.InputStreamReader(client.getInputStream(), Charsets.ISO_8859_1))
                val statusLine = reader.readLine()
                assertEquals("HTTP/1.1 200 Connection established", statusLine)
                // Consume blank line after header
                assertEquals("", reader.readLine())
                val buf = CharArray(12)
                var read = 0
                while (read < buf.size) {
                    val n = reader.read(buf, read, buf.size - read)
                    if (n <= 0) break
                    read += n
                }
                assertEquals("HELLO_TUNNEL", String(buf, 0, read))
            }

            serverThread.join(3000)
            assertEquals(2, receivedRequests.size)
            assertTrue(receivedRequests[0].contains("Proxy-Authorization: Basic dTE6cDE="))
            assertTrue(receivedRequests[1].contains("CONNECT 52.250.42.157:443"))
            assertTrue(receivedRequests[1].contains("Proxy-Authorization: Basic dTE6cDE="))
        } finally {
            mockSquid.close()
        }
    }
}
