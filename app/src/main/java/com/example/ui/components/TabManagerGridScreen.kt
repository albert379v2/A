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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.browser.TabLiveState
import com.example.data.TabProfileEntity
import com.example.data.TabProfileRepository
import com.example.ui.theme.AmberProxy
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CyberTeal
import com.example.ui.theme.ElevatedContainer
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.HighestContainer
import com.example.ui.theme.MidnightSurface
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.OnCyberTeal
import com.example.ui.theme.SlateTextMuted
import com.example.ui.theme.SlateTextPrimary
import com.example.ui.theme.SlateTextSecondary
import com.example.ui.theme.TealContainer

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
    modifier: Modifier = Modifier
) {
    val barrierInteractionSource = remember { MutableInteractionSource() }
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
        // Grid Header Bar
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
                        color = if (canCreateNewTab) com.example.ui.theme.ChromeBlueContainer else AmberProxy.copy(alpha = 0.2f)
                    ) {
                        Text(
                            text = "${openTabs.size} / ${TabProfileRepository.MAX_OPEN_TABS} activas",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (canCreateNewTab) com.example.ui.theme.ChromeBlue else AmberProxy,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    if (suspendedTabIds.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = ElevatedContainer,
                            border = BorderStroke(1.dp, HairlineBorder.copy(alpha = 0.6f))
                        ) {
                            Text(
                                text = "${suspendedTabIds.size} dormidas",
                                style = MaterialTheme.typography.labelSmall,
                                color = SlateTextSecondary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                    if (archivedProfiles.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = ElevatedContainer,
                            border = BorderStroke(1.dp, HairlineBorder.copy(alpha = 0.6f))
                        ) {
                            Text(
                                text = "${archivedProfiles.size} en disco",
                                style = MaterialTheme.typography.labelSmall,
                                color = SlateTextSecondary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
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
                        text = "Banco de proxies ($savedProxyCount)",
                        style = MaterialTheme.typography.labelMedium,
                        color = AmberProxy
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
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                if (openTabs.isNotEmpty()) {
                    items(openTabs, key = { it.id }) { tab ->
                        val live = liveStates[tab.id]
                        val thumb = thumbnails[tab.id]
                        TabGridCard(
                            tab = tab,
                            liveState = live,
                            thumbnail = thumb,
                            isActive = tab.id == activeTabId,
                            isLaunched = tab.id in launchedTabIds,
                            isSuspended = tab.id in suspendedTabIds,
                            onSelect = { onSelectTab(tab) },
                            onClose = { onRequestCloseTab(tab) },
                            onEditConfig = { onEditTabConfig(tab) }
                        )
                    }
                }

                if (archivedProfiles.isNotEmpty()) {
                    item(span = { GridItemSpan(2) }) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = if (openTabs.isNotEmpty()) 14.dp else 4.dp, bottom = 4.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.restore_archived_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = SlateTextSecondary,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
                            )
                        }
                    }

                    items(archivedProfiles, key = { "archived_${it.id}" }) { archived ->
                        ArchivedProfileCard(
                            profile = archived,
                            canRestore = canCreateNewTab,
                            onRestore = { onRestoreArchived(archived) },
                            onEdit = { onEditArchived(archived) },
                            onDelete = { onDeleteArchived(archived) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TabGridCard(
    tab: TabProfileEntity,
    liveState: TabLiveState?,
    thumbnail: Bitmap?,
    isActive: Boolean,
    isLaunched: Boolean,
    isSuspended: Boolean = false,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    onEditConfig: () -> Unit
) {
    val proxyConfig = tab.toProxyConfig()
    val hasProxy = proxyConfig.isConfigured
    val devicePreset = tab.toDevicePreset()
    val pageTitle = liveState?.title?.takeIf { it.isNotBlank() } ?: tab.pageTitle
    val pageUrl = liveState?.url?.takeIf { it.isNotBlank() } ?: tab.currentUrl

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = ElevatedContainer,
        border = BorderStroke(
            width = if (isActive) 2.dp else 1.dp,
            color = if (isActive) com.example.ui.theme.ChromeBlue else HairlineBorder
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onSelect)
            .testTag("tab_card_${tab.id}")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Card Header: Custom Label + Close X
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (isActive) TealContainer.copy(alpha = 0.45f) else HighestContainer)
                    .padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (hasProxy) AmberProxy else CyberTeal)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = tab.label,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = SlateTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                IconButton(
                    onClick = onEditConfig,
                    modifier = Modifier
                        .size(34.dp)
                        .testTag("tab_card_settings_${tab.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = stringResource(R.string.cd_tab_settings),
                        tint = SlateTextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }

                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(36.dp)
                        .testTag("tab_card_close_${tab.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.cd_close_tab),
                        tint = CoralAlert,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Bitmap Thumbnail Preview
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.15f)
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
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Language,
                            contentDescription = null,
                            tint = SlateTextMuted,
                            modifier = Modifier.size(30.dp)
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = pageUrl.removePrefix("https://").removePrefix("http://"),
                            style = MaterialTheme.typography.labelSmall,
                            color = SlateTextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Bottom-left isolated folder badge
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = ObsidianBg.copy(alpha = 0.86f),
                    border = BorderStroke(1.dp, HairlineBorder.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                ) {
                    Text(
                        text = tab.profileDirName,
                        style = MaterialTheme.typography.labelSmall,
                        color = SlateTextSecondary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }

                // Bottom-right session memory state badge
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (isLaunched && !isSuspended) TealContainer.copy(alpha = 0.9f) else ObsidianBg.copy(alpha = 0.86f),
                    border = BorderStroke(
                        1.dp,
                        if (isLaunched && !isSuspended) CyberTeal.copy(alpha = 0.6f) else HairlineBorder.copy(alpha = 0.7f)
                    ),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                ) {
                    Text(
                        text = when {
                            isSuspended -> "Dormida"
                            isLaunched -> "Activa"
                            else -> "Listo"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isLaunched && !isSuspended) CyberTeal else SlateTextMuted,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            // Card Footer: Page Title + Proxy Status
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text(
                    text = pageTitle,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = SlateTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                val footerMeta = buildString {
                    if (tab.isIncognito) append("Incógnito · ")
                    if (devicePreset != com.example.data.DevicePreset.NATIVE) {
                        append(devicePreset.shortBadge)
                        append(" · ")
                    }
                    append(proxyConfig.summaryLabel())
                }
                Text(
                    text = footerMeta,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (hasProxy) AmberProxy else CyberTeal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ArchivedProfileCard(
    profile: TabProfileEntity,
    canRestore: Boolean,
    onRestore: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val proxyConfig = profile.toProxyConfig()
    val hasProxy = proxyConfig.isConfigured
    val devicePreset = profile.toDevicePreset()

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MidnightSurface,
        border = BorderStroke(1.dp, HairlineBorder.copy(alpha = 0.7f)),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = canRestore, onClick = onRestore)
            .testTag("archived_card_${profile.id}")
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.FolderOpen,
                    contentDescription = null,
                    tint = if (hasProxy) AmberProxy else SlateTextSecondary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = profile.label,
                    style = MaterialTheme.typography.titleSmall,
                    color = SlateTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onEdit,
                    modifier = Modifier
                        .size(34.dp)
                        .testTag("archived_edit_${profile.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = stringResource(R.string.cd_tab_settings),
                        tint = SlateTextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "profiles/${profile.profileDirName}" +
                    if (devicePreset != com.example.data.DevicePreset.NATIVE) " · ${devicePreset.shortBadge}" else "",
                style = MaterialTheme.typography.labelSmall,
                color = SlateTextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = proxyConfig.summaryLabel(),
                style = MaterialTheme.typography.labelSmall,
                color = if (hasProxy) AmberProxy else CyberTeal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onRestore,
                    enabled = canRestore,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Restore,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.restore_profile), style = MaterialTheme.typography.labelMedium)
                }

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier
                        .size(36.dp)
                        .testTag("archived_delete_${profile.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(R.string.wipe_profile),
                        tint = CoralAlert,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}
