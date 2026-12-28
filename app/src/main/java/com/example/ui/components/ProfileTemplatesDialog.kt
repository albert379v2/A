package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.BatchProxyPlan
import com.example.data.ProfileTemplateEntity
import com.example.data.ProfileTemplateRules
import com.example.data.ProxyAssignmentMode
import com.example.data.SavedProxyEntity
import com.example.ui.BatchProgressState
import com.example.ui.theme.AmberProxy
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CyberTeal
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.OnCyberTeal
import com.example.ui.theme.SlateTextMuted
import com.example.ui.theme.SlateTextPrimary
import com.example.ui.theme.SlateTextSecondary
import com.example.ui.theme.TealContainer

/**
 * Plantillas de perfil y creación en lote.
 *
 * La plantilla se guarda desde el menú ⋮ de un perfil ("Guardar como
 * plantilla") y aquí se lista, se borra y se usa: cantidad, patrón de
 * nombre con {n} y reparto de proxies del banco. Los perfiles nacen en
 * disco, sin abrirse. Si el banco no alcanza para "uno por perfil" se
 * avisa aquí y no se crea nada.
 */
@Composable
fun ProfileTemplatesDialog(
    templates: List<ProfileTemplateEntity>,
    savedProxies: List<SavedProxyEntity>,
    batchState: BatchProgressState?,
    onDismiss: () -> Unit,
    onDeleteTemplate: (ProfileTemplateEntity) -> Unit,
    onCreateBatch: (
        template: ProfileTemplateEntity,
        count: Int,
        namePattern: String,
        mode: ProxyAssignmentMode,
        sameProxy: SavedProxyEntity?,
        autodetect: Boolean
    ) -> Unit,
    onCancelBatch: () -> Unit,
    onDismissBatchResult: () -> Unit
) {
    var selected by remember { mutableStateOf<ProfileTemplateEntity?>(null) }
    var confirmingDelete by remember { mutableStateOf<ProfileTemplateEntity?>(null) }
    val running = batchState?.running == true

    AlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        title = { Text("Plantillas de perfil") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when {
                    batchState != null -> BatchProgressSection(
                        state = batchState,
                        onCancelBatch = onCancelBatch,
                        onDismissBatchResult = onDismissBatchResult
                    )
                    selected != null -> BatchFormSection(
                        template = selected!!,
                        savedProxies = savedProxies,
                        onBack = { selected = null },
                        onCreateBatch = onCreateBatch
                    )
                    templates.isEmpty() -> Text(
                        text = "Todavía no hay plantillas. Guarda una desde " +
                            "el menú ⋮ de cualquier perfil con " +
                            "«Guardar como plantilla» y luego crea varios " +
                            "perfiles de una vez desde aquí.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SlateTextSecondary
                    )
                    else -> {
                        Text(
                            text = "Elige una plantilla para crear perfiles " +
                                "en lote. Nacen en disco, sin abrirse.",
                            style = MaterialTheme.typography.bodySmall,
                            color = SlateTextSecondary
                        )
                        LazyColumn(
                            modifier = Modifier.heightIn(max = 380.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(templates, key = { it.id }) { template ->
                                TemplateRow(
                                    template = template,
                                    onUse = { selected = template },
                                    onDelete = { confirmingDelete = template }
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (!running) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("templates_close_button")
                ) { Text("Cerrar") }
            }
        }
    )

    confirmingDelete?.let { template ->
        AlertDialog(
            onDismissRequest = { confirmingDelete = null },
            title = { Text("Borrar plantilla") },
            text = {
                Text(
                    "Se borra «${template.name}». Los perfiles ya creados " +
                        "desde ella no se tocan."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteTemplate(template)
                        confirmingDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CoralAlert,
                        contentColor = OnCyberTeal
                    )
                ) { Text("Borrar") }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = null }) {
                    Text("Cancelar")
                }
            }
        )
    }
}

@Composable
private fun TemplateRow(
    template: ProfileTemplateEntity,
    onUse: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = TealContainer.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, HairlineBorder.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = template.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = SlateTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = template.summaryLabel() +
                        if (template.folderName.isNotBlank()) {
                            " · ${template.folderName}"
                        } else {
                            ""
                        },
                    style = MaterialTheme.typography.labelSmall,
                    color = SlateTextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(
                onClick = onUse,
                modifier = Modifier.testTag("template_use_${template.id}")
            ) { Text("Crear en lote") }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "Borrar plantilla",
                    tint = CoralAlert
                )
            }
        }
    }
}

