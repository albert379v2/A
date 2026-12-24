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
}
