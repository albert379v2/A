package com.example

import android.Manifest
import android.content.ComponentCallbacks2
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.browser.ContextMenuRequest
import com.example.browser.GeckoEngineManager
import com.example.browser.SitePermissionDecision
import com.example.browser.SitePermissionKind
import com.example.browser.SitePermissionRequest
import com.example.browser.SitePermissionRules
import com.example.browser.TabSessionListener
import com.example.browser.WebPromptRequest
import com.example.ui.BrowserViewModel
import com.example.ui.theme.VaultTabTheme
import kotlinx.coroutines.launch
import org.mozilla.geckoview.GeckoSession

class MainActivity : ComponentActivity() {

    private val viewModel: BrowserViewModel by viewModels()
    private lateinit var engineManager: GeckoEngineManager
    private val webPromptQueue = mutableStateListOf<WebPromptRequest>()
    private val contextMenuQueue = mutableStateListOf<ContextMenuRequest>()
    private val sitePermissionQueue = mutableStateListOf<SitePermissionRequest>()
    private var fullScreenTabId by mutableStateOf<String?>(null)

    // Peticiones de permisos Android runtime que Gecko necesita antes de
    // un permiso de sitio (cámara, micrófono, ubicación). Se procesan de
    // una en una; cada callback se completa exactamente una vez.
    private data class AndroidPermissionRequest(
        val permissions: Array<String>,
        val onResult: (Boolean) -> Unit
    )

    private val androidPermissionQueue = ArrayDeque<AndroidPermissionRequest>()
    private var androidPermissionInFlight = false

