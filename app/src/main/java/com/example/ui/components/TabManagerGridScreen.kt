package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CopyAll
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.browser.CachedHealthBundle
import com.example.browser.TabLiveState
import com.example.data.ProfileOrganization
import com.example.data.TabProfileEntity
import com.example.data.TabProfileRepository
import com.example.ui.theme.AmberProxy
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CyberTeal
import com.example.ui.theme.ElevatedContainer
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.MidnightSurface
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.OnCyberTeal
import com.example.ui.theme.SlateTextMuted
import com.example.ui.theme.SlateTextPrimary
import com.example.ui.theme.SlateTextSecondary
import com.example.ui.theme.TealContainer

/**
 * Lista principal de perfiles (rediseño PR 1, inspiración de layout tipo
 * GoLogin): filas limpias con nombre, país conocido del último diagnóstico,
 * chips de estado/etiquetas/carpeta, play para abrir y stop para cerrar,
 * buscador y filtro por carpeta. La miniatura y el título/URL recordados
 * siguen visibles en la fila: identificar perfiles es decisión del usuario.
 *
 * El editor completo por secciones es el PR 2; aquí organizar es un
 * diálogo corto (carpeta, etiquetas, estado, fijado).
 */
@Composable
fun TabManagerGridScreen(
    openTabs: List<TabProfileEntity>,
    archivedProfiles: List<TabProfileEntity>,
    activeTabId: String?,
    launchedTabIds: Set<String>,
    suspendedTabIds: Set<String> = emptySet(),
    canReturnToActiveTab: Boolean,
    liveStates: Map<String, TabLiveState>,
    thumbnails: Map<String, Bitmap>,
    canCreateNewTab: Boolean,
    onSelectTab: (TabProfileEntity) -> Unit,
    onCreateNewTab: () -> Unit,
    onRequestCloseTab: (TabProfileEntity) -> Unit,
    onEditTabConfig: (TabProfileEntity) -> Unit,
    onRestoreArchived: (TabProfileEntity) -> Unit,
    onEditArchived: (TabProfileEntity) -> Unit,
    onDeleteArchived: (TabProfileEntity) -> Unit,
    onReturnToActiveTab: () -> Unit,
    onOpenProxyBank: () -> Unit = {},
    savedProxyCount: Int = 0,
    onCloneProfile: (TabProfileEntity) -> Unit = {},
    onSaveOrganization: (
        tab: TabProfileEntity,
        folderName: String,
        tagsInput: String,
        statusLabel: String,
        isPinned: Boolean
    ) -> Unit = { _, _, _, _, _ -> },
    onOpenTemplates: () -> Unit = {},
    templateCount: Int = 0,
    onSaveAsTemplate: (tab: TabProfileEntity, templateName: String) -> Unit =
        { _, _ -> },
    modifier: Modifier = Modifier
) {
    val barrierInteractionSource = remember { MutableInteractionSource() }
    var query by remember { mutableStateOf("") }
    // null = todas las carpetas, "" = sin carpeta, otro = esa carpeta.
    var selectedFolder by remember { mutableStateOf<String?>(null) }
    var organizingTab by remember { mutableStateOf<TabProfileEntity?>(null) }
    var savingTemplateTab by remember { mutableStateOf<TabProfileEntity?>(null) }

    val allProfiles = openTabs + archivedProfiles
    val folders = remember(allProfiles) { ProfileOrganization.foldersOf(allProfiles) }
    val visibleOpen = remember(openTabs, query, selectedFolder) {
        ProfileOrganization.sortPinnedFirst(
            ProfileOrganization.filterProfiles(openTabs, query, selectedFolder)
        )
    }
    val visibleArchived = remember(archivedProfiles, query, selectedFolder) {
        ProfileOrganization.sortPinnedFirst(
            ProfileOrganization.filterProfiles(archivedProfiles, query, selectedFolder)
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .clickable(
                interactionSource = barrierInteractionSource,
                indication = null,
                onClick = {}
            )
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Header: título, contadores, banco de proxies y crear perfil.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MidnightSurface)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.tab_manager_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = SlateTextPrimary
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (canCreateNewTab) {
                            com.example.ui.theme.ChromeBlueContainer
                        } else {
                            AmberProxy.copy(alpha = 0.2f)
                        }
                    ) {
                        Text(
                            text = "${openTabs.size} / ${TabProfileRepository.MAX_OPEN_TABS} activas",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (canCreateNewTab) {
                                com.example.ui.theme.ChromeBlue
                            } else {
                                AmberProxy
                            },
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    if (suspendedTabIds.isNotEmpty()) {
                        CounterChip("${suspendedTabIds.size} dormidas")
                    }
                    if (archivedProfiles.isNotEmpty()) {
                        CounterChip("${archivedProfiles.size} en disco")
                    }
                }
                if (!canCreateNewTab) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = stringResource(R.string.tab_limit_reached),
                        style = MaterialTheme.typography.bodySmall,
                        color = AmberProxy,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (canReturnToActiveTab) {
                    TextButton(
                        onClick = onReturnToActiveTab,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("grid_back_to_tab_button")
                    ) {
                        Text(
                            text = "Volver",
                            style = MaterialTheme.typography.labelMedium,
                            color = SlateTextSecondary
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                }

                TextButton(
                    onClick = onOpenProxyBank,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("grid_proxy_bank_button")
                ) {
                    Text(
                        text = "Banco ($savedProxyCount)",
                        style = MaterialTheme.typography.labelMedium,
                        color = AmberProxy
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))

                TextButton(
                    onClick = onOpenTemplates,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("grid_templates_button")
                ) {
                    Text(
                        text = "Plantillas ($templateCount)",
                        style = MaterialTheme.typography.labelMedium,
                        color = CyberTeal
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))

                FilledIconButton(
                    onClick = onCreateNewTab,
                    enabled = canCreateNewTab,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = com.example.ui.theme.ChromeBlue,
                        contentColor = com.example.ui.theme.OnChromeBlue,
                        disabledContainerColor = ElevatedContainer,
                        disabledContentColor = SlateTextMuted
                    ),
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("new_tab_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.cd_new_tab)
                    )
                }
            }
        }

        if (openTabs.isEmpty() && archivedProfiles.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Surface(
                        shape = CircleShape,
                        color = ElevatedContainer,
                        border = BorderStroke(1.dp, HairlineBorder),
                        modifier = Modifier.size(72.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Shield,
                                contentDescription = null,
                                tint = CyberTeal,
                                modifier = Modifier.size(34.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = stringResource(R.string.empty_tabs_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = SlateTextPrimary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.empty_tabs_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = SlateTextSecondary
                    )
                    Spacer(modifier = Modifier.height(20.dp))
                    Button(
                        onClick = onCreateNewTab,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CyberTeal,
                            contentColor = OnCyberTeal
                        ),
                        modifier = Modifier.testTag("empty_create_tab_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Crear primer perfil")
                    }
                }
            }
        } else {
            // Buscador por nombre, etiqueta, carpeta o estado.
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Buscar perfil o etiqueta") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = SlateTextMuted
                    )
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("profile_search_field")
            )

            // Filtro por carpeta.
            if (folders.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    item {
                        FolderChip(
                            label = "Todas",
                            selected = selectedFolder == null,
                            onClick = { selectedFolder = null }
                        )
                    }
                    item {
                        FolderChip(
                            label = "Sin carpeta",
                            selected = selectedFolder == "",
                            onClick = { selectedFolder = "" }
                        )
                    }
                    items(folders, key = { it }) { folder ->
                        FolderChip(
                            label = folder,
                            selected = selectedFolder.equals(folder, ignoreCase = true),
                            onClick = { selectedFolder = folder }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            if (visibleOpen.isEmpty() && visibleArchived.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Ningún perfil coincide con la búsqueda o la carpeta.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SlateTextSecondary
                    )
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(visibleOpen, key = { it.id }) { tab ->
                        ProfileRow(
                            tab = tab,
                            liveState = liveStates[tab.id],
                            thumbnail = thumbnails[tab.id],
                            isActive = tab.id == activeTabId,
                            isLaunched = tab.id in launchedTabIds,
                            isSuspended = tab.id in suspendedTabIds,
                            isArchived = false,
                            onPlay = { onSelectTab(tab) },
                            onStop = { onRequestCloseTab(tab) },
                            onOrganize = { organizingTab = tab },
                            onClone = { onCloneProfile(tab) },
                            onSaveAsTemplate = { savingTemplateTab = tab },
                            onEditConfig = { onEditTabConfig(tab) },
                            onDelete = null
                        )
                    }

                    if (visibleArchived.isNotEmpty()) {
                        item(key = "archived_header") {
                            Text(
                                text = stringResource(R.string.restore_archived_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = SlateTextSecondary,
                                modifier = Modifier.padding(
                                    start = 4.dp, top = 14.dp, bottom = 2.dp
                                )
                            )
                        }
                        items(visibleArchived, key = { "archived_${it.id}" }) { archived ->
                            ProfileRow(
                                tab = archived,
                                liveState = null,
                                thumbnail = thumbnails[archived.id],
                                isActive = false,
                                isLaunched = false,
                                isSuspended = false,
                                isArchived = true,
                                onPlay = { onRestoreArchived(archived) },
                                onStop = { onRestoreArchived(archived) },
                                onOrganize = { organizingTab = archived },
                                onClone = { onCloneProfile(archived) },
                                onSaveAsTemplate = { savingTemplateTab = archived },
                                onEditConfig = { onEditArchived(archived) },
                                onDelete = { onDeleteArchived(archived) }
                            )
                        }
                    }
                }
            }
        }
    }

    organizingTab?.let { tab ->
        OrganizeProfileDialog(
            tab = tab,
            existingFolders = folders,
            onDismiss = { organizingTab = null },
            onSave = { folder, tags, status, pinned ->
                onSaveOrganization(tab, folder, tags, status, pinned)
                organizingTab = null
            }
        )
    }

    savingTemplateTab?.let { tab ->
        SaveAsTemplateDialog(
            tab = tab,
            onDismiss = { savingTemplateTab = null },
            onSave = { name ->
                onSaveAsTemplate(tab, name)
                savingTemplateTab = null
            }
        )
    }
}

