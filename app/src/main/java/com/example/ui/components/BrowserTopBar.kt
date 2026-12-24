package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AddBox
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.browser.TabLiveState
import com.example.data.HistoryEntryEntity
import com.example.data.TabProfileEntity
import com.example.ui.FindInPageState
import com.example.ui.theme.AmberProxy
import com.example.ui.theme.ChromeBlue
import com.example.ui.theme.CyberTeal
import com.example.ui.theme.ElevatedContainer
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.HighestContainer
import com.example.ui.theme.MidnightSurface
import com.example.ui.theme.OnChromeBlue
import com.example.ui.theme.SlateTextMuted
import com.example.ui.theme.SlateTextPrimary
import com.example.ui.theme.SlateTextSecondary

@Composable
fun BrowserTopBar(
    activeTab: TabProfileEntity?,
    liveState: TabLiveState,
    openTabCount: Int,
    canCreateNewTab: Boolean,
    findInPage: FindInPageState,
    onSubmitUrl: (String) -> Unit,
    onReloadOrStop: () -> Unit,
    onGoBack: () -> Unit,
    onGoForward: () -> Unit,
    onOpenTabGrid: () -> Unit,
    onNewIsolatedTab: () -> Unit,
    onConfigureProxy: () -> Unit,
    onCheckSessionHealth: () -> Unit,
    onRenameTab: () -> Unit,
    onClearTabData: () -> Unit,
    onToggleDesktopSite: () -> Unit,
    onOpenFindInPage: () -> Unit,
    onShareLink: () -> Unit,
    onCopyLink: () -> Unit,
    onOpenHistory: () -> Unit,
    historySuggestions: List<HistoryEntryEntity> = emptyList(),
    onUrlInputChange: (String) -> Unit = {},
    onSuggestionClick: (String) -> Unit = {},
    onFindQueryChange: (String) -> Unit,
    onFindNext: () -> Unit,
    onFindPrevious: () -> Unit,
    onCloseFindInPage: () -> Unit,
    modifier: Modifier = Modifier
) {
    val currentUrl = liveState.url.ifBlank { activeTab?.currentUrl.orEmpty() }
    var urlInput by remember(activeTab?.id) { mutableStateOf(currentUrl) }
    var isFocused by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current

    LaunchedEffect(currentUrl, isFocused) {
        if (!isFocused) {
            urlInput = currentUrl
        }
    }

    val proxyConfig = activeTab?.toProxyConfig()
    val hasProxy = proxyConfig?.isConfigured == true

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MidnightSurface,
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
        ) {
            if (findInPage.isActive) {
                ChromeFindInPageBar(
                    findInPage = findInPage,
                    onQueryChange = onFindQueryChange,
                    onPrevious = onFindPrevious,
                    onNext = onFindNext,
                    onClose = onCloseFindInPage
                )
            } else {
                // Compact Chrome Mobile Dark Top Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Rounded Omnibox
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp),
                        shape = RoundedCornerShape(24.dp),
                        color = HighestContainer,
                        border = if (isFocused) {
                            BorderStroke(1.dp, ChromeBlue)
                        } else {
                            null
                        }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = when {
                                    hasProxy -> Icons.Rounded.Shield
                                    currentUrl.startsWith("https://", ignoreCase = true) -> Icons.Rounded.Lock
                                    else -> Icons.Rounded.Public
                                },
                                contentDescription = stringResource(R.string.cd_tab_settings),
                                tint = when {
                                    hasProxy -> AmberProxy
                                    currentUrl.startsWith("https://", ignoreCase = true) -> CyberTeal
                                    else -> SlateTextSecondary
                                },
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(onClick = onConfigureProxy)
                            )

                            Spacer(modifier = Modifier.width(8.dp))

                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (urlInput.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.url_hint),
                                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                                        color = SlateTextSecondary,
                                        maxLines = 1
                                    )
                                }
                                BasicTextField(
                                    value = urlInput,
                                    onValueChange = {
                                        urlInput = it
                                        onUrlInputChange(it)
                                    },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                                        fontSize = 15.sp,
                                        color = SlateTextPrimary
                                    ),
                                    cursorBrush = SolidColor(ChromeBlue),
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Uri,
                                        imeAction = ImeAction.Go
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onGo = {
                                            focusManager.clearFocus()
                                            onUrlInputChange("")
                                            onSubmitUrl(urlInput)
                                        }
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("url_input")
                                        .onFocusChanged { state ->
                                            isFocused = state.isFocused
                                        }
                                )
                            }

                            if (isFocused && urlInput.isNotEmpty()) {
                                IconButton(
                                    onClick = {
                                        urlInput = ""
                                        onUrlInputChange("")
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = null,
                                        tint = SlateTextSecondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.width(4.dp))

                    // Square Rounded Tab Count Button (1..10)
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(onClick = onOpenTabGrid)
                            .testTag("tab_switcher_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MidnightSurface,
                            border = BorderStroke(1.8.dp, SlateTextPrimary),
                            modifier = Modifier.size(22.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = openTabCount.toString(),
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = SlateTextPrimary
                                )
                            }
                        }
                    }

                    // 3-Dot Chrome Overflow Menu Button
                    Box {
                        IconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("chrome_menu_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = stringResource(R.string.cd_overflow_menu),
                                tint = SlateTextPrimary
                            )
                        }

                        ChromeOverflowMenu(
                            expanded = menuExpanded,
                            activeTab = activeTab,
                            liveState = liveState,
                            canCreateNewTab = canCreateNewTab,
                            onDismiss = { menuExpanded = false },
                            onGoBack = {
                                menuExpanded = false
                                onGoBack()
                            },
                            onGoForward = {
                                menuExpanded = false
                                onGoForward()
                            },
                            onReloadOrStop = {
                                menuExpanded = false
                                onReloadOrStop()
                            },
                            onNewIsolatedTab = {
                                menuExpanded = false
                                onNewIsolatedTab()
                            },
                            onConfigureProxy = {
                                menuExpanded = false
                                onConfigureProxy()
                            },
                            onCheckSessionHealth = {
                                menuExpanded = false
                                onCheckSessionHealth()
                            },
                            onRenameTab = {
                                menuExpanded = false
                                onRenameTab()
                            },
                            onClearTabData = {
                                menuExpanded = false
                                onClearTabData()
                            },
                            onToggleDesktopSite = {
                                menuExpanded = false
                                onToggleDesktopSite()
                            },
                            onOpenFindInPage = {
                                menuExpanded = false
                                onOpenFindInPage()
                            },
                            onShareLink = {
                                menuExpanded = false
                                onShareLink()
                            },
                            onCopyLink = {
                                menuExpanded = false
                                onCopyLink()
                            },
                            onOpenHistory = {
                                menuExpanded = false
                                onOpenHistory()
                            }
                        )
                    }
                }
            }

            // Sugerencias del historial de ESTE contenedor al teclear.
            if (isFocused && historySuggestions.isNotEmpty() && urlInput != currentUrl) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .testTag("history_suggestions")
                ) {
                    historySuggestions.forEach { entry ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    focusManager.clearFocus()
                                    onSuggestionClick(entry.url)
                                }
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                        ) {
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
                        }
                    }
                }
            }

            AnimatedVisibility(visible = liveState.isLoading) {
                LinearProgressIndicator(
                    progress = { (liveState.progress.coerceIn(5, 100)) / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = ChromeBlue,
                    trackColor = HairlineBorder.copy(alpha = 0.25f)
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(HairlineBorder.copy(alpha = 0.55f))
            )
        }
    }
}

