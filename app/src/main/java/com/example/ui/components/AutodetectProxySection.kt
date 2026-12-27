package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.browser.DetectedProxyExit
import com.example.browser.IpQualityClient
import com.example.data.ProxyConfig
import com.example.data.ProxyType
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CyberTeal
import kotlinx.coroutines.launch

/**
 * "Autodetectar desde el proxy" button for the profile forms. It queries the
 * exit through the proxy currently typed in the form and hands the result to
 * [onDetected] so the form fills its timezone/locale fields; it never saves
 * anything by itself. With an incomplete proxy it warns without connecting,
 * and it is only shown for non-direct profiles by the callers.
 *
 * [onParsedProxy] lets the form normalize its fields from the parsed input,
 * same as the "Probar proxy" button does.
 */
@Composable
fun AutodetectProxySection(
    proxyType: ProxyType,
    host: String,
    portText: String,
    username: String,
    password: String,
    testTag: String,
    onParsedProxy: (ProxyConfig) -> Unit,
    onDetected: (DetectedProxyExit) -> String,
    // Al cambiar a un valor > 0 se autodetecta solo (p. ej. al elegir el
    // proxy del banco): rellena zona/idioma para revisar, sin guardar.
    autoTriggerKey: Int = 0
) {
    val scope = rememberCoroutineScope()
    var detecting by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf<String?>(null) }
    var resultOk by remember { mutableStateOf(false) }

    fun detect() {
            val parsed = ProxyConfig.parseInput(
                selectedType = proxyType,
                rawHost = host,
                rawPortText = portText,
                rawUsername = username,
                rawPassword = password
            ).getOrElse { err ->
                resultOk = false
                resultMessage = (err.message ?: "Proxy inválido.") +
                    " No se hizo ninguna conexión."
                return
            }
            onParsedProxy(parsed)
            detecting = true
            resultMessage = null
            scope.launch {
                val result = IpQualityClient.fetchExit(parsed)
                detecting = false
                result.fold(
                    onSuccess = { detected ->
                        resultOk = true
                        resultMessage = onDetected(detected)
                    },
                    onFailure = { err ->
                        resultOk = false
                        resultMessage = (err.message
                            ?: "No se pudo consultar la salida por el proxy.") +
                            " Ningún campo se modificó."
                    }
                )
            }
    }

    LaunchedEffect(autoTriggerKey) {
        if (autoTriggerKey > 0) detect()
    }

    OutlinedButton(
        onClick = { detect() },
        enabled = !detecting,
        border = BorderStroke(1.dp, CyberTeal.copy(alpha = 0.6f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
    ) {
        if (detecting) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = CyberTeal
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text("Consultando la salida por el proxy…", color = CyberTeal)
        } else {
            Icon(
                imageVector = Icons.Rounded.Refresh,
                contentDescription = null,
                tint = CyberTeal,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text("Autodetectar desde el proxy", color = CyberTeal)
        }
    }

    resultMessage?.let { message ->
        val accent = if (resultOk) CyberTeal else CoralAlert
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = accent.copy(alpha = 0.12f),
            border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (resultOk) {
                        Icons.Rounded.CheckCircle
                    } else {
                        Icons.Rounded.ErrorOutline
                    },
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = accent
                )
            }
        }
    }
}
