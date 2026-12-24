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

object SessionHealthEvaluator {

    /** Cached health older than this is shown as stale, never as fresh. */
    const val CACHE_TTL_MS: Long = 60L * 60L * 1000L

    fun isStale(checkedAtMillis: Long, nowMillis: Long = System.currentTimeMillis()): Boolean =
        checkedAtMillis <= 0L || nowMillis - checkedAtMillis > CACHE_TTL_MS

    /**
     * Honest score: only checks with a real verdict count
     * (GOOD = 1, WARNING = 0.5, BAD = 0). UNKNOWN checks are excluded from
     * the average but reported separately as unverified, so a report with
     * little data cannot look precise. Returns null when nothing was
     * verified. No third-party score is blended in.
     */
    fun scoreFromChecks(checks: List<SessionCheckItem>): Int? {
        val verified = checks.filter { it.status != CheckStatus.UNKNOWN }
        if (verified.isEmpty()) return null
        val points = verified.sumOf {
            when (it.status) {
                CheckStatus.GOOD -> 1.0
                CheckStatus.WARNING -> 0.5
                else -> 0.0
            }
        }
        return ((points / verified.size) * 100).toInt().coerceIn(0, 100)
    }

    /** Cross-check the two independent egress-IP sources. */
    fun crossCheckIps(fastIp: String?, checkMyIp: String?): IpCrossCheck {
        val a = fastIp?.trim()?.lowercase(Locale.US).orEmpty()
        val b = checkMyIp?.trim()?.lowercase(Locale.US).orEmpty()
        return when {
            a.isEmpty() || b.isEmpty() -> IpCrossCheck.UNVERIFIED
            a == b -> IpCrossCheck.MATCH
            else -> IpCrossCheck.MISMATCH
        }
    }

    fun medianLatencyMs(samples: List<Long>): Long {
        if (samples.isEmpty()) return 0L
        val sorted = samples.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid]
        else (sorted[mid - 1] + sorted[mid]) / 2
    }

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
                            detail = if (clean) "Según checkmyip: sin señales públicas de VPN, proxy ni Tor" else "Detectado según checkmyip.com",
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
                            detail = listOf(fastIp.isp, "según ${fastIp.source}").filter { it.isNotBlank() }.joinToString(" · "),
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
                            detail = if (ok) "Según checkmyip: solo respondieron resolutores de la red esperada" else "Según checkmyip hay fuga; revisa DNS remoto / proxy",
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
                            statusLabel = if (disabled) "Sin fuga (según checkmyip)" else webrtcRaw.take(32),
                            detail = "Según checkmyip: $webrtcRaw",
                            status = if (disabled) CheckStatus.GOOD else CheckStatus.BAD
                        )
                    }
                    profile.blockWebRtc -> SessionCheckItem(
                        id = "webrtc",
                        title = "Fuga de WebRTC",
                        statusLabel = "Bloqueado en ajustes (sin verificar)",
                        detail = "El bloqueo está activado en el perfil, pero ninguna " +
                            "prueba lo confirmó en esta sesión",
                        status = CheckStatus.UNKNOWN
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
                            detail = if (clean) "Según checkmyip: sin reportes en las listas que revisa" else "Según checkmyip: $blRaw",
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

            // 7. Cross-check of the two independent egress-IP sources.
            // A mismatch can mean rotating egress, but it can also mean the
            // two requests left through different routes: surface it, never
            // average it away.
            val cross = crossCheckIps(fastIp?.ip, checkMyIp?.ip)
            add(
                when (cross) {
                    IpCrossCheck.MATCH -> SessionCheckItem(
                        id = "ip_cross",
                        title = "IP verificada en dos fuentes",
                        statusLabel = "Coinciden",
                        detail = "ipwho.is y checkmyip vieron la misma IP de salida (${fastIp?.ip})",
                        status = CheckStatus.GOOD
                    )
                    IpCrossCheck.MISMATCH -> SessionCheckItem(
                        id = "ip_cross",
                        title = "IP verificada en dos fuentes",
                        statusLabel = "IPs distintas",
                        detail = "ipwho.is vio ${fastIp?.ip} y checkmyip vio ${checkMyIp?.ip}: " +
                            "posible egress rotativo o rutas distintas; reanaliza para confirmar",
                        status = CheckStatus.WARNING
                    )
                    IpCrossCheck.UNVERIFIED -> SessionCheckItem(
                        id = "ip_cross",
                        title = "IP verificada en dos fuentes",
                        statusLabel = "No verificado",
                        detail = when {
                            isLoadingFast || isLoadingCheckMyIp -> "Esperando ambas fuentes…"
                            fastIp == null -> "Falta la fuente ipwho.is; no se puede cruzar"
                            else -> "Falta la fuente checkmyip; no se puede cruzar"
                        },
                        status = CheckStatus.UNKNOWN
                    )
                }
            )

            // 8. Fingerprint summary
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
                    status = CheckStatus.UNKNOWN
                )
            )
        }

        // Scores derive only from the checks above (see scoreFromChecks).
        // checkmyip's own scores are third-party estimates and are no
        // longer presented as this app's verdict.
        val ipCheckIds = setOf("vpn_proxy", "dns_leak", "blacklists", "ip_cross")
        val browserCheckIds = setOf("webrtc", "timezone", "locale")
        val resolvedOverall = scoreFromChecks(checks)
        val resolvedIpScore = scoreFromChecks(checks.filter { it.id in ipCheckIds })
        val resolvedBrowserScore = scoreFromChecks(checks.filter { it.id in browserCheckIds })
        val checksVerified = checks.count { it.status != CheckStatus.UNKNOWN }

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
            overallScore = resolvedOverall ?: 0,
            overallLabel = resolvedOverall?.let { scoreLabel(it) } ?: "Sin datos",
            ipScore = resolvedIpScore ?: 0,
            ipLabel = resolvedIpScore?.let { scoreLabel(it) } ?: "Sin datos",
            browserScore = resolvedBrowserScore ?: 0,
            browserLabel = resolvedBrowserScore?.let { scoreLabel(it) } ?: "Sin datos",
            checks = checks,
            recommendedTimezone = ipTz?.takeIf { needsTzAlign },
            recommendedLocale = recLocale?.takeIf { needsLocaleAlign },
            tzMismatchLabel = tzMismatchLabel,
            canAlignWithIp = needsTzAlign || needsLocaleAlign,
            checkedAtMillis = checkedAtMillis,
            isFromCache = isFromCache,
            checksVerified = checksVerified,
            checksTotal = checks.size,
            isStale = isFromCache && isStale(checkedAtMillis),
            ipCrossCheck = crossCheckIps(fastIp?.ip, checkMyIp?.ip)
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

