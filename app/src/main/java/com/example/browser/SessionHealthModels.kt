package com.example.browser

import com.example.data.ProfileLocale
import org.json.JSONObject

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
    val source: String = "",
    /** Number of timed requests behind [latencyMs] (median when > 1). */
    val latencySampleCount: Int = 1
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

/** Whether the two independent IP sources agree on the public egress IP. */
enum class IpCrossCheck {
    MATCH,
    MISMATCH,
    UNVERIFIED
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
    val isFromCache: Boolean = false,
    /** Checks with a real verdict (GOOD/WARNING/BAD); UNKNOWN is excluded. */
    val checksVerified: Int = 0,
    val checksTotal: Int = 0,
    /** Cached report older than the TTL: must not read as freshly measured. */
    val isStale: Boolean = false,
    val ipCrossCheck: IpCrossCheck = IpCrossCheck.UNVERIFIED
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
                put("latencySampleCount", f.latencySampleCount)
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
                        source = f.optString("source"),
                        latencySampleCount = f.optInt("latencySampleCount", 1).coerceAtLeast(1)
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
