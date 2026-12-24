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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.VisibilityOff as IncognitoIcon
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.browser.ProxyAutodetectRules
import com.example.browser.ProxyTestResult
import com.example.browser.ProxyTester
import com.example.data.DevicePreset
import com.example.data.NewTabProfileConfig
import com.example.data.ProfileLocale
import com.example.data.ProxyConfig
import com.example.data.ProxyType
import com.example.data.TabProfileRepository
import kotlinx.coroutines.launch
import com.example.ui.theme.AmberProxy
import com.example.ui.theme.ChromeBlue
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CyberTeal
import com.example.ui.theme.ElevatedContainer
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.HighestContainer
import com.example.ui.theme.MidnightSurface
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.OnChromeBlue
import com.example.ui.theme.SlateTextMuted
import com.example.ui.theme.SlateTextPrimary
import com.example.ui.theme.SlateTextSecondary
import kotlin.random.Random

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NewTabSetupDialog(
    suggestedSlot: Int,
    onDismiss: () -> Unit,
    onCreateTab: (NewTabProfileConfig) -> Unit,
    savedProxies: List<com.example.data.SavedProxyEntity> = emptyList(),
    onSaveProxyToBank: (com.example.data.SavedProxyEntity) -> Unit = {}
) {
    var label by remember(suggestedSlot) { mutableStateOf("Contenedor $suggestedSlot") }
    var initialUrl by remember { mutableStateOf(TabProfileRepository.DEFAULT_HOME_URL) }
    var isIncognito by remember { mutableStateOf(false) }
    var devicePreset by remember { mutableStateOf(DevicePreset.POCO_F3) }
    var customUa by remember { mutableStateOf("") }
    var locale by remember { mutableStateOf(ProfileLocale.ES_ES) }
    var timezoneOverride by remember { mutableStateOf("") }
    var antiFingerprint by remember { mutableStateOf(true) }
    var blockWebRtc by remember { mutableStateOf(true) }
    var fingerprintSeed by remember { mutableIntStateOf(Random.nextInt(10000, 999999)) }

    val scope = rememberCoroutineScope()
    var proxyType by remember { mutableStateOf(ProxyType.DIRECT) }
    var host by remember { mutableStateOf("") }
    var portText by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }
    var testingProxy by remember { mutableStateOf(false) }
    var proxyTestResult by remember { mutableStateOf<ProxyTestResult?>(null) }
    var showProxyBankPicker by remember { mutableStateOf(false) }
    var bankFeedback by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MidnightSurface,
        titleContentColor = SlateTextPrimary,
        textContentColor = SlateTextSecondary,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Nueva pestaña aislada",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Carpeta física: profiles/tab_$suggestedSlot",
                        style = MaterialTheme.typography.labelSmall,
                        color = ChromeBlue
                    )
                }

                AssistChip(
                    onClick = {
                        val picked = DevicePreset.randomPhonePreset()
                        devicePreset = picked
                        fingerprintSeed = Random.nextInt(10000, 999999)
                        label = "${picked.shortBadge} #$suggestedSlot"
                        antiFingerprint = true
                        blockWebRtc = true
                    },
                    label = { Text("Aleatorio", style = MaterialTheme.typography.labelSmall) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Casino,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = ChromeBlue
                        )
                    },
                    colors = AssistChipDefaults.assistChipColors(
                        containerColor = HighestContainer,
                        labelColor = SlateTextPrimary
                    ),
                    modifier = Modifier.testTag("randomize_profile_button")
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // 1. Label & Start URL
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Etiqueta del perfil") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_tab_label_input")
                )

                OutlinedTextField(
                    value = initialUrl,
                    onValueChange = { initialUrl = it },
                    label = { Text("URL de inicio") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_tab_url_input")
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf(
                        "DuckDuckGo" to "https://duckduckgo.com",
                        "BrowserLeaks" to "https://browserleaks.com/javascript",
                        "Whoer IP" to "https://whoer.net"
                    ).forEach { (title, url) ->
                        AssistChip(
                            onClick = { initialUrl = url },
                            label = { Text(title, style = MaterialTheme.typography.labelSmall) },
                            colors = AssistChipDefaults.assistChipColors(
                                containerColor = ElevatedContainer,
                                labelColor = SlateTextSecondary
                            )
                        )
                    }
                }

                HorizontalDivider(color = HairlineBorder.copy(alpha = 0.7f))

                // 2. Incognito & Antidetect Toggles
                ProfileToggleRow(
                    title = "Modo incógnito",
                    subtitle = "No guarda cookies ni historial en disco al cerrar",
                    checked = isIncognito,
                    onCheckedChange = { isIncognito = it },
                    testTag = "toggle_incognito"
                )

                ProfileToggleRow(
                    title = "Suplantación de huella (Antidetect)",
                    subtitle = "Hardware, WebGL, pantalla y ruido único en Canvas (#$fingerprintSeed)",
                    checked = antiFingerprint,
                    onCheckedChange = { antiFingerprint = it },
                    testTag = "toggle_antifingerprint"
                )

                ProfileToggleRow(
                    title = "Bloquear fugas WebRTC",
                    subtitle = "Evita exponer la IP real local o del ISP",
                    checked = blockWebRtc,
                    onCheckedChange = { blockWebRtc = it },
                    testTag = "toggle_webrtc"
                )

                HorizontalDivider(color = HairlineBorder.copy(alpha = 0.7f))

                // 3. Emulated Phone / User-Agent
                Text(
                    text = "Teléfono emulado / User-Agent",
                    style = MaterialTheme.typography.labelMedium,
                    color = SlateTextPrimary
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DevicePreset.entries.forEach { preset ->
                        FilterChip(
                            selected = devicePreset == preset,
                            onClick = {
                                devicePreset = preset
                                validationError = null
                            },
                            label = {
                                Text(
                                    text = preset.shortBadge,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = HighestContainer,
                                labelColor = SlateTextSecondary,
                                selectedContainerColor = ChromeBlue.copy(alpha = 0.2f),
                                selectedLabelColor = ChromeBlue
                            ),
                            modifier = Modifier.testTag("device_preset_${preset.name.lowercase()}")
                        )
                    }
                }

                if (devicePreset == DevicePreset.CUSTOM) {
                    OutlinedTextField(
                        value = customUa,
                        onValueChange = {
                            customUa = it
                            validationError = null
                        },
                        label = { Text("User-Agent personalizado") },
                        minLines = 2,
                        maxLines = 3,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("custom_ua_input")
                    )
                } else if (devicePreset != DevicePreset.NATIVE) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = ObsidianBg,
                        border = BorderStroke(1.dp, HairlineBorder.copy(alpha = 0.7f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.PhoneAndroid,
                                    contentDescription = null,
                                    tint = CyberTeal,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "${devicePreset.hardwareConcurrency} núcleos · ${devicePreset.screenWidth}×${devicePreset.screenHeight} · ${devicePreset.webglRenderer}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CyberTeal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = devicePreset.userAgent,
                                style = MaterialTheme.typography.labelSmall,
                                color = SlateTextMuted,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // 4. Locale / Language
                Text(
                    text = "Idioma y cabecera Accept-Language",
                    style = MaterialTheme.typography.labelMedium,
                    color = SlateTextPrimary
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ProfileLocale.entries.forEach { loc ->
                        FilterChip(
                            selected = locale == loc,
                            onClick = { locale = loc },
                            label = {
                                Text(text = loc.code, style = MaterialTheme.typography.labelSmall)
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = HighestContainer,
                                labelColor = SlateTextSecondary,
                                selectedContainerColor = ChromeBlue.copy(alpha = 0.2f),
                                selectedLabelColor = ChromeBlue
                            )
                        )
                    }
                }

                if (timezoneOverride.isNotBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Zona horaria alineada: $timezoneOverride",
                            style = MaterialTheme.typography.labelSmall,
                            color = CyberTeal,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { timezoneOverride = "" }) {
                            Text("Usar sistema", style = MaterialTheme.typography.labelSmall, color = SlateTextSecondary)
                        }
                    }
                }

                HorizontalDivider(color = HairlineBorder.copy(alpha = 0.7f))

                // 5. Per-Tab Proxy
                Text(
                    text = "Proxy individual de pestaña",
                    style = MaterialTheme.typography.labelMedium,
                    color = SlateTextPrimary
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ProxyType.entries.forEach { type ->
                        val chipAccent = if (type == ProxyType.DIRECT) CyberTeal else AmberProxy
                        FilterChip(
                            selected = proxyType == type,
                            onClick = {
                                proxyType = type
                                validationError = null
                                proxyTestResult = null
                            },
                            label = {
                                Text(
                                    text = type.displayName,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = HighestContainer,
                                labelColor = SlateTextSecondary,
                                selectedContainerColor = chipAccent.copy(alpha = 0.2f),
                                selectedLabelColor = chipAccent
                            ),
                            modifier = Modifier.testTag("new_tab_proxy_${type.name.lowercase()}")
                        )
                    }
                }

                OutlinedButton(
                    onClick = { showProxyBankPicker = true },
                    border = BorderStroke(1.dp, AmberProxy.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("select_proxy_from_bank_button")
                ) {
                    Text(
                        "Seleccionar del banco (${savedProxies.size} disp.)",
                        color = AmberProxy
                    )
                }

                if (showProxyBankPicker) {
                    ProxyBankPickerDialog(
                        entries = savedProxies,
                        onDismiss = { showProxyBankPicker = false },
                        onSelect = { entry ->
                            // Solo rellena el formulario; no guarda el perfil.
                            val fields =
                                com.example.data.ProxyBankRules.formFieldsFrom(entry)
                            proxyType = fields.type
                            host = fields.host
                            portText = fields.portText
                            username = fields.username
                            password = fields.password
                            validationError = null
                            proxyTestResult = null
                            bankFeedback = null
                            showProxyBankPicker = false
                        }
                    )
                }

                AnimatedVisibility(visible = proxyType != ProxyType.DIRECT) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Puedes pegar host:puerto o http://usuario:clave@host:puerto en Host.",
                            style = MaterialTheme.typography.labelSmall,
                            color = SlateTextMuted
                        )
                        Row(modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = host,
                                onValueChange = {
                                    host = it
                                    validationError = null
                                    proxyTestResult = null
                                },
                                label = { Text("Host / IP") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1.6f)
                                    .testTag("new_tab_proxy_host")
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            OutlinedTextField(
                                value = portText,
                                onValueChange = { input ->
                                    if (input.all { it.isDigit() } && input.length <= 5) {
                                        portText = input
                                        validationError = null
                                        proxyTestResult = null
                                    }
                                },
                                label = { Text("Puerto") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("new_tab_proxy_port")
                            )
                        }

                        OutlinedTextField(
                            value = username,
                            onValueChange = {
                                username = it
                                proxyTestResult = null
                            },
                            label = { Text("Usuario (opcional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = password,
                            onValueChange = {
                                password = it
                                proxyTestResult = null
                            },
                            label = { Text("Contraseña (opcional)") },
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
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedButton(
                            onClick = {
                                val parsed = ProxyConfig.parseInput(
                                    selectedType = proxyType,
                                    rawHost = host,
                                    rawPortText = portText,
                                    rawUsername = username,
                                    rawPassword = password
                                ).getOrElse { err ->
                                    validationError = err.message ?: "Proxy inválido."
                                    proxyTestResult = null
                                    return@OutlinedButton
                                }
                                proxyType = parsed.type
                                host = parsed.host
                                portText = parsed.port.toString()
                                username = parsed.username
                                password = parsed.password
                                validationError = null
                                proxyTestResult = null
                                testingProxy = true
                                scope.launch {
                                    val result = ProxyTester.test(parsed)
                                    proxyTestResult = result
                                    testingProxy = false
                                }
                            },
                            enabled = !testingProxy,
                            border = BorderStroke(1.dp, AmberProxy.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("new_tab_test_proxy_button")
                        ) {
                            if (testingProxy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = AmberProxy
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Probando conexión…", color = AmberProxy)
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.NetworkCheck,
                                    contentDescription = null,
                                    tint = AmberProxy,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Probar proxy", color = AmberProxy)
                            }
                        }

                        proxyTestResult?.let { result ->
                            val accent = if (result.ok) CyberTeal else CoralAlert
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = accent.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (result.ok) {
                                            Icons.Rounded.CheckCircle
                                        } else {
                                            Icons.Rounded.ErrorOutline
                                        },
                                        contentDescription = null,
                                        tint = accent,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = result.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = accent
                                    )
                                }
                            }
                        }

                        AutodetectProxySection(
                            proxyType = proxyType,
                            host = host,
                            portText = portText,
                            username = username,
                            password = password,
                            testTag = "new_tab_autodetect_proxy_button",
                            onParsedProxy = { parsed ->
                                proxyType = parsed.type
                                host = parsed.host
                                portText = parsed.port.toString()
                                username = parsed.username
                                password = parsed.password
                                validationError = null
                            },
                            onDetected = { detected ->
                                val update = ProxyAutodetectRules.applyToForm(
                                    currentTimezoneOverride = timezoneOverride,
                                    currentLocale = locale,
                                    detected = detected
                                )
                                timezoneOverride = update.timezoneOverride
                                locale = update.locale
                                update.message
                            }
                        )
                    }
                }

                if (proxyType != ProxyType.DIRECT) {
                    OutlinedButton(
                        onClick = {
                            val parsed = ProxyConfig.parseInput(
                                selectedType = proxyType,
                                rawHost = host,
                                rawPortText = portText,
                                rawUsername = username,
                                rawPassword = password
                            ).getOrElse { err ->
                                validationError = err.message ?: "Proxy inválido."
                                return@OutlinedButton
                            }
                            onSaveProxyToBank(
                                com.example.data.SavedProxyEntity(
                                    label = "",
                                    proxyType = parsed.type.name,
                                    host = parsed.host,
                                    port = parsed.port,
                                    username = parsed.username,
                                    password = parsed.password
                                )
                            )
                            bankFeedback =
                                "Guardando en el banco (si ya existía, no se duplica)."
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("save_proxy_to_bank_button")
                    ) {
                        Text("Guardar en el banco", color = SlateTextSecondary)
                    }
                    bankFeedback?.let { feedback ->
                        Text(
                            feedback,
                            style = MaterialTheme.typography.labelSmall,
                            color = SlateTextMuted
                        )
                    }
                }

                validationError?.let { err ->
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
                    if (devicePreset == DevicePreset.CUSTOM && customUa.isBlank()) {
                        validationError = "Ingresa un User-Agent personalizado o elige un modelo."
                        return@Button
                    }
                    val finalProxy = ProxyConfig.parseInput(
                        selectedType = proxyType,
                        rawHost = host,
                        rawPortText = portText,
                        rawUsername = username,
                        rawPassword = password
                    ).getOrElse { err ->
                        validationError = err.message ?: "Proxy inválido."
                        return@Button
                    }
                    onCreateTab(
                        NewTabProfileConfig(
                            label = label,
                            initialUrl = initialUrl,
                            isIncognito = isIncognito,
                            devicePreset = devicePreset,
                            customUserAgent = customUa,
                            locale = locale,
                            timezoneOverride = timezoneOverride.trim(),
                            antiFingerprint = antiFingerprint,
                            blockWebRtc = blockWebRtc,
                            proxyConfig = finalProxy,
                            fingerprintSeed = fingerprintSeed
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = ChromeBlue,
                    contentColor = OnChromeBlue
                ),
                modifier = Modifier.testTag("confirm_create_tab_button")
            ) {
                Text("Crear e iniciar")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar", color = SlateTextSecondary)
            }
        }
    )
}

@Composable
private fun ProfileToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = SlateTextPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = SlateTextSecondary
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = OnChromeBlue,
                checkedTrackColor = ChromeBlue,
                uncheckedThumbColor = SlateTextSecondary,
                uncheckedTrackColor = HighestContainer
            ),
            modifier = Modifier.testTag(testTag)
        )
    }
}