@Composable
private fun BatchFormSection(
    template: ProfileTemplateEntity,
    savedProxies: List<SavedProxyEntity>,
    onBack: () -> Unit,
    onCreateBatch: (
        template: ProfileTemplateEntity,
        count: Int,
        namePattern: String,
        mode: ProxyAssignmentMode,
        sameProxy: SavedProxyEntity?,
        autodetect: Boolean
    ) -> Unit
) {
    var countText by remember(template.id) { mutableStateOf("5") }
    var pattern by remember(template.id) { mutableStateOf(template.namePattern) }
    var mode by remember(template.id) { mutableStateOf(template.assignmentMode()) }
    var sameProxyId by remember(template.id) {
        mutableStateOf(
            template.sameProxyId.takeIf { id ->
                savedProxies.any { it.id == id }
            } ?: savedProxies.firstOrNull()?.id ?: 0L
        )
    }
    var autodetect by remember(template.id) { mutableStateOf(true) }

    val count = countText.toIntOrNull() ?: 0
    val sameProxy = savedProxies.firstOrNull { it.id == sameProxyId }
    val plan = ProfileTemplateRules.planProxies(count, mode, savedProxies, sameProxy)
    val planError = (plan as? BatchProxyPlan.Error)?.message

    Text(
        text = "Crear desde «${template.name}»",
        style = MaterialTheme.typography.titleSmall,
        color = SlateTextPrimary
    )
    Text(
        text = template.summaryLabel(),
        style = MaterialTheme.typography.labelSmall,
        color = SlateTextMuted
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = countText,
            onValueChange = { countText = it.filter { c -> c.isDigit() }.take(2) },
            label = { Text("Cantidad") },
            supportingText = {
                Text("Máximo ${ProfileTemplateRules.MAX_BATCH_SIZE}")
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier
                .weight(1f)
                .testTag("batch_count_field")
        )
        OutlinedTextField(
            value = pattern,
            onValueChange = { pattern = it },
            label = { Text("Patrón de nombre") },
            supportingText = { Text("{n} se numera solo") },
            singleLine = true,
            modifier = Modifier
                .weight(2f)
                .testTag("batch_pattern_field")
        )
    }
    if (count >= 1) {
        Text(
            text = "Se llamarán «${ProfileTemplateRules.labelFor(pattern, 1)}»" +
                if (count > 1) {
                    " … «${ProfileTemplateRules.labelFor(pattern, count)}»"
                } else {
                    ""
                },
            style = MaterialTheme.typography.labelSmall,
            color = SlateTextSecondary
        )
    }

    Text(
        text = "Proxies del banco (${savedProxies.size} disponibles)",
        style = MaterialTheme.typography.labelMedium,
        color = SlateTextSecondary
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ProxyAssignmentMode.entries.forEach { option ->
            FilterChip(
                selected = mode == option,
                onClick = { mode = option },
                label = { Text(option.displayName) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = TealContainer,
                    selectedLabelColor = CyberTeal
                ),
                modifier = Modifier.testTag("batch_mode_${option.name}")
            )
        }
    }

    if (mode == ProxyAssignmentMode.SAME) {
        if (savedProxies.isEmpty()) {
            Text(
                text = "El banco está vacío: importa proxies primero.",
                style = MaterialTheme.typography.bodySmall,
                color = AmberProxy
            )
        } else {
            LazyColumn(
                modifier = Modifier.heightIn(max = 160.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(savedProxies, key = { it.id }) { entry ->
                    FilterChip(
                        selected = sameProxyId == entry.id,
                        onClick = { sameProxyId = entry.id },
                        label = {
                            Text(
                                entry.displayLabel(),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = TealContainer,
                            selectedLabelColor = CyberTeal
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            Text(
                text = "Todos compartirán ese proxy; la lista avisará " +
                    "«en uso» como siempre.",
                style = MaterialTheme.typography.labelSmall,
                color = SlateTextMuted
            )
        }
    }

    if (mode != ProxyAssignmentMode.NONE) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Autodetectar zona e idioma",
                    style = MaterialTheme.typography.bodyMedium,
                    color = SlateTextPrimary
                )
                Text(
                    text = "Consulta la salida a través de cada proxy, " +
                        "uno por uno. Si alguno falla, ese perfil nace " +
                        "con lo de la plantilla y se te avisa.",
                    style = MaterialTheme.typography.labelSmall,
                    color = SlateTextMuted
                )
            }
            Switch(
                checked = autodetect,
                onCheckedChange = { autodetect = it },
                modifier = Modifier.testTag("batch_autodetect_switch")
            )
        }
    }

    if (planError != null) {
        Text(
            text = planError,
            style = MaterialTheme.typography.bodySmall,
            color = CoralAlert,
            modifier = Modifier.testTag("batch_plan_error")
        )
    }

    Spacer(modifier = Modifier.height(4.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(onClick = onBack) { Text("Volver") }
        Button(
            onClick = {
                onCreateBatch(
                    template,
                    count,
                    pattern,
                    mode,
                    sameProxy,
                    autodetect && mode != ProxyAssignmentMode.NONE
                )
            },
            enabled = plan is BatchProxyPlan.Ready,
            colors = ButtonDefaults.buttonColors(
                containerColor = CyberTeal,
                contentColor = OnCyberTeal
            ),
            modifier = Modifier.testTag("batch_create_button")
        ) {
            Text("Crear $count perfiles")
        }
    }
}

@Composable
private fun BatchProgressSection(
    state: BatchProgressState,
    onCancelBatch: () -> Unit,
    onDismissBatchResult: () -> Unit
) {
    if (state.running) {
        Text(
            text = "Creando perfiles desde «${state.templateName}»…",
            style = MaterialTheme.typography.titleSmall,
            color = SlateTextPrimary
        )
        LinearProgressIndicator(
            progress = {
                if (state.total > 0) state.done.toFloat() / state.total else 0f
            },
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = "${state.done} de ${state.total}" +
                if (state.lastLabel.isNotBlank()) " · ${state.lastLabel}" else "",
            style = MaterialTheme.typography.bodySmall,
            color = SlateTextSecondary,
            modifier = Modifier.testTag("batch_progress_text")
        )
        Text(
            text = "Los ya creados quedan en disco aunque canceles.",
            style = MaterialTheme.typography.labelSmall,
            color = SlateTextMuted
        )
        TextButton(
            onClick = onCancelBatch,
            modifier = Modifier.testTag("batch_cancel_button")
        ) { Text("Cancelar lote") }
    } else {
        Text(
            text = state.summary,
            style = MaterialTheme.typography.bodyMedium,
            color = SlateTextPrimary,
            modifier = Modifier.testTag("batch_result_text")
        )
        Button(
            onClick = onDismissBatchResult,
            colors = ButtonDefaults.buttonColors(
                containerColor = CyberTeal,
                contentColor = OnCyberTeal
            )
        ) { Text("Entendido") }
    }
}