    private val androidPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val request = if (androidPermissionQueue.isEmpty()) null
            else androidPermissionQueue.removeFirst()
        androidPermissionInFlight = false
        // Concedido solo si Android concedió todo lo pedido. Denegar no
        // crashea ni reintenta en bucle: el sitio recibe el rechazo.
        request?.onResult(result.values.all { it })
        launchNextAndroidPermissionRequest()
    }

    private fun requestAndroidPermissions(
        permissions: Array<String>,
        onResult: (Boolean) -> Unit
    ) {
        val missing = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) !=
                PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            onResult(true)
            return
        }
        androidPermissionQueue.addLast(
            AndroidPermissionRequest(missing.toTypedArray(), onResult)
        )
        launchNextAndroidPermissionRequest()
    }

    private fun launchNextAndroidPermissionRequest() {
        if (androidPermissionInFlight) return
        val next = androidPermissionQueue.firstOrNull() ?: return
        androidPermissionInFlight = true
        androidPermissionLauncher.launch(next.permissions)
    }

    /**
     * ¿Están concedidos los permisos Android que necesita este permiso
     * de sitio? Ubicación acepta fina o aproximada; notificaciones solo
     * existen como permiso runtime desde Android 13.
     */
    private fun hasAndroidPermissionFor(kind: SitePermissionKind): Boolean =
        when (kind) {
            SitePermissionKind.GEOLOCATION ->
                isGranted(Manifest.permission.ACCESS_FINE_LOCATION) ||
                    isGranted(Manifest.permission.ACCESS_COARSE_LOCATION)
            SitePermissionKind.NOTIFICATIONS ->
                Build.VERSION.SDK_INT < 33 ||
                    isGranted(Manifest.permission.POST_NOTIFICATIONS)
            SitePermissionKind.CAMERA -> isGranted(Manifest.permission.CAMERA)
            SitePermissionKind.MICROPHONE ->
                isGranted(Manifest.permission.RECORD_AUDIO)
            SitePermissionKind.PERSISTENT_STORAGE,
            SitePermissionKind.XR -> true
        }

    private fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * Revisa la decisión recordada para contenedor+origen antes de
     * preguntar: permitir siempre / bloquear se aplican sin diálogo;
     * sin decisión se muestra el prompt (deny-by-default al cerrar).
     */
    private fun handleSitePermissionRequest(request: SitePermissionRequest) {
        lifecycleScope.launch {
            val stored = viewModel.storedSitePermissions(
                contextId = request.contextId,
                origin = request.origin,
                permissionKeys = request.kinds.map { it.key }
            )
            val byKind = request.kinds.associateWith { stored[it.key] }
            when (SitePermissionRules.decideAll(byKind)) {
                SitePermissionDecision.ALLOW ->
                    applySitePermissionDecision(request, allowed = true, remember = false)
                SitePermissionDecision.DENY -> request.dismiss()
                SitePermissionDecision.PROMPT -> {
                    // Gecko ya pidió el permiso Android de cámara/
                    // micrófono/ubicación antes de llegar aquí. Si el
                    // usuario lo denegó, no mostramos el prompt del
                    // sitio: concederlo no serviría de nada.
                    val androidDenied = request.kinds.any { kind ->
                        kind != SitePermissionKind.NOTIFICATIONS &&
                            !hasAndroidPermissionFor(kind)
                    }
                    if (androidDenied) {
                        viewModel.showStatusMessage(
                            "Permiso de Android denegado para ${request.host}. " +
                                "Actívalo en Ajustes de Android si quieres permitirlo."
                        )
                        request.dismiss()
                    } else {
                        sitePermissionQueue.add(request)
                    }
                }
            }
        }
    }

    /**
     * Aplica la decisión del diálogo (o la recordada). Permitir exige
     * también el permiso Android runtime (notificaciones se pide aquí);
     * si Android lo deniega, el sitio recibe rechazo y no se recuerda
     * un "permitir siempre" que no puede cumplirse.
     */
    private fun applySitePermissionDecision(
        request: SitePermissionRequest,
        allowed: Boolean,
        remember: Boolean
    ) {
        sitePermissionQueue.remove(request)
        if (!allowed) {
            if (remember) {
                viewModel.rememberSitePermissions(
                    request.contextId,
                    request.origin,
                    request.kinds.map { it.key },
                    allowed = false
                )
                request.block()
            } else {
                request.dismiss()
            }
            return
        }
        val androidPermissions = request.kinds
            .flatMap { it.androidPermissions }
            .filter { permission ->
                // Ubicación: con fina o aproximada basta; no pedir ambas.
                !(permission == Manifest.permission.ACCESS_COARSE_LOCATION &&
                    isGranted(Manifest.permission.ACCESS_FINE_LOCATION)) &&
                    !(permission == Manifest.permission.POST_NOTIFICATIONS &&
                        Build.VERSION.SDK_INT < 33)
            }
            .distinct()
            .toTypedArray()
        requestAndroidPermissions(androidPermissions) { granted ->
            runOnUiThread {
                if (granted) {
                    if (remember) {
                        viewModel.rememberSitePermissions(
                            request.contextId,
                            request.origin,
                            request.kinds.map { it.key },
                            allowed = true
                        )
                        request.allowAlways()
                    } else {
                        request.allowOnce()
                    }
                } else {
                    viewModel.showStatusMessage(
                        "Permiso de Android denegado para ${request.host}."
                    )
                    request.dismiss()
                }
            }
        }
    }

    /** Modo inmersivo real para fullscreen DOM (video). */
    private fun applyFullScreen(tabId: String, fullScreen: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (fullScreen) {
            fullScreenTabId = tabId
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else if (fullScreenTabId == tabId) {
            fullScreenTabId = null
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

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

                override fun onAndroidPermissionsRequest(
                    permissions: Array<String>,
                    callback: GeckoSession.PermissionDelegate.Callback
                ) {
                    runOnUiThread {
                        requestAndroidPermissions(permissions) { granted ->
                            if (granted) callback.grant() else callback.reject()
                        }
                    }
                }

                override fun onSitePermissionRequest(request: SitePermissionRequest) {
                    runOnUiThread {
                        handleSitePermissionRequest(request)
                    }
                }

                override fun onFullScreenChanged(tabId: String, fullScreen: Boolean) {
                    runOnUiThread {
                        applyFullScreen(tabId, fullScreen)
                    }
                }

                override fun onTabSuspended(tabId: String) {
                    runOnUiThread {
                        viewModel.onTabSuspended(tabId)
                    }
                }

                override fun onTabLive(tabId: String) {
                    runOnUiThread {
                        viewModel.onTabLive(tabId)
                    }
                }
            }
        )

        setContent {
            VaultTabTheme {
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                val activeWebPrompt = webPromptQueue.firstOrNull()
                val activeContextMenu = contextMenuQueue.firstOrNull()
                val activeSitePermission = sitePermissionQueue.firstOrNull()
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
                    },
                    activeSitePermission = activeSitePermission,
                    onSitePermissionDecision = { request, allowed, remember ->
                        applySitePermissionDecision(request, allowed, remember)
                    },
                    fullScreenTabId = fullScreenTabId
                )
            }
        }
    }

    /**
     * Presión de memoria: dormir pestañas de fondo (presión alta deja
     * solo la visible) y soltar las miniaturas en memoria. Los
     * perfiles archivados ya duermen en disco y no se tocan.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::engineManager.isInitialized) {
            engineManager.onTrimMemory(level)
        }
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            viewModel.releaseThumbnails()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        if (::engineManager.isInitialized) {
            engineManager.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        }
        viewModel.releaseThumbnails()
    }

    override fun onDestroy() {
        webPromptQueue.forEach { it.dismiss() }
        webPromptQueue.clear()
        // Permisos esperando respuesta: denegar (deny-by-default) para
        // que Gecko no quede esperando tras recrear la Activity.
        sitePermissionQueue.forEach { it.dismiss() }
        sitePermissionQueue.clear()
        if (::engineManager.isInitialized) {
            engineManager.releaseAllOnDestroy()
        }
        super.onDestroy()
    }
}
