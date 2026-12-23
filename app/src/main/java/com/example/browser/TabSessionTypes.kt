package com.example.browser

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
