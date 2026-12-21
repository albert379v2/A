package com.example.browser

import com.example.data.DevicePreset
import com.example.data.ProfileLocale
import com.example.data.TabProfileEntity
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

enum class CheckStatus {
    GOOD,
    WARNING,
    BAD,
    UNKNOWN
}

data class SessionCheckItem(
    val id: String,
    val title: String,
    val statusLabel: String,
    val detail: String,
    val status: CheckStatus
)

data class FastIpSnapshot(
    val ip: String,
    val country: String = "",
    val countryCode: String = "",
    val city: String = "",
    val isp: String = "",
    val asn: String = "",
    val timezone: String = "",
    val offsetSeconds: Int? = null,
    val isHosting: Boolean? = null,
    val isProxy: Boolean? = null,
    val isMobile: Boolean? = null,
    val latencyMs: Long = 0L,
    val source: String = ""
) {
    val locationLabel: String
        get() = listOf(city, country).filter { it.isNotBlank() }.joinToString(", ")

    val connectionTypeLabel: String
        get() = when {
            isProxy == true -> "Proxy / VPN"
            isHosting == true -> "Centro de datos"
            isMobile == true -> "Móvil"
            isHosting == false && isProxy == false -> "Residencial / ISP"
            else -> "Sin clasificar"
        }
}

data class CheckMyIpSnapshot(
    val overallScore: Int? = null,
    val overallLabel: String? = null,
    val ipScore: Int? = null,
    val ipLabel: String? = null,
    val browserScore: Int? = null,
    val browserLabel: String? = null,
    val issuesSummary: String? = null,
    val ip: String? = null,
    val ipv6: String? = null,
    val location: String? = null,
    val isp: String? = null,
    val connectionType: String? = null,
    val deviceClock: String? = null,
    val deviceTimezone: String? = null,
    val ipClock: String? = null,
    val ipTimezone: String? = null,
    val tzDifferenceLabel: String? = null,
    val vpnProxyStatus: String? = null,
    val dnsLeakStatus: String? = null,
    val webrtcStatus: String? = null,
    val blacklistStatus: String? = null,
    val tzMatchStatus: String? = null,
    val fingerprintBits: String? = null,
    val fingerprintSummary: String? = null,
    val rawUrl: String? = null
) {
    val hasUsefulData: Boolean
        get() = overallScore != null ||
            ipScore != null ||
            !ip.isNullOrBlank() ||
            !blacklistStatus.isNullOrBlank() ||
            !dnsLeakStatus.isNullOrBlank()
}

data class SessionHealthReport(
    val profileId: String,
    val profileLabel: String,
    val proxySummary: String,
    val isUsingProxy: Boolean,
    val isLoadingFast: Boolean = false,
    val fastError: String? = null,
    val fastIp: FastIpSnapshot? = null,
    val isLoadingCheckMyIp: Boolean = false,
    val checkMyIpStatusText: String = "",
    val checkMyIpError: String? = null,
    val checkMyIp: CheckMyIpSnapshot? = null,
    val effectiveTimezone: String,
    val effectiveLocale: String,
    val overallScore: Int = 0,
    val overallLabel: String = "Analizando…",
    val ipScore: Int = 0,
    val ipLabel: String = "Pendiente",
    val browserScore: Int = 0,
    val browserLabel: String = "Pendiente",
    val checks: List<SessionCheckItem> = emptyList(),
    val recommendedTimezone: String? = null,
    val recommendedLocale: ProfileLocale? = null,
    val tzMismatchLabel: String? = null,
    val canAlignWithIp: Boolean = false,
    val checkedAtMillis: Long = System.currentTimeMillis(),
    val isFromCache: Boolean = false
)

