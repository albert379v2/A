package com.example.browser

import android.util.Log
import com.example.data.DevicePreset
import com.example.data.ProfileLocale
import com.example.data.ProxyConfig
import com.example.data.ProxyType
import com.example.data.TabProfileEntity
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
        fun fromProfile(profile: TabProfileEntity): TabSpoofSpec {
            val preset = profile.toDevicePreset()
            val locale = profile.toProfileLocale()
            val ua = profile.resolvedUserAgent()
            return TabSpoofSpec(
                userAgent = ua,
                acceptLanguage = locale.acceptLanguageHeader,
                localeCode = locale.code,
                platform = preset.platform,
                hardwareConcurrency = preset.hardwareConcurrency,
                deviceMemoryGb = preset.deviceMemoryGb,
                webglVendor = preset.webglVendor,
                webglRenderer = preset.webglRenderer,
                screenWidth = preset.screenWidth,
                screenHeight = preset.screenHeight,
                pixelRatio = preset.pixelRatio,
                antiFingerprint = profile.antiFingerprint && preset != DevicePreset.NATIVE,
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
    }

    private val localRelay = LocalProxyRelay()
    private val proxyConfigs = ConcurrentHashMap<String, ProxyConfig>()
    private val spoofSpecs = ConcurrentHashMap<String, TabSpoofSpec>()
    private val tabIdToContext = ConcurrentHashMap<Int, String>()
    private val cookieStoreToContext = ConcurrentHashMap<String, String>()
    private val sessionToContext = Collections.synchronizedMap(IdentityHashMap<GeckoSession, String>())

    @Volatile
    private var activeContextId: String = ""

    @Volatile
    private var installedExtension: WebExtension? = null

    @Volatile
    private var isExtensionReady: Boolean = false

    private val readyCallbacks = Collections.synchronizedList(mutableListOf<() -> Unit>())

    @Volatile
    private var hostPort: WebExtension.Port? = null

    @Volatile
    var onProxyError: ((String) -> Unit)? = null

    private fun isSharedCookieStore(storeId: String): Boolean =
        storeId.isBlank() || storeId == "firefox-default" || storeId == "firefox-private"

    fun whenReady(action: () -> Unit) {
        if (isExtensionReady) {
            action()
            return
        }
        var runNow = false
        synchronized(readyCallbacks) {
            if (isExtensionReady) {
                runNow = true
            } else {
                readyCallbacks.add(action)
            }
        }
        if (runNow) {
            action()
        }
    }

    private fun markReadyAndDrain() {
        val pending: List<() -> Unit>
        synchronized(readyCallbacks) {
            isExtensionReady = true
            pending = readyCallbacks.toList()
            readyCallbacks.clear()
        }
        if (pending.isNotEmpty()) {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                pending.forEach { cb -> cb() }
            }
        }
    }

    fun install(runtime: GeckoRuntime, onReady: (() -> Unit)? = null) {
        runtime.webExtensionController
            .ensureBuiltIn(EXTENSION_URI, EXTENSION_ID)
            .accept(
                { extension ->
                    if (extension != null) {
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
                    }
                    markReadyAndDrain()
                    onReady?.invoke()
                },
                { error ->
                    Log.e(TAG, "Failed to install proxy_router WebExtension", error)
                    markReadyAndDrain()
                }
            )
    }

    fun registerSession(session: GeckoSession, profile: TabProfileEntity) {
        proxyConfigs[profile.contextId] = profile.toProxyConfig()
        spoofSpecs[profile.contextId] = TabSpoofSpec.fromProfile(profile)
        synchronized(sessionToContext) {
            sessionToContext[session] = profile.contextId
        }
        installedExtension?.let { ext ->
            session.webExtensionController.setMessageDelegate(ext, sessionMessageDelegate, SESSION_APP_ID)
        }
        pushStateToExtension()
    }

    fun unregisterSession(session: GeckoSession, contextId: String, wipeRules: Boolean) {
        synchronized(sessionToContext) {
            sessionToContext.remove(session)
        }
        if (wipeRules) {
            proxyConfigs.remove(contextId)
            spoofSpecs.remove(contextId)
        }
        tabIdToContext.entries.removeIf { it.value == contextId }
        cookieStoreToContext.entries.removeIf { it.value == contextId }
        pushStateToExtension()
    }

    fun updateProxyConfig(contextId: String, config: ProxyConfig) {
        proxyConfigs[contextId] = config
        pushStateToExtension()
    }

    fun updateProfileSpec(profile: TabProfileEntity) {
        proxyConfigs[profile.contextId] = profile.toProxyConfig()
        spoofSpecs[profile.contextId] = TabSpoofSpec.fromProfile(profile)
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
        try {
            val payload = JSONObject().apply {
                put("type", "syncState")
                put("activeContextId", activeContextId)
                put("rules", buildRulesJson())
                put("spoofs", buildSpoofsJson())
            }
            port.postMessage(payload)
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to push state to proxy_router port", t)
        }
    }

    private fun buildRulesJson(): JSONObject {
        val rulesObj = JSONObject()
        proxyConfigs.forEach { (ctxId, config) ->
            rulesObj.put(ctxId, JSONObject().apply {
                if (!config.isConfigured) {
                    put("type", ProxyType.DIRECT.scheme)
                } else if (config.type == ProxyType.HTTP || config.type == ProxyType.HTTPS) {
                    val relayPort = localRelay.ensureRelayPort(config)
                    if (relayPort != null) {
                        // Route through local 127.0.0.1 relay so auth and Squid 403 DoH+IPv4 fallback work transparently
                        put("type", ProxyType.HTTP.scheme)
                        put("host", "127.0.0.1")
                        put("port", relayPort)
                        put("username", "")
                        put("password", "")
                    } else {
                        put("type", config.type.scheme)
                        put("host", ProxyConfig.normalizeHost(config.host))
                        put("port", config.port)
                        put("username", config.username.trim())
                        put("password", config.password)
                    }
                } else {
                    put("type", config.type.scheme)
                    put("host", ProxyConfig.normalizeHost(config.host))
                    put("port", config.port)
                    put("username", config.username.trim())
                    put("password", config.password)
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
                val resolvedCtx = when {
                    !isSharedCookieStore(storeId) && cookieStoreToContext.containsKey(storeId) ->
                        cookieStoreToContext[storeId] ?: activeContextId
                    tabId >= 0 && tabIdToContext.containsKey(tabId) ->
                        tabIdToContext[tabId] ?: activeContextId
                    else -> activeContextId
                }
                val reply = JSONObject().apply {
                    put("contextId", resolvedCtx)
                    put("rules", buildRulesJson())
                    put("spoofs", buildSpoofsJson())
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
                    if (hostPort === port) {
                        hostPort = null
                    }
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
            val ctxId = synchronized(sessionToContext) { sessionToContext[session] } ?: return null
            val spoof = spoofSpecs[ctxId]
            val reply = JSONObject().apply {
                put("contextId", ctxId)
                if (spoof != null) {
                    put("spoof", spoof.toJson())
                }
            }
            return GeckoResult.fromValue(reply)
        }
    }
}
