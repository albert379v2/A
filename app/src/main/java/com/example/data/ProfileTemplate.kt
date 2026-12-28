package com.example.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Cómo se reparten los proxies del banco al crear perfiles en lote.
 *
 * La plantilla guarda el modo como regla por defecto y el diálogo de
 * lote puede cambiarlo para esa creación concreta.
 */
enum class ProxyAssignmentMode(val displayName: String) {
    NONE("Sin proxy"),
    ONE_EACH("Uno por perfil"),
    SAME("El mismo para todos");

    companion object {
        fun fromString(value: String): ProxyAssignmentMode =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: NONE
    }
}

/**
 * Plantilla de perfil: configuración base con nombre para crear perfiles
 * nuevos (uno a uno en el futuro o en lote ahora) sin repetir el editor.
 *
 * No guarda proxy fijo ni credenciales: solo la regla de asignación
 * ([proxyAssignmentMode]) y, si es SAME, qué proxy del banco usar por
 * defecto ([sameProxyId], 0 = ninguno elegido). Tampoco guarda semilla,
 * contenedor ni sesión: cada perfil creado nace con los suyos.
 */
@Entity(
    tableName = "profile_templates",
    indices = [Index(value = ["name"], unique = true)]
)
data class ProfileTemplateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val namePattern: String = ProfileTemplateRules.DEFAULT_NAME_PATTERN,
    val devicePreset: String = DevicePreset.POCO_F3.name,
    val customUserAgent: String = "",
    val localeCode: String = ProfileLocale.ES_ES.code,
    val timezoneOverride: String = "",
    val isIncognito: Boolean = false,
    val antiFingerprint: Boolean = true,
    val blockWebRtc: Boolean = true,
    val note: String = "",
    val folderName: String = "",
    val tagsCsv: String = "",
    val statusLabel: String = "",
    val startUrl: String = "",
    val searchEngine: String = SearchEngine.DUCKDUCKGO.name,
    val saveHistory: Boolean = true,
    val proxyAssignmentMode: String = ProxyAssignmentMode.NONE.name,
    val sameProxyId: Long = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun toDevicePreset(): DevicePreset = DevicePreset.fromString(devicePreset)

    fun toProfileLocale(): ProfileLocale = ProfileLocale.fromCode(localeCode)

    fun toSearchEngine(): SearchEngine = SearchEngine.fromString(searchEngine)

    fun assignmentMode(): ProxyAssignmentMode =
        ProxyAssignmentMode.fromString(proxyAssignmentMode)

    /** Resumen corto para la lista de plantillas, sin credenciales. */
    fun summaryLabel(): String = listOf(
        toDevicePreset().shortBadge,
        toProfileLocale().code,
        toSearchEngine().displayName,
        assignmentMode().displayName
    ).joinToString(" · ")
}

@Dao
interface ProfileTemplateDao {
    @Query("SELECT * FROM profile_templates ORDER BY name ASC")
    fun observeAll(): Flow<List<ProfileTemplateEntity>>

    @Query("SELECT * FROM profile_templates ORDER BY name ASC")
    suspend fun getAllSync(): List<ProfileTemplateEntity>

    @Query("SELECT * FROM profile_templates WHERE name = :name LIMIT 1")
    suspend fun getByName(name: String): ProfileTemplateEntity?

