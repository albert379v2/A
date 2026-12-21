package com.example.browser

import android.content.Context
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.example.data.ProxyConfig
import com.example.data.TabProfileEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoPreferenceController
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.StorageController
import org.mozilla.geckoview.WebRequestError
import java.net.URLEncoder
import kotlin.coroutines.resume

data class TabLiveState(
    val url: String = "",
    val title: String = "",
    val progress: Int = 0,
    val isLoading: Boolean = false,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val isDesktopMode: Boolean = false
)

interface TabSessionListener {
    fun onLocationChanged(tabId: String, url: String)
    fun onTitleChanged(tabId: String, title: String)
    fun onProgressChanged(tabId: String, progress: Int, isLoading: Boolean)
    fun onNavigationCapabilitiesChanged(tabId: String, canGoBack: Boolean, canGoForward: Boolean)
    fun onSessionCrashed(tabId: String)
    fun onWebPrompt(request: WebPromptRequest)
    fun onProxyError(message: String)
}

/**
 * Manages the singleton GeckoRuntime and up to 10 simultaneous in-memory
 * GeckoView + GeckoSession instances inside a single FrameLayout container.
 *
 * Uses BACKEND_TEXTURE_VIEW so multiple stacked GeckoViews inside a FrameLayout
 * never suffer SurfaceView window punch-through or multi-surface Z-order black
 * screens when toggling View.VISIBLE / View.GONE.
 */
