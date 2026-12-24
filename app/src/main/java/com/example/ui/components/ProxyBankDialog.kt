package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.ProxyBankRules
import com.example.data.ProxyConfig
import com.example.data.ProxyType
import com.example.data.SavedProxyEntity
import com.example.ui.theme.AmberProxy
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CyberTeal
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.HighestContainer
import com.example.ui.theme.MidnightSurface
import com.example.ui.theme.SlateTextMuted
import com.example.ui.theme.SlateTextPrimary
import com.example.ui.theme.SlateTextSecondary

private enum class ProxyBankMode { LIST, ADD, EDIT, IMPORT }

/**
 * Banco de proxies: listar/buscar, agregar, editar, borrar e importar en
 * bloque pegando texto, con vista previa antes de confirmar. Exportar
 * copia el banco como texto solo tras aviso de que contiene credenciales.
 * La contraseña nunca se muestra en la lista.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProxyBankDialog(
    entries: List<SavedProxyEntity>,
    onDismiss: () -> Unit,
    onSave: (entry: SavedProxyEntity, isEdit: Boolean) -> Unit,
    onDelete: (SavedProxyEntity) -> Unit,
    onImport: (List<SavedProxyEntity>) -> Unit,
    onCopyExport: (String) -> Unit
) {
    var mode by remember { mutableStateOf(ProxyBankMode.LIST) }
    var editing by remember { mutableStateOf<SavedProxyEntity?>(null) }
    var deleting by remember { mutableStateOf<SavedProxyEntity?>(null) }
    var confirmingExport by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }

    deleting?.let { entry ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            containerColor = MidnightSurface,
            title = { Text("Borrar del banco", color = SlateTextPrimary) },
            text = {
                Text(
                    "Se borra \"${entry.displayLabel()}\" del banco. " +
                        "Los perfiles que ya usan este proxy no se tocan.",
                    color = SlateTextSecondary
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleting = null
                        onDelete(entry)
                    },
                    modifier = Modifier.testTag("proxy_bank_delete_confirm")
                ) { Text("Borrar", color = CoralAlert) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text("Cancelar") }
            }
        )
    }

    if (confirmingExport) {
        AlertDialog(
            onDismissRequest = { confirmingExport = false },
            containerColor = MidnightSurface,
            title = { Text("Exportar banco", color = SlateTextPrimary) },
            text = {
                Text(
                    "El texto copiado contiene las credenciales de tus " +
                        "proxies (usuario y contraseña). Pégalo solo donde " +
                        "confíes.",
                    color = SlateTextSecondary
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingExport = false
                        onCopyExport(ProxyBankRules.exportText(entries))
                    },
                    modifier = Modifier.testTag("proxy_bank_export_confirm")
                ) { Text("Copiar de todos modos") }
            },
            dismissButton = {
                TextButton(onClick = { confirmingExport = false }) {
                    Text("Cancelar")
                }
            }
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MidnightSurface,
        titleContentColor = SlateTextPrimary,
        textContentColor = SlateTextSecondary,
        title = {
            Text(
                when (mode) {
                    ProxyBankMode.LIST -> "Banco de proxies (${entries.size})"
                    ProxyBankMode.ADD -> "Agregar proxy"
                    ProxyBankMode.EDIT -> "Editar proxy"
                    ProxyBankMode.IMPORT -> "Importar proxies"
                }
            )
        },
        text = {
            when (mode) {
                ProxyBankMode.LIST -> {
                    val filtered = entries.filter { entry ->
                        search.isBlank() ||
                            entry.displayLabel().contains(search, ignoreCase = true) ||
                            entry.host.contains(search, ignoreCase = true) ||
                            entry.username.contains(search, ignoreCase = true)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = search,
                            onValueChange = { search = it },
                            label = { Text("Buscar") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("proxy_bank_search")
                        )
                        if (filtered.isEmpty()) {
                            Text(
                                if (entries.isEmpty()) {
                                    "El banco está vacío. Agrega uno o importa " +
                                        "varios pegando texto."
                                } else {
                                    "Ningún proxy coincide con la búsqueda."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = SlateTextMuted
                            )
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 320.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                items(filtered, key = { it.id }) { entry ->
                                    ProxyBankRow(
                                        entry = entry,
                                        onEdit = {
                                            editing = entry
                                            mode = ProxyBankMode.EDIT
                                        },
                                        onDelete = { deleting = entry }
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { mode = ProxyBankMode.ADD },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("proxy_bank_add_button")
                            ) {
                                Icon(
                                    Icons.Rounded.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Agregar")
                            }
                            OutlinedButton(
                                onClick = { mode = ProxyBankMode.IMPORT },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("proxy_bank_import_button")
                            ) {
                                Icon(
                                    Icons.Rounded.FileUpload,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Importar")
                            }
                        }
                        if (entries.isNotEmpty()) {
                            OutlinedButton(
                                onClick = { confirmingExport = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("proxy_bank_export_button")
                            ) {
                                Icon(
                                    Icons.Rounded.ContentCopy,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Exportar como texto")
                            }
                        }
                    }
                }
                ProxyBankMode.ADD, ProxyBankMode.EDIT -> {
                    ProxyBankEntryForm(
                        initial = if (mode == ProxyBankMode.EDIT) editing else null,
                        onCancel = { mode = ProxyBankMode.LIST },
                        onSave = { entry ->
                            onSave(entry, mode == ProxyBankMode.EDIT)
                            mode = ProxyBankMode.LIST
                        }
                    )
                }
                ProxyBankMode.IMPORT -> {
                    ProxyBankImportForm(
                        existing = entries,
                        onCancel = { mode = ProxyBankMode.LIST },
                        onImport = { valid ->
                            onImport(valid)
                            mode = ProxyBankMode.LIST
                        }
                    )
                }
            }
        },
        confirmButton = {
            if (mode == ProxyBankMode.LIST) {
                TextButton(onClick = onDismiss) { Text("Cerrar") }
            }
        }
    )
}

@Composable
private fun ProxyBankRow(
    entry: SavedProxyEntity,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = HighestContainer,
        border = BorderStroke(1.dp, HairlineBorder.copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.displayLabel(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = SlateTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val creds = when {
                    entry.username.isNotBlank() && entry.password.isNotBlank() ->
                        " · ${entry.username} · ••••"
                    entry.username.isNotBlank() -> " · ${entry.username}"
                    else -> ""
                }
                Text(
                    text = "${ProxyType.fromString(entry.proxyType).displayName} " +
                        "${entry.host}:${entry.port}$creds",
                    style = MaterialTheme.typography.labelSmall,
                    color = SlateTextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Rounded.Edit,
                    contentDescription = "Editar",
                    tint = SlateTextSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Rounded.DeleteOutline,
                    contentDescription = "Borrar",
                    tint = CoralAlert,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProxyBankEntryForm(
    initial: SavedProxyEntity?,
    onCancel: () -> Unit,
    onSave: (SavedProxyEntity) -> Unit
) {
    var label by remember(initial?.id) { mutableStateOf(initial?.label ?: "") }
    var type by remember(initial?.id) {
        mutableStateOf(
            initial?.let { ProxyType.fromString(it.proxyType) } ?: ProxyType.HTTP
        )
    }
    var host by remember(initial?.id) { mutableStateOf(initial?.host ?: "") }
    var portText by remember(initial?.id) {
        mutableStateOf(initial?.port?.takeIf { it > 0 }?.toString() ?: "")
    }
    var username by remember(initial?.id) { mutableStateOf(initial?.username ?: "") }
    var password by remember(initial?.id) { mutableStateOf(initial?.password ?: "") }
    var showPassword by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedTextField(
            value = label,
            onValueChange = { label = it },
            label = { Text("Nombre (opcional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ProxyType.entries.filter { it != ProxyType.DIRECT }.forEach { candidate ->
                FilterChip(
                    selected = type == candidate,
                    onClick = { type = candidate },
                    label = { Text(candidate.displayName) },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = HighestContainer,
                        labelColor = SlateTextSecondary,
                        selectedContainerColor = AmberProxy.copy(alpha = 0.2f),
                        selectedLabelColor = AmberProxy
                    )
                )
            }
        }
        Row(modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = host,
                onValueChange = { host = it; error = null },
                label = { Text("Host / IP") },
                singleLine = true,
                modifier = Modifier
                    .weight(1.6f)
                    .testTag("proxy_bank_host")
            )
            Spacer(modifier = Modifier.width(8.dp))
            OutlinedTextField(
                value = portText,
                onValueChange = { input ->
                    if (input.all { it.isDigit() } && input.length <= 5) {
                        portText = input
                        error = null
                    }
                },
                label = { Text("Puerto") },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("proxy_bank_port")
            )
        }
        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text("Usuario (opcional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Contraseña (opcional)") },
            singleLine = true,
            visualTransformation = if (showPassword) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            trailingIcon = {
                IconButton(onClick = { showPassword = !showPassword }) {
                    Icon(
                        imageVector = if (showPassword) {
                            Icons.Rounded.VisibilityOff
                        } else {
                            Icons.Rounded.Visibility
                        },
                        contentDescription = null,
                        tint = SlateTextMuted
                    )
                }
            },
            modifier = Modifier.fillMaxWidth()
        )
        error?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = CoralAlert)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(onClick = onCancel) { Text("Cancelar") }
            Spacer(modifier = Modifier.width(8.dp))
            Button(
                onClick = {
                    val parsed = ProxyConfig.parseInput(
                        selectedType = type,
                        rawHost = host,
                        rawPortText = portText,
                        rawUsername = username,
                        rawPassword = password
                    ).getOrElse { err ->
                        error = err.message ?: "Proxy inválido."
                        return@Button
                    }
                    onSave(
                        SavedProxyEntity(
                            id = initial?.id ?: 0,
                            label = label.trim(),
                            proxyType = parsed.type.name,
                            host = parsed.host,
                            port = parsed.port,
                            username = parsed.username,
                            password = parsed.password,
                            createdAt = initial?.createdAt
                                ?: System.currentTimeMillis(),
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                },
                modifier = Modifier.testTag("proxy_bank_save_button")
            ) { Text("Guardar") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProxyBankImportForm(
    existing: List<SavedProxyEntity>,
    onCancel: () -> Unit,
    onImport: (List<SavedProxyEntity>) -> Unit
) {
    var text by remember { mutableStateOf("") }
    var defaultType by remember { mutableStateOf(ProxyType.HTTP) }
    val preview = remember(text, defaultType, existing) {
        ProxyBankRules.parseImport(text, defaultType, existing)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            "Pega un proxy por línea. Formatos: host:puerto, " +
                "host:puerto:usuario:contraseña, " +
                "usuario:contraseña@host:puerto, con http:// https:// " +
                "o socks5:// delante si quieres. El texto contiene " +
                "credenciales: pégalo solo desde una fuente confiable.",
            style = MaterialTheme.typography.bodySmall,
            color = SlateTextMuted
        )
        Text(
            "Tipo por defecto (líneas sin esquema):",
            style = MaterialTheme.typography.labelMedium,
            color = SlateTextPrimary
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ProxyType.entries.filter { it != ProxyType.DIRECT }.forEach { candidate ->
                FilterChip(
                    selected = defaultType == candidate,
                    onClick = { defaultType = candidate },
                    label = { Text(candidate.displayName) },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = HighestContainer,
                        labelColor = SlateTextSecondary,
                        selectedContainerColor = AmberProxy.copy(alpha = 0.2f),
                        selectedLabelColor = AmberProxy
                    )
                )
            }
        }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text("Proxies, uno por línea") },
            minLines = 5,
            maxLines = 10,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("proxy_bank_import_text")
        )
        if (text.isNotBlank()) {
            Text(
                "Vista previa: ${preview.valid.size} válido(s), " +
                    "${preview.duplicates} duplicado(s), " +
                    "${preview.errors.size} con error. " +
                    "Nada se guarda hasta confirmar.",
                style = MaterialTheme.typography.bodySmall,
                color = if (preview.valid.isNotEmpty()) CyberTeal else SlateTextMuted
            )
            preview.errors.take(10).forEach { error ->
                Text(
                    "Línea ${error.lineNumber}: ${error.reason}",
                    style = MaterialTheme.typography.labelSmall,
                    color = CoralAlert
                )
            }
            if (preview.errors.size > 10) {
                Text(
                    "…y ${preview.errors.size - 10} error(es) más.",
                    style = MaterialTheme.typography.labelSmall,
                    color = CoralAlert
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(onClick = onCancel) { Text("Cancelar") }
            Spacer(modifier = Modifier.width(8.dp))
            Button(
                onClick = { onImport(preview.valid) },
                enabled = preview.valid.isNotEmpty(),
                modifier = Modifier.testTag("proxy_bank_import_confirm")
            ) { Text("Importar ${preview.valid.size}") }
        }
    }
}

/**
 * Selector para crear/editar perfil: elegir rellena el formulario,
 * no guarda el perfil.
 */