    /** Devuelve -1 si ya existe una plantilla con ese nombre. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(template: ProfileTemplateEntity): Long

    @Query(
        "UPDATE profile_templates SET namePattern = :namePattern, " +
            "devicePreset = :devicePreset, customUserAgent = :customUserAgent, " +
            "localeCode = :localeCode, timezoneOverride = :timezoneOverride, " +
            "isIncognito = :isIncognito, antiFingerprint = :antiFingerprint, " +
            "blockWebRtc = :blockWebRtc, note = :note, folderName = :folderName, " +
            "tagsCsv = :tagsCsv, statusLabel = :statusLabel, startUrl = :startUrl, " +
            "searchEngine = :searchEngine, saveHistory = :saveHistory, " +
            "proxyAssignmentMode = :proxyAssignmentMode, sameProxyId = :sameProxyId, " +
            "updatedAt = :updatedAt WHERE id = :id"
    )
    suspend fun update(
        id: Long,
        namePattern: String,
        devicePreset: String,
        customUserAgent: String,
        localeCode: String,
        timezoneOverride: String,
        isIncognito: Boolean,
        antiFingerprint: Boolean,
        blockWebRtc: Boolean,
        note: String,
        folderName: String,
        tagsCsv: String,
        statusLabel: String,
        startUrl: String,
        searchEngine: String,
        saveHistory: Boolean,
        proxyAssignmentMode: String,
        sameProxyId: Long,
        updatedAt: Long
    ): Int

    @Query("DELETE FROM profile_templates WHERE id = :id")
    suspend fun deleteById(id: Long): Int
}

/**
 * Resultado del autodetect aplicado a un perfil del lote, ya traducido a
 * campos de perfil. Vive en data para que el repositorio no dependa de
 * la capa de red: quien llama (ViewModel) consulta la salida SOLO a
 * través del proxy asignado y entrega aquí zona/idioma detectados.
 */
data class BatchAutodetectOutcome(
    val timezoneOverride: String,
    val locale: ProfileLocale?
)

/** Resultado de una creación en lote ya terminada (o cancelada a medias). */
data class BatchCreateResult(
    val createdLabels: List<String> = emptyList(),
    val autodetectFailedLabels: List<String> = emptyList()
)

/**
 * Plan de asignación de proxies para un lote: o la lista exacta de proxy
 * por perfil (null = directo) o el error que impide crear. Nunca se
 * crea un lote a medias por banco insuficiente: se avisa antes.
 */
sealed interface BatchProxyPlan {
    data class Ready(val assignments: List<ProxyConfig?>) : BatchProxyPlan
    data class Error(val message: String) : BatchProxyPlan
}

/**
 * Reglas puras de plantillas y lote: nombres numerados, límites y
 * reparto de proxies. Sin Android ni red, probadas en
 * ProfileTemplateTest.
 */
object ProfileTemplateRules {

    const val MAX_BATCH_SIZE = 50
    const val MAX_TEMPLATE_NAME_LENGTH = 60
    const val DEFAULT_NAME_PATTERN = "Perfil {n}"

    fun normalizeTemplateName(raw: String): String =
        raw.trim().replace(Regex("\\s+"), " ").take(MAX_TEMPLATE_NAME_LENGTH)

    /**
     * Nombre del perfil [index] (1-based) según el patrón: "{n}" se
     * sustituye por el número; si el patrón no trae "{n}" se agrega el
     * número al final. Patrón vacío = patrón por defecto.
     */
    fun labelFor(pattern: String, index: Int): String {
        val base = pattern.trim().ifEmpty { DEFAULT_NAME_PATTERN }
        return if (base.contains("{n}")) {
            base.replace("{n}", index.toString())
        } else {
            "$base $index"
        }
    }

    /** Null si la cantidad es válida; si no, el motivo para la UI. */
    fun batchSizeError(count: Int): String? = when {
        count < 1 -> "La cantidad debe ser al menos 1."
        count > MAX_BATCH_SIZE ->
            "Máximo $MAX_BATCH_SIZE perfiles por lote."
        else -> null
    }

