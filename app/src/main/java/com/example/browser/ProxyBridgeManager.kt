package com.example.browser

import android.os.Handler
import android.os.Looper
import android.util.Log
import com.example.data.DevicePreset
import com.example.data.FingerprintModeRules
import com.example.data.FingerprintProtectionMode
import com.example.data.ProfileLocale
import com.example.data.ProxyConfig
import com.example.data.ProxyType
import com.example.data.TabProfileEntity
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap

data class TabSpoofSpec(
    val userAgent: String,
    val acceptLanguage: String,
    val localeCode: String,
    val timezone: String,
    val platform: String,
    val hardwareConcurrency: Int,
    val deviceMemoryGb: Int,
    val webglVendor: String,
    val webglRenderer: String,
    val screenWidth: Int,
    val screenHeight: Int,
    val pixelRatio: Float,
    val antiFingerprint: Boolean,
    val blockWebRtc: Boolean,
    val seed: Int
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("userAgent", userAgent)
        put("acceptLanguage", acceptLanguage)
        put("localeCode", localeCode)
        put("timezone", timezone)
        put("platform", platform)
        put("hardwareConcurrency", hardwareConcurrency)
        put("deviceMemoryGb", deviceMemoryGb)
        put("webglVendor", webglVendor)
        put("webglRenderer", webglRenderer)
        put("screenWidth", screenWidth)
        put("screenHeight", screenHeight)
        put("pixelRatio", pixelRatio.toDouble())
        put("antiFingerprint", antiFingerprint)
        put("blockWebRtc", blockWebRtc)
        put("seed", seed)
    }

    companion object {
        fun fromProfile(
            profile: TabProfileEntity,
            mode: FingerprintProtectionMode = FingerprintProtectionMode.DEFAULT
        ): TabSpoofSpec {
            val preset = profile.toDevicePreset()
            val locale = profile.toProfileLocale()
            val ua = profile.resolvedUserAgent()
            return TabSpoofSpec(
                userAgent = ua,
                acceptLanguage = locale.acceptLanguageHeader,
                localeCode = locale.code,
                timezone = profile.timezoneOverride.trim(),
                platform = preset.platform,
                hardwareConcurrency = preset.hardwareConcurrency,
                deviceMemoryGb = preset.deviceMemoryGb,
                webglVendor = preset.webglVendor,
                webglRenderer = preset.webglRenderer,
                screenWidth = preset.screenWidth,
                screenHeight = preset.screenHeight,
                pixelRatio = preset.pixelRatio,
                antiFingerprint = FingerprintModeRules.existingProtectionEnabled(
                    mode,
                    profile.antiFingerprint && preset != DevicePreset.NATIVE
                ),
                blockWebRtc = profile.blockWebRtc,
                seed = profile.fingerprintSeed
            )
        }
    }
}

/**
 * Bridges Kotlin per-tab ProxyConfig & Device Spoofing specs with the built-in
 * GeckoView WebExtension (proxy.onRequest, webRequest.onBeforeSendHeaders,
 * webRequest.onAuthRequired, and content-script fingerprint isolation).
 */
class ProxyBridgeManager {

    companion object {
        private const val TAG = "ProxyBridgeManager"
        private const val EXTENSION_URI = "resource://android/assets/proxy_router/"
        private const val EXTENSION_ID = "proxy-router@vaulttab.local"
        private const val HOST_APP_ID = "proxy_router_host"
        private const val SESSION_APP_ID = "proxy_router_session"
        private const val READY_WAIT_TIMEOUT_MS = 12_000L
        private const val TICK_INTERVAL_MS = 1_000L
        private const val LOST_CONNECTION_MESSAGE =
            "Se perdió la conexión con la extensión de proxy. " +
                "Las pestañas con proxy están bloqueadas hasta reconectar " +
                "para no exponer tu IP real."
        private const val INSTALL_FAILED_MESSAGE =
            "No se pudo instalar la extensión de proxy. " +
                "Las pestañas con proxy no se cargaron para no exponer tu IP real."
    }

