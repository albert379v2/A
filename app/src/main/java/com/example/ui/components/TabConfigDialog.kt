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
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.browser.ProxyAutodetectRules
import com.example.browser.ProxyTestResult
import com.example.browser.ProxyTester
import com.example.data.DevicePreset
import com.example.data.NewTabProfileConfig
import com.example.data.ProfileLocale
import com.example.data.ProxyConfig
import com.example.data.ProxyType
import com.example.data.TabProfileEntity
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
import com.example.ui.theme.OnCyberTeal
import com.example.ui.theme.SlateTextMuted
import com.example.ui.theme.SlateTextPrimary
import com.example.ui.theme.SlateTextSecondary
import kotlin.random.Random

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TabConfigDialog(
    tab: TabProfileEntity,
    onDismiss: () -> Unit,
    onSave: (NewTabProfileConfig) -> Unit,
    onAnalyzeSession: ((TabProfileEntity) -> Unit)? = null,
    savedProxies: List<com.example.data.SavedProxyEntity> = emptyList(),
    onSaveProxyToBank: (com.example.data.SavedProxyEntity) -> Unit = {}
) {
    val initialProxy = tab.toProxyConfig()
    var label by remember(tab.id) { mutableStateOf(tab.label) }
    var isIncognito by remember(tab.id) { mutableStateOf(tab.isIncognito) }
    var devicePreset by remember(tab.id) { mutableStateOf(tab.toDevicePreset()) }
    var customUa by remember(tab.id) { mutableStateOf(tab.customUserAgent) }
    var locale by remember(tab.id, tab.localeCode) { mutableStateOf(tab.toProfileLocale()) }
    var timezoneOverride by remember(tab.id, tab.timezoneOverride) { mutableStateOf(tab.timezoneOverride) }
    var antiFingerprint by remember(tab.id) { mutableStateOf(tab.antiFingerprint) }
    var blockWebRtc by remember(tab.id) { mutableStateOf(tab.blockWebRtc) }
    var fingerprintSeed by remember(tab.id) { mutableIntStateOf(tab.fingerprintSeed) }

    val scope = rememberCoroutineScope()
    var proxyType by remember(tab.id) { mutableStateOf(initialProxy.type) }
    var host by remember(tab.id) { mutableStateOf(initialProxy.host) }
    var portText by remember(tab.id) {
        mutableStateOf(if (initialProxy.port > 0) initialProxy.port.toString() else "")
    }
    var username by remember(tab.id) { mutableStateOf(initialProxy.username) }
    var password by remember(tab.id) { mutableStateOf(initialProxy.password) }
    var showPassword by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }
    var testingProxy by remember(tab.id) { mutableStateOf(false) }
    var proxyTestResult by remember(tab.id) { mutableStateOf<ProxyTestResult?>(null) }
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
                            text = "Carpeta: profiles/${tab.profileDirName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = CyberTeal,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                AssistChip(
                    onClick = {
                        val picked = DevicePreset.randomPhonePreset()
                        devicePreset = picked
                        fingerprintSeed = Random.nextInt(10000, 999999)
                        antiFingerprint = true
                        blockWebRtc = true
                        validationError = null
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
                    modifier = Modifier.testTag("edit_randomize_profile_button")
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
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text(stringResource(R.string.tab_label_field)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("config_tab_label_input")
                )

                HorizontalDivider(color = HairlineBorder.copy(alpha = 0.7f))

                // Incognito & Antidetect Toggles
                EditProfileToggleRow(
                    title = "Modo incógnito",
                    subtitle = "No guarda cookies ni historial en disco al cerrar",
                    checked = isIncognito,
                    onCheckedChange = { isIncognito = it },
                    testTag = "edit_toggle_incognito"
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        EditProfileToggleRow(
                            title = "Suplantación de huella (Antidetect)",
                            subtitle = "Hardware, WebGL, pantalla y Canvas (#$fingerprintSeed)",
                            checked = antiFingerprint,
                            onCheckedChange = { antiFingerprint = it },
                            testTag = "edit_toggle_antifingerprint"
                        )
                    }
                    IconButton(
                        onClick = { fingerprintSeed = Random.nextInt(10000, 999999) },
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("edit_regenerate_seed_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Regenerar semilla",
                            tint = ChromeBlue,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                EditProfileToggleRow(
                    title = "Bloquear fugas WebRTC",
                    subtitle = "Evita exponer la IP real local o del ISP",
                    checked = blockWebRtc,
                    onCheckedChange = { blockWebRtc = it },
                    testTag = "edit_toggle_webrtc"
                )

                HorizontalDivider(color = HairlineBorder.copy(alpha = 0.7f))

                // Emulated Phone / User-Agent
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
                            modifier = Modifier.testTag("edit_device_preset_${preset.name.lowercase()}")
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
                            .testTag("edit_custom_ua_input")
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

                // Locale / Accept-Language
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

                // Per-Tab Proxy
                Text(
                    text = stringResource(R.string.proxy_section_title),
                    style = MaterialTheme.typography.labelMedium,
                    color = SlateTextPrimary
                )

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
                                proxyTestResult = null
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
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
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
                                        proxyTestResult = null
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

                        OutlinedTextField(
                            value = username,
                            onValueChange = {
                                username = it
                                proxyTestResult = null
                            },
                            label = { Text(stringResource(R.string.proxy_user_field)) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("proxy_username_input")
                        )

                        OutlinedTextField(
                            value = password,
                            onValueChange = {
                                password = it
                                proxyTestResult = null
                            },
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
                                .testTag("edit_test_proxy_button")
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
                            testTag = "edit_autodetect_proxy_button",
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

                if (onAnalyzeSession != null) {
                    OutlinedButton(
                        onClick = {
                            val candidateProxy = if (proxyType == ProxyType.DIRECT) {
                                ProxyConfig()
                            } else {
                                ProxyConfig.parseInput(
                                    selectedType = proxyType,
                                    rawHost = host,
                                    rawPortText = portText,
                                    rawUsername = username,
                                    rawPassword = password
                                ).getOrElse { err ->
                                    validationError = err.message ?: "Proxy inválido."
                                    return@OutlinedButton
                                }
                            }
                            val candidate = tab.copy(
                                label = label.trim().ifEmpty { tab.label },
                                isIncognito = isIncognito,
                                devicePreset = devicePreset.name,
                                customUserAgent = customUa.trim(),
                                localeCode = locale.code,
                                timezoneOverride = timezoneOverride.trim(),
                                antiFingerprint = antiFingerprint,
                                blockWebRtc = blockWebRtc,
                                fingerprintSeed = fingerprintSeed,
                                proxyType = candidateProxy.type.name,
                                proxyHost = candidateProxy.host,
                                proxyPort = candidateProxy.port,
                                proxyUsername = candidateProxy.username,
                                proxyPassword = candidateProxy.password
                            )
                            onAnalyzeSession(candidate)
                        },
                        border = BorderStroke(1.dp, CyberTeal.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("edit_analyze_session_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VerifiedUser,
                            contentDescription = null,
                            tint = CyberTeal,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Analizar sesión (IP y navegador)", color = CyberTeal)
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
                    onSave(
                        NewTabProfileConfig(
                            label = label,
                            initialUrl = tab.currentUrl,
                            isIncognito = isIncognito,
                            devicePreset = devicePreset,
                            customUserAgent = customUa,
                            locale = locale,
                            timezoneOverride = timezoneOverride,
                            antiFingerprint = antiFingerprint,
                            blockWebRtc = blockWebRtc,
                            proxyConfig = finalProxy,
                            fingerprintSeed = fingerprintSeed
                        )
                    )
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

@Composable
private fun EditProfileToggleRow(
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