    /**
     * Reparte los proxies del banco según el modo:
     * - NONE: todos directos.
     * - ONE_EACH: uno por perfil en el orden del banco, sin repetir;
     *   si el banco no alcanza es error y no se crea nada.
     * - SAME: el proxy elegido para todos; sin elegir es error.
     */
    fun planProxies(
        count: Int,
        mode: ProxyAssignmentMode,
        bank: List<SavedProxyEntity>,
        sameProxy: SavedProxyEntity?
    ): BatchProxyPlan {
        batchSizeError(count)?.let { return BatchProxyPlan.Error(it) }
        return when (mode) {
            ProxyAssignmentMode.NONE ->
                BatchProxyPlan.Ready(List(count) { null })
            ProxyAssignmentMode.ONE_EACH -> {
                if (bank.size < count) {
                    BatchProxyPlan.Error(
                        "El banco tiene ${bank.size} proxy(s) y el lote pide " +
                            "$count: faltan ${count - bank.size}. " +
                            "Importa más o baja la cantidad; no se creó nada."
                    )
                } else {
                    BatchProxyPlan.Ready(
                        bank.take(count).map { it.toProxyConfig() }
                    )
                }
            }
            ProxyAssignmentMode.SAME -> {
                if (sameProxy == null) {
                    BatchProxyPlan.Error(
                        "Elige qué proxy del banco usar para todos."
                    )
                } else {
                    BatchProxyPlan.Ready(
                        List(count) { sameProxy.toProxyConfig() }
                    )
                }
            }
        }
    }

    /**
     * Plantilla desde un perfil existente: copia su configuración, no su
     * proxy, semilla, contenedor, sesión ni fijado. La regla de proxy
     * arranca en NONE; el lote elige el reparto al crear.
     */
    fun templateFromProfile(
        profile: TabProfileEntity,
        templateName: String,
        now: Long = System.currentTimeMillis()
    ): ProfileTemplateEntity = ProfileTemplateEntity(
        name = normalizeTemplateName(templateName)
            .ifEmpty { "Plantilla de ${profile.label}" },
        namePattern = DEFAULT_NAME_PATTERN,
        devicePreset = profile.devicePreset,
        customUserAgent = profile.customUserAgent,
        localeCode = profile.localeCode,
        timezoneOverride = profile.timezoneOverride,
        isIncognito = profile.isIncognito,
        antiFingerprint = profile.antiFingerprint,
        blockWebRtc = profile.blockWebRtc,
        note = profile.note,
        folderName = profile.folderName,
        tagsCsv = profile.tagsCsv,
        statusLabel = profile.statusLabel,
        startUrl = profile.startUrl,
        searchEngine = profile.searchEngine,
        saveHistory = profile.saveHistory,
        proxyAssignmentMode = ProxyAssignmentMode.NONE.name,
        sameProxyId = 0,
        createdAt = now,
        updatedAt = now
    )

    /**
     * Configuración de un perfil nuevo desde la plantilla. La semilla la
     * pone quien crea (única por perfil); el proxy es el asignado al
     * lote o directo si [proxy] es null.
     */
    fun configFor(
        template: ProfileTemplateEntity,
        label: String,
        proxy: ProxyConfig?,
        fingerprintSeed: Int,
        timezoneOverride: String = template.timezoneOverride,
        locale: ProfileLocale = template.toProfileLocale()
    ): NewTabProfileConfig = NewTabProfileConfig(
        label = label,
        // Sin URL inicial heredada: abre en su URL de inicio o en la
        // página de su buscador, como un clon.
        initialUrl = "",
        isIncognito = template.isIncognito,
        devicePreset = template.toDevicePreset(),
        customUserAgent = template.customUserAgent,
        locale = locale,
        timezoneOverride = timezoneOverride,
        antiFingerprint = template.antiFingerprint,
        blockWebRtc = template.blockWebRtc,
        proxyConfig = proxy ?: ProxyConfig(),
        fingerprintSeed = fingerprintSeed,
        note = template.note,
        folderName = template.folderName,
        tagsInput = template.tagsCsv,
        statusLabel = template.statusLabel,
        isPinned = false,
        startUrl = template.startUrl,
        searchEngine = template.toSearchEngine(),
        saveHistory = template.saveHistory
    )
}