    /**
     * Modo global de protección de huella vigente en este proceso.
     * Lo fija GeckoEngineManager al crear el runtime, antes de
     * instalar la extensión; cambiarlo en ajustes aplica al
     * reiniciar la app. Solo enciende/apaga la protección existente,
     * sin cambiar su lógica interna.
     */
    @Volatile
    var fingerprintMode: FingerprintProtectionMode =
        FingerprintProtectionMode.DEFAULT

    private val proxyConfigs = ConcurrentHashMap<String, ProxyConfig>()
    private val spoofSpecs = ConcurrentHashMap<String, TabSpoofSpec>()
    private val tabIdToContext = ConcurrentHashMap<Int, String>()
    private val cookieStoreToContext = ConcurrentHashMap<String, String>()
    private val sessionToContext = Collections.synchronizedMap(IdentityHashMap<GeckoSession, String>())
    private val probeCallbacks = Collections.synchronizedMap(IdentityHashMap<GeckoSession, (CheckMyIpSnapshot?) -> Unit>())

    @Volatile
    private var activeContextId: String = ""

    @Volatile
    private var pendingProbeContextId: String = ""

    @Volatile
    private var installedExtension: WebExtension? = null

    /**
     * Handshake/watchdog state machine: READY only after background.js
     * acks the latest rules version over the native port; disconnect,
     * missing ack or missing pong degrade fail-closed with bounded
     * reinstall attempts. Guarded by [watchdogLock]; callbacks are always
     * invoked outside the lock.
     */
    private val watchdog = ExtensionWatchdog()
    private val watchdogLock = Any()

    @Volatile
    private var extensionErrorMessage: String = ""

    @Volatile
    private var incidentNotified: Boolean = false

    @Volatile
    private var runtimeRef: GeckoRuntime? = null

    private data class ReadyCallback(
        val deadlineMs: Long,
        val action: (Boolean) -> Unit
    )

    private val readyCallbacks = mutableListOf<ReadyCallback>()

    private val mainHandler = Handler(Looper.getMainLooper())
    private var tickLoopStarted: Boolean = false
    private var pingSeq: Long = 0L

    /**
     * Cargas registradas esperando atribución. El match no es destructivo
     * del todo (ver [PendingLoadMatcher]): la petición principal pasa por
     * webRequest.onBeforeRequest y por proxy.onRequest, y ambos listeners
     * resuelven la atribución por separado; si el primero consumiera la
     * entrada, el segundo bloquearía la carga legítima cuando el vínculo
     * tabId -> contenedor aún no existe (carga inicial de un perfil).
     */
    private val pendingLoads = PendingLoadMatcher()

    @Volatile
    private var hostPort: WebExtension.Port? = null

    @Volatile
    var onProxyError: ((String) -> Unit)? = null

    private fun isSharedCookieStore(storeId: String): Boolean =
        storeId.isBlank() || storeId == "firefox-default" || storeId == "firefox-private"

    /**
     * Runs [action] with true only once the extension is demonstrably
     * alive: port connected AND background.js acked the latest rules
     * version. While installing/reconnecting the callback waits (bounded
     * by [READY_WAIT_TIMEOUT_MS]); on FAILED it runs with false at once
     * and kicks a background reinstall so the next navigation can retry.
     * Callers loading a proxy profile MUST NOT load on false: that would
     * navigate direct with the real IP.
     */
    fun whenReady(action: (Boolean) -> Unit) {
        var settled: Boolean? = null
        var kickRetry = false
        synchronized(watchdogLock) {
            when {
                watchdog.isReady -> settled = true
                watchdog.isFailed -> {
                    settled = false
                    kickRetry = watchdog.onInstallStarted(
                        System.currentTimeMillis(), manualRetry = true
                    )
                }
                else -> readyCallbacks.add(
                    ReadyCallback(
                        System.currentTimeMillis() + READY_WAIT_TIMEOUT_MS, action
                    )
                )
            }
        }
        if (kickRetry) installInternal()
        settled?.let { action(it) }
    }