@Composable
private fun ChromeOverflowMenu(
    expanded: Boolean,
    activeTab: TabProfileEntity?,
    liveState: TabLiveState,
    canCreateNewTab: Boolean,
    onDismiss: () -> Unit,
    onGoBack: () -> Unit,
    onGoForward: () -> Unit,
    onReloadOrStop: () -> Unit,
    onNewIsolatedTab: () -> Unit,
    onConfigureProxy: () -> Unit,
    onCheckSessionHealth: () -> Unit,
    onRenameTab: () -> Unit,
    onClearTabData: () -> Unit,
    onToggleDesktopSite: () -> Unit,
    onOpenFindInPage: () -> Unit,
    onShareLink: () -> Unit,
    onCopyLink: () -> Unit,
    onOpenHistory: () -> Unit
) {
    val proxySummary = activeTab?.toProxyConfig()?.let { cfg ->
        if (cfg.isConfigured) cfg.summaryLabel() else null
    }

    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        containerColor = ElevatedContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .width(276.dp)
            .testTag("chrome_overflow_menu")
    ) {
        // Top Icon Strip: Back, Forward, Reload
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onGoBack,
                enabled = liveState.canGoBack,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("menu_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.cd_go_back),
                    tint = if (liveState.canGoBack) SlateTextPrimary else SlateTextMuted.copy(alpha = 0.4f)
                )
            }

            IconButton(
                onClick = onGoForward,
                enabled = liveState.canGoForward,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("menu_forward_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = stringResource(R.string.cd_go_forward),
                    tint = if (liveState.canGoForward) SlateTextPrimary else SlateTextMuted.copy(alpha = 0.4f)
                )
            }

            IconButton(
                onClick = onReloadOrStop,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("menu_reload_button")
            ) {
                Icon(
                    imageVector = if (liveState.isLoading) Icons.Rounded.Close else Icons.Rounded.Refresh,
                    contentDescription = stringResource(
                        if (liveState.isLoading) R.string.cd_stop_loading else R.string.cd_reload
                    ),
                    tint = SlateTextPrimary
                )
            }
        }

        HorizontalDivider(
            color = HairlineBorder,
            modifier = Modifier.padding(vertical = 4.dp)
        )

        DropdownMenuItem(
            text = {
                Text(
                    text = stringResource(R.string.menu_new_isolated_tab),
                    color = if (canCreateNewTab) SlateTextPrimary else SlateTextMuted
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.AddBox,
                    contentDescription = null,
                    tint = if (canCreateNewTab) SlateTextSecondary else SlateTextMuted
                )
            },
            enabled = canCreateNewTab,
            onClick = onNewIsolatedTab,
            modifier = Modifier.testTag("menu_new_tab")
        )

        DropdownMenuItem(
            text = {
                Column {
                    Text(
                        text = stringResource(R.string.menu_config_proxy),
                        color = SlateTextPrimary
                    )
                    if (proxySummary != null) {
                        Text(
                            text = proxySummary,
                            style = MaterialTheme.typography.labelSmall,
                            color = AmberProxy,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Router,
                    contentDescription = null,
                    tint = if (proxySummary != null) AmberProxy else SlateTextSecondary
                )
            },
            onClick = onConfigureProxy,
            modifier = Modifier.testTag("menu_config_proxy")
        )

        DropdownMenuItem(
            text = {
                Text(
                    text = stringResource(R.string.menu_session_health),
                    color = SlateTextPrimary
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.VerifiedUser,
                    contentDescription = null,
                    tint = CyberTeal
                )
            },
            onClick = onCheckSessionHealth,
            modifier = Modifier.testTag("menu_session_health")
        )

        DropdownMenuItem(
            text = {
                Column {
                    Text(
                        text = stringResource(R.string.menu_rename_tab),
                        color = SlateTextPrimary
                    )
                    activeTab?.let {
                        Text(
                            text = "${it.label} (${it.profileDirName})",
                            style = MaterialTheme.typography.labelSmall,
                            color = SlateTextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.DriveFileRenameOutline,
                    contentDescription = null,
                    tint = SlateTextSecondary
                )
            },
            onClick = onRenameTab,
            modifier = Modifier.testTag("menu_rename_tab")
        )

        DropdownMenuItem(
            text = {
                Text(
                    text = stringResource(R.string.menu_clear_tab_data),
                    color = SlateTextPrimary
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.CleaningServices,
                    contentDescription = null,
                    tint = SlateTextSecondary
                )
            },
            onClick = onClearTabData,
            modifier = Modifier.testTag("menu_clear_tab_data")
        )

        DropdownMenuItem(
            text = {
                Text(
                    text = stringResource(R.string.menu_desktop_site),
                    color = SlateTextPrimary
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.DesktopWindows,
                    contentDescription = null,
                    tint = if (liveState.isDesktopMode) ChromeBlue else SlateTextSecondary
                )
            },
            trailingIcon = {
                Checkbox(
                    checked = liveState.isDesktopMode,
                    onCheckedChange = null,
                    colors = CheckboxDefaults.colors(
                        checkedColor = ChromeBlue,
                        uncheckedColor = SlateTextSecondary,
                        checkmarkColor = OnChromeBlue
                    )
                )
            },
            onClick = onToggleDesktopSite,
            modifier = Modifier.testTag("menu_desktop_site")
        )

        DropdownMenuItem(
            text = {
                Text(
                    text = stringResource(R.string.menu_find_in_page),
                    color = SlateTextPrimary
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.FindInPage,
                    contentDescription = null,
                    tint = SlateTextSecondary
                )
            },
            onClick = onOpenFindInPage,
            modifier = Modifier.testTag("menu_find_in_page")
        )

        DropdownMenuItem(
            text = {
                Text(
                    text = stringResource(R.string.menu_history),
                    color = SlateTextPrimary
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.History,
                    contentDescription = null,
                    tint = SlateTextSecondary
                )
            },
            onClick = onOpenHistory,
            modifier = Modifier.testTag("menu_history")
        )

        val currentUrl = liveState.url.ifBlank { activeTab?.currentUrl.orEmpty() }
        val hasShareableUrl = currentUrl.startsWith("http://", ignoreCase = true) ||
            currentUrl.startsWith("https://", ignoreCase = true)

        DropdownMenuItem(
            text = {
                Text(
                    text = stringResource(R.string.menu_share_link),
                    color = if (hasShareableUrl) SlateTextPrimary else SlateTextMuted
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Share,
                    contentDescription = null,
                    tint = if (hasShareableUrl) SlateTextSecondary else SlateTextMuted
                )
            },
            enabled = hasShareableUrl,
            onClick = onShareLink,
            modifier = Modifier.testTag("menu_share_link")
        )

        DropdownMenuItem(
            text = {
                Text(
                    text = stringResource(R.string.menu_copy_link),
                    color = if (hasShareableUrl) SlateTextPrimary else SlateTextMuted
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.ContentCopy,
                    contentDescription = null,
                    tint = if (hasShareableUrl) SlateTextSecondary else SlateTextMuted
                )
            },
            enabled = hasShareableUrl,
            onClick = onCopyLink,
            modifier = Modifier.testTag("menu_copy_link")
        )
    }
}

@Composable
private fun ChromeFindInPageBar(
    findInPage: FindInPageState,
    onQueryChange: (String) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            modifier = Modifier
                .weight(1f)
                .height(40.dp),
            shape = RoundedCornerShape(20.dp),
            color = HighestContainer
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (findInPage.query.isEmpty()) {
                        Text(
                            text = stringResource(R.string.find_in_page_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = SlateTextSecondary,
                            maxLines = 1
                        )
                    }
                    BasicTextField(
                        value = findInPage.query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = SlateTextPrimary),
                        cursorBrush = SolidColor(ChromeBlue),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { onNext() }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("find_in_page_input")
                    )
                }

                if (findInPage.query.isNotEmpty()) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "${findInPage.currentMatch}/${findInPage.totalMatches}",
                        style = MaterialTheme.typography.labelSmall,
                        color = SlateTextSecondary
                    )
                }
            }
        }

        IconButton(
            onClick = onPrevious,
            enabled = findInPage.query.isNotEmpty(),
            modifier = Modifier
                .size(42.dp)
                .testTag("find_prev_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowUp,
                contentDescription = stringResource(R.string.cd_find_prev),
                tint = if (findInPage.query.isNotEmpty()) SlateTextPrimary else SlateTextMuted
            )
        }

        IconButton(
            onClick = onNext,
            enabled = findInPage.query.isNotEmpty(),
            modifier = Modifier
                .size(42.dp)
                .testTag("find_next_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = stringResource(R.string.cd_find_next),
                tint = if (findInPage.query.isNotEmpty()) SlateTextPrimary else SlateTextMuted
            )
        }

        IconButton(
            onClick = onClose,
            modifier = Modifier
                .size(42.dp)
                .testTag("find_close_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = stringResource(R.string.cd_find_close),
                tint = SlateTextPrimary
            )
        }
    }
}