@Composable
private fun SaveAsTemplateDialog(
    tab: TabProfileEntity,
    onDismiss: () -> Unit,
    onSave: (templateName: String) -> Unit
) {
    var name by remember(tab.id) {
        mutableStateOf("Plantilla de ${tab.label}")
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Guardar como plantilla") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Guarda la configuración de «${tab.label}» " +
                        "(dispositivo, idioma, buscador, carpeta, " +
                        "etiquetas…) como base para crear perfiles en " +
                        "lote. No guarda su proxy, sesión ni historial. " +
                        "Si ya existe una plantilla con ese nombre, se " +
                        "actualiza.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SlateTextSecondary
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nombre de la plantilla") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("template_name_field")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(name) },
                enabled = name.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CyberTeal,
                    contentColor = OnCyberTeal
                ),
                modifier = Modifier.testTag("template_save_button")
            ) { Text("Guardar") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        }
    )
}

@Composable
private fun CounterChip(text: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = ElevatedContainer,
        border = BorderStroke(1.dp, HairlineBorder.copy(alpha = 0.6f))
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = SlateTextSecondary,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun FolderChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, maxLines = 1) },
        leadingIcon = {
            Icon(
                imageVector = Icons.Rounded.FolderOpen,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
        },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = TealContainer,
            selectedLabelColor = CyberTeal,
            selectedLeadingIconColor = CyberTeal
        )
    )
}

