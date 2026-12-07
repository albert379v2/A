package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.TabProfileEntity
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CyberTeal
import com.example.ui.theme.MidnightSurface
import com.example.ui.theme.OnCoralAlert
import com.example.ui.theme.SlateTextPrimary
import com.example.ui.theme.SlateTextSecondary

@Composable
fun CloseTabConfirmDialog(
    tab: TabProfileEntity,
    onDismiss: () -> Unit,
    onCloseAndKeepData: () -> Unit,
    onCloseAndWipeData: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MidnightSurface,
        titleContentColor = SlateTextPrimary,
        textContentColor = SlateTextSecondary,
        title = {
            Text(
                text = stringResource(R.string.close_tab_dialog_title, tab.label),
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(
                        R.string.close_tab_dialog_body,
                        "filesDir/profiles/${tab.profileDirName}"
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(2.dp))
                Button(
                    onClick = onCloseAndWipeData,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CoralAlert,
                        contentColor = OnCoralAlert
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("close_wipe_button")
                ) {
                    Text(stringResource(R.string.close_and_wipe))
                }
                OutlinedButton(
                    onClick = onCloseAndKeepData,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("close_keep_button")
                ) {
                    Text(
                        text = stringResource(R.string.close_and_keep),
                        color = CyberTeal
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel), color = SlateTextSecondary)
            }
        }
    )
}
