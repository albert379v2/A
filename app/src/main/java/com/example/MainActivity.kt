package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.browser.ContextMenuRequest
import com.example.browser.GeckoEngineManager
import com.example.browser.TabSessionListener
import com.example.browser.WebPromptRequest
import com.example.ui.BrowserViewModel
import com.example.ui.theme.VaultTabTheme

class MainActivity : ComponentActivity() {

    private val viewModel: BrowserViewModel by viewModels()
    private lateinit var engineManager: GeckoEngineManager
    private val webPromptQueue = mutableStateListOf<WebPromptRequest>()
    private val contextMenuQueue = mutableStateListOf<ContextMenuRequest>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(0xFF202124.toInt()),
            navigationBarStyle = SystemBarStyle.dark(0xFF17171A.toInt())
        )

        engineManager = GeckoEngineManager(
            context = applicationContext,
            listener = object : TabSessionListener {
                override fun onLocationChanged(tabId: String, url: String) {
                    viewModel.onLocationChanged(tabId, url)
                }

                override fun onTitleChanged(tabId: String, title: String) {
                    viewModel.onTitleChanged(tabId, title)
                }

                override fun onProgressChanged(tabId: String, progress: Int, isLoading: Boolean) {
                    viewModel.onProgressChanged(tabId, progress, isLoading)
                }

                override fun onNavigationCapabilitiesChanged(
                    tabId: String,
                    canGoBack: Boolean,
                    canGoForward: Boolean
                ) {
                    viewModel.onNavigationCapabilitiesChanged(tabId, canGoBack, canGoForward)
                }

                override fun onSessionCrashed(tabId: String) {
                    engineManager.reload(tabId)
                }

                override fun onWebPrompt(request: WebPromptRequest) {
                    runOnUiThread {
                        webPromptQueue.add(request)
                    }
                }

                override fun onProxyError(message: String) {
                    runOnUiThread {
                        viewModel.showStatusMessage(message)
                    }
                }

                override fun onNewSessionRequested(
                    sourceTabId: String,
                    uri: String,
                    result: org.mozilla.geckoview.GeckoResult<org.mozilla.geckoview.GeckoSession>
                ) {
                    // target="_blank" / window.open(): create a child tab
                    // sharing the source profile (context + proxy) and hand
                    // Gecko a fresh session for it. On refusal (tab limit)
                    // complete with null so nothing loads elsewhere.
                    viewModel.openChildTab(sourceTabId, uri) { child ->
                        if (child == null) {
                            result.complete(null)
                        } else {
                            engineManager.createWindowSession(child, sourceTabId, this@MainActivity, uri, result)
                        }
                    }
                }

                override fun onContextMenuRequest(request: ContextMenuRequest) {
                    runOnUiThread {
                        contextMenuQueue.add(request)
                    }
                }

                override fun onStatusMessage(message: String) {
                    runOnUiThread {
                        viewModel.showStatusMessage(message)
                    }
                }
            }
        )

        setContent {
            VaultTabTheme {
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                val activeWebPrompt = webPromptQueue.firstOrNull()
                val activeContextMenu = contextMenuQueue.firstOrNull()
                VaultBrowserRoot(
                    uiState = uiState,
                    engineManager = engineManager,
                    activity = this,
                    viewModel = viewModel,
                    activeWebPrompt = activeWebPrompt,
                    onWebPromptFinished = { prompt ->
                        webPromptQueue.remove(prompt)
                    },
                    activeContextMenu = activeContextMenu,
                    onContextMenuFinished = { request ->
                        contextMenuQueue.remove(request)
                    }
                )
            }
        }
    }

    override fun onDestroy() {
        webPromptQueue.forEach { it.dismiss() }
        webPromptQueue.clear()
        if (::engineManager.isInitialized) {
            engineManager.releaseAllOnDestroy()
        }
        super.onDestroy()
    }
}