    fun isExtensionReady(): Boolean = synchronized(watchdogLock) { watchdog.isReady }

    fun isExtensionFailed(): Boolean = synchronized(watchdogLock) { watchdog.isFailed }

    fun extensionFailureMessage(): String = extensionErrorMessage

    /** Pushes current rules and waits for their ack via [whenReady]. */
    fun requestSync() {
        pushStateToExtension()
    }

    private fun notifyIncident(message: String) {
        extensionErrorMessage = message
        if (!incidentNotified) {
            incidentNotified = true
            Log.e(TAG, message)
            onProxyError?.invoke(message)
        }
    }

    private fun onExtensionBecameReady() {
        incidentNotified = false
        extensionErrorMessage = ""
        val pending: List<ReadyCallback>
        synchronized(watchdogLock) {
            pending = readyCallbacks.toList()
            readyCallbacks.clear()
        }
        if (pending.isNotEmpty()) {
            mainHandler.post {
                // A newer sync may have been pushed after the ack that
                // released these callbacks; re-wait for its ack instead
                // of loading ahead of the newest rules.
                if (isExtensionReady()) {
                    pending.forEach { it.action(true) }
                } else {
                    synchronized(watchdogLock) { readyCallbacks.addAll(pending) }
                }
            }
        }
    }

    private fun startTickLoop() {
        synchronized(watchdogLock) {
            if (tickLoopStarted) return
            tickLoopStarted = true
        }
        mainHandler.postDelayed(tickRunnable, TICK_INTERVAL_MS)
    }