data class CachedHealthBundle(
    val fastIp: FastIpSnapshot? = null,
    val fastError: String? = null,
    val checkMyIp: CheckMyIpSnapshot? = null,
    val checkMyIpError: String? = null,
    val checkedAtMillis: Long = System.currentTimeMillis()
) {
    fun toJsonString(): String = JSONObject().apply {
        put("checkedAtMillis", checkedAtMillis)
        fastError?.let { put("fastError", it) }
        checkMyIpError?.let { put("checkMyIpError", it) }
        fastIp?.let { f ->
            put("fastIp", JSONObject().apply {
                put("ip", f.ip)
                put("country", f.country)
                put("countryCode", f.countryCode)
                put("city", f.city)
                put("isp", f.isp)
                put("asn", f.asn)
                put("timezone", f.timezone)
                f.offsetSeconds?.let { put("offsetSeconds", it) }
                f.isHosting?.let { put("isHosting", it) }
                f.isProxy?.let { put("isProxy", it) }
                f.isMobile?.let { put("isMobile", it) }
                put("latencyMs", f.latencyMs)
                put("source", f.source)
            })
        }
        checkMyIp?.let { c ->
            put("checkMyIp", JSONObject().apply {
                c.overallScore?.let { put("overallScore", it) }
                c.overallLabel?.let { put("overallLabel", it) }
                c.ipScore?.let { put("ipScore", it) }
                c.ipLabel?.let { put("ipLabel", it) }
                c.browserScore?.let { put("browserScore", it) }
                c.browserLabel?.let { put("browserLabel", it) }
                c.issuesSummary?.let { put("issuesSummary", it) }
                c.ip?.let { put("ip", it) }
                c.ipv6?.let { put("ipv6", it) }
                c.location?.let { put("location", it) }
                c.isp?.let { put("isp", it) }
                c.connectionType?.let { put("connectionType", it) }
                c.deviceClock?.let { put("deviceClock", it) }
                c.deviceTimezone?.let { put("deviceTimezone", it) }
                c.ipClock?.let { put("ipClock", it) }
                c.ipTimezone?.let { put("ipTimezone", it) }
                c.tzDifferenceLabel?.let { put("tzDifferenceLabel", it) }
                c.vpnProxyStatus?.let { put("vpnProxyStatus", it) }
                c.dnsLeakStatus?.let { put("dnsLeakStatus", it) }
                c.webrtcStatus?.let { put("webrtcStatus", it) }
                c.blacklistStatus?.let { put("blacklistStatus", it) }
                c.tzMatchStatus?.let { put("tzMatchStatus", it) }
                c.fingerprintBits?.let { put("fingerprintBits", it) }
                c.fingerprintSummary?.let { put("fingerprintSummary", it) }
                c.rawUrl?.let { put("rawUrl", it) }
            })
        }
    }.toString()

    companion object {
        fun fromJsonString(raw: String): CachedHealthBundle? {
            if (raw.isBlank()) return null
            return runCatching {
                val root = JSONObject(raw)
                val fastObj = root.optJSONObject("fastIp")
                val fast = fastObj?.let { f ->
                    val ip = f.optString("ip").trim()
                    if (ip.isEmpty()) null else FastIpSnapshot(
                        ip = ip,
                        country = f.optString("country"),
                        countryCode = f.optString("countryCode"),
                        city = f.optString("city"),
                        isp = f.optString("isp"),
                        asn = f.optString("asn"),
                        timezone = f.optString("timezone"),
                        offsetSeconds = if (f.has("offsetSeconds")) f.optInt("offsetSeconds") else null,
                        isHosting = if (f.has("isHosting")) f.optBoolean("isHosting") else null,
                        isProxy = if (f.has("isProxy")) f.optBoolean("isProxy") else null,
                        isMobile = if (f.has("isMobile")) f.optBoolean("isMobile") else null,
                        latencyMs = f.optLong("latencyMs", 0L),
                        source = f.optString("source")
                    )
                }
                val chkObj = root.optJSONObject("checkMyIp")
                val chk = chkObj?.let { SessionHealthEvaluator.parseCheckMyIpPayload(it) }
                if (fast == null && chk == null) return null
                CachedHealthBundle(
                    fastIp = fast,
                    fastError = root.optString("fastError").takeIf { it.isNotBlank() },
                    checkMyIp = chk,
                    checkMyIpError = root.optString("checkMyIpError").takeIf { it.isNotBlank() },
                    checkedAtMillis = root.optLong("checkedAtMillis", System.currentTimeMillis())
                )
            }.getOrNull()
        }
    }
}

