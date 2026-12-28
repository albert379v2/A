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
import com.example.data.BookmarkEntity
import com.example.data.HistoryEntryEntity
import com.example.data.ProfileSessionEntity
import com.example.data.TabProfileEntity
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.SlateTextPrimary
import com.example.ui.theme.SlateTextSecondary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Historial, marcadores y sesiones anteriores del contenedor actual
 * (contextId del perfil). Nunca muestra datos de otros perfiles. También
 * aplica a perfiles incógnito, que en VaultTab recuerdan su estado para
 * poder identificarlos; por eso el borrado está a un toque.
 *
 * Restaurar una sesión anterior abre su URL principal en este perfil,
 * por su proxy: no es el estado completo de Gecko ni las cookies de
 * entonces, y la sección lo dice.
 */
@Composable
fun HistoryDialog(
    profile: TabProfileEntity,
    entries: List<HistoryEntryEntity>,
    bookmarks: List<BookmarkEntity> = emptyList(),
    previousSessions: List<ProfileSessionEntity> = emptyList(),
    onDismiss: () -> Unit,
    onOpenEntry: (String) -> Unit,
    onDeleteEntry: (Long) -> Unit,
    onClearHistory: () -> Unit,
    onDeleteBookmark: (Long) -> Unit = {},
    onDeleteSession: (Long) -> Unit = {},
    onClearSessions: () -> Unit = {}
) {
    var confirmingClear by remember(profile.id) { mutableStateOf(false) }
    var confirmingClearSessions by remember(profile.id) { mutableStateOf(false) }
    val dateFormat = remember {
        SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("es", "ES"))
    }

    if (confirmingClear || confirmingClearSessions) {
        val sessions = confirmingClearSessions
        AlertDialog(
            onDismissRequest = {
                confirmingClear = false
                confirmingClearSessions = false
            },
            title = {
                Text(
                    stringResource(
                        if (sessions) {
                            R.string.sessions_clear_title
                        } else {
                            R.string.history_clear_title
                        }
                    )
                )
            },
            text = {
                Text(
                    stringResource(
                        if (sessions) {
                            R.string.sessions_clear_body
                        } else {
                            R.string.history_clear_body
                        },
                        profile.label
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingClear = false
                        confirmingClearSessions = false
                        if (sessions) onClearSessions() else onClearHistory()
                    },
                    modifier = Modifier.testTag(
                        if (sessions) "sessions_clear_confirm" else "history_clear_confirm"
                    )
                ) {
                    Text(
                        stringResource(
                            if (sessions) R.string.sessions_clear else R.string.history_clear
                        )
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        confirmingClear = false
                        confirmingClearSessions = false
                    }
                ) {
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
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState())
                    .testTag("history_list")
            ) {
                // Marcadores del contenedor.
                SectionTitle(stringResource(R.string.bookmarks_title))
                if (bookmarks.isEmpty()) {
                    EmptyText(stringResource(R.string.bookmarks_empty))
                } else {
                    bookmarks.forEach { bookmark ->
                        LibraryRow(
                            title = bookmark.title.ifBlank { bookmark.url },
                            url = bookmark.url,
                            detail = dateFormat.format(Date(bookmark.createdAt)),
                            deleteTag = "bookmark_delete_${bookmark.id}",
                            deleteDescription = stringResource(
                                R.string.bookmarks_delete_entry
                            ),
                            onOpen = { onOpenEntry(bookmark.url) },
                            onDelete = { onDeleteBookmark(bookmark.id) }
                        )
                    }
                }

                // Sesiones anteriores: instantáneas al archivar.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        SectionTitle(stringResource(R.string.sessions_title))
                    }
                    if (previousSessions.isNotEmpty()) {
                        TextButton(
                            onClick = { confirmingClearSessions = true },
                            modifier = Modifier.testTag("sessions_clear_all")
                        ) { Text(stringResource(R.string.sessions_clear)) }
                    }
                }
                Text(
                    text = stringResource(R.string.sessions_note),
                    color = SlateTextSecondary,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
                if (previousSessions.isEmpty()) {
                    EmptyText(stringResource(R.string.sessions_empty))
                } else {
                    previousSessions.forEach { session ->
                        LibraryRow(
                            title = session.title.ifBlank { session.url },
                            url = session.url,
                            detail = dateFormat.format(Date(session.closedAt)),
                            deleteTag = "session_delete_${session.id}",
                            deleteDescription = stringResource(
                                R.string.sessions_delete_entry
                            ),
                            onOpen = { onOpenEntry(session.url) },
                            onDelete = { onDeleteSession(session.id) }
                        )
                    }
                }

                // Historial de visitas.
                SectionTitle(stringResource(R.string.history_visits_title))
                if (entries.isEmpty()) {
                    EmptyText(stringResource(R.string.history_empty))
                } else {
                    entries.forEach { entry ->
                        LibraryRow(
                            title = entry.title.ifBlank { entry.url },
                            url = entry.url,
                            detail = dateFormat.format(Date(entry.visitedAt)) +
                                if (entry.visitCount > 1) {
                                    " · ${entry.visitCount} visitas"
                                } else {
                                    ""
                                },
                            deleteTag = "history_delete_${entry.id}",
                            deleteDescription = stringResource(
                                R.string.history_delete_entry
                            ),
                            onOpen = { onOpenEntry(entry.url) },
                            onDelete = { onDeleteEntry(entry.id) }
                        )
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

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        color = SlateTextPrimary,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp)
    )
}

@Composable
private fun EmptyText(text: String) {
    Text(
        text = text,
        color = SlateTextSecondary,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(vertical = 4.dp)
    )
}

@Composable
private fun LibraryRow(
    title: String,
    url: String,
    detail: String,
    deleteTag: String,
    deleteDescription: String,
    onOpen: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpen() }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = SlateTextPrimary,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = url,
                color = SlateTextSecondary,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = detail,
                color = SlateTextSecondary,
                style = MaterialTheme.typography.labelSmall
            )
        }
        IconButton(
            onClick = onDelete,
            modifier = Modifier.testTag(deleteTag)
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = deleteDescription,
                tint = SlateTextSecondary
            )
        }
    }
    HorizontalDivider(color = HairlineBorder)
}
