package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.browser.SitePermissionRequest
import com.example.ui.theme.ChromeBlue
import com.example.ui.theme.MidnightSurface
import com.example.ui.theme.OnChromeBlue
import com.example.ui.theme.SlateTextPrimary
import com.example.ui.theme.SlateTextSecondary

/**
 * Prompt de permiso de sitio: Permitir una vez / Permitir siempre /
 * Bloquear. Cerrar sin elegir deniega sin recordar (deny-by-default).
 * "Siempre" y "Bloquear" se recuerdan solo para este contenedor y este
 * origen; otros perfiles vuelven a preguntar.
 */
@Composable
fun SitePermissionDialog(
    request: SitePermissionRequest,
    onDecision: (request: SitePermissionRequest, allowed: Boolean, remember: Boolean) -> Unit
) {
    AlertDialog(
        onDismissRequest = {
            onDecision(request, false, false)
        },
        containerColor = MidnightSurface,
        titleContentColor = SlateTextPrimary,
        textContentColor = SlateTextSecondary,
        title = {
            Text(
                "Permiso del sitio",
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "${request.host} quiere usar ${request.kindsLabel}.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    "La decisión se recuerda solo para este contenedor. " +
                        "Otros perfiles volverán a preguntar.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                TextButton(
                    onClick = { onDecision(request, false, true) }
                ) {
                    Text("Bloquear", color = SlateTextSecondary)
                }
                TextButton(
                    onClick = { onDecision(request, true, false) }
                ) {
                    Text("Una vez", color = SlateTextSecondary)
                }
                Button(
                    onClick = { onDecision(request, true, true) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ChromeBlue,
                        contentColor = OnChromeBlue
                    )
                ) {
                    Text("Permitir siempre")
                }
            }
        }
    )
}
