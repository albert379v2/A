package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ProxyConfig
import com.example.data.ProxyType
import com.example.data.TabProfileEntity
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TabConfigDialog(
    tab: TabProfileEntity,
    onDismiss: () -> Unit,
    onSave: (label: String, proxyConfig: ProxyConfig) -> Unit
) {
    val initialProxy = tab.toProxyConfig()
    var label by remember(tab.id) { mutableStateOf(tab.label) }
    var proxyType by remember(tab.id) { mutableStateOf(initialProxy.type) }
    var host by remember(tab.id) { mutableStateOf(initialProxy.host) }
    var portText by remember(tab.id) {
        mutableStateOf(if (initialProxy.port > 0) initialProxy.port.toString() else "")
    }
    var username by remember(tab.id) { mutableStateOf(initialProxy.username) }
    var password by remember(tab.id) { mutableStateOf(initialProxy.password) }
    var showPassword by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MidnightSurface,
        titleContentColor = SlateTextPrimary,
        textContentColor = SlateTextSecondary,
        title = {
            Column {
                Text(
                    text = stringResource(R.string.edit_tab_title),
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(4.dp))
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = ObsidianBg,
                    border = BorderStroke(1.dp, HairlineBorder)
                ) {
                    Text(
                        text = "Carpeta: filesDir/profiles/${tab.profileDirName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = CyberTeal,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text(stringResource(R.string.tab_label_field)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("config_tab_label_input")
                )

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = stringResource(R.string.proxy_section_title),
                    style = MaterialTheme.typography.labelMedium,
                    color = SlateTextPrimary
                )
                Spacer(modifier = Modifier.height(6.dp))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ProxyType.entries.forEach { type ->
                        val selected = proxyType == type
                        val chipAccent = if (type == ProxyType.DIRECT) CyberTeal else AmberProxy
                        FilterChip(
                            selected = selected,
                            onClick = {
                                proxyType = type
                                validationError = null
                            },
                            label = {
                                Text(
                                    text = type.displayName,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = ElevatedContainer,
                                labelColor = SlateTextSecondary,
                                selectedContainerColor = chipAccent.copy(alpha = 0.2f),
                                selectedLabelColor = chipAccent
                            ),
                            modifier = Modifier.testTag("proxy_type_${type.name.lowercase()}")
                        )
                    }
                }

                AnimatedVisibility(visible = proxyType != ProxyType.DIRECT) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Spacer(modifier = Modifier.height(10.dp))

                        Row(modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = host,
                                onValueChange = {
                                    host = it
                                    validationError = null
                                },
                                label = { Text(stringResource(R.string.proxy_host_field)) },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1.7f)
                                    .testTag("proxy_host_input")
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            OutlinedTextField(
                                value = portText,
                                onValueChange = { input ->
                                    if (input.all { it.isDigit() } && input.length <= 5) {
                                        portText = input
                                        validationError = null
                                    }
                                },
                                label = { Text(stringResource(R.string.proxy_port_field)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("proxy_port_input")
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it },
                            label = { Text(stringResource(R.string.proxy_user_field)) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("proxy_username_input")
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text(stringResource(R.string.proxy_pass_field)) },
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
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("proxy_password_input")
                        )
                    }
                }

                validationError?.let { err ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = CoralAlert
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (proxyType == ProxyType.DIRECT) {
                        onSave(
                            label,
                            ProxyConfig(type = ProxyType.DIRECT)
                        )
                    } else {
                        val trimmedHost = host.trim()
                        val parsedPort = portText.toIntOrNull() ?: 0
                        if (trimmedHost.isEmpty()) {
                            validationError = "Ingresa un Host o IP válido para el proxy."
                            return@Button
                        }
                        if (parsedPort !in 1..65535) {
                            validationError = "Ingresa un puerto válido entre 1 y 65535."
                            return@Button
                        }
                        onSave(
                            label,
                            ProxyConfig(
                                type = proxyType,
                                host = trimmedHost,
                                port = parsedPort,
                                username = username.trim(),
                                password = password
                            )
                        )
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = CyberTeal,
                    contentColor = OnCyberTeal
                ),
                modifier = Modifier.testTag("save_tab_config_button")
            ) {
                Text(stringResource(R.string.save_changes))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel), color = SlateTextSecondary)
            }
        }
    )
}
