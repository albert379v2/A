package com.example.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.TabProfileEntity
import com.example.ui.theme.ChromeBlue
import com.example.ui.theme.ElevatedContainer
import com.example.ui.theme.OnChromeBlue
import com.example.ui.theme.SlateTextPrimary
import com.example.ui.theme.SlateTextSecondary

@Composable
fun RenameTabDialog(
    tab: TabProfileEntity,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var label by remember(tab.id) { mutableStateOf(tab.label) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ElevatedContainer,
        titleContentColor = SlateTextPrimary,
        textContentColor = SlateTextSecondary,
        title = {
            Text(
                text = stringResource(R.string.rename_tab_title),
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Contenedor: filesDir/profiles/${tab.profileDirName}",
                    style = MaterialTheme.typography.labelSmall,
                    color = SlateTextSecondary
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text(stringResource(R.string.tab_label_field)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rename_tab_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(label) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = ChromeBlue,
                    contentColor = OnChromeBlue
                ),
                modifier = Modifier.testTag("rename_tab_confirm_button")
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