object SessionHealthEvaluator {

    fun scoreLabel(score: Int): String = when {
        score >= 85 -> "Excelente"
        score >= 75 -> "Buena"
        score >= 55 -> "Regular"
        else -> "Riesgosa"
    }

    fun formatUtcOffsetLabel(tzId: String, nowMillis: Long = System.currentTimeMillis()): String {
        val tz = TimeZone.getTimeZone(tzId)
        val offsetMillis = tz.getOffset(nowMillis)
        val totalMinutes = offsetMillis / 60_000
        val sign = if (totalMinutes >= 0) "+" else "-"
        val absMinutes = abs(totalMinutes)
        val hours = absMinutes / 60
        val minutes = absMinutes % 60
        return if (minutes == 0) "UTC$sign$hours" else String.format(Locale.US, "UTC%s%d:%02d", sign, hours, minutes)
    }

    fun formatClockInZone(tzId: String, nowMillis: Long = System.currentTimeMillis()): String {
        val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone(tzId)
        return fmt.format(Date(nowMillis))
    }

    fun timezoneOffsetDiffHours(tzA: String, tzB: String, nowMillis: Long = System.currentTimeMillis()): Double {
        val offsetA = TimeZone.getTimeZone(tzA).getOffset(nowMillis)
        val offsetB = TimeZone.getTimeZone(tzB).getOffset(nowMillis)
        return abs(offsetA - offsetB) / 3_600_000.0
    }

    fun formatHourDiffLabel(diffHours: Double): String {
        if (diffHours < 0.05) return "Sin diferencia"
        val rounded = diffHours.toInt()
        return if (abs(diffHours - rounded) < 0.05) {
            if (rounded == 1) "1 hora de diferencia" else "$rounded horas de diferencia"
        } else {
            String.format(Locale.US, "%.1f horas de diferencia", diffHours)
        }
    }

    fun recommendedLocaleForCountry(countryCode: String?): ProfileLocale? {
        return when (countryCode?.trim()?.uppercase(Locale.US)) {
            "US", "CA", "GB", "AU", "NZ", "IE" -> ProfileLocale.EN_US
            "ES" -> ProfileLocale.ES_ES
            "MX", "CO", "AR", "CL", "PE", "EC", "VE", "GT", "CR", "PA", "DO", "UY", "BO", "PY", "HN", "SV", "NI" ->
                ProfileLocale.ES_MX
            "BR", "PT" -> ProfileLocale.PT_BR
            "FR", "BE", "LU", "MC" -> ProfileLocale.FR_FR
            else -> null
        }
    }

    fun isLocaleCompatibleWithCountry(localeCode: String, countryCode: String?): Boolean {
        val cc = countryCode?.trim()?.uppercase(Locale.US).orEmpty()
        if (cc.isEmpty()) return true
        val lang = localeCode.substringBefore('-').lowercase(Locale.US)
        return when (cc) {
            "US", "CA", "GB", "AU", "NZ", "IE" -> lang == "en"
            "ES", "MX", "CO", "AR", "CL", "PE", "EC", "VE", "GT", "CR", "PA", "DO", "UY", "BO", "PY", "HN", "SV", "NI" ->
                lang == "es"
            "BR", "PT" -> lang == "pt"
            "FR", "BE", "LU", "MC" -> lang == "fr"
            else -> true
        }
    }