class GeckoEngineManager(
    context: Context,
    private val listener: TabSessionListener
) {
    private val appContext = context.applicationContext
    val proxyBridge: ProxyBridgeManager = getOrCreateProxyBridge()

    init {
        proxyBridge.onProxyError = { msg ->
            listener.onProxyError(msg)
        }
    }

    private val runtime: GeckoRuntime
        get() = getOrCreateRuntime(appContext, proxyBridge)

    companion object {
        @Volatile
        private var sharedRuntime: GeckoRuntime? = null

        @Volatile
        private var sharedProxyBridge: ProxyBridgeManager? = null

        private fun getOrCreateProxyBridge(): ProxyBridgeManager {
            return sharedProxyBridge ?: synchronized(this) {
                sharedProxyBridge ?: ProxyBridgeManager().also { sharedProxyBridge = it }
            }
        }

        private fun getOrCreateRuntime(
            appContext: Context,
            proxyBridge: ProxyBridgeManager
        ): GeckoRuntime {
            return sharedRuntime ?: synchronized(this) {
                sharedRuntime ?: run {
                    val settings = GeckoRuntimeSettings.Builder()
                        .javaScriptEnabled(true)
                        .webManifest(true)
                        .consoleOutput(false)
                        .contentBlocking(
                            ContentBlocking.Settings.Builder()
                                .antiTracking(ContentBlocking.AntiTracking.DEFAULT)
                                .cookieBehavior(
                                    ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS
                                )
                                .build()
                        )
                        .build()
                    GeckoRuntime.create(appContext, settings).also { rt ->
                        sharedRuntime = rt
                        disableGeckoCanvasRandomization()
                        proxyBridge.install(rt)
                    }
                }
            }
        }

        private fun disableGeckoCanvasRandomization() {
            // Keep Incognito's zero-disk-persistence behavior while disabling Gecko's built-in
            // random Canvas pixel scrambler (privacy.fingerprintingProtection.pbmode) so sites
            // like Whoer do not flag "Canvas changed every draw" on incognito tabs.
            try {
                GeckoPreferenceController.setGeckoPrefs(
                    listOf(
                        GeckoPreferenceController.SetGeckoPreference.setBoolPref(
                            "privacy.fingerprintingProtection.pbmode",
                            false,
                            GeckoPreferenceController.PREF_BRANCH_USER
                        ),
                        GeckoPreferenceController.SetGeckoPreference.setBoolPref(
                            "privacy.resistFingerprinting.pbmode",
                            false,
                            GeckoPreferenceController.PREF_BRANCH_USER
                        ),
                        GeckoPreferenceController.SetGeckoPreference.setBoolPref(
                            "privacy.fingerprintingProtection",
                            false,
                            GeckoPreferenceController.PREF_BRANCH_USER
                        ),
                        GeckoPreferenceController.SetGeckoPreference.setBoolPref(
                            "privacy.baselineFingerprintingProtection",
                            false,
                            GeckoPreferenceController.PREF_BRANCH_USER
                        ),
                        GeckoPreferenceController.SetGeckoPreference.setStringPref(
                            "privacy.fingerprintingProtection.overrides",
                            "-CanvasRandomization,-CanvasImageExtractionPrompt,-CanvasExtractionBeforeUserInputIsBlocked,-CanvasExtractionFromThirdPartiesIsBlocked",
                            GeckoPreferenceController.PREF_BRANCH_USER
                        ),
                        GeckoPreferenceController.SetGeckoPreference.setStringPref(
                            "privacy.baselineFingerprintingProtection.overrides",
                            "-CanvasRandomization,-CanvasImageExtractionPrompt,-CanvasExtractionBeforeUserInputIsBlocked,-CanvasExtractionFromThirdPartiesIsBlocked",
                            GeckoPreferenceController.PREF_BRANCH_USER
                        ),
                        // Disable Mozilla DoH, enforce remote SOCKS DNS, and disable HTTP/3 (QUIC/UDP)
                        // so traffic stays strictly on TCP through each profile's configured proxy.
                        GeckoPreferenceController.SetGeckoPreference.setIntPref(
                            "network.trr.mode",
                            5,
                            GeckoPreferenceController.PREF_BRANCH_USER
                        ),
                        GeckoPreferenceController.SetGeckoPreference.setBoolPref(
                            "network.proxy.socks_remote_dns",
                            true,
                            GeckoPreferenceController.PREF_BRANCH_USER
                        ),
                        GeckoPreferenceController.SetGeckoPreference.setBoolPref(
                            "network.http.http3.enable",
                            false,
                            GeckoPreferenceController.PREF_BRANCH_USER
                        )
                    )
                )
            } catch (_: Throwable) {
            }
        }
    }

    private data class LiveTabHolder(
        val tabId: String,
        val contextId: String,
        val session: GeckoSession,
        val geckoView: GeckoView
    )

    private val liveTabs = LinkedHashMap<String, LiveTabHolder>()
    private val probeMutex = Mutex()
    private var containerLayout: FrameLayout? = null
    private var currentVisibleTabId: String? = null
    private var isGridVisible: Boolean = false

    fun attachContainer(frameLayout: FrameLayout) {
        if (containerLayout === frameLayout) return
        containerLayout = frameLayout
        liveTabs.values.forEach { holder ->
            if (holder.geckoView.parent !== frameLayout) {
                (holder.geckoView.parent as? ViewGroup)?.removeView(holder.geckoView)
                frameLayout.addView(
                    holder.geckoView,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
            }
        }
        applyVisibility()
    }

    fun ensureTabSession(
        profile: TabProfileEntity,
        activityContext: Context,
        makeActive: Boolean = false
    ) {
        if (liveTabs.containsKey(profile.id)) {
            proxyBridge.updateProfileSpec(profile)
            if (makeActive) {
                setVisibleTab(profile.id, false)
            }
            return
        }

        if (makeActive) {
            currentVisibleTabId = profile.id
            isGridVisible = false
            proxyBridge.setActiveContextId(profile.contextId)
        }

        val settingsBuilder = GeckoSessionSettings.Builder()
            .usePrivateMode(profile.isIncognito)
            .contextId(profile.contextId)
            .useTrackingProtection(true)

        val resolvedUa = profile.resolvedUserAgent()
        if (resolvedUa.isNotBlank()) {
            settingsBuilder.userAgentOverride(resolvedUa)
        }

        val session = GeckoSession(settingsBuilder.build())
        attachDelegates(profile.id, session)

        // Ensure runtime is initialized and WebExtension installed before opening session
        val rt = runtime
        proxyBridge.registerSession(session, profile)
        session.open(rt)

        val shouldShow = !isGridVisible && profile.id == currentVisibleTabId
        val geckoView = GeckoView(activityContext).apply {
            setBackgroundColor(0xFF17171A.toInt())
            setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW)
            visibility = if (shouldShow) View.VISIBLE else View.GONE
            setSession(session)
        }

        val holder = LiveTabHolder(
            tabId = profile.id,
            contextId = profile.contextId,
            session = session,
            geckoView = geckoView
        )
        liveTabs[profile.id] = holder

        containerLayout?.let { container ->
            container.addView(
                geckoView,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
        }

        // Load saved URL only after proxy_router & privacy WebExtension is installed
        proxyBridge.whenReady {
            if (liveTabs.containsKey(profile.id)) {
                session.loadUri(profile.currentUrl)
            }
        }
        applyVisibility()
    }

    fun setVisibleTab(tabId: String?, showGrid: Boolean) {
        currentVisibleTabId = tabId
        isGridVisible = showGrid
        if (tabId != null) {
            liveTabs[tabId]?.let { proxyBridge.setActiveContextId(it.contextId) }
        }
        applyVisibility()
    }

    private fun applyVisibility() {
        liveTabs.forEach { (id, holder) ->
            val shouldShow = !isGridVisible && id == currentVisibleTabId
            val targetVisibility = if (shouldShow) View.VISIBLE else View.GONE
            if (holder.geckoView.visibility != targetVisibility) {
                holder.geckoView.visibility = targetVisibility
            }
            holder.session.setActive(shouldShow)
            if (shouldShow) {
                holder.geckoView.bringToFront()
                holder.geckoView.requestLayout()
            }
        }
    }

    fun loadUrl(tabId: String, rawInput: String) {
        val holder = liveTabs[tabId] ?: return
        val formatted = normalizeInputToUrl(rawInput)
        holder.session.loadUri(formatted)
    }

    fun reload(tabId: String) {
        liveTabs[tabId]?.session?.reload()
    }

    fun stop(tabId: String) {
        liveTabs[tabId]?.session?.stop()
    }

    fun goBack(tabId: String) {
        liveTabs[tabId]?.session?.goBack()
    }

    fun goForward(tabId: String) {
        liveTabs[tabId]?.session?.goForward()
    }

    fun updateProxyConfig(contextId: String, proxyConfig: ProxyConfig) {
        proxyBridge.updateProxyConfig(contextId, proxyConfig)
    }

    fun applyUpdatedProfile(updated: TabProfileEntity, reloadPage: Boolean = true) {
        val holder = liveTabs[updated.id]
        if (holder == null) {
            proxyBridge.updateProfileSpec(updated)
            return
        }

        val incognitoChanged = holder.session.settings.usePrivateMode != updated.isIncognito
        if (incognitoChanged) {
            val targetUrl = updated.currentUrl.ifBlank { "https://duckduckgo.com" }
            val wasDesktop = holder.session.settings.userAgentMode ==
                GeckoSessionSettings.USER_AGENT_MODE_DESKTOP

            proxyBridge.unregisterSession(holder.session, holder.contextId, wipeRules = false)
            holder.geckoView.releaseSession()
            holder.session.close()

            val settingsBuilder = GeckoSessionSettings.Builder()
                .usePrivateMode(updated.isIncognito)
                .contextId(updated.contextId)
                .useTrackingProtection(true)
            val resolvedUa = updated.resolvedUserAgent()
            if (resolvedUa.isNotBlank()) {
                settingsBuilder.userAgentOverride(resolvedUa)
            }
            if (wasDesktop) {
                settingsBuilder.userAgentMode(GeckoSessionSettings.USER_AGENT_MODE_DESKTOP)
                settingsBuilder.viewportMode(GeckoSessionSettings.VIEWPORT_MODE_DESKTOP)
            }

            val newSession = GeckoSession(settingsBuilder.build())
            attachDelegates(updated.id, newSession)
            val rt = runtime
            proxyBridge.registerSession(newSession, updated)
            newSession.open(rt)
            holder.geckoView.setSession(newSession)

            liveTabs[updated.id] = holder.copy(session = newSession)
            applyVisibility()
            newSession.loadUri(targetUrl)
            return
        }

        proxyBridge.updateProfileSpec(updated)
        val resolvedUa = updated.resolvedUserAgent()
        holder.session.settings.userAgentOverride = resolvedUa.ifBlank { null }
        if (reloadPage) {
            holder.session.reload()
        }
    }

    fun setDesktopMode(tabId: String, enabled: Boolean) {
        val holder = liveTabs[tabId] ?: return
        holder.session.settings.userAgentMode = if (enabled) {
            GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
        } else {
            GeckoSessionSettings.USER_AGENT_MODE_MOBILE
        }
        holder.session.settings.viewportMode = if (enabled) {
            GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
        } else {
            GeckoSessionSettings.VIEWPORT_MODE_MOBILE
        }
        holder.session.reload()
    }

    fun findInPage(
        tabId: String,
        query: String?,
        backwards: Boolean = false,
        onResult: (current: Int, total: Int) -> Unit
    ) {
        val holder = liveTabs[tabId] ?: return
        val flags = if (backwards) GeckoSession.FINDER_FIND_BACKWARDS else 0
        holder.session.finder.find(query, flags).accept(
            { result ->
                if (result != null) {
                    onResult(result.current, result.total.coerceAtLeast(0))
                } else {
                    onResult(0, 0)
                }
            },
            { _ -> onResult(0, 0) }
        )
    }

    fun clearFindInPage(tabId: String) {
        liveTabs[tabId]?.session?.finder?.clear()
    }

    fun clearTabData(tabId: String, onGeckoCleared: (() -> Unit)? = null) {
        val holder = liveTabs[tabId] ?: return
        runtime.storageController.clearDataForSessionContext(holder.contextId)
        runtime.storageController.clearData(StorageController.ClearFlags.ALL_CACHES).accept(
            {
                holder.session.reload()
                onGeckoCleared?.invoke()
            },
            { _ ->
                holder.session.reload()
                onGeckoCleared?.invoke()
            }
        )
    }

    suspend fun captureThumbnail(tabId: String): Bitmap? {
        val holder = liveTabs[tabId] ?: return null
        if (holder.geckoView.visibility != View.VISIBLE ||
            holder.geckoView.width <= 0 ||
            holder.geckoView.height <= 0
        ) {
            return null
        }
        return withTimeoutOrNull(400L) {
            suspendCancellableCoroutine { continuation ->
                try {
                    holder.geckoView.capturePixels().accept(
                        { bitmap ->
                            if (continuation.isActive) {
                                continuation.resume(bitmap)
                            }
                        },
                        { _ ->
                            if (continuation.isActive) {
                                continuation.resume(null)
                            }
                        }
                    )
                } catch (_: Throwable) {
                    if (continuation.isActive) {
                        continuation.resume(null)
                    }
                }
            }
        }
    }

    fun closeTabSession(
        tabId: String,
        clearContextStorage: Boolean,
        hasRemainingProfiles: Boolean = true,
        onGeckoCleared: (() -> Unit)? = null
    ) {
        val holder = liveTabs.remove(tabId) ?: return
        proxyBridge.unregisterSession(holder.session, holder.contextId, wipeRules = clearContextStorage)
        containerLayout?.removeView(holder.geckoView)
        holder.geckoView.releaseSession()
        holder.session.close()
        if (clearContextStorage) {
            runtime.storageController.clearDataForSessionContext(holder.contextId)
            val flags = if (hasRemainingProfiles) {
                StorageController.ClearFlags.ALL_CACHES
            } else {
                StorageController.ClearFlags.ALL
            }
            runtime.storageController.clearData(flags).accept(
                { onGeckoCleared?.invoke() },
                { _ -> onGeckoCleared?.invoke() }
            )
        }
    }

    fun clearContextStorageOnly(
        contextId: String,
        hasRemainingProfiles: Boolean = true,
        onGeckoCleared: (() -> Unit)? = null
    ) {
        runtime.storageController.clearDataForSessionContext(contextId)
        val flags = if (hasRemainingProfiles) {
            StorageController.ClearFlags.ALL_CACHES
        } else {
            StorageController.ClearFlags.ALL
        }
        runtime.storageController.clearData(flags).accept(
            { onGeckoCleared?.invoke() },
            { _ -> onGeckoCleared?.invoke() }
        )
    }

    fun releaseAllOnDestroy() {
        liveTabs.values.forEach { holder ->
            containerLayout?.removeView(holder.geckoView)
            holder.geckoView.releaseSession()
            holder.session.close()
        }
        liveTabs.clear()
        containerLayout = null
    }

    suspend fun runBackgroundCheckMyIp(
        profile: TabProfileEntity,
        activityContext: Context,
        timeoutMs: Long = 34_000L
    ): Result<CheckMyIpSnapshot> = probeMutex.withLock {
        withContext(Dispatchers.Main) {
            val probeContextId = "probe_${profile.id}_${System.currentTimeMillis()}"
            val settingsBuilder = GeckoSessionSettings.Builder()
                .usePrivateMode(true)
                .contextId(probeContextId)
                .useTrackingProtection(true)
            val resolvedUa = profile.resolvedUserAgent()
            if (resolvedUa.isNotBlank()) {
                settingsBuilder.userAgentOverride(resolvedUa)
            }

            val probeSession = GeckoSession(settingsBuilder.build())
            val probeView = GeckoView(activityContext).apply {
                setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW)
                alpha = 0f
                isClickable = false
                isFocusable = false
                isFocusableInTouchMode = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                visibility = View.VISIBLE
                setSession(probeSession)
            }

            var attachedContainer: FrameLayout? = null
            try {
                val result = withTimeoutOrNull(timeoutMs) {
                    suspendCancellableCoroutine<Result<CheckMyIpSnapshot>> { cont ->
                        probeSession.navigationDelegate = object : GeckoSession.NavigationDelegate {
                            override fun onLoadError(
                                session: GeckoSession,
                                uri: String?,
                                error: WebRequestError
                            ): GeckoResult<String>? {
                                val isMainTarget = uri.isNullOrBlank() ||
                                    uri.contains("checkmyip.com", ignoreCase = true)
                                if (isMainTarget && cont.isActive) {
                                    val (headline, _) = describeLoadError(
                                        error,
                                        profile.toProxyConfig().isConfigured
                                    )
                                    cont.resume(
                                        Result.failure(
                                            IllegalStateException("$headline (código ${error.code})")
                                        )
                                    )
                                }
                                return null
                            }
                        }

                        probeSession.contentDelegate = object : GeckoSession.ContentDelegate {
                            override fun onCrash(session: GeckoSession) {
                                if (cont.isActive) {
                                    cont.resume(
                                        Result.failure(IllegalStateException("La lectura en segundo plano se detuvo"))
                                    )
                                }
                            }
                        }

                        val rt = runtime
                        proxyBridge.registerProbeSession(
                            session = probeSession,
                            probeContextId = probeContextId,
                            profile = profile
                        ) { snapshot ->
                            if (cont.isActive) {
                                if (snapshot != null && snapshot.hasUsefulData) {
                                    cont.resume(Result.success(snapshot))
                                } else {
                                    cont.resume(
                                        Result.failure(
                                            IllegalStateException("No se pudieron leer los datos de checkmyip.com")
                                        )
                                    )
                                }
                            }
                        }

                        probeSession.open(rt)
                        probeSession.setActive(true)
                        attachedContainer = containerLayout
                        attachedContainer?.addView(
                            probeView,
                            0,
                            FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        )

                        proxyBridge.whenReady {
                            if (cont.isActive) {
                                probeSession.loadUri("https://checkmyip.com/es")
                            }
                        }
                    }
                }
                result ?: Result.failure(
                    IllegalStateException("checkmyip.com tardó demasiado en responder por esta conexión.")
                )
            } finally {
                withContext(NonCancellable + Dispatchers.Main) {
                    runCatching { proxyBridge.unregisterProbeSession(probeSession, probeContextId) }
                    runCatching { attachedContainer?.removeView(probeView) }
                    runCatching { probeView.releaseSession() }
                    runCatching { probeSession.close() }
                    runCatching { sharedRuntime?.storageController?.clearDataForSessionContext(probeContextId) }
                }
            }
        }
    }

    private fun normalizeInputToUrl(input: String): String {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return "https://duckduckgo.com"
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("about:", ignoreCase = true)
        ) {
            return trimmed
        }
        val looksLikeDomain = !trimmed.contains(' ') &&
            (trimmed.contains('.') || trimmed.startsWith("localhost", ignoreCase = true))
        return if (looksLikeDomain) {
            "https://$trimmed"
        } else {
            val encoded = java.net.URLEncoder.encode(trimmed, "UTF-8")
            "https://duckduckgo.com/?q=$encoded"
        }
    }

    private fun attachDelegates(tabId: String, session: GeckoSession) {
        session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession,
                url: String?,
                perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>,
                hasUserGesture: Boolean
            ) {
                if (!url.isNullOrBlank() && url != "about:blank") {
                    listener.onLocationChanged(tabId, url)
                }
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                canGoBackMap[tabId] = canGoBack
                listener.onNavigationCapabilitiesChanged(
                    tabId,
                    canGoBack,
                    canGoForwardMap[tabId] ?: false
                )
            }

            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
                canGoForwardMap[tabId] = canGoForward
                listener.onNavigationCapabilitiesChanged(
                    tabId,
                    canGoBackMap[tabId] ?: false,
                    canGoForward
                )
            }

            override fun onLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest
            ): GeckoResult<AllowOrDeny> {
                return GeckoResult.allow()
            }

            override fun onLoadError(
                session: GeckoSession,
                uri: String?,
                error: WebRequestError
            ): GeckoResult<String> {
                val cfg = proxyBridge.getProxyConfigForSession(session)
                val hasProxy = cfg != null && cfg.isConfigured
                val proxyInfoText = if (hasProxy) {
                    "${cfg.type.displayName} ${cfg.host}:${cfg.port}"
                } else {
                    "Directo"
                }
                val (headline, explanation) = describeLoadError(error, hasProxy)
                val safeUri = escapeHtml(uri.orEmpty())
                val safeProxy = escapeHtml(proxyInfoText)
                val safeHeadline = escapeHtml(headline)
                val safeExplanation = escapeHtml(explanation)
                val retryAction = if (!uri.isNullOrBlank()) {
                    "window.location.href='${uri.replace("'", "\\'")}'"
                } else {
                    "window.history.back()"
                }
                val html = """
                    <!DOCTYPE html>
                    <html lang="es">
                    <head>
                    <meta name="viewport" content="width=device-width, initial-scale=1.0">
                    <meta charset="utf-8">
                    <style>
                      body { background:#17171A; color:#E8EAED; font-family:sans-serif; padding:28px 20px; margin:0; }
                      .card { background:#202124; border:1px solid #3C4043; border-radius:16px; padding:20px; }
                      h2 { color:#F28B82; font-size:18px; margin:0 0 10px 0; }
                      p { color:#BDC1C6; font-size:14px; line-height:1.5; margin:8px 0; }
                      .meta { background:#17171A; border:1px solid #3C4043; border-radius:10px; padding:10px 12px; margin:14px 0; font-size:12px; color:#8AB4F8; word-break:break-all; }
                      .actions { display:flex; flex-wrap:wrap; gap:8px; margin-top:10px; }
                      button { background:#8AB4F8; color:#0B192C; border:none; border-radius:10px; padding:11px 16px; font-weight:600; font-size:13px; }
                      button.secondary { background:#303134; color:#E8EAED; border:1px solid #4A4D51; }
                    </style>
                    </head>
                    <body>
                      <div class="card">
                        <h2>$safeHeadline</h2>
                        <p>$safeExplanation</p>
                        <div class="meta">Ruta: $safeProxy<br>URL: $safeUri<br>Código: ${error.code}</div>
                        <div class="actions">
                          <button onclick="$retryAction">Reintentar</button>
                          <button class="secondary" onclick="window.location.href='https://api.ipify.org/?format=text'">Probar IP (ipify)</button>
                          <button class="secondary" onclick="window.location.href='https://whoer.net'">Probar whoer.net</button>
                        </div>
                      </div>
                    </body>
                    </html>
                """.trimIndent()
                val encoded = URLEncoder.encode(html, "UTF-8").replace("+", "%20")
                return GeckoResult.fromValue("data:text/html;charset=utf-8,$encoded")
            }
        }

        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                if (!title.isNullOrBlank()) {
                    listener.onTitleChanged(tabId, title)
                }
            }

            override fun onCrash(session: GeckoSession) {
                listener.onSessionCrashed(tabId)
            }
        }

        session.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                listener.onProgressChanged(tabId, 10, true)
            }

            override fun onProgressChange(session: GeckoSession, progress: Int) {
                listener.onProgressChanged(tabId, progress, progress in 1..99)
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                listener.onProgressChanged(tabId, 100, false)
            }
        }

        // Handle web prompts (<select> dropdowns, alerts, confirms, inputs, dates, files)
        // and proxy 407 authentication challenges.
        session.promptDelegate = object : GeckoSession.PromptDelegate {
            override fun onChoicePrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.ChoicePrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                listener.onWebPrompt(WebPromptRequest.Choice(prompt, result))
                return result
            }

            override fun onAlertPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.AlertPrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                listener.onWebPrompt(WebPromptRequest.Alert(prompt, result))
                return result
            }

            override fun onButtonPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.ButtonPrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                listener.onWebPrompt(WebPromptRequest.Confirm(prompt, result))
                return result
            }

            override fun onTextPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.TextPrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                listener.onWebPrompt(WebPromptRequest.TextInput(prompt, result))
                return result
            }

            override fun onDateTimePrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.DateTimePrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                listener.onWebPrompt(WebPromptRequest.DateTime(prompt, result))
                return result
            }

            override fun onColorPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.ColorPrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                listener.onWebPrompt(WebPromptRequest.Color(prompt, result))
                return result
            }

            override fun onFilePrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.FilePrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                listener.onWebPrompt(WebPromptRequest.FilePicker(prompt, result))
                return result
            }

            override fun onAuthPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.AuthPrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val cfg = proxyBridge.getProxyConfigForSession(session)
                val isProxyChallenge = (prompt.authOptions.flags and
                    GeckoSession.PromptDelegate.AuthPrompt.AuthOptions.Flags.PROXY) != 0
                if (isProxyChallenge && cfg != null && cfg.username.isNotBlank()) {
                    return GeckoResult.fromValue(prompt.confirm(cfg.username, cfg.password))
                }
                return GeckoResult.fromValue(prompt.dismiss())
            }
        }
    }

    private fun describeLoadError(error: WebRequestError, hasProxy: Boolean): Pair<String, String> {
        return when (error.code) {
            WebRequestError.ERROR_PROXY_CONNECTION_REFUSED ->
                "Conexión rechazada por el proxy" to
                    "El servidor proxy no aceptó la conexión. Verifica el Host, el Puerto y que el proxy esté activo (o prueba si es SOCKS5 en vez de HTTP)."
            WebRequestError.ERROR_UNKNOWN_PROXY_HOST ->
                "No se encontró el servidor proxy" to
                    "No se pudo resolver la dirección del proxy. Revisa que no tenga espacios ni errores de escritura."
            WebRequestError.ERROR_NET_TIMEOUT ->
                "Tiempo de espera agotado" to if (hasProxy) {
                    "El proxy tardó demasiado en responder. Puede estar caído, saturado o requerir credenciales/whitelist de IP."
                } else {
                    "La página tardó demasiado en responder. Revisa tu conexión a internet."
                }
            WebRequestError.ERROR_NET_RESET, WebRequestError.ERROR_NET_INTERRUPT ->
                "Conexión interrumpida" to if (hasProxy) {
                    "El proxy cerró la conexión antes de cargar la página. Revisa usuario/contraseña (HTTP 407) o si el puerto corresponde a HTTPS/SOCKS5."
                } else {
                    "La conexión con el sitio se interrumpió."
                }
            WebRequestError.ERROR_SECURITY_SSL, WebRequestError.ERROR_SECURITY_BAD_CERT ->
                "Error de certificado SSL/TLS" to
                    "No se pudo establecer una conexión segura. Si usas un proxy HTTPS, verifica su certificado o prueba con tipo HTTP."
            WebRequestError.ERROR_UNKNOWN_HOST ->
                "No se encontró el sitio web" to
                    "No se pudo resolver el dominio solicitado."
            WebRequestError.ERROR_UNKNOWN ->
                if (hasProxy) {
                    "El proxy rechazó la conexión" to
                        "El servidor proxy devolvió un rechazo (por ejemplo HTTP 403 por IP fuera de whitelist, credenciales faltantes o plan inactivo). Pulsa \"Probar proxy\" en Editar perfil para ver el detalle."
                } else {
                    "No se pudo cargar la página" to
                        "Comprueba la dirección web y tu conexión a internet."
                }
            else ->
                "No se pudo cargar la página" to if (hasProxy) {
                    "Hubo un fallo al conectar a través del proxy configurado. Usa \"Probar proxy\" en Editar perfil para diagnosticarlo."
                } else {
                    "Comprueba la dirección web y tu conexión a internet."
                }
        }
    }

    private fun escapeHtml(text: String): String =
        text.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")

    private val canGoBackMap = HashMap<String, Boolean>()
    private val canGoForwardMap = HashMap<String, Boolean>()
}
