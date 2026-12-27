package com.example.browser

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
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
 * Manages the singleton GeckoRuntime and the live GeckoView +
 * GeckoSession instances inside a single FrameLayout container. At most
 * [TabSuspensionPolicy.MAX_LIVE_SESSIONS] sessions stay alive: older
 * background tabs are suspended (session closed, state kept in memory)
 * and recreated fail-closed when selected again. Archived profiles
 * already sleep on disk and never reach this class.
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
            synchronized(prefsLock) { prefsState = PrefsState.APPLYING }
            applyAntiLeakPrefs(attempt = 0)
        }

        // Anti-leak prefs gate: the first load of a proxy profile waits
        // until Gecko confirms these prefs are applied. Confirming only
        // in Log.e (the old behavior) left a window where a proxy tab
        // could resolve DNS locally or fail over to direct.
        private enum class PrefsState { NOT_STARTED, APPLYING, APPLIED, FAILED }

        private val ANTI_LEAK_PREFS = setOf(
            "network.trr.mode",
            "network.proxy.socks_remote_dns",
            "network.http.http3.enable",
            "network.proxy.failover_direct"
        )

        private const val PREFS_FAILED_MESSAGE =
            "No se pudieron aplicar las protecciones anti-fuga (DNS/DoH/HTTP3). " +
                "La pestaña con proxy no se cargó para no exponer tu IP real."

        private val prefsLock = Any()
        private var prefsState: PrefsState = PrefsState.NOT_STARTED
        private val prefsCallbacks = mutableListOf<(Boolean) -> Unit>()
        private val prefsHandler = Handler(Looper.getMainLooper())

        /**
         * Runs [action] with true once the anti-leak prefs are confirmed
         * applied, false if they could not be applied after retries.
         * A FAILED state kicks a fresh retry round: the callback waits
         * for that round instead of failing instantly forever.
         */
        fun whenAntiLeakPrefsReady(action: (Boolean) -> Unit) {
            var settled: Boolean? = null
            var kickRetry = false
            synchronized(prefsLock) {
                when (prefsState) {
                    PrefsState.APPLIED -> settled = true
                    PrefsState.APPLYING -> prefsCallbacks.add(action)
                    PrefsState.NOT_STARTED, PrefsState.FAILED -> {
                        prefsState = PrefsState.APPLYING
                        prefsCallbacks.add(action)
                        kickRetry = true
                    }
                }
            }
            if (kickRetry) applyAntiLeakPrefs(attempt = 0)
            settled?.let { action(it) }
        }

        private fun settlePrefsState(applied: Boolean) {
            val pending: List<(Boolean) -> Unit>
            synchronized(prefsLock) {
                prefsState = if (applied) PrefsState.APPLIED else PrefsState.FAILED
                pending = prefsCallbacks.toList()
                prefsCallbacks.clear()
            }
            if (pending.isNotEmpty()) {
                prefsHandler.post { pending.forEach { it(applied) } }
            }
        }

        private fun onAntiLeakPrefsAttemptFailed(attempt: Int) {
            if (attempt < 2) {
                prefsHandler.postDelayed(
                    { applyAntiLeakPrefs(attempt + 1) },
                    600L * (attempt + 1)
                )
            } else {
                settlePrefsState(applied = false)
            }
        }

        private fun applyAntiLeakPrefs(attempt: Int) {
            // Keep Incognito's zero-disk-persistence behavior while disabling Gecko's built-in
            // random Canvas pixel scrambler (privacy.fingerprintingProtection.pbmode) so sites
            // like Whoer do not flag "Canvas changed every draw" on incognito tabs.
            // The same call sets the anti-leak prefs (DoH off, remote SOCKS DNS,
            // HTTP/3 off, no proxy failover to direct). Proxy loads wait
            // for confirmation via whenAntiLeakPrefsReady; failures retry
            // with backoff instead of silently leaving the leaks open.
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
                        val antiLeakFailed = failed.intersect(ANTI_LEAK_PREFS)
                        when {
                            result == null -> {
                                Log.e(TAG, "Anti-leak prefs result was null (attempt $attempt)")
                                onAntiLeakPrefsAttemptFailed(attempt)
                            }
                            antiLeakFailed.isNotEmpty() -> {
                                Log.e(TAG, "Anti-leak prefs not applied: $antiLeakFailed (attempt $attempt)")
                                onAntiLeakPrefsAttemptFailed(attempt)
                            }
                            else -> {
                                if (failed.isNotEmpty()) {
                                    // Fingerprint prefs failing is logged
                                    // but does not block proxy loads.
                                    Log.e(TAG, "Non anti-leak prefs not applied: $failed")
                                }
                                settlePrefsState(applied = true)
                            }
                        }
                    },
                    { error ->
                        Log.e(TAG, "Failed to apply anti-leak prefs (attempt $attempt)", error)
                        onAntiLeakPrefsAttemptFailed(attempt)
                    }
                )
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to apply anti-leak prefs (attempt $attempt)", t)
                onAntiLeakPrefsAttemptFailed(attempt)
            }
        }
    }

    private data class LiveTabHolder(
        val tabId: String,
        val contextId: String,
        val session: GeckoSession,
        val geckoView: GeckoView,
        var lastUsedAtMs: Long = System.currentTimeMillis(),
        // Buscador del perfil para el omnibox; se actualiza al editar.
        var searchEngine: com.example.data.SearchEngine =
            com.example.data.SearchEngine.DUCKDUCKGO,
        var isLoading: Boolean = false,
        var downloadsInFlight: Int = 0,
        var latestSessionState: GeckoSession.SessionState? = null
    )

    /** Pestaña activa dormida: sin sesión, con estado para despertar. */
    private data class SuspendedTab(
        val contextId: String,
        val sessionState: GeckoSession.SessionState?,
        val desktopMode: Boolean
    )

    private val liveTabs = LinkedHashMap<String, LiveTabHolder>()
    private val suspendedTabs = HashMap<String, SuspendedTab>()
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
     * Both gates a proxy load must pass, in order: the extension alive
     * with the latest rules acked, then anti-leak prefs confirmed.
     * [onBlocked] receives the user-facing reason; nothing loads.
     */
    private fun whenProxyRoutingReady(
        onReady: () -> Unit,
        onBlocked: (String) -> Unit
    ) {
        proxyBridge.whenReady { ready ->
            if (!ready) {
                onBlocked(
                    proxyBridge.extensionFailureMessage().ifBlank {
                        "La extensión de proxy no está disponible. " +
                            "La pestaña no se cargó para no exponer tu IP real."
                    }
                )
                return@whenReady
            }
            whenAntiLeakPrefsReady { prefsApplied ->
                if (prefsApplied) {
                    onReady()
                } else {
                    onBlocked(PREFS_FAILED_MESSAGE)
                }
            }
        }
    }

    /**
     * Loads [url] only when it cannot leak: direct profiles load normally;
     * proxy profiles wait for the extension handshake ack and the
     * anti-leak prefs gate, and do not load at all if either fails.
     */
    private fun loadUriFailClosed(
        session: GeckoSession,
        contextId: String,
        url: String,
        requiresProxy: Boolean,
        stillValid: () -> Boolean = { true }
    ) {
        // Register the pending load (and push its rules sync) BEFORE the
        // gates, so the ack we wait for covers this exact load.
        proxyBridge.expectLoad(contextId, url)
        if (!requiresProxy) {
            session.loadUri(url)
            return
        }
        whenProxyRoutingReady(
            onReady = {
                if (stillValid()) session.loadUri(url)
            },
            onBlocked = { message ->
                if (stillValid()) listener.onProxyError(message)
            }
        )
    }

    /**
     * Restaura el estado guardado de una pestaña dormida solo cuando no
     * puede filtrar: registrar la carga pendiente y esperar los mismos
     * gates que una carga normal. Si un gate bloquea, no se restaura
     * nada y la pestaña queda viva en blanco con el aviso, igual que
     * una carga bloqueada.
     */
    private fun restoreStateFailClosed(
        session: GeckoSession,
        contextId: String,
        url: String,
        sessionState: GeckoSession.SessionState,
        requiresProxy: Boolean,
        stillValid: () -> Boolean
    ) {
        proxyBridge.expectLoad(contextId, url)
        if (!requiresProxy) {
            session.restoreState(sessionState)
            return
        }
        whenProxyRoutingReady(
            onReady = {
                if (stillValid()) session.restoreState(sessionState)
            },
            onBlocked = { message ->
                if (stillValid()) listener.onProxyError(message)
            }
        )
    }

    private fun reloadFailClosed(tabId: String) {
        val holder = liveTabs[tabId] ?: return
        val config = proxyBridge.getProxyConfig(holder.contextId)
        if (config != null && !config.requiresProxy) {
            holder.session.reload()
            return
        }
        lastKnownUrlByTab[tabId]?.let { proxyBridge.expectLoad(holder.contextId, it) }
        proxyBridge.requestSync()
        whenProxyRoutingReady(
            onReady = {
                if (liveTabs[tabId] === holder) holder.session.reload()
            },
            onBlocked = { message ->
                if (liveTabs[tabId] === holder) listener.onProxyError(message)
            }
        )
    }

    fun ensureTabSession(
        profile: TabProfileEntity,
        activityContext: Context,
        makeActive: Boolean = false
    ) {
        liveTabs[profile.id]?.let { holder ->
            holder.searchEngine = profile.toSearchEngine()
            proxyBridge.updateProfileSpec(profile)
            holder.lastUsedAtMs = System.currentTimeMillis()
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

        // Despertar una pestaña dormida: sesión nueva con su modo
        // desktop y, si Gecko entregó estado, restauración de historial
        // y scroll en vez de cargar solo la URL guardada.
        val suspended = suspendedTabs.remove(profile.id)
        val session = buildSession(
            profile,
            desktopMode = suspended?.desktopMode ?: false
        )
        addLiveTab(profile, activityContext, session)
        listener.onTabLive(profile.id)

        // Load saved URL only after proxy_router & privacy WebExtension is
        // installed; proxy profiles fail closed if installation failed.
        // Restaurar estado también carga páginas: pasa por los mismos
        // gates, nunca directo si el perfil usa proxy.
        val sessionState = suspended?.sessionState
        if (sessionState != null) {
            restoreStateFailClosed(
                session = session,
                contextId = profile.contextId,
                url = profile.currentUrl,
                sessionState = sessionState,
                requiresProxy = profile.toProxyConfig().requiresProxy,
                stillValid = { liveTabs[profile.id]?.session === session }
            )
        } else {
            loadUriFailClosed(
                session = session,
                contextId = profile.contextId,
                url = profile.currentUrl,
                requiresProxy = profile.toProxyConfig().requiresProxy,
                stillValid = { liveTabs.containsKey(profile.id) }
            )
        }
        applyVisibility()
        enforceLiveSessionLimit()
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
        attachDelegates(profile.id, profile.contextId, session)
        return session
    }

    private fun addLiveTab(
        profile: TabProfileEntity,
        activityContext: Context,
        session: GeckoSession
    ): LiveTabHolder {
        // Duplicate guard: never open a second session/GeckoView for a
        // tab that already has one. The orphaned first session kept
        // loading the same page with nobody able to close it, which is
        // what crashed the automatic child-tab path (2026-12-24).
        liveTabs[profile.id]?.let { existing ->
            Log.w(TAG, "addLiveTab: ${profile.id} ya tiene sesión viva; se reutiliza")
            return existing
        }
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
            geckoView = geckoView,
            searchEngine = profile.toSearchEngine()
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

    /** Sale del fullscreen DOM de la pestaña (botón atrás en inmersivo). */
    fun exitFullScreen(tabId: String) {
        liveTabs[tabId]?.session?.exitFullScreen()
    }

    fun setVisibleTab(tabId: String?, showGrid: Boolean) {
        currentVisibleTabId = tabId
        isGridVisible = showGrid
        if (tabId != null) {
            liveTabs[tabId]?.let { holder ->
                holder.lastUsedAtMs = System.currentTimeMillis()
                proxyBridge.setActiveContextId(holder.contextId)
            }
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
        val formatted = normalizeInputToUrl(rawInput, holder.searchEngine)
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
        navigateHistoryFailClosed(tabId) { it.goBack() }
    }

    fun goForward(tabId: String) {
        navigateHistoryFailClosed(tabId) { it.goForward() }
    }

    private fun navigateHistoryFailClosed(
        tabId: String,
        navigate: (GeckoSession) -> Unit
    ) {
        val holder = liveTabs[tabId] ?: return
        val config = proxyBridge.getProxyConfig(holder.contextId)
        if (config != null && !config.requiresProxy) {
            navigate(holder.session)
            return
        }
        // La URL destino del historial no se conoce de antemano; se
        // registra la actual como respaldo y onLoadRequest registrará
        // la destino exacta cuando Gecko la anuncie.
        lastKnownUrlByTab[tabId]?.let { proxyBridge.expectLoad(holder.contextId, it) }
        proxyBridge.requestSync()
        whenProxyRoutingReady(
            onReady = {
                if (liveTabs[tabId] === holder) navigate(holder.session)
            },
            onBlocked = { message ->
                if (liveTabs[tabId] === holder) listener.onProxyError(message)
            }
        )
    }

    fun updateProxyConfig(contextId: String, proxyConfig: ProxyConfig) {
        proxyBridge.updateProxyConfig(contextId, proxyConfig)
    }

    fun applyUpdatedProfile(updated: TabProfileEntity, reloadPage: Boolean = true) {
        val holder = liveTabs[updated.id]
        holder?.searchEngine = updated.toSearchEngine()
        if (holder == null) {
            // Dormida o nunca lanzada: actualizar reglas y olvidar el
            // estado guardado, que ya no corresponde a la nueva
            // configuración (proxy/incógnito/UA). Al despertar cargará
            // la URL guardada con el perfil nuevo.
            suspendedTabs[updated.id]?.let { suspended ->
                suspendedTabs[updated.id] = suspended.copy(sessionState = null)
            }
            proxyBridge.updateProfileSpec(updated)
            return
        }

        val incognitoChanged = holder.session.settings.usePrivateMode != updated.isIncognito
        if (incognitoChanged) {
            val targetUrl = updated.currentUrl.ifBlank { updated.toSearchEngine().homeUrl }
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
            attachDelegates(updated.id, updated.contextId, newSession)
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
        suspendedTabs[tabId]?.let { suspended ->
            // Sin sesión viva no hay nada que recargar: olvidar el
            // estado guardado y limpiar el contenedor igual que con
            // una pestaña viva, salvo hermana compartiendo contexto.
            suspendedTabs[tabId] = suspended.copy(sessionState = null)
            val siblingStillLive =
                liveTabs.values.any { it.contextId == suspended.contextId }
            if (!siblingStillLive) {
                clearContextStorageOnly(
                    suspended.contextId,
                    hasRemainingProfiles = true,
                    onGeckoCleared = onGeckoCleared
                )
            } else {
                onGeckoCleared?.invoke()
            }
            return
        }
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

    /**
     * Duerme las pestañas de fondo menos recientes hasta respetar el
     * límite de sesiones vivas. Nunca duerme la visible, una cargando
     * o una con descarga en curso.
     */
    private fun enforceLiveSessionLimit(
        maxLive: Int = TabSuspensionPolicy.MAX_LIVE_SESSIONS,
        extraProtectedTabId: String? = null
    ) {
        val infos = liveTabs.values.map { holder ->
            TabSuspensionPolicy.LiveTabInfo(
                tabId = holder.tabId,
                lastUsedAtMs = holder.lastUsedAtMs,
                isProtected = holder.tabId == currentVisibleTabId ||
                    holder.tabId == extraProtectedTabId ||
                    holder.isLoading ||
                    holder.downloadsInFlight > 0
            )
        }
        TabSuspensionPolicy.tabsToSuspend(infos, maxLive)
            .forEach { suspendTab(it) }
    }

    /**
     * Presión de memoria de Android: dormir pestañas de fondo según el
     * nivel (presión alta deja solo la visible). Los perfiles
     * archivados ya duermen en disco; esto solo toca sesiones vivas.
     */
    fun onTrimMemory(level: Int) {
        val target = TabSuspensionPolicy.targetLiveSessionsForTrimLevel(level)
            ?: return
        enforceLiveSessionLimit(maxLive = target)
    }

    /**
     * Duerme una pestaña activa: guarda su estado de sesión en memoria,
     * cierra la sesión y desregistra del bridge SIN borrar reglas ni
     * almacenamiento de su contenedor. Si una hermana comparte
     * contextId, unregisterSession ya preserva reglas y bindings
     * mientras la hermana siga viva. La pestaña sigue activa para el
     * límite de 10; al seleccionarla, ensureTabSession la despierta.
     */
    private fun suspendTab(tabId: String) {
        if (tabId == currentVisibleTabId) return
        val holder = liveTabs.remove(tabId) ?: return
        suspendedTabs[tabId] = SuspendedTab(
            contextId = holder.contextId,
            sessionState = holder.latestSessionState,
            desktopMode = holder.session.settings.userAgentMode ==
                GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
        )
        proxyBridge.unregisterSession(
            holder.session,
            holder.contextId,
            wipeRules = false
        )
        containerLayout?.removeView(holder.geckoView)
        holder.geckoView.releaseSession()
        holder.session.close()
        listener.onTabSuspended(tabId)
    }

    fun closeTabSession(
        tabId: String,
        clearContextStorage: Boolean,
        hasRemainingProfiles: Boolean = true,
        onGeckoCleared: (() -> Unit)? = null
    ) {
        val suspended = suspendedTabs.remove(tabId)
        if (suspended != null) {
            listener.onTabLive(tabId)
            val siblingStillLive =
                liveTabs.values.any { it.contextId == suspended.contextId }
            if (clearContextStorage && !siblingStillLive) {
                clearContextStorageOnly(
                    suspended.contextId,
                    hasRemainingProfiles,
                    onGeckoCleared
                )
            }
            return
        }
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
        suspendedTabs.clear()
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
                            if (ready && profile.toProxyConfig().requiresProxy) {
                                whenAntiLeakPrefsReady { prefsApplied ->
                                    if (!cont.isActive) return@whenAntiLeakPrefsReady
                                    if (prefsApplied) {
                                        probeSession.loadUri("https://checkmyip.com/es")
                                    } else {
                                        cont.resume(
                                            Result.failure(
                                                IllegalStateException(PREFS_FAILED_MESSAGE)
                                            )
                                        )
                                    }
                                }
                            } else if (ready) {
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

    private fun attachDelegates(tabId: String, contextId: String, session: GeckoSession) {
        session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession,
                url: String?,
                perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>,
                hasUserGesture: Boolean
            ) {
                if (!url.isNullOrBlank() && url != "about:blank") {
                    lastKnownUrlByTab[tabId] = url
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
                // Atribución exacta de esta navegación a su contenedor:
                // los clics en enlaces y las redirecciones no pasan por
                // loadUriFailClosed, y sin registro dependían de que el
                // vínculo tabId/cookieStore ya existiera en la extensión.
                val scheme = request.uri.substringBefore(':', "").lowercase()
                if (scheme == "http" || scheme == "https") {
                    lastKnownUrlByTab[tabId] = request.uri
                    proxyBridge.expectLoad(contextId, request.uri)
                }
                return GeckoResult.allow()
            }

            override fun onNewSession(
                session: GeckoSession,
                uri: String
            ): GeckoResult<GeckoSession>? {
                // Option B (Alberto, 2026-12-24): pages no longer open
                // automatic child tabs. The automatic path raced two
                // session creations for the same child in proxy
                // profiles and crashed the app, so for now a new-window
                // request loads in THIS tab instead, and child tabs
                // only open when the user picks one from the long-press
                // menu. Returning null tells Gecko the window request
                // failed (window.open() returns null to the page); the
                // navigation below is ours, through the same fail-closed
                // gate as any typed URL, never direct.
                when (newWindowAction(uri)) {
                    NewWindowAction.REFUSE_EXTERNAL -> {
                        // tel:, intent:, market:... refused instead of
                        // leaking the URL to another app that would
                        // connect direct.
                        listener.onStatusMessage(
                            "Enlace externo no abierto para no salir del contenedor."
                        )
                    }
                    NewWindowAction.REFUSE_UNSUPPORTED -> {
                        // about:blank (window.open('') + document.write),
                        // data:, blob: - not a web navigation; do not
                        // replace the current page with it.
                        listener.onStatusMessage(
                            "Ventana nueva no abierta: solo se cargan enlaces web " +
                                "en esta pestaña. Mantén presionado un enlace para " +
                                "abrirlo en una pestaña hija."
                        )
                    }
                    NewWindowAction.LOAD_IN_CURRENT_TAB -> {
                        // Fail closed: a proxy tab whose extension failed
                        // must not load direct. Still installing is fine:
                        // loadUriFailClosed waits for the ack.
                        val cfg = proxyBridge.getProxyConfigForSession(session)
                        if (cfg?.requiresProxy == true &&
                            proxyBridge.isExtensionFailed()
                        ) {
                            listener.onProxyError(
                                proxyBridge.extensionFailureMessage().ifBlank {
                                    "La extensión de proxy no está disponible. " +
                                        "El enlace no se cargó para no exponer tu IP real."
                                }
                            )
                            return null
                        }
                        // GeckoView asks not to call loadUri inside this
                        // callback, so defer to the next main-loop turn.
                        Handler(Looper.getMainLooper()).post {
                            if (liveTabs[tabId]?.session === session) {
                                lastKnownUrlByTab[tabId] = uri
                                loadUriFailClosed(
                                    session = session,
                                    contextId = contextId,
                                    url = uri,
                                    // Unknown config = assume proxy, like
                                    // loadUrl: waiting on the gate can only
                                    // block, never leak.
                                    requiresProxy = cfg?.requiresProxy ?: true,
                                    stillValid = {
                                        liveTabs[tabId]?.session === session
                                    }
                                )
                            }
                        }
                    }
                }
                return null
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

            override fun onContextMenu(
                session: GeckoSession,
                screenX: Int,
                screenY: Int,
                element: GeckoSession.ContentDelegate.ContextElement
            ) {
                // Gecko fires this only for links and (nested) media, so
                // native text selection is untouched. Anything without a
                // link or image target gets no menu.
                val linkUri = element.linkUri?.takeIf { it.isNotBlank() }
                val imageUri = element.srcUri?.takeIf {
                    it.isNotBlank() &&
                        element.type == GeckoSession.ContentDelegate.ContextElement.TYPE_IMAGE
                }
                if (linkUri == null && imageUri == null) return
                listener.onContextMenuRequest(
                    ContextMenuRequest(
                        tabId = tabId,
                        linkUri = linkUri,
                        imageUri = imageUri,
                        pageUri = element.baseUri
                    )
                )
            }

            override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
                listener.onFullScreenChanged(tabId, fullScreen)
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
                liveTabs[tabId]?.takeIf { it.session === session }
                    ?.isLoading = true
                listener.onProgressChanged(tabId, 10, true)
            }

            override fun onProgressChange(session: GeckoSession, progress: Int) {
                listener.onProgressChanged(tabId, progress, progress in 1..99)
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                liveTabs[tabId]?.takeIf { it.session === session }
                    ?.isLoading = false
                listener.onProgressChanged(tabId, 100, false)
                // Una pestaña que estaba cargando estaba protegida; al
                // terminar puede ser la que sobre del límite.
                enforceLiveSessionLimit()
            }

            override fun onSessionStateChange(
                session: GeckoSession,
                sessionState: GeckoSession.SessionState
            ) {
                // Último estado conocido (historial/scroll/formularios)
                // para poder dormir la pestaña sin perderlo. Solo en
                // memoria: nunca se escribe a disco.
                liveTabs[tabId]?.takeIf { it.session === session }
                    ?.latestSessionState = sessionState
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
                if (isProxyChallenge) {
                    // Credenciales del proxy del perfil: flujo existente,
                    // nunca se muestran ni se mezclan con las del sitio.
                    return if (cfg != null && cfg.username.isNotBlank()) {
                        GeckoResult.fromValue(prompt.confirm(cfg.username, cfg.password))
                    } else {
                        GeckoResult.fromValue(prompt.dismiss())
                    }
                }
                // Basic Auth del sitio (HTTP 401): diálogo usuario/
                // contraseña con el host visible. La contraseña no se
                // guarda en disco; cancelar no autentica.
                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                listener.onWebPrompt(WebPromptRequest.Auth(prompt, result))
                return result
            }
        }

        // Permisos de sitio: ubicación, notificaciones, cámara, micrófono.
        // Deny-by-default y memoria por contenedor+origen (la revisa la
        // Activity antes de mostrar el diálogo).
        session.permissionDelegate = object : GeckoSession.PermissionDelegate {
            override fun onAndroidPermissionsRequest(
                session: GeckoSession,
                permissions: Array<String>?,
                callback: GeckoSession.PermissionDelegate.Callback
            ) {
                val requested = permissions?.filter { it.isNotBlank() }
                    ?.toTypedArray() ?: emptyArray()
                if (requested.isEmpty()) {
                    callback.grant()
                    return
                }
                listener.onAndroidPermissionsRequest(requested, callback)
            }

            override fun onContentPermissionRequest(
                session: GeckoSession,
                perm: GeckoSession.PermissionDelegate.ContentPermission
            ): GeckoResult<Int> {
                val valueAllow =
                    GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
                val valueDeny =
                    GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
                return when (SitePermissionRules.contentAction(perm.permission)) {
                    ContentPermissionAction.ALLOW_SILENT ->
                        GeckoResult.fromValue(valueAllow)
                    ContentPermissionAction.DENY_SILENT ->
                        GeckoResult.fromValue(valueDeny)
                    ContentPermissionAction.PROMPT -> {
                        val kind = SitePermissionRules
                            .kindForContentPermission(perm.permission)
                        val origin = SitePermissionRules.originOf(perm.uri)
                        if (kind == null || origin == null) {
                            GeckoResult.fromValue(valueDeny)
                        } else {
                            val result = GeckoResult<Int>()
                            listener.onSitePermissionRequest(
                                SitePermissionRequest(
                                    tabId = tabId,
                                    contextId = contextId,
                                    origin = origin,
                                    kinds = listOf(kind)
                                ) { allowed, _ ->
                                    result.complete(
                                        if (allowed) valueAllow else valueDeny
                                    )
                                }
                            )
                            result
                        }
                    }
                }
            }

            override fun onMediaPermissionRequest(
                session: GeckoSession,
                uri: String,
                video: Array<GeckoSession.PermissionDelegate.MediaSource>?,
                audio: Array<GeckoSession.PermissionDelegate.MediaSource>?,
                callback: GeckoSession.PermissionDelegate.MediaCallback
            ) {
                val videoSources = video?.toList().orEmpty()
                val audioSources = audio?.toList().orEmpty()
                // Captura de pantalla no se ofrece: solo cámara/micrófono.
                val cameraSource = videoSources.firstOrNull {
                    it.source ==
                        GeckoSession.PermissionDelegate.MediaSource.SOURCE_CAMERA
                }
                val micSource = audioSources.firstOrNull {
                    it.source ==
                        GeckoSession.PermissionDelegate.MediaSource.SOURCE_MICROPHONE
                }
                val kinds = buildList {
                    if (cameraSource != null) add(SitePermissionKind.CAMERA)
                    if (micSource != null) add(SitePermissionKind.MICROPHONE)
                }
                val origin = SitePermissionRules.originOf(uri)
                if (kinds.isEmpty() || origin == null) {
                    callback.reject()
                    return
                }
                listener.onSitePermissionRequest(
                    SitePermissionRequest(
                        tabId = tabId,
                        contextId = contextId,
                        origin = origin,
                        kinds = kinds
                    ) { allowed, _ ->
                        if (allowed) {
                            callback.grant(cameraSource, micSource)
                        } else {
                            callback.reject()
                        }
                    }
                )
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
        liveTabs[tabId]?.let { it.downloadsInFlight++ }
        thread(name = "vaulttab-download", isDaemon = true) {
            val savedLabel = runCatching {
                saveDownloadBody(body, fileName, contentType)
            }.onFailure { error ->
                Log.e(TAG, "Download save failed for tab $tabId", error)
            }.getOrNull()
            runCatching { body.close() }
            // La descarga ya trajo su cuerpo por la sesión; al terminar
            // de guardarse, la pestaña vuelve a poder dormirse.
            Handler(Looper.getMainLooper()).post {
                liveTabs[tabId]?.let {
                    it.downloadsInFlight = (it.downloadsInFlight - 1)
                        .coerceAtLeast(0)
                }
            }
            listener.onStatusMessage(
                if (savedLabel != null) {
                    "Descarga guardada: $savedLabel"
                } else {
                    "No se pudo guardar la descarga $fileName."
                }
            )
        }
    }

    /**
     * "Guardar imagen" from the context menu. The bytes are obtained
     * without ever leaving the tab's container routing: a data: URI is
     * decoded locally, an http(s) image is fetched through the
     * profile's proxy socket (see ProxyResourceFetcher), and anything
     * else (blob:, external schemes) is refused with a notice instead
     * of downloading direct. Saved via the same Downloads path as
     * onExternalResponse downloads.
     */
    fun saveImage(tabId: String, imageUri: String, pageUri: String?) {
        val holder = liveTabs[tabId]
        if (holder == null) {
            listener.onStatusMessage("La pestaña ya no está abierta; imagen no guardada.")
            return
        }
        when (imageSaveMode(imageUri)) {
            ImageSaveMode.BLOCKED -> {
                listener.onStatusMessage(
                    "Esta imagen no se puede guardar sin salir del contenedor."
                )
                return
            }
            ImageSaveMode.DECODE_DATA_URI -> {
                thread(name = "vaulttab-image-save", isDaemon = true) {
                    val savedLabel = runCatching {
                        val (bytes, contentType) = decodeDataUri(imageUri)
                        val fileName = downloadFileName(null, null, contentType)
                        saveDownloadBody(bytes.inputStream(), fileName, contentType)
                    }.onFailure { error ->
                        Log.e(TAG, "Data URI image save failed for tab $tabId", error)
                    }.getOrNull()
                    listener.onStatusMessage(
                        if (savedLabel != null) {
                            "Imagen guardada: $savedLabel"
                        } else {
                            "No se pudo guardar la imagen."
                        }
                    )
                }
            }
            ImageSaveMode.FETCH_VIA_PROXY -> {
                val config = proxyBridge.getProxyConfig(holder.contextId)
                if (config == null) {
                    // Unknown routing must never become a direct fetch.
                    listener.onStatusMessage(
                        "No se conoce la ruta de proxy de esta pestaña; imagen no guardada."
                    )
                    return
                }
                listener.onStatusMessage("Guardando imagen…")
                thread(name = "vaulttab-image-save", isDaemon = true) {
                    val result = runCatching {
                        val fetched = ProxyResourceFetcher.fetch(config, imageUri, pageUri)
                        val contentType = fetched.contentType
                            ?.substringBefore(';')?.trim()?.lowercase()
                        if (contentType != null && !contentType.startsWith("image/")) {
                            // Likely a login/error page: no cookies are sent
                            // with this fetch, and we never retry direct.
                            throw IllegalStateException(
                                "El servidor no devolvió una imagen " +
                                    "(quizá requiere sesión iniciada)."
                            )
                        }
                        val fileName = downloadFileName(null, fetched.finalUri, contentType)
                        saveDownloadBody(
                            fetched.bytes.inputStream(), fileName, contentType
                        )
                    }
                    result.onFailure { error ->
                        Log.e(TAG, "Image save failed for tab $tabId", error)
                    }
                    val savedLabel = result.getOrNull()
                    listener.onStatusMessage(
                        if (savedLabel != null) {
                            "Imagen guardada: $savedLabel"
                        } else {
                            result.exceptionOrNull()?.message
                                ?: "No se pudo guardar la imagen."
                        }
                    )
                }
            }
        }
    }

    private fun decodeDataUri(uri: String): Pair<ByteArray, String?> {
        val comma = uri.indexOf(',')
        require(comma > 0) { "data: URI sin datos" }
        val meta = uri.substring(5, comma)
        val contentType = meta.substringBefore(';').trim()
            .takeIf { it.isNotBlank() } ?: "image/png"
        val payload = uri.substring(comma + 1)
        val bytes = if (meta.contains("base64", ignoreCase = true)) {
            android.util.Base64.decode(payload, android.util.Base64.DEFAULT)
        } else {
            java.net.URLDecoder.decode(payload, "UTF-8").toByteArray(Charsets.UTF_8)
        }
        require(bytes.isNotEmpty()) { "data: URI vacía" }
        return bytes to contentType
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

    /** Última URL conocida por pestaña, para atribuir recargas e historial. */
    private val lastKnownUrlByTab = HashMap<String, String>()
}