    fun buildReport(
        profile: TabProfileEntity,
        fastIp: FastIpSnapshot?,
        fastError: String?,
        isLoadingFast: Boolean,
        checkMyIp: CheckMyIpSnapshot?,
        checkMyIpError: String?,
        isLoadingCheckMyIp: Boolean,
        checkMyIpStatusText: String,
        deviceTimezone: String = TimeZone.getDefault().id,
        checkedAtMillis: Long = System.currentTimeMillis(),
        isFromCache: Boolean = false
    ): SessionHealthReport {
        val proxyConfig = profile.toProxyConfig()
        val effectiveTz = profile.timezoneOverride.ifBlank {
            checkMyIp?.deviceTimezone?.takeIf { isValidTimezoneId(it) } ?: deviceTimezone
        }
        val ipTz = checkMyIp?.ipTimezone?.takeIf { isValidTimezoneId(it) }
            ?: fastIp?.timezone?.takeIf { isValidTimezoneId(it) }
        val diffHours = if (ipTz != null) timezoneOffsetDiffHours(effectiveTz, ipTz) else null
        val tzMatches = diffHours == null || diffHours < 0.05
        val tzMismatchLabel = when {
            !checkMyIp?.tzDifferenceLabel.isNullOrBlank() && !tzMatches -> checkMyIp?.tzDifferenceLabel
            diffHours != null && diffHours >= 0.05 -> formatHourDiffLabel(diffHours)
            else -> null
        }

        val recLocale = recommendedLocaleForCountry(fastIp?.countryCode)
        val localeMatches = isLocaleCompatibleWithCountry(profile.localeCode, fastIp?.countryCode)
        val needsTzAlign = ipTz != null && !tzMatches
        val needsLocaleAlign = recLocale != null && !localeMatches

        // Local IP score
        var localIpScore = when {
            fastIp == null -> 50
            fastIp.isProxy == true -> 60
            fastIp.isHosting == true -> 78
            fastIp.isMobile == true -> 95
            fastIp.isHosting == false -> 92
            else -> 82
        }
        if (proxyConfig.isConfigured && fastIp != null && fastIp.isProxy == false && fastIp.isHosting == false) {
            localIpScore = localIpScore.coerceAtLeast(90)
        }

        // Local browser score
        var localBrowserScore = 100
        if (!tzMatches) localBrowserScore -= 16
        if (!localeMatches && fastIp != null) localBrowserScore -= 10
        if (!profile.blockWebRtc) localBrowserScore -= 12
        if (!profile.antiFingerprint && profile.toDevicePreset() != DevicePreset.NATIVE) {
            localBrowserScore -= 8
        }
        localBrowserScore = localBrowserScore.coerceIn(15, 100)

        // Blend with checkmyip real scores when available: prefer exact checkmyip values
        val resolvedIpScore = checkMyIp?.ipScore ?: localIpScore
        val resolvedBrowserScore = if (checkMyIp?.browserScore != null) {
            checkMyIp.browserScore
        } else {
            localBrowserScore
        }
        val resolvedOverall = if (checkMyIp?.overallScore != null) {
            checkMyIp.overallScore
        } else {
            ((resolvedIpScore * 0.55) + (resolvedBrowserScore * 0.45)).toInt().coerceIn(0, 100)
        }

        val checks = buildList {
            // 1. VPN / Proxy
            val vpnRaw = checkMyIp?.vpnProxyStatus
            when {
                !vpnRaw.isNullOrBlank() -> {
                    val clean = vpnRaw.contains("no detect", ignoreCase = true) ||
                        vpnRaw.contains("clean", ignoreCase = true) ||
                        vpnRaw.contains("limpia", ignoreCase = true)
                    add(
                        SessionCheckItem(
                            id = "vpn_proxy",
                            title = "VPN o proxy",
                            statusLabel = if (clean) "No detectado" else vpnRaw.take(32),
                            detail = if (clean) "Sin señales públicas de VPN, proxy ni Tor" else "Detectado por checkmyip.com",
                            status = if (clean) CheckStatus.GOOD else CheckStatus.WARNING
                        )
                    )
                }
                fastIp != null -> {
                    val flagged = fastIp.isProxy == true
                    add(
                        SessionCheckItem(
                            id = "vpn_proxy",
                            title = "Tipo de IP / Proxy",
                            statusLabel = fastIp.connectionTypeLabel,
                            detail = fastIp.isp.ifBlank { "Proveedor consultado vía ${fastIp.source}" },
                            status = when {
                                flagged -> CheckStatus.WARNING
                                fastIp.isHosting == true -> CheckStatus.WARNING
                                else -> CheckStatus.GOOD
                            }
                        )
                    )
                }
                else -> add(
                    SessionCheckItem(
                        id = "vpn_proxy",
                        title = "VPN o proxy",
                        statusLabel = if (isLoadingFast) "Consultando…" else "Sin datos",
                        detail = fastError ?: "Esperando respuesta de red del perfil",
                        status = CheckStatus.UNKNOWN
                    )
                )
            }

            // 2. DNS leak (from checkmyip)
            val dnsRaw = checkMyIp?.dnsLeakStatus
            add(
                when {
                    !dnsRaw.isNullOrBlank() -> {
                        val ok = dnsRaw.contains("sin fuga", ignoreCase = true) ||
                            dnsRaw.contains("no leak", ignoreCase = true)
                        SessionCheckItem(
                            id = "dns_leak",
                            title = "Fuga de DNS",
                            statusLabel = if (ok) "Sin fuga" else dnsRaw.take(32),
                            detail = if (ok) "Solo respondieron resolutores de la red esperada" else "Revisa DNS remoto / proxy",
                            status = if (ok) CheckStatus.GOOD else CheckStatus.BAD
                        )
                    }
                    isLoadingCheckMyIp -> SessionCheckItem(
                        id = "dns_leak",
                        title = "Fuga de DNS",
                        statusLabel = "Analizando…",
                        detail = "Ejecutando prueba en checkmyip.com en segundo plano",
                        status = CheckStatus.UNKNOWN
                    )
                    else -> SessionCheckItem(
                        id = "dns_leak",
                        title = "Fuga de DNS",
                        statusLabel = "No verificado",
                        detail = checkMyIpError ?: "DoH desactivado + DNS remoto SOCKS5 activo en GeckoView",
                        status = CheckStatus.UNKNOWN
                    )
                }
            )

            // 3. WebRTC leak
            val webrtcRaw = checkMyIp?.webrtcStatus
            add(
                when {
                    !webrtcRaw.isNullOrBlank() -> {
                        val disabled = webrtcRaw.contains("no disponible", ignoreCase = true) ||
                            webrtcRaw.contains("desactivad", ignoreCase = true) ||
                            webrtcRaw.contains("sin fuga", ignoreCase = true)
                        SessionCheckItem(
                            id = "webrtc",
                            title = "Fuga de WebRTC",
                            statusLabel = if (disabled) "Protegido" else webrtcRaw.take(32),
                            detail = webrtcRaw,
                            status = if (disabled) CheckStatus.GOOD else CheckStatus.BAD
                        )
                    }
                    profile.blockWebRtc -> SessionCheckItem(
                        id = "webrtc",
                        title = "Fuga de WebRTC",
                        statusLabel = "Bloqueado",
                        detail = "WebRTC desactivado por el aislamiento del perfil",
                        status = CheckStatus.GOOD
                    )
                    else -> SessionCheckItem(
                        id = "webrtc",
                        title = "Fuga de WebRTC",
                        statusLabel = "Permitido",
                        detail = "Podría exponer tu IP local; activa el bloqueo en Editar perfil",
                        status = CheckStatus.WARNING
                    )
                }
            )

            // 4. Blacklists (from checkmyip)
            val blRaw = checkMyIp?.blacklistStatus
            add(
                when {
                    !blRaw.isNullOrBlank() -> {
                        val clean = blRaw.contains("limpia", ignoreCase = true) ||
                            blRaw.contains("clean", ignoreCase = true) ||
                            blRaw.contains("ninguna", ignoreCase = true)
                        SessionCheckItem(
                            id = "blacklists",
                            title = "Listas negras",
                            statusLabel = if (clean) "Limpia" else blRaw.take(32),
                            detail = if (clean) "Sin reportes en las listas verificadas por checkmyip" else blRaw,
                            status = if (clean) CheckStatus.GOOD else CheckStatus.BAD
                        )
                    }
                    isLoadingCheckMyIp -> SessionCheckItem(
                        id = "blacklists",
                        title = "Listas negras",
                        statusLabel = "Analizando…",
                        detail = "Comprobando reputación en segundo plano",
                        status = CheckStatus.UNKNOWN
                    )
                    else -> SessionCheckItem(
                        id = "blacklists",
                        title = "Listas negras",
                        statusLabel = "No disponible",
                        detail = checkMyIpError ?: "Usa \"Abrir en checkmyip\" para revisión manual",
                        status = CheckStatus.UNKNOWN
                    )
                }
            )

            // 5. Timezone vs IP
            add(
                when {
                    ipTz == null -> SessionCheckItem(
                        id = "timezone",
                        title = "Zona horaria frente a IP",
                        statusLabel = "Pendiente",
                        detail = "Perfil usando $effectiveTz (${formatUtcOffsetLabel(effectiveTz)})",
                        status = CheckStatus.UNKNOWN
                    )
                    tzMatches -> SessionCheckItem(
                        id = "timezone",
                        title = "Zona horaria frente a IP",
                        statusLabel = "Coincide",
                        detail = "Perfil e IP alineados en $effectiveTz (${formatUtcOffsetLabel(effectiveTz)})",
                        status = CheckStatus.GOOD
                    )
                    else -> SessionCheckItem(
                        id = "timezone",
                        title = "Zona horaria frente a IP",
                        statusLabel = "No coincide",
                        detail = "Perfil: $effectiveTz · IP: $ipTz (${tzMismatchLabel ?: "diferente"})",
                        status = CheckStatus.WARNING
                    )
                }
            )

            // 6. Language vs Country
            if (fastIp != null && fastIp.countryCode.isNotBlank()) {
                add(
                    SessionCheckItem(
                        id = "locale",
                        title = "Idioma frente a país",
                        statusLabel = if (localeMatches) "Coincide" else "No coincide",
                        detail = if (localeMatches) {
                            "Idioma ${profile.localeCode} coherente con ${fastIp.country.ifBlank { fastIp.countryCode }}"
                        } else {
                            "Perfil en ${profile.localeCode}, IP en ${fastIp.country.ifBlank { fastIp.countryCode }}" +
                                (recLocale?.let { " (sugerido: ${it.code})" } ?: "")
                        },
                        status = if (localeMatches) CheckStatus.GOOD else CheckStatus.WARNING
                    )
                )
            }

            // 7. Fingerprint summary
            val preset = profile.toDevicePreset()
            val fpBits = checkMyIp?.fingerprintBits
            add(
                SessionCheckItem(
                    id = "fingerprint",
                    title = "Huella del navegador",
                    statusLabel = fpBits ?: if (profile.antiFingerprint && preset != DevicePreset.NATIVE) {
                        preset.shortBadge
                    } else {
                        "Nativo"
                    },
                    detail = checkMyIp?.fingerprintSummary?.takeIf { it.isNotBlank() }
                        ?: if (profile.antiFingerprint && preset != DevicePreset.NATIVE) {
                            "${preset.hardwareConcurrency} núcleos · ${preset.webglRenderer} · semilla #${profile.fingerprintSeed}"
                        } else {
                            "Usando huella real de GeckoView en este dispositivo"
                        },
                    status = if (profile.antiFingerprint) CheckStatus.GOOD else CheckStatus.UNKNOWN
                )
            )
        }

        return SessionHealthReport(
            profileId = profile.id,
            profileLabel = profile.label,
            proxySummary = if (proxyConfig.isConfigured) {
                "${proxyConfig.type.displayName} ${proxyConfig.host}:${proxyConfig.port}"
            } else {
                "Directo"
            },
            isUsingProxy = proxyConfig.isConfigured,
            isLoadingFast = isLoadingFast,
            fastError = fastError,
            fastIp = fastIp,
            isLoadingCheckMyIp = isLoadingCheckMyIp,
            checkMyIpStatusText = checkMyIpStatusText,
            checkMyIpError = checkMyIpError,
            checkMyIp = checkMyIp,
            effectiveTimezone = effectiveTz,
            effectiveLocale = profile.localeCode,
            overallScore = resolvedOverall,
            overallLabel = checkMyIp?.overallLabel?.takeIf { it.isNotBlank() }
                ?: scoreLabel(resolvedOverall),
            ipScore = resolvedIpScore,
            ipLabel = checkMyIp?.ipLabel?.takeIf { it.isNotBlank() }
                ?: scoreLabel(resolvedIpScore),
            browserScore = resolvedBrowserScore,
            browserLabel = checkMyIp?.browserLabel?.takeIf { it.isNotBlank() }
                ?: scoreLabel(resolvedBrowserScore),
            checks = checks,
            recommendedTimezone = ipTz?.takeIf { needsTzAlign },
            recommendedLocale = recLocale?.takeIf { needsLocaleAlign },
            tzMismatchLabel = tzMismatchLabel,
            canAlignWithIp = needsTzAlign || needsLocaleAlign,
            checkedAtMillis = checkedAtMillis,
            isFromCache = isFromCache
        )
    }