@Composable
private fun SmallChip(text: String, containerColor: androidx.compose.ui.graphics.Color, contentColor: androidx.compose.ui.graphics.Color) {
    Surface(shape = RoundedCornerShape(6.dp), color = containerColor) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun ProfileRow(
    tab: TabProfileEntity,
    liveState: TabLiveState?,
    thumbnail: Bitmap?,
    isActive: Boolean,
    isLaunched: Boolean,
    isSuspended: Boolean,
    isArchived: Boolean,
    onPlay: () -> Unit,
    onStop: () -> Unit,
    onOrganize: () -> Unit,
    onClone: () -> Unit,
    onSaveAsTemplate: () -> Unit = {},
    onEditConfig: () -> Unit,
    onDelete: (() -> Unit)?
) {
    val proxyConfig = tab.toProxyConfig()
    val hasProxy = proxyConfig.isConfigured
    val devicePreset = tab.toDevicePreset()
    val pageTitle = liveState?.title?.takeIf { it.isNotBlank() } ?: tab.pageTitle
    val pageUrl = liveState?.url?.takeIf { it.isNotBlank() } ?: tab.currentUrl
    val tags = remember(tab.tagsCsv) { ProfileOrganization.parseTags(tab.tagsCsv) }
    // País del último diagnóstico guardado: sin conexión nueva al listar.
    val countryLabel = remember(tab.cachedHealthJson) {
        if (tab.cachedHealthJson.isBlank()) {
            ""
        } else {
            val fastIp = CachedHealthBundle.fromJsonString(tab.cachedHealthJson)?.fastIp
            listOfNotNull(
                fastIp?.countryCode?.takeIf { it.isNotBlank() },
                fastIp?.country?.takeIf { it.isNotBlank() }
            ).firstOrNull() ?: ""
        }
    }
    val running = isLaunched && !isSuspended && !isArchived
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isArchived) MidnightSurface else ElevatedContainer,
        border = BorderStroke(
            width = if (isActive) 2.dp else 1.dp,
            color = if (isActive) {
                com.example.ui.theme.ChromeBlue
            } else {
                HairlineBorder.copy(alpha = 0.7f)
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onPlay)
            .testTag(if (isArchived) "archived_card_${tab.id}" else "tab_card_${tab.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Miniatura recordada (también en incógnito, para identificar).
            Box(
                modifier = Modifier
                    .size(width = 64.dp, height = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(ObsidianBg),
                contentAlignment = Alignment.Center
            ) {
                if (thumbnail != null && !thumbnail.isRecycled) {
                    Image(
                        bitmap = thumbnail.asImageBitmap(),
                        contentDescription = stringResource(R.string.cd_tab_thumbnail),
                        contentScale = ContentScale.Crop,
                        alignment = Alignment.TopCenter,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Language,
                        contentDescription = null,
                        tint = SlateTextMuted,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (tab.isPinned) {
                        Icon(
                            imageVector = Icons.Rounded.PushPin,
                            contentDescription = "Fijado",
                            tint = CyberTeal,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.Bold
                        ),
                        color = SlateTextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (tab.statusLabel.isNotBlank()) {
                        Spacer(modifier = Modifier.width(6.dp))
                        SmallChip(tab.statusLabel, TealContainer, CyberTeal)
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                val meta = buildString {
                    if (countryLabel.isNotBlank()) append("$countryLabel · ")
                    if (tab.isIncognito) append("Incógnito · ")
                    if (devicePreset != com.example.data.DevicePreset.NATIVE) {
                        append(devicePreset.shortBadge)
                        append(" · ")
                    }
                    append(proxyConfig.summaryLabel())
                    append(
                        when {
                            isArchived -> " · En disco"
                            isSuspended -> " · Dormida"
                            running -> " · Activa"
                            else -> ""
                        }
                    )
                }
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (hasProxy) AmberProxy else CyberTeal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$pageTitle · " +
                        pageUrl.removePrefix("https://").removePrefix("http://"),
                    style = MaterialTheme.typography.labelSmall,
                    color = SlateTextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (tags.isNotEmpty() || tab.folderName.isNotBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (tab.folderName.isNotBlank()) {
                            SmallChip(
                                tab.folderName,
                                ElevatedContainer,
                                SlateTextSecondary
                            )
                        }
                        tags.forEach { tag ->
                            SmallChip(tag, ElevatedContainer, SlateTextSecondary)
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.width(8.dp))

            // Play abre el perfil; stop cierra el que está corriendo
            // (con la confirmación de archivar/borrar de siempre).
            FilledIconButton(
                onClick = if (running) onStop else onPlay,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = if (running) CoralAlert else CyberTeal,
                    contentColor = OnCyberTeal
                ),
                modifier = Modifier
                    .size(48.dp)
                    .testTag("profile_play_${tab.id}")
            ) {
                Icon(
                    imageVector = if (running) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                    contentDescription = if (running) {
                        stringResource(R.string.cd_close_tab)
                    } else {
                        "Abrir perfil"
                    }
                )
            }

            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("profile_menu_${tab.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "Más acciones",
                        tint = SlateTextSecondary
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Organizar (carpeta, etiquetas…)") },
                        leadingIcon = {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null)
                        },
                        onClick = {
                            menuExpanded = false
                            onOrganize()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Clonar perfil") },
                        leadingIcon = {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null)
                        },
                        onClick = {
                            menuExpanded = false
                            onClone()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Guardar como plantilla") },
                        leadingIcon = {
                            Icon(Icons.Rounded.CopyAll, contentDescription = null)
                        },
                        onClick = {
                            menuExpanded = false
                            onSaveAsTemplate()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Editar configuración") },
                        leadingIcon = {
                            Icon(Icons.Rounded.Tune, contentDescription = null)
                        },
                        onClick = {
                            menuExpanded = false
                            onEditConfig()
                        }
                    )
                    if (onDelete != null) {
                        DropdownMenuItem(
                            text = { Text("Eliminar perfil") },
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = null,
                                    tint = CoralAlert
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            }
                        )
                    } else {
                        DropdownMenuItem(
                            text = { Text("Cerrar pestaña…") },
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.Stop,
                                    contentDescription = null,
                                    tint = CoralAlert
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onStop()
                            }
                        )
                    }
                }
            }
        }
    }
}

/** Diálogo corto de organización; el editor por secciones llega en el PR 2. */
@Composable
private fun OrganizeProfileDialog(
    tab: TabProfileEntity,
    existingFolders: List<String>,
    onDismiss: () -> Unit,
    onSave: (folder: String, tags: String, status: String, pinned: Boolean) -> Unit
) {
    var folder by remember(tab.id) { mutableStateOf(tab.folderName) }
    var tags by remember(tab.id) { mutableStateOf(tab.tagsCsv) }
    var status by remember(tab.id) { mutableStateOf(tab.statusLabel) }
    var pinned by remember(tab.id) { mutableStateOf(tab.isPinned) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Organizar «${tab.label}»") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = folder,
                    onValueChange = { folder = it },
                    label = { Text("Carpeta (opcional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (existingFolders.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(existingFolders, key = { it }) { existing ->
                            FolderChip(
                                label = existing,
                                selected = folder.equals(existing, ignoreCase = true),
                                onClick = { folder = existing }
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = tags,
                    onValueChange = { tags = it },
                    label = { Text("Etiquetas, separadas por comas") },
                    supportingText = {
                        Text("Máximo ${ProfileOrganization.MAX_TAGS} etiquetas")
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "Estado",
                    style = MaterialTheme.typography.labelMedium,
                    color = SlateTextSecondary
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(ProfileOrganization.STATUS_OPTIONS, key = { it }) { option ->
                        FilterChip(
                            selected = status == option,
                            onClick = { status = option },
                            label = { Text(option.ifEmpty { "Sin estado" }) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = TealContainer,
                                selectedLabelColor = CyberTeal
                            )
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Fijar arriba en la lista",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SlateTextPrimary
                    )
                    Switch(checked = pinned, onCheckedChange = { pinned = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(folder, tags, status, pinned) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = CyberTeal,
                    contentColor = OnCyberTeal
                )
            ) {
                Text("Guardar")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        }
    )
}
