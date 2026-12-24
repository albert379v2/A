package com.example.browser

import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession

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

    /**
     * A page asked for a new window (target="_blank" / window.open()).
     * The implementer must complete [result] with a newly created session
     * bound to a child tab of [sourceTabId] (same profile/context), or
     * with null to refuse the window. Never complete it with a session
     * from a different profile: that could load direct or through
     * another tab's proxy.
     */
    fun onNewSessionRequested(
        sourceTabId: String,
        uri: String,
        result: GeckoResult<GeckoSession>
    )

    /** User-facing status (e.g. download saved), shown as a snackbar. */
    fun onStatusMessage(message: String)

    /** Long-press on a link and/or image; show the context menu. */
    fun onContextMenuRequest(request: ContextMenuRequest)

    /**
     * Gecko needs Android runtime permissions (camera, microphone,
     * location) before a site permission can work. The implementer must
     * request them and report through [callback] exactly once:
     * grant() only if every permission was granted, reject() otherwise.
     */
    fun onAndroidPermissionsRequest(
        permissions: Array<String>,
        callback: GeckoSession.PermissionDelegate.Callback
    )

    /**
     * A site asked for a permission (location, notifications, camera,
     * microphone, ...). The implementer checks the remembered decision
     * for the request's container+origin and either answers directly or
     * shows the prompt. No answer = the site waits; dismissing the
     * prompt denies (deny-by-default).
     */
    fun onSitePermissionRequest(request: SitePermissionRequest)

    /** The page entered (true) or exited (false) DOM fullscreen. */
    fun onFullScreenChanged(tabId: String, fullScreen: Boolean)

    /**
     * La pestaña se durmió para ahorrar memoria: su sesión Gecko se
     * cerró y su estado quedó en memoria. Sigue activa (no archivada)
     * y despertará al seleccionarla.
     */
    fun onTabSuspended(tabId: String) {}

    /** La pestaña tiene sesión viva otra vez (despertó o se lanzó). */
    fun onTabLive(tabId: String) {}
}
