package com.example.browser

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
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
import org.mozilla.geckoview.WebResponse
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.URLEncoder
import kotlin.concurrent.thread
import kotlin.coroutines.resume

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
        private const val TAG = "GeckoEngineManager"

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
            applyAntiLeakPrefs(attempt = 0)
        }

        private fun applyAntiLeakPrefs(attempt: Int) {
            // Keep Incognito's zero-disk-persistence behavior while disabling Gecko's built-in
            // random Canvas pixel scrambler (privacy.fingerprintingProtection.pbmode) so sites
            // like Whoer do not flag "Canvas changed every draw" on incognito tabs.
            // The same call sets the anti-leak prefs (DoH off, remote SOCKS DNS,
            // HTTP/3 off, no proxy failover to direct). If it fails, log it and
            // retry once instead of silently leaving the leaks open.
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
                        ),
                        // A dead proxy must fail the request, never fall back
                        // to a direct connection with the real IP.
                        GeckoPreferenceController.SetGeckoPreference.setBoolPref(
                            "network.proxy.failover_direct",
                            false,
                            GeckoPreferenceController.PREF_BRANCH_USER
                        )
                    )
                ).accept(
                    { result ->
                        val failed = result?.filterValues { !it }?.keys.orEmpty()
                        if (failed.isNotEmpty()) {
                            Log.e(TAG, "Anti-leak prefs not applied: $failed (attempt $attempt)")
                            if (attempt < 1) applyAntiLeakPrefs(attempt + 1)
                        }
                    },
                    { error ->
                        Log.e(TAG, "Failed to apply anti-leak prefs (attempt $attempt)", error)
                        if (attempt < 1) applyAntiLeakPrefs(attempt + 1)
                    }
                )
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to apply anti-leak prefs (attempt $attempt)", t)
                if (attempt < 1) applyAntiLeakPrefs(attempt + 1)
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

    /**
     * Loads [url] only when it cannot leak: direct profiles load normally;
     * proxy profiles wait for the proxy extension and, if it failed to
     * install, do not load at all and surface an error instead.
     */
    private fun loadUriFailClosed(
        session: GeckoSession,
        contextId: String,
        url: String,
        requiresProxy: Boolean,
        stillValid: () -> Boolean = { true }
    ) {
        if (!requiresProxy) {
            proxyBridge.expectLoad(contextId, url)
            session.loadUri(url)
            return
        }
        proxyBridge.whenReady { ready ->
            if (!stillValid()) return@whenReady
            if (ready) {
                proxyBridge.expectLoad(contextId, url)
                session.loadUri(url)
            } else {
                listener.onProxyError(
                    proxyBridge.extensionFailureMessage().ifBlank {
                        "La extensión de proxy no está disponible. " +
                            "La pestaña no se cargó para no exponer tu IP real."
                    }
                )
            }
        }
    }

    private fun reloadFailClosed(tabId: String) {
        val holder = liveTabs[tabId] ?: return
        val config = proxyBridge.getProxyConfig(holder.contextId)
        if (config != null && !config.requiresProxy) {
            holder.session.reload()
            return
        }
        proxyBridge.whenReady { ready ->
            if (liveTabs[tabId] !== holder) return@whenReady
            if (ready) {
                holder.session.reload()
            } else {
                listener.onProxyError(
                    proxyBridge.extensionFailureMessage().ifBlank {
                        "La extensión de proxy no está disponible. " +
                            "La pestaña no se recargó para no exponer tu IP real."
                    }
                )
            }
        }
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

        val session = buildSession(profile, desktopMode = false)
        addLiveTab(profile, activityContext, session)

        // Load saved URL only after proxy_router & privacy WebExtension is
        // installed; proxy profiles fail closed if installation failed.
        loadUriFailClosed(
            session = session,
            contextId = profile.contextId,
            url = profile.currentUrl,
            requiresProxy = profile.toProxyConfig().requiresProxy,
            stillValid = { liveTabs.containsKey(profile.id) }
        )
        applyVisibility()
    }

    private fun buildSession(profile: TabProfileEntity, desktopMode: Boolean): GeckoSession {
        val settingsBuilder = GeckoSessionSettings.Builder()
            .usePrivateMode(profile.isIncognito)
            .contextId(profile.contextId)
            .useTrackingProtection(true)

        val resolvedUa = profile.resolvedUserAgent()
        if (resolvedUa.isNotBlank()) {
            settingsBuilder.userAgentOverride(resolvedUa)
        }
        if (desktopMode) {
            settingsBuilder.userAgentMode(GeckoSessionSettings.USER_AGENT_MODE_DESKTOP)
            settingsBuilder.viewportMode(GeckoSessionSettings.VIEWPORT_MODE_DESKTOP)
        }

        val session = GeckoSession(settingsBuilder.build())
        attachDelegates(profile.id, session)
        return session
    }

    private fun addLiveTab(
        profile: TabProfileEntity,
        activityContext: Context,
        session: GeckoSession
    ): LiveTabHolder {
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
        return holder
    }

    /**
     * Creates the session Gecko asked for via onNewSession
     * (target="_blank" / window.open()) for an already-created child tab
     * that shares the source profile's contextId and proxy. Gecko loads
     * [uri] into the returned session itself, so this must NOT loadUri;
     * it only registers the session (proxy rules + pending-load
     * attribution) and completes [result]. Fail-closed: a proxy profile
     * whose extension failed completes with null and nothing loads.
     */
    fun createWindowSession(
        profile: TabProfileEntity,
        sourceTabId: String,
        activityContext: Context,
        uri: String,
        result: GeckoResult<GeckoSession>
    ) {
        val desktopMode = liveTabs[sourceTabId]?.session?.settings?.userAgentMode ==
            GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
        val proceed = {
            currentVisibleTabId = profile.id
            isGridVisible = false
            proxyBridge.setActiveContextId(profile.contextId)
            val session = buildSession(profile, desktopMode)
            addLiveTab(profile, activityContext, session)
            // Attribute Gecko's upcoming load to this context before it
            // starts, so the proxy router never has to guess the tab.
            proxyBridge.expectLoad(profile.contextId, uri)
            applyVisibility()
            result.complete(session)
        }
        if (!profile.toProxyConfig().requiresProxy) {
            proceed()
            return
        }
        proxyBridge.whenReady { ready ->
            if (ready) {
                proceed()
            } else {
                listener.onProxyError(
                    proxyBridge.extensionFailureMessage().ifBlank {
                        "La extensión de proxy no está disponible. " +
                            "La ventana nueva no se abrió para no exponer tu IP real."
                    }
                )
                result.complete(null)
            }
        }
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
        val config = proxyBridge.getProxyConfig(holder.contextId)
        loadUriFailClosed(
            session = holder.session,
            contextId = holder.contextId,
            url = formatted,
            requiresProxy = config?.requiresProxy ?: true,
            stillValid = { liveTabs[tabId] === holder }
        )
    }

    fun reload(tabId: String) {
        reloadFailClosed(tabId)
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
            loadUriFailClosed(
                session = newSession,
                contextId = updated.contextId,
                url = targetUrl,
                requiresProxy = updated.toProxyConfig().requiresProxy,
                stillValid = { liveTabs[updated.id]?.session === newSession }
            )
            return
        }

        proxyBridge.updateProfileSpec(updated)
        val resolvedUa = updated.resolvedUserAgent()
        holder.session.settings.userAgentOverride = resolvedUa.ifBlank { null }
        if (reloadPage) {
            reloadFailClosed(updated.id)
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
        reloadFailClosed(tabId)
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
                reloadFailClosed(tabId)
                onGeckoCleared?.invoke()
            },
            { _ ->
                reloadFailClosed(tabId)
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
        // Child tabs share the source contextId: while a sibling session
        // is live, wiping the context would destroy its data and proxy
        // rules, so the wipe is skipped (the caller also checks profile
        // rows that are not currently live).
        val siblingStillLive = liveTabs.values.any { it.contextId == holder.contextId }
        val effectiveClear = clearContextStorage && !siblingStillLive
        proxyBridge.unregisterSession(holder.session, holder.contextId, wipeRules = effectiveClear)
        containerLayout?.removeView(holder.geckoView)
        holder.geckoView.releaseSession()
        holder.session.close()
        if (effectiveClear) {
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
            // Drop the closed session from the shared proxy bridge so a
            // recreated Activity does not inherit stale session->context
            // entries. Rules are kept (wipeRules = false): the profile is
            // not being deleted, and re-registering on relaunch refreshes
            // them from the stored profile anyway.
            proxyBridge.unregisterSession(holder.session, holder.contextId, wipeRules = false)
            containerLayout?.removeView(holder.geckoView)
            holder.geckoView.releaseSession()
            holder.session.close()
        }
        liveTabs.clear()
        containerLayout = null
        currentVisibleTabId = null
        isGridVisible = false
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

                        proxyBridge.whenReady { ready ->
                            if (!cont.isActive) return@whenReady
                            if (ready) {
                                probeSession.loadUri("https://checkmyip.com/es")
                            } else {
                                cont.resume(
                                    Result.failure(
                                        IllegalStateException(
                                            "La extensión de proxy no está disponible; " +
                                                "no se consultó checkmyip.com para no exponer tu IP real."
                                        )
                                    )
                                )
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

            override fun onNewSession(
                session: GeckoSession,
                uri: String
            ): GeckoResult<GeckoSession>? {
                // target="_blank" / window.open(). Only web schemes get a
                // child tab; external schemes (tel:, intent:, market:...)
                // are refused here instead of leaking the URL to another
                // app that would connect direct.
                val scheme = uri.substringBefore(':', "").lowercase()
                if (scheme !in setOf("http", "https", "about", "data", "blob")) {
                    listener.onStatusMessage(
                        "Enlace externo no abierto para no salir del contenedor."
                    )
                    return null
                }
                // Fail closed before creating anything: a proxy tab whose
                // extension failed must not spawn a window that loads
                // direct. (Still installing is fine: createWindowSession
                // waits for readiness before completing the result.)
                val cfg = proxyBridge.getProxyConfigForSession(session)
                if (cfg?.requiresProxy == true &&
                    !proxyBridge.isExtensionReady() &&
                    proxyBridge.extensionFailureMessage().isNotBlank()
                ) {
                    listener.onProxyError(proxyBridge.extensionFailureMessage())
                    return null
                }
                val result = GeckoResult<GeckoSession>()
                listener.onNewSessionRequested(tabId, uri, result)
                return result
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
            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                handleExternalResponse(tabId, response)
            }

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

    /**
     * Downloads: Gecko already fetched the body through this session
     * (i.e. through the tab's proxy), so saving [WebResponse.body]
     * locally never makes a second, direct request. The system
     * DownloadManager is deliberately NOT used: it would re-download
     * outside the proxy and leak the real IP.
     */
    private fun handleExternalResponse(tabId: String, response: WebResponse) {
        val scheme = response.uri.substringBefore(':', "").lowercase()
        if (scheme !in setOf("http", "https", "blob", "data")) {
            listener.onStatusMessage(
                "Descarga no guardada: tipo de enlace externo no soportado."
            )
            runCatching { response.body?.close() }
            return
        }
        val body = response.body
        if (body == null) {
            listener.onStatusMessage(
                "La descarga no trajo contenido y no se reintentó fuera del proxy."
            )
            return
        }
        val headers = response.headers
        val contentType = headers["content-type"] ?: headers["Content-Type"]
        val fileName = downloadFileName(
            contentDisposition = headers["content-disposition"]
                ?: headers["Content-Disposition"],
            uri = response.uri,
            contentType = contentType
        )
        listener.onStatusMessage("Descargando $fileName…")
        thread(name = "vaulttab-download", isDaemon = true) {
            val savedLabel = runCatching {
                saveDownloadBody(body, fileName, contentType)
            }.onFailure { error ->
                Log.e(TAG, "Download save failed for tab $tabId", error)
            }.getOrNull()
            runCatching { body.close() }
            listener.onStatusMessage(
                if (savedLabel != null) {
                    "Descarga guardada: $savedLabel"
                } else {
                    "No se pudo guardar la descarga $fileName."
                }
            )
        }
    }

    /** Streams [body] into Downloads; returns a user-facing label. */
    private fun saveDownloadBody(
        body: InputStream,
        fileName: String,
        contentType: String?
    ): String {
        val mimeType = contentType?.substringBefore(';')?.trim()
            ?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = appContext.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri: Uri = resolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
            ) ?: error("MediaStore insert failed")
            try {
                val out = resolver.openOutputStream(uri)
                    ?: error("MediaStore output stream unavailable")
                out.use { body.copyTo(it) }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw t
            }
            return fileName
        }
        // Pre-Android 10: app-specific Downloads dir, no permission needed
        // and still no second network request.
        val dir = (
            appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: File(appContext.filesDir, Environment.DIRECTORY_DOWNLOADS)
            ).apply { mkdirs() }
        var target = File(dir, fileName)
        var counter = 1
        while (target.exists()) {
            val dot = fileName.lastIndexOf('.')
            val renamed = if (dot > 0) {
                fileName.substring(0, dot) + " ($counter)" + fileName.substring(dot)
            } else {
                "$fileName ($counter)"
            }
            target = File(dir, renamed)
            counter++
        }
        FileOutputStream(target).use { body.copyTo(it) }
        return target.name
    }

    private val canGoBackMap = HashMap<String, Boolean>()
    private val canGoForwardMap = HashMap<String, Boolean>()
}




