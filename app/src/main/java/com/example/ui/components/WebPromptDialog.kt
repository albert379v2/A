package com.example.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.browser.WebPromptRequest
import com.example.ui.theme.ChromeBlue
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.MidnightSurface
import com.example.ui.theme.OnChromeBlue
import com.example.ui.theme.SlateTextMuted
import com.example.ui.theme.SlateTextPrimary
import com.example.ui.theme.SlateTextSecondary
import org.mozilla.geckoview.GeckoSession.PromptDelegate

@Composable
fun WebPromptDialogHost(
    prompt: WebPromptRequest?,
    onFinished: () -> Unit
) {
    if (prompt == null) return

    val context = LocalContext.current

    when (prompt) {
        is WebPromptRequest.FilePicker -> {
            val singleLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) {
                    prompt.confirmUris(context, listOf(uri))
                } else {
                    prompt.dismiss()
                }
                onFinished()
            }
            val multipleLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenMultipleDocuments()
            ) { uris ->
                if (uris.isNotEmpty()) {
                    prompt.confirmUris(context, uris)
                } else {
                    prompt.dismiss()
                }
                onFinished()
            }
            LaunchedEffect(prompt) {
                if (prompt.isMultiple) {
                    multipleLauncher.launch(prompt.mimeTypes)
                } else {
                    singleLauncher.launch(prompt.mimeTypes)
                }
            }
        }

        is WebPromptRequest.Choice -> {
            val items = prompt.flattenedItems
            val selectedChoices = remember(prompt) {
                mutableStateListOf<PromptDelegate.ChoicePrompt.Choice>().apply {
                    addAll(items.filter { !it.isGroupHeader && it.choice.selected }.map { it.choice })
                }
            }

            AlertDialog(
                onDismissRequest = {
                    prompt.dismiss()
                    onFinished()
                },
                containerColor = MidnightSurface,
                titleContentColor = SlateTextPrimary,
                textContentColor = SlateTextSecondary,
                title = {
                    Text(
                        text = prompt.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                text = {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp)
                            .testTag("web_choice_prompt_list")
                    ) {
                        itemsIndexed(items) { index, item ->
                            if (item.isGroupHeader) {
                                Text(
                                    text = item.choice.label.orEmpty(),
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = ChromeBlue,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(
                                            start = (item.indentLevel * 12 + 8).dp,
                                            top = 10.dp,
                                            bottom = 4.dp,
                                            end = 8.dp
                                        )
                                )
                            } else {
                                val choice = item.choice
                                val isDisabled = choice.disabled
                                val isSelected = if (prompt.isMultiple) {
                                    selectedChoices.any { it.id == choice.id && it.label == choice.label }
                                } else {
                                    choice.selected
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(enabled = !isDisabled) {
                                            if (prompt.isMultiple) {
                                                val idx = selectedChoices.indexOfFirst {
                                                    it.id == choice.id && it.label == choice.label
                                                }
                                                if (idx >= 0) {
                                                    selectedChoices.removeAt(idx)
                                                } else {
                                                    selectedChoices.add(choice)
                                                }
                                            } else {
                                                prompt.confirmSingle(choice)
                                                onFinished()
                                            }
                                        }
                                        .padding(
                                            start = (item.indentLevel * 14 + 4).dp,
                                            end = 8.dp,
                                            top = 6.dp,
                                            bottom = 6.dp
                                        )
                                        .testTag("web_choice_item_$index")
                                ) {
                                    if (prompt.isMultiple) {
                                        Checkbox(
                                            checked = isSelected,
                                            enabled = !isDisabled,
                                            onCheckedChange = null,
                                            colors = CheckboxDefaults.colors(
                                                checkedColor = ChromeBlue,
                                                checkmarkColor = OnChromeBlue,
                                                uncheckedColor = SlateTextMuted
                                            )
                                        )
                                    } else {
                                        RadioButton(
                                            selected = isSelected,
                                            enabled = !isDisabled,
                                            onClick = null,
                                            colors = RadioButtonDefaults.colors(
                                                selectedColor = ChromeBlue,
                                                unselectedColor = SlateTextMuted
                                            )
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = choice.label.orEmpty(),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = when {
                                            isDisabled -> SlateTextMuted.copy(alpha = 0.5f)
                                            isSelected -> ChromeBlue
                                            else -> SlateTextPrimary
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                if (index < items.lastIndex) {
                                    HorizontalDivider(color = HairlineBorder.copy(alpha = 0.35f))
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    if (prompt.isMultiple) {
                        Button(
                            onClick = {
                                prompt.confirmMultiple(selectedChoices.toList())
                                onFinished()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ChromeBlue,
                                contentColor = OnChromeBlue
                            ),
                            modifier = Modifier.testTag("web_choice_confirm_button")
                        ) {
                            Text("Aceptar")
                        }
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            prompt.dismiss()
                            onFinished()
                        },
                        modifier = Modifier.testTag("web_choice_cancel_button")
                    ) {
                        Text("Cancelar", color = SlateTextSecondary)
                    }
                }
            )
        }

        is WebPromptRequest.Alert -> {
            AlertDialog(
                onDismissRequest = {
                    prompt.dismiss()
                    onFinished()
                },
                containerColor = MidnightSurface,
                titleContentColor = SlateTextPrimary,
                textContentColor = SlateTextSecondary,
                title = { Text(prompt.title, style = MaterialTheme.typography.titleMedium) },
                text = { Text(prompt.message, style = MaterialTheme.typography.bodyMedium) },
                confirmButton = {
                    Button(
                        onClick = {
                            prompt.dismiss()
                            onFinished()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ChromeBlue,
                            contentColor = OnChromeBlue
                        )
                    ) {
                        Text("Aceptar")
                    }
                }
            )
        }

        is WebPromptRequest.Confirm -> {
            AlertDialog(
                onDismissRequest = {
                    prompt.dismiss()
                    onFinished()
                },
                containerColor = MidnightSurface,
                titleContentColor = SlateTextPrimary,
                textContentColor = SlateTextSecondary,
                title = { Text(prompt.title, style = MaterialTheme.typography.titleMedium) },
                text = { Text(prompt.message, style = MaterialTheme.typography.bodyMedium) },
                confirmButton = {
                    Button(
                        onClick = {
                            prompt.confirmPositive()
                            onFinished()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ChromeBlue,
                            contentColor = OnChromeBlue
                        )
                    ) {
                        Text("Aceptar")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            prompt.confirmNegative()
                            onFinished()
                        }
                    ) {
                        Text("Cancelar", color = SlateTextSecondary)
                    }
                }
            )
        }

        is WebPromptRequest.TextInput -> {
            var input by remember(prompt) { mutableStateOf(prompt.defaultValue) }
            AlertDialog(
                onDismissRequest = {
                    prompt.dismiss()
                    onFinished()
                },
                containerColor = MidnightSurface,
                titleContentColor = SlateTextPrimary,
                textContentColor = SlateTextSecondary,
                title = { Text(prompt.title, style = MaterialTheme.typography.titleMedium) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (prompt.message.isNotBlank()) {
                            Text(prompt.message, style = MaterialTheme.typography.bodyMedium)
                        }
                        OutlinedTextField(
                            value = input,
                            onValueChange = { input = it },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            prompt.confirmText(input)
                            onFinished()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ChromeBlue,
                            contentColor = OnChromeBlue
                        )
                    ) {
                        Text("Aceptar")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            prompt.dismiss()
                            onFinished()
                        }
                    ) {
                        Text("Cancelar", color = SlateTextSecondary)
                    }
                }
            )
        }

        is WebPromptRequest.DateTime -> {
            var input by remember(prompt) { mutableStateOf(prompt.defaultValue) }
            AlertDialog(
                onDismissRequest = {
                    prompt.dismiss()
                    onFinished()
                },
                containerColor = MidnightSurface,
                titleContentColor = SlateTextPrimary,
                textContentColor = SlateTextSecondary,
                title = { Text(prompt.title, style = MaterialTheme.typography.titleMedium) },
                text = {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        label = { Text(prompt.formatHint) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            prompt.confirmDateTime(input)
                            onFinished()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ChromeBlue,
                            contentColor = OnChromeBlue
                        )
                    ) {
                        Text("Aceptar")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            prompt.dismiss()
                            onFinished()
                        }
                    ) {
                        Text("Cancelar", color = SlateTextSecondary)
                    }
                }
            )
        }

        is WebPromptRequest.Color -> {
            var input by remember(prompt) { mutableStateOf(prompt.defaultValue) }
            AlertDialog(
                onDismissRequest = {
                    prompt.dismiss()
                    onFinished()
                },
                containerColor = MidnightSurface,
                titleContentColor = SlateTextPrimary,
                textContentColor = SlateTextSecondary,
                title = { Text(prompt.title, style = MaterialTheme.typography.titleMedium) },
                text = {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        label = { Text("#RRGGBB") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            prompt.confirmColor(input)
                            onFinished()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ChromeBlue,
                            contentColor = OnChromeBlue
                        )
                    ) {
                        Text("Aceptar")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            prompt.dismiss()
                            onFinished()
                        }
                    ) {
                        Text("Cancelar", color = SlateTextSecondary)
                    }
                }
            )
        }

        is WebPromptRequest.Auth -> {
            var username by remember(prompt) { mutableStateOf(prompt.defaultUsername) }
            var password by remember(prompt) { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = {
                    prompt.dismiss()
                    onFinished()
                },
                containerColor = MidnightSurface,
                titleContentColor = SlateTextPrimary,
                textContentColor = SlateTextSecondary,
                title = { Text(prompt.title, style = MaterialTheme.typography.titleMedium) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "${prompt.host} pide usuario y contraseña.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        if (prompt.previousFailed) {
                            Text(
                                "El intento anterior no fue aceptado.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (prompt.message.isNotBlank()) {
                            Text(prompt.message, style = MaterialTheme.typography.bodySmall)
                        }
                        if (!prompt.onlyPassword) {
                            OutlinedTextField(
                                value = username,
                                onValueChange = { username = it },
                                label = { Text("Usuario") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("Contraseña") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            "Solo se envía a ${prompt.host} y no se guarda.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            prompt.confirmCredentials(username.trim(), password)
                            onFinished()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ChromeBlue,
                            contentColor = OnChromeBlue
                        )
                    ) {
                        Text("Iniciar sesión")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            prompt.dismiss()
                            onFinished()
                        }
                    ) {
                        Text("Cancelar", color = SlateTextSecondary)
                    }
                }
            )
        }
    }
}
