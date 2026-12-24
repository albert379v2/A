package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.example.data.FingerprintProtectionMode
import com.example.ui.theme.SlateTextPrimary
import com.example.ui.theme.SlateTextSecondary

/**
 * Selector global del modo de protección de huella. Los modos son
 * excluyentes y el cambio aplica al reiniciar la app, porque las
 * preferencias nativas de Gecko son del runtime completo. Volver a
 * "Actual" restaura exactamente el comportamiento anterior.
 */
@Composable
fun FingerprintModeDialog(
    currentMode: FingerprintProtectionMode,
    onDismiss: () -> Unit,
    onSave: (FingerprintProtectionMode) -> Unit
) {
    var selected by remember(currentMode) { mutableStateOf(currentMode) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Protección de huella") },
        text = {
            Column {
                Text(
                    text = "Elige un modo. Solo uno puede estar activo a la vez " +
                        "y el cambio se aplica al reiniciar la app por completo. " +
                        "Tus perfiles y su configuración no se borran.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = SlateTextSecondary
                )
                Spacer(modifier = Modifier.height(12.dp))
                FingerprintModeOption(
                    mode = FingerprintProtectionMode.CURRENT,
                    title = "Actual",
                    description = "La protección que ya usa VaultTab, por perfil. " +
                        "Es el modo de siempre y la forma de revertir este cambio.",
                    selected = selected,
                    onSelect = { selected = it }
                )
                FingerprintModeOption(
                    mode = FingerprintProtectionMode.NATIVE_GECKO,
                    title = "Nativo de Gecko",
                    description = "Usa la protección integrada del motor " +
                        "(privacy.fingerprintingProtection) y apaga la actual. " +
                        "Pruébala en tus sitios normales: si algo se rompe, " +
                        "vuelve a Actual y reinicia.",
                    selected = selected,
                    onSelect = { selected = it }
                )
                FingerprintModeOption(
                    mode = FingerprintProtectionMode.NONE,
                    title = "Sin protección extra",
                    description = "Ninguna de las dos. Sirve como línea base " +
                        "para comparar qué cambia con cada modo.",
                    selected = selected,
                    onSelect = { selected = it }
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(selected) },
                modifier = Modifier.testTag("fingerprint_mode_save")
            ) { Text("Guardar") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        }
    )
}

@Composable
private fun FingerprintModeOption(
    mode: FingerprintProtectionMode,
    title: String,
    description: String,
    selected: FingerprintProtectionMode,
    onSelect: (FingerprintProtectionMode) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected == mode,
                onClick = { onSelect(mode) },
                role = Role.RadioButton
            )
            .clickable { onSelect(mode) }
            .padding(vertical = 8.dp)
            .testTag("fingerprint_mode_${mode.storageValue}"),
        verticalAlignment = Alignment.Top
    ) {
        RadioButton(
            selected = selected == mode,
            onClick = { onSelect(mode) }
        )
        Column(modifier = Modifier.padding(start = 8.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = SlateTextPrimary
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = SlateTextSecondary
            )
        }
    }
}
