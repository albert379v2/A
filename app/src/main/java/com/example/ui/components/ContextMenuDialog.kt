package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.browser.ContextMenuRequest
import com.example.browser.isOpenableInTab
import com.example.data.TabProfileEntity
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.SlateTextPrimary
import com.example.ui.theme.SlateTextSecondary

/**
 * Long-press menu for a link and/or image. Opening actions only appear
 * for http(s) targets; external schemes (tel:, intent:...) are never
 * handed to another app from here. Copy/share remain available because
 * they are explicit user actions on the visible URL.
 */
@Composable
fun ContextMenuDialog(
    request: ContextMenuRequest,
    otherProfiles: List<TabProfileEntity>,
    onDismiss: () -> Unit,
    onOpenInChildTab: (String) -> Unit,
    onOpenInProfile: (TabProfileEntity, String) -> Unit,
    onCopyLink: (String) -> Unit,
    onShareLink: (String) -> Unit,
    onSaveImage: (String) -> Unit,
    onCopyImageAddress: (String) -> Unit,
    onExternalLinkRefused: () -> Unit
) {
    var choosingProfile by remember(request) { mutableStateOf(false) }
    val linkUri = request.linkUri
    val imageUri = request.imageUri
    val linkOpenable = isOpenableInTab(linkUri)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = when {
                    choosingProfile -> "Abrir en otro perfil"
                    imageUri != null && linkUri == null -> "Imagen"
                    else -> "Enlace"
                }
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                val shownUri = linkUri ?: imageUri
                if (!choosingProfile && shownUri != null) {
                    Text(
                        text = shownUri,
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateTextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }

                if (choosingProfile && linkUri != null) {
                    if (otherProfiles.isEmpty()) {
                        Text(
                            text = "No hay otro perfil creado todavía.",
                            color = SlateTextSecondary
                        )
                    } else {
                        otherProfiles.forEach { profile ->
                            val cfg = profile.toProxyConfig()
                            val route = when {
                                cfg.isConfigured -> cfg.summaryLabel()
                                cfg.requiresProxy -> "Proxy incompleto (no cargará)"
                                else -> "Directo"
                            }
                            val suffix = if (profile.isOpen) "" else " · archivado"
                            MenuRow(
                                label = profile.label,
                                detail = "$route$suffix",
                                testTag = "context_open_profile_${profile.id}"
                            ) { onOpenInProfile(profile, linkUri) }
                        }
                    }
                } else {
                    if (linkUri != null) {
                        MenuRow(
                            label = "Abrir en pestaña hija",
                            detail = "Mismo perfil y proxy",
                            testTag = "context_open_child"
                        ) {
                            if (linkOpenable) onOpenInChildTab(linkUri)
                            else onExternalLinkRefused()
                        }
                        MenuRow(
                            label = "Abrir en otro perfil…",
                            testTag = "context_open_other"
                        ) {
                            if (linkOpenable) choosingProfile = true
                            else onExternalLinkRefused()
                        }
                        MenuRow(
                            label = "Copiar enlace",
                            testTag = "context_copy_link"
                        ) { onCopyLink(linkUri) }
                        MenuRow(
                            label = "Compartir enlace",
                            testTag = "context_share_link"
                        ) { onShareLink(linkUri) }
                    }
                    if (imageUri != null) {
                        if (linkUri != null) {
                            HorizontalDivider(
                                color = HairlineBorder,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        }
                        MenuRow(
                            label = "Guardar imagen",
                            detail = "Sin salir del proxy de esta pestaña",
                            testTag = "context_save_image"
                        ) { onSaveImage(imageUri) }
                        MenuRow(
                            label = "Copiar dirección de imagen",
                            testTag = "context_copy_image"
                        ) { onCopyImageAddress(imageUri) }
                    }
                }
            }
        },
        confirmButton = {
            if (choosingProfile) {
                TextButton(onClick = { choosingProfile = false }) { Text("Atrás") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        }
    )
}

@Composable
private fun MenuRow(
    label: String,
    detail: String? = null,
    testTag: String,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp)
            .testTag(testTag)
    ) {
        Text(text = label, color = SlateTextPrimary)
        if (detail != null) {
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = SlateTextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