    fun formatCheckedTimeAgo(checkedAtMillis: Long, nowMillis: Long = System.currentTimeMillis()): String {
        val diffSec = ((nowMillis - checkedAtMillis) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 60L -> "Guardado hace ${diffSec} s"
            diffSec < 3600L -> "Guardado hace ${diffSec / 60L} min"
            diffSec < 86400L -> "Guardado hace ${diffSec / 3600L} h"
            else -> {
                val fmt = SimpleDateFormat("dd/MM HH:mm", Locale.US)
                "Guardado ${fmt.format(Date(checkedAtMillis))}"
            }
        }
    }

    private fun isMismatchClaimed(snap: CheckMyIpSnapshot): Boolean =
        snap.tzMatchStatus?.contains("no coincide", ignoreCase = true) == true

    fun isValidTimezoneId(id: String): Boolean {
        if (id.isBlank() || id == "GMT") return false
        return TimeZone.getAvailableIDs().any { it == id }
    }

    fun parseCheckMyIpPayload(json: JSONObject): CheckMyIpSnapshot? {
        fun clean(key: String): String? = json.optString(key, "").trim().takeIf { it.isNotEmpty() }
        fun optIntOrNull(key: String): Int? =
            if (json.has(key) && !json.isNull(key)) json.optInt(key, -1).takeIf { it in 0..100 } else null

        val snap = CheckMyIpSnapshot(
            overallScore = optIntOrNull("overallScore"),
            overallLabel = clean("overallLabel"),
            ipScore = optIntOrNull("ipScore"),
            ipLabel = clean("ipLabel"),
            browserScore = optIntOrNull("browserScore"),
            browserLabel = clean("browserLabel"),
            issuesSummary = clean("issuesSummary"),
            ip = clean("ip"),
            ipv6 = clean("ipv6"),
            location = clean("location"),
            isp = clean("isp"),
            connectionType = clean("connectionType"),
            deviceClock = clean("deviceClock"),
            deviceTimezone = clean("deviceTimezone"),
            ipClock = clean("ipClock"),
            ipTimezone = clean("ipTimezone"),
            tzDifferenceLabel = clean("tzDifferenceLabel"),
            vpnProxyStatus = clean("vpnProxyStatus"),
            dnsLeakStatus = clean("dnsLeakStatus"),
            webrtcStatus = clean("webrtcStatus"),
            blacklistStatus = clean("blacklistStatus"),
            tzMatchStatus = clean("tzMatchStatus"),
            fingerprintBits = clean("fingerprintBits"),
            fingerprintSummary = clean("fingerprintSummary"),
            rawUrl = clean("rawUrl")
        )
        return snap.takeIf { it.hasUsefulData }
    }
}