    private val tickRunnable = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            var incident = false
            val action = synchronized(watchdogLock) {
                watchdog.tick(now) { incident = true }
            }
            if (incident) notifyIncident(LOST_CONNECTION_MESSAGE)
            when (action) {
                ExtensionWatchdog.TickAction.SEND_PING -> sendPing()
                ExtensionWatchdog.TickAction.RETRY_INSTALL -> installInternal()
                ExtensionWatchdog.TickAction.NONE -> Unit
            }
            // Loads waiting on a reconnect that is taking too long fail
            // closed instead of hanging forever.
            val expired = mutableListOf<ReadyCallback>()
            synchronized(watchdogLock) {
                val iterator = readyCallbacks.iterator()
                while (iterator.hasNext()) {
                    val cb = iterator.next()
                    if (now >= cb.deadlineMs) {
                        expired.add(cb)
                        iterator.remove()
                    }
                }
            }
            expired.forEach { it.action(false) }
            mainHandler.postDelayed(this, TICK_INTERVAL_MS)
        }
    }

    private fun sendPing() {
        val port = hostPort
        if (port == null) {
            handlePortDisconnect(null)
            return
        }
        try {
            pingSeq += 1
            port.postMessage(JSONObject().apply {
                put("type", "ping")
                put("seq", pingSeq)
            })
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to ping proxy_router port", t)
            handlePortDisconnect(port)
        }
    }

    private fun handlePortDisconnect(port: WebExtension.Port?) {
        if (port != null && hostPort !== port) return
        hostPort = null
        val newIncident = synchronized(watchdogLock) {
            watchdog.onDisconnect(System.currentTimeMillis())
        }
        if (newIncident) notifyIncident(LOST_CONNECTION_MESSAGE)
        startTickLoop()
    }

    /**
     * Records that Kotlin is about to load [url] for [contextId], so the
     * extension can attribute the first main-frame request (which fires
     * before the content script can bind tabId -> context) to the right
     * profile instead of guessing the active tab.
     */
    fun expectLoad(contextId: String, url: String) {
        if (contextId.isBlank() || url.isBlank()) return
        pendingLoads.expect(contextId, url, System.currentTimeMillis())
        pushStateToExtension()
    }

    private fun matchPendingLoad(url: String): String? =
        pendingLoads.match(url, System.currentTimeMillis())

    private fun buildPendingLoadsJson(): JSONArray {
        val arr = JSONArray()
        pendingLoads.snapshot(System.currentTimeMillis()).forEach { pending ->
            arr.put(JSONObject().apply {
                put("contextId", pending.contextId)
                put("url", pending.url)
            })
        }
        return arr
    }

    fun install(runtime: GeckoRuntime, onReady: (() -> Unit)? = null) {
        runtimeRef = runtime
        val shouldInstall = synchronized(watchdogLock) {
            watchdog.onInstallStarted(System.currentTimeMillis())
        }
        if (!shouldInstall) {
            // Already ready, or a handshake/reconnect is in flight: the
            // callback fires if/when the ack confirms readiness.
            if (onReady != null) {
                whenReady { ready -> if (ready) onReady.invoke() }
            }
            return
        }
        if (onReady != null) {
            whenReady { ready -> if (ready) onReady.invoke() }
        }
        installInternal()
    }

    /**
     * ensureBuiltIn + delegate wiring. Success here does NOT mean ready:
     * readiness requires the background.js ack of the rules sync pushed
     * below (or on port connect, whichever lands last).
     */
    private fun installInternal() {
        val runtime = runtimeRef ?: return
        startTickLoop()
        runtime.webExtensionController
            .ensureBuiltIn(EXTENSION_URI, EXTENSION_ID)
            .accept(
                { extension ->
                    if (extension == null) {
                        Log.e(TAG, "proxy_router WebExtension install returned null extension")
                        onInstallAttemptFailed()
                        return@accept
                    }
                    installedExtension = extension
                    extension.setMessageDelegate(hostMessageDelegate, HOST_APP_ID)
                    synchronized(sessionToContext) {
                        sessionToContext.keys.forEach { session ->
                            session.webExtensionController.setMessageDelegate(
                                extension,
                                sessionMessageDelegate,
                                SESSION_APP_ID
                            )
                        }
                    }
                    pushStateToExtension()
                },
                { error ->
                    Log.e(TAG, "Failed to install proxy_router WebExtension", error)
                    onInstallAttemptFailed()
                }
            )
    }

    private fun onInstallAttemptFailed() {
        val newIncident = synchronized(watchdogLock) {
            watchdog.onInstallFailed(System.currentTimeMillis())
        }
        if (newIncident) notifyIncident(INSTALL_FAILED_MESSAGE)
        startTickLoop()
    }

    fun registerSession(session: GeckoSession, profile: TabProfileEntity) {
        proxyConfigs[profile.contextId] = profile.toProxyConfig()
        spoofSpecs[profile.contextId] = TabSpoofSpec.fromProfile(profile, fingerprintMode)
        synchronized(sessionToContext) {
            sessionToContext[session] = profile.contextId
        }
        installedExtension?.let { ext ->
            session.webExtensionController.setMessageDelegate(ext, sessionMessageDelegate, SESSION_APP_ID)
        }
        pushStateToExtension()
    }

    fun registerProbeSession(
        session: GeckoSession,
        probeContextId: String,
        profile: TabProfileEntity,
        onResult: (CheckMyIpSnapshot?) -> Unit
    ) {
        proxyConfigs[probeContextId] = profile.toProxyConfig()
        spoofSpecs[probeContextId] = TabSpoofSpec.fromProfile(profile, fingerprintMode)
        pendingProbeContextId = probeContextId
        synchronized(sessionToContext) {
            sessionToContext[session] = probeContextId
        }
        synchronized(probeCallbacks) {
            probeCallbacks[session] = onResult
        }
        installedExtension?.let { ext ->
            session.webExtensionController.setMessageDelegate(ext, sessionMessageDelegate, SESSION_APP_ID)
        }
        pushStateToExtension()
    }

    fun unregisterProbeSession(session: GeckoSession, probeContextId: String) {
        synchronized(probeCallbacks) {
            probeCallbacks.remove(session)
        }
        if (pendingProbeContextId == probeContextId) {
            pendingProbeContextId = ""
        }
        unregisterSession(session, probeContextId, wipeRules = true)
    }

    fun unregisterSession(session: GeckoSession, contextId: String, wipeRules: Boolean) {
        // Child tabs (target="_blank") share the source contextId. While a
        // sibling session still uses it, its proxy rules and tab/cookie
        // bindings must survive this session going away; removing them
        // would make the sibling fail closed (or worse, misroute).
        val contextStillInUse = synchronized(sessionToContext) {
            sessionToContext.remove(session)
            sessionToContext.values.any { it == contextId }
        }
        if (wipeRules && !contextStillInUse) {
            proxyConfigs.remove(contextId)
            spoofSpecs.remove(contextId)
        }
        if (!contextStillInUse) {
            tabIdToContext.entries.removeIf { it.value == contextId }
            cookieStoreToContext.entries.removeIf { it.value == contextId }
        }
        pushStateToExtension()
    }

    fun updateProxyConfig(contextId: String, config: ProxyConfig) {
        proxyConfigs[contextId] = config
        pushStateToExtension()
    }

    fun updateProfileSpec(profile: TabProfileEntity) {
        proxyConfigs[profile.contextId] = profile.toProxyConfig()
        spoofSpecs[profile.contextId] = TabSpoofSpec.fromProfile(profile, fingerprintMode)
        pushStateToExtension()
    }

    fun setActiveContextId(contextId: String) {
        activeContextId = contextId
        pushStateToExtension()
    }

    fun getProxyConfig(contextId: String): ProxyConfig? = proxyConfigs[contextId]

    fun getProxyConfigForSession(session: GeckoSession): ProxyConfig? {
        val ctxId = synchronized(sessionToContext) { sessionToContext[session] } ?: return null
        return proxyConfigs[ctxId]
    }

    private fun pushStateToExtension() {
        val port = hostPort ?: return
        val version = synchronized(watchdogLock) {
            watchdog.onSyncSent(System.currentTimeMillis())
        }
        try {
            val payload = JSONObject().apply {
                put("type", "syncState")
                put("rulesVersion", version)
                put("activeContextId", activeContextId)
                put("pendingProbeContextId", pendingProbeContextId)
                put("rules", buildRulesJson())
                put("spoofs", buildSpoofsJson())
                put("pendingLoads", buildPendingLoadsJson())
            }
            port.postMessage(payload)
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to push state to proxy_router port", t)
            handlePortDisconnect(port)
        }
    }

    private fun buildRulesJson(): JSONObject {
        val rulesObj = JSONObject()
        proxyConfigs.forEach { (ctxId, config) ->
            rulesObj.put(ctxId, JSONObject().apply {
                when {
                    !config.requiresProxy -> put("type", ProxyType.DIRECT.scheme)
                    config.isConfigured -> {
                        put("type", config.type.scheme)
                        put("host", ProxyConfig.normalizeHost(config.host))
                        put("port", config.port)
                        put("username", config.username.trim())
                        put("password", config.password)
                    }
                    else -> {
                        // Proxy requested but host/port unusable. Send it as an
                        // explicit invalid rule so the extension blocks the
                        // request instead of silently going direct.
                        put("type", config.type.scheme)
                        put("host", ProxyConfig.normalizeHost(config.host))
                        put("port", config.port)
                        put("invalid", true)
                    }
                }
            })
        }
        return rulesObj
    }

    private fun buildSpoofsJson(): JSONObject {
        val spoofsObj = JSONObject()
        spoofSpecs.forEach { (ctxId, spec) ->
            spoofsObj.put(ctxId, spec.toJson())
        }
        return spoofsObj
    }

    private val hostMessageDelegate = object : WebExtension.MessageDelegate {
        override fun onMessage(
            nativeApp: String,
            message: Any,
            sender: WebExtension.MessageSender
        ): GeckoResult<Any>? {
            val json = message as? JSONObject ?: return null
            if (json.optString("type") == "resolve") {
                val tabId = json.optInt("tabId", -1)
                val storeId = json.optString("cookieStoreId", "")
                val url = json.optString("url", "")
                // Fail closed: never guess the active tab for a request we
                // cannot attribute. An empty contextId tells the extension
                // to block the request if any proxy profile exists.
                val resolvedCtx = when {
                    !isSharedCookieStore(storeId) && cookieStoreToContext.containsKey(storeId) ->
                        cookieStoreToContext[storeId] ?: ""
                    tabId >= 0 && tabIdToContext.containsKey(tabId) ->
                        tabIdToContext[tabId] ?: ""
                    pendingProbeContextId.isNotBlank() && url.contains("checkmyip.com", ignoreCase = true) ->
                        pendingProbeContextId
                    else -> matchPendingLoad(url) ?: ""
                }
                val reply = JSONObject().apply {
                    put("contextId", resolvedCtx)
                    put(
                        "rulesVersion",
                        synchronized(watchdogLock) { watchdog.sentRulesVersion }
                    )
                    put("pendingProbeContextId", pendingProbeContextId)
                    put("rules", buildRulesJson())
                    put("spoofs", buildSpoofsJson())
                    put("pendingLoads", buildPendingLoadsJson())
                }
                return GeckoResult.fromValue(reply)
            }
            return null
        }

        override fun onConnect(port: WebExtension.Port) {
            hostPort = port
            port.setDelegate(object : WebExtension.PortDelegate {
                override fun onPortMessage(message: Any, port: WebExtension.Port) {
                    val json = message as? JSONObject ?: return
                    when (json.optString("type")) {
                        "ready" -> pushStateToExtension()
                        "stateAck" -> {
                            val version = json.optLong("rulesVersion", 0L)
                            val becameReady = synchronized(watchdogLock) {
                                watchdog.onAck(version, System.currentTimeMillis())
                            }
                            if (becameReady) onExtensionBecameReady()
                        }
                        "pong" -> synchronized(watchdogLock) {
                            watchdog.onPong(System.currentTimeMillis())
                        }
                        "proxyError" -> {
                            val err = json.optString("message", "").trim()
                            if (err.isNotEmpty()) {
                                Log.w(TAG, err)
                                onProxyError?.invoke(err)
                            }
                        }
                        "tabBound" -> {
                            val tabId = json.optInt("tabId", -1)
                            val storeId = json.optString("cookieStoreId", "")
                            val ctxId = json.optString("contextId", "")
                            if (ctxId.isNotBlank()) {
                                if (tabId >= 0) tabIdToContext[tabId] = ctxId
                                if (!isSharedCookieStore(storeId)) {
                                    cookieStoreToContext[storeId] = ctxId
                                }
                            }
                        }
                    }
                }

                override fun onDisconnect(port: WebExtension.Port) {
                    // Background died or restarted: degrade fail-closed
                    // instead of keeping a stale READY that would let
                    // Gecko connect direct.
                    handlePortDisconnect(port)
                }
            })
            pushStateToExtension()
        }
    }

    private val sessionMessageDelegate = object : WebExtension.MessageDelegate {
        override fun onMessage(
            nativeApp: String,
            message: Any,
            sender: WebExtension.MessageSender
        ): GeckoResult<Any>? {
            val session = sender.session ?: return null
            val json = message as? JSONObject
            val msgType = json?.optString("type").orEmpty()
            if (msgType == "checkMyIpResult") {
                val cb = synchronized(probeCallbacks) { probeCallbacks[session] }
                val dataObj = json?.optJSONObject("data")
                val parsed = dataObj?.let { SessionHealthEvaluator.parseCheckMyIpPayload(it) }
                cb?.invoke(parsed)
                return GeckoResult.fromValue(JSONObject().apply { put("ok", true) })
            }
            val ctxId = synchronized(sessionToContext) { sessionToContext[session] } ?: return null
            val isProbe = synchronized(probeCallbacks) { probeCallbacks.containsKey(session) }
            val spoof = spoofSpecs[ctxId]
            val reply = JSONObject().apply {
                put("contextId", ctxId)
                put("isCheckMyIpProbe", isProbe)
                if (spoof != null) {
                    put("spoof", spoof.toJson())
                }
            }
            return GeckoResult.fromValue(reply)
        }
    }
}



