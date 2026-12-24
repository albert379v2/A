package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.HistoryEntryEntity
import com.example.data.TabProfileEntity
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.SlateTextPrimary
import com.example.ui.theme.SlateTextSecondary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Historial del contenedor actual (contextId del perfil). Nunca muestra
 * entradas de otros perfiles. También aplica a perfiles incógnito, que en
 * VaultTab recuerdan su estado para poder identificarlos; por eso el
 * borrado individual y completo está a un toque.
 */
@Composable
fun HistoryDialog(
    profile: TabProfileEntity,
    entries: List<HistoryEntryEntity>,
    onDismiss: () -> Unit,
    onOpenEntry: (String) -> Unit,
    onDeleteEntry: (Long) -> Unit,
    onClearHistory: () -> Unit
) {
    var confirmingClear by remember(profile.id) { mutableStateOf(false) }
    val dateFormat = remember {
        SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("es", "ES"))
    }

    if (confirmingClear) {
        AlertDialog(
            onDismissRequest = { confirmingClear = false },
            title = { Text(stringResource(R.string.history_clear_title)) },
            text = {
                Text(
                    stringResource(R.string.history_clear_body, profile.label)
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingClear = false
                        onClearHistory()
                    },
                    modifier = Modifier.testTag("history_clear_confirm")
                ) { Text(stringResource(R.string.history_clear)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmingClear = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(stringResource(R.string.history_title))
                Text(
                    text = profile.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = SlateTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState())
                    .testTag("history_list")
            ) {
                if (entries.isEmpty()) {
                    Text(
                        text = stringResource(R.string.history_empty),
                        color = SlateTextSecondary,
                        style = MaterialTheme.typography.bodyMedium
                    )
                } else {
                    entries.forEach { entry ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenEntry(entry.url) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entry.title.ifBlank { entry.url },
                                    color = SlateTextPrimary,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = entry.url,
                                    color = SlateTextSecondary,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = dateFormat.format(Date(entry.visitedAt)) +
                                        if (entry.visitCount > 1) {
                                            " · ${entry.visitCount} visitas"
                                        } else {
                                            ""
                                        },
                                    color = SlateTextSecondary,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                            IconButton(
                                onClick = { onDeleteEntry(entry.id) },
                                modifier = Modifier.testTag("history_delete_${entry.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(
                                        R.string.history_delete_entry
                                    ),
                                    tint = SlateTextSecondary
                                )
                            }
                        }
                        HorizontalDivider(color = HairlineBorder)
                    }
                }
            }
        },
        confirmButton = {
            if (entries.isNotEmpty()) {
                TextButton(
                    onClick = { confirmingClear = true },
                    modifier = Modifier.testTag("history_clear_all")
                ) { Text(stringResource(R.string.history_clear)) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.history_close))
            }
        }
    )
}