@Composable
fun ProxyBankPickerDialog(
    entries: List<SavedProxyEntity>,
    onDismiss: () -> Unit,
    onSelect: (SavedProxyEntity) -> Unit
) {
    var search by remember { mutableStateOf("") }
    val filtered = entries.filter { entry ->
        search.isBlank() ||
            entry.displayLabel().contains(search, ignoreCase = true) ||
            entry.host.contains(search, ignoreCase = true)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MidnightSurface,
        titleContentColor = SlateTextPrimary,
        textContentColor = SlateTextSecondary,
        title = { Text("Seleccionar del banco (${entries.size} disp.)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = { Text("Buscar") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("proxy_bank_picker_search")
                )
                if (filtered.isEmpty()) {
                    Text(
                        "No hay proxies en el banco. Agrégalos desde " +
                            "Banco de proxies en el menú.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateTextMuted
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(filtered, key = { it.id }) { entry ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = HighestContainer,
                                border = BorderStroke(
                                    1.dp,
                                    HairlineBorder.copy(alpha = 0.6f)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(entry) }
                                    .testTag("proxy_bank_picker_item_${entry.id}")
                            ) {
                                Column(
                                    modifier = Modifier.padding(
                                        horizontal = 10.dp,
                                        vertical = 8.dp
                                    )
                                ) {
                                    Text(
                                        text = entry.displayLabel(),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = SlateTextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${ProxyType.fromString(entry.proxyType).displayName} " +
                                            "${entry.host}:${entry.port}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = SlateTextMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        }
    )
}
