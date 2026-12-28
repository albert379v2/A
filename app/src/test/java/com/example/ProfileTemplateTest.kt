package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.BatchAutodetectOutcome
import com.example.data.BatchProxyPlan
import com.example.data.BrowserDatabase
import com.example.data.NewTabProfileConfig
import com.example.data.ProfileLocale
import com.example.data.ProfileStorageManager
import com.example.data.ProfileTemplateEntity
import com.example.data.ProfileTemplateRules
import com.example.data.ProxyAssignmentMode
import com.example.data.ProxyConfig
import com.example.data.ProxyType
import com.example.data.SavedProxyEntity
import com.example.data.SearchEngine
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
 * Plantillas de perfil y creación en lote: CRUD, numeración con {n},
 * identidad propia por perfil (contextId/semilla/directorio), reparto
 * de proxies del banco sin repetir, banco insuficiente sin crear nada,
 * mismo proxy, sin proxy y autodetect que falla sin bloquear el lote.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProfileTemplateTest {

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
            db.profileSessionDao(),
            db.profileTemplateDao()
        )
    }

    @After
    fun tearDown() {
        db.close()
        storageManager.profilesRootDir.deleteRecursively()
    }

    private fun bankProxy(host: String, port: Int = 1080) = SavedProxyEntity(
        label = host,
        proxyType = ProxyType.SOCKS5.name,
        host = host,
        port = port,
        username = "user-$host",
        password = "secret"
    )

    @Test
    fun templateCrudAndSaveFromProfile() = runTest {
        val source = repository.createNewTabWithConfig(
            NewTabProfileConfig(
                label = "Base US",
                proxyConfig = ProxyConfig(
                    type = ProxyType.SOCKS5,
                    host = "10.0.0.9",
                    port = 1080,
                    username = "userA",
                    password = "secret"
                ),
                locale = ProfileLocale.EN_US,
                timezoneOverride = "America/New_York",
                folderName = "Trabajo",
                tagsInput = "us, ventas",
                statusLabel = "Listo",
                searchEngine = SearchEngine.GOOGLE,
                startUrl = "https://example.com/inicio",
                saveHistory = false
            )
        )!!

        val saved = repository.saveTemplateFromProfile(source, "Base US")!!
        assertEquals("Base US", saved.name)
        assertEquals("en-US", saved.localeCode)
        assertEquals("America/New_York", saved.timezoneOverride)
        assertEquals("Trabajo", saved.folderName)
        assertEquals("us, ventas", saved.tagsCsv)
        assertEquals("Listo", saved.statusLabel)
        assertEquals("GOOGLE", saved.searchEngine)
        assertEquals(false, saved.saveHistory)
        // La plantilla no guarda proxy ni credenciales del origen.
        assertEquals(ProxyAssignmentMode.NONE.name, saved.proxyAssignmentMode)
        assertEquals(0L, saved.sameProxyId)

        assertEquals(1, repository.profileTemplates.first().size)

        // Guardar con el mismo nombre actualiza, no duplica.
        val updated = repository.saveTemplate(
            saved.copy(folderName = "Otra carpeta")
        )!!
        assertEquals(saved.id, updated.id)
        assertEquals("Otra carpeta", updated.folderName)
        assertEquals(1, repository.profileTemplates.first().size)

        repository.deleteTemplate(saved.id)
        assertTrue(repository.profileTemplates.first().isEmpty())
        // Borrar la plantilla no toca el perfil de origen.
        assertTrue(repository.getProfileById(source.id) != null)
    }

    @Test
    fun batchNamingWithAndWithoutPlaceholder() {
        assertEquals("Perfil 1", ProfileTemplateRules.labelFor("Perfil {n}", 1))
        assertEquals("Perfil 12", ProfileTemplateRules.labelFor("Perfil {n}", 12))
        assertEquals("Ventas 3", ProfileTemplateRules.labelFor("Ventas", 3))
        assertEquals("Perfil 2", ProfileTemplateRules.labelFor("", 2))
        assertEquals(
            "US-7 listo",
            ProfileTemplateRules.labelFor("US-{n} listo", 7)
        )
    }

    @Test
    fun proxyAssignmentPlans() {
        val bank = listOf(bankProxy("a.example"), bankProxy("b.example"))

        // Sin proxy: todos directos.
        val none = ProfileTemplateRules.planProxies(
            3, ProxyAssignmentMode.NONE, bank, null
        ) as BatchProxyPlan.Ready
        assertEquals(listOf(null, null, null), none.assignments)

        // Uno por perfil: en orden y sin repetir.
        val each = ProfileTemplateRules.planProxies(
            2, ProxyAssignmentMode.ONE_EACH, bank, null
        ) as BatchProxyPlan.Ready
        assertEquals(
            listOf("a.example", "b.example"),
            each.assignments.map { it?.host }
        )

        // Banco insuficiente: error claro, sin plan a medias.
        val insufficient = ProfileTemplateRules.planProxies(
            3, ProxyAssignmentMode.ONE_EACH, bank, null
        )
        assertTrue(insufficient is BatchProxyPlan.Error)
        assertTrue(
            (insufficient as BatchProxyPlan.Error).message.contains("faltan 1")
        )

        // Mismo proxy para todos.
        val same = ProfileTemplateRules.planProxies(
            3, ProxyAssignmentMode.SAME, bank, bank[1]
        ) as BatchProxyPlan.Ready
        assertEquals(
            listOf("b.example", "b.example", "b.example"),
            same.assignments.map { it?.host }
        )
        assertTrue(
            ProfileTemplateRules.planProxies(
                3, ProxyAssignmentMode.SAME, bank, null
            ) is BatchProxyPlan.Error
        )

        // Límites de cantidad.
        assertTrue(
            ProfileTemplateRules.planProxies(
                0, ProxyAssignmentMode.NONE, bank, null
            ) is BatchProxyPlan.Error
        )
        assertTrue(
            ProfileTemplateRules.planProxies(
                ProfileTemplateRules.MAX_BATCH_SIZE + 1,
                ProxyAssignmentMode.NONE, bank, null
            ) is BatchProxyPlan.Error
        )
    }

    @Test
    fun batchCreatesArchivedProfilesWithUniqueIdentity() = runTest {
        val template = repository.saveTemplate(
            ProfileTemplateEntity(
                name = "Ventas US",
                folderName = "Ventas",
                tagsCsv = "us",
                statusLabel = "Nuevo",
                searchEngine = SearchEngine.GOOGLE.name,
                startUrl = "https://example.com/inicio"
            )
        )!!
        val bank = listOf(bankProxy("a.example"), bankProxy("b.example"))
        bank.forEach { repository.addSavedProxy(it) }
        val savedBank = repository.savedProxies.first()
        val plan = ProfileTemplateRules.planProxies(
            2, ProxyAssignmentMode.ONE_EACH, savedBank, null
        ) as BatchProxyPlan.Ready

        val progress = mutableListOf<Int>()
        val result = repository.createProfilesFromTemplate(
            template = template,
            namePattern = "Ventas {n}",
            assignments = plan.assignments,
            onProgress = { done, _, _ -> progress += done }
        )

        assertEquals(listOf("Ventas 1", "Ventas 2"), result.createdLabels)
        assertEquals(listOf(1, 2), progress)
        assertTrue(result.autodetectFailedLabels.isEmpty())

        val archived = repository.archivedProfiles.first()
        assertEquals(2, archived.size)
        // En disco: no consumen límite de pestañas abiertas.
        assertTrue(archived.none { it.isOpen })
        assertTrue(repository.openTabs.first().isEmpty())
        // Identidad propia por perfil.
        assertEquals(2, archived.map { it.contextId }.toSet().size)
        assertEquals(2, archived.map { it.fingerprintSeed }.toSet().size)
        assertEquals(2, archived.map { it.profileDirName }.toSet().size)
        assertEquals(2, archived.map { it.id }.toSet().size)
        // Configuración de la plantilla y proxy asignado sin repetir.
        assertTrue(archived.all { it.folderName == "Ventas" })
        assertTrue(archived.all { it.searchEngine == "GOOGLE" })
        assertTrue(
            archived.all { it.currentUrl == "https://example.com/inicio" }
        )
        assertEquals(
            setOf("a.example", "b.example"),
            archived.map { it.proxyHost }.toSet()
        )
        assertFalse(archived.any { it.isPinned })
    }

    @Test
    fun batchWithoutProxyAndWithSameProxy() = runTest {
        val template = repository.saveTemplate(
            ProfileTemplateEntity(name = "Directos")
        )!!

        val direct = repository.createProfilesFromTemplate(
            template = template,
            namePattern = "Directo",
            assignments = listOf(null, null)
        )
        assertEquals(listOf("Directo 1", "Directo 2"), direct.createdLabels)
        assertTrue(
            repository.archivedProfiles.first()
                .all { it.proxyType == ProxyType.DIRECT.name }
        )

        val shared = bankProxy("shared.example").toProxyConfig()
        repository.createProfilesFromTemplate(
            template = template,
            namePattern = "Compartido {n}",
            assignments = listOf(shared, shared, shared)
        )
        val archived = repository.archivedProfiles.first()
        assertEquals(5, archived.size)
        assertEquals(
            3,
            archived.count { it.proxyHost == "shared.example" }
        )
        assertEquals(5, archived.map { it.contextId }.toSet().size)
        assertEquals(5, archived.map { it.fingerprintSeed }.toSet().size)
    }

    @Test
    fun autodetectFailureCreatesWithTemplateValues() = runTest {
        val template = repository.saveTemplate(
            ProfileTemplateEntity(
                name = "Con autodetect",
                localeCode = ProfileLocale.ES_MX.code,
                timezoneOverride = "America/Monterrey"
            )
        )!!
        val okProxy = bankProxy("ok.example").toProxyConfig()
        val deadProxy = bankProxy("dead.example").toProxyConfig()

        val result = repository.createProfilesFromTemplate(
            template = template,
            namePattern = "Auto {n}",
            assignments = listOf(okProxy, deadProxy),
            autodetect = { proxy ->
                if (proxy.host == "ok.example") {
                    Result.success(
                        BatchAutodetectOutcome(
                            timezoneOverride = "America/New_York",
                            locale = ProfileLocale.EN_US
                        )
                    )
                } else {
                    Result.failure(IllegalStateException("proxy caído"))
                }
            }
        )

        // El fallo no bloquea el lote: se crean los dos y se reporta cuál.
        assertEquals(listOf("Auto 1", "Auto 2"), result.createdLabels)
        assertEquals(listOf("Auto 2"), result.autodetectFailedLabels)

        val archived = repository.archivedProfiles.first()
            .associateBy { it.label }
        assertEquals("America/New_York", archived["Auto 1"]!!.timezoneOverride)
        assertEquals("en-US", archived["Auto 1"]!!.localeCode)
        // El que falló nace con zona/idioma de la plantilla.
        assertEquals("America/Monterrey", archived["Auto 2"]!!.timezoneOverride)
        assertEquals("es-MX", archived["Auto 2"]!!.localeCode)
    }
}
