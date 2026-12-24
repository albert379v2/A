package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.GppBad
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.browser.CheckStatus
import com.example.browser.SessionCheckItem
import com.example.browser.SessionHealthEvaluator
import com.example.browser.SessionHealthReport
import com.example.data.ProfileLocale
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
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun SessionHealthDialog(
    report: SessionHealthReport,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onAlignWithIp: (timezone: String?, locale: ProfileLocale?) -> Unit,
    onOpenCheckMyIpInTab: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp),
            shape = RoundedCornerShape(24.dp),
            color = MidnightSurface,
            border = BorderStroke(1.dp, HairlineBorder.copy(alpha = 0.85f)),
            tonalElevation = 0.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(CyberTeal.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VerifiedUser,
                            contentDescription = null,
                            tint = CyberTeal,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Salud de sesión",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = SlateTextPrimary
                        )
                        Text(
                            text = "${report.profileLabel} · ${report.proxySummary}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (report.isUsingProxy) AmberProxy else CyberTeal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("session_health_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Cerrar",
                            tint = SlateTextSecondary
                        )
                    }
                }

                HorizontalDivider(color = HairlineBorder.copy(alpha = 0.6f))

                // Scrollable Body
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 540.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ScoreHeroCard(report = report)

                    IpSummaryCard(report = report)

                    val targetIpTz = report.checkMyIp?.ipTimezone?.takeIf {
                        SessionHealthEvaluator.isValidTimezoneId(it)
                    } ?: report.fastIp?.timezone?.takeIf {
                        SessionHealthEvaluator.isValidTimezoneId(it)
                    }
                    if (targetIpTz != null) {
                        TimezoneComparisonCard(
                            report = report,
                            ipTimezone = targetIpTz,
                            onAlignWithIp = onAlignWithIp
                        )
                    }

                    ChecksListCard(checks = report.checks)

                    // Transparent note about saved cache vs live background scan
                    val savedLabel = SessionHealthEvaluator.formatCheckedTimeAgo(report.checkedAtMillis)
                    val sourceFooter = when {
                        report.isStale ->
                            "$savedLabel · Resultado desactualizado (más de 1 h): " +
                                "pulsa Reanalizar para medir de nuevo."
                        report.isLoadingCheckMyIp ->
                            "Análisis rápido listo. Leyendo DNS, listas negras y huella desde checkmyip.com…"
                        report.checkMyIp != null && report.checkMyIp.hasUsefulData ->
                            "$savedLabel · Datos obtenidos de checkmyip.com. Pulsa Reanalizar para actualizar."
                        !report.checkMyIpError.isNullOrBlank() ->
                            "$savedLabel · Solo análisis local (${report.checkMyIpError}). Pulsa Reanalizar para reintentar."
                        else ->
                            "$savedLabel · Estimación basada en la configuración local y la IP del perfil."
                    }
                    Text(
                        text = sourceFooter,
                        style = MaterialTheme.typography.labelSmall,
                        color = SlateTextMuted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }

                HorizontalDivider(color = HairlineBorder.copy(alpha = 0.6f))

                // Footer Actions
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onOpenCheckMyIpInTab,
                        border = BorderStroke(1.dp, HairlineBorder),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("session_health_open_checkmyip")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = null,
                            tint = ChromeBlue,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "checkmyip",
                            color = SlateTextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Button(
                        onClick = onRefresh,
                        enabled = !report.isLoadingFast && !report.isLoadingCheckMyIp,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CyberTeal,
                            contentColor = OnCyberTeal
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("session_health_refresh")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (report.isLoadingFast || report.isLoadingCheckMyIp) {
                                "Analizando…"
                            } else {
                                "Reanalizar"
                            },
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ScoreHeroCard(report: SessionHealthReport) {
    val scoreColor = scoreAccentColor(report.overallScore)
    val animatedSweep by animateFloatAsState(
        targetValue = (report.overallScore.coerceIn(0, 100) / 100f) * 360f,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "score_gauge_sweep"
    )

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = ObsidianBg,
        border = BorderStroke(1.dp, HairlineBorder.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(scoreColor.copy(alpha = 0.08f), Color.Transparent)
                    )
                )
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Comprobaciones verificadas",
                    style = MaterialTheme.typography.labelLarge,
                    color = SlateTextSecondary
                )

                val badgeColor = when {
                    report.isLoadingCheckMyIp || report.isLoadingFast -> ChromeBlue
                    report.checkMyIp?.hasUsefulData == true -> CyberTeal
                    else -> AmberProxy
                }
                val badgeText = when {
                    report.isLoadingCheckMyIp -> "Leyendo 2º plano…"
                    report.isLoadingFast -> "Consultando IP…"
                    report.isStale -> "Guardado · desactualizado"
                    report.isFromCache -> "Resultado guardado"
                    report.checkMyIp?.hasUsefulData == true -> "Medido ahora"
                    else -> "Solo análisis local"
                }
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = badgeColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (report.isLoadingFast || report.isLoadingCheckMyIp) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(10.dp),
                                strokeWidth = 1.6.dp,
                                color = badgeColor
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                        }
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = badgeColor
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Radial Score Gauge
            Box(
                modifier = Modifier.size(128.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(128.dp)) {
                    val strokeWidth = 11.dp.toPx()
                    val pad = strokeWidth / 2f
                    val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
                    drawArc(
                        color = HighestContainer,
                        startAngle = -90f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = Offset(pad, pad),
                        size = arcSize,
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                    )
                    if (report.overallScore > 0) {
                        drawArc(
                            color = scoreColor,
                            startAngle = -90f,
                            sweepAngle = animatedSweep,
                            useCenter = false,
                            topLeft = Offset(pad, pad),
                            size = arcSize,
                            style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = if (report.checksVerified == 0) {
                            "--"
                        } else {
                            report.overallScore.toString()
                        },
                        style = MaterialTheme.typography.headlineLarge.copy(
                            fontSize = 36.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = SlateTextPrimary
                    )
                    Text(
                        text = report.overallLabel,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = scoreColor
                    )
                }
            }

            if (report.checksTotal > 0) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "${report.checksVerified}/${report.checksTotal} comprobaciones " +
                        "con veredicto · el resto quedó sin verificar y no cuenta",
                    style = MaterialTheme.typography.labelSmall,
                    color = SlateTextMuted,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            ScoreProgressBar(
                title = "IP y red (verificado)",
                score = report.ipScore,
                label = report.ipLabel
            )
            Spacer(modifier = Modifier.height(10.dp))
            ScoreProgressBar(
                title = "Navegador (verificado)",
                score = report.browserScore,
                label = report.browserLabel
            )

            report.checkMyIp?.issuesSummary?.takeIf { it.isNotBlank() }?.let { summary ->
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = summary,
                    style = MaterialTheme.typography.labelSmall,
                    color = SlateTextSecondary,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun ScoreProgressBar(title: String, score: Int, label: String) {
    val accent = scoreAccentColor(score)
    val animatedFraction by animateFloatAsState(
        targetValue = (score.coerceIn(0, 100) / 100f),
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "bar_$title"
    )
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                color = SlateTextPrimary
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = accent
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = score.toString(),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    ),
                    color = SlateTextPrimary
                )
            }
        }
        Spacer(modifier = Modifier.height(5.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(HighestContainer)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(animatedFraction)
                    .height(6.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(accent)
            )
        }
    }
}

@Composable
private fun IpSummaryCard(report: SessionHealthReport) {
    val ipValue = report.checkMyIp?.ip?.takeIf { it.isNotBlank() }
        ?: report.fastIp?.ip
        ?: ""
    val locationValue = report.checkMyIp?.location?.takeIf { it.isNotBlank() }
        ?: report.fastIp?.locationLabel
        ?: ""
    val ispValue = report.checkMyIp?.isp?.takeIf { it.isNotBlank() }
        ?: report.fastIp?.isp
        ?: ""
    val connType = report.checkMyIp?.connectionType?.takeIf { it.isNotBlank() }
        ?: report.fastIp?.connectionTypeLabel
        ?: ""

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = ElevatedContainer,
        border = BorderStroke(1.dp, HairlineBorder.copy(alpha = 0.65f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Public,
                        contentDescription = null,
                        tint = ChromeBlue,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "IP de salida",
                        style = MaterialTheme.typography.labelLarge,
                        color = SlateTextSecondary
                    )
                }
                if (connType.isNotBlank()) {
                    val isDc = connType.contains("datos", ignoreCase = true) ||
                        connType.contains("hosting", ignoreCase = true) ||
                        connType.contains("proxy", ignoreCase = true) ||
                        connType.contains("vpn", ignoreCase = true)
                    val chipColor = if (isDc) AmberProxy else CyberTeal
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = chipColor.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = connType,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = chipColor,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = when {
                    ipValue.isNotBlank() -> ipValue
                    report.isLoadingFast -> "Detectando IP…"
                    else -> "No disponible"
                },
                style = MaterialTheme.typography.titleLarge.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                ),
                color = SlateTextPrimary
            )

            if (locationValue.isNotBlank() || ispValue.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = listOf(locationValue, ispValue).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = SlateTextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (report.fastIp?.latencyMs ?: 0L > 0L) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Latencia: ${report.fastIp?.latencyMs} ms" +
                        (if ((report.fastIp?.latencySampleCount ?: 1) > 1) {
                            " (mediana de ${report.fastIp?.latencySampleCount})"
                        } else {
                            " (1 muestra)"
                        }) +
                        " · ${report.fastIp?.source}" +
                        (report.checkMyIp?.ipv6?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.labelSmall,
                    color = SlateTextMuted
                )
            }

            report.fastError?.takeIf { ipValue.isBlank() }?.let { err ->
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = err,
                    style = MaterialTheme.typography.labelSmall,
                    color = CoralAlert
                )
            }
        }
    }
}

@Composable
private fun TimezoneComparisonCard(
    report: SessionHealthReport,
    ipTimezone: String,
    onAlignWithIp: (timezone: String?, locale: ProfileLocale?) -> Unit
) {
    val mismatch = !report.tzMismatchLabel.isNullOrBlank()
    val accent = if (mismatch) AmberProxy else CyberTeal

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = ElevatedContainer,
        border = BorderStroke(1.dp, if (mismatch) AmberProxy.copy(alpha = 0.45f) else HairlineBorder.copy(alpha = 0.65f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Zona horaria",
                        style = MaterialTheme.typography.labelLarge,
                        color = SlateTextPrimary
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = accent.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = if (mismatch) report.tzMismatchLabel.orEmpty() else "Alineada",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = accent,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                MiniClockColumn(
                    title = "Perfil",
                    timezoneId = report.effectiveTimezone,
                    accent = if (mismatch) AmberProxy else CyberTeal,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(82.dp)
                        .background(HairlineBorder.copy(alpha = 0.6f))
                )
                MiniClockColumn(
                    title = "IP del proxy",
                    timezoneId = ipTimezone,
                    accent = ChromeBlue,
                    modifier = Modifier.weight(1f)
                )
            }

            AnimatedVisibility(visible = report.canAlignWithIp) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    val alignDetails = buildList {
                        report.recommendedTimezone?.let { add("zona $it") }
                        report.recommendedLocale?.let { add("idioma ${it.code}") }
                    }.joinToString(" e ")
                    Button(
                        onClick = {
                            onAlignWithIp(report.recommendedTimezone, report.recommendedLocale)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ChromeBlue,
                            contentColor = OnChromeBlue
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("session_health_align_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoFixHigh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (alignDetails.isNotBlank()) "Alinear ($alignDetails)" else "Alinear con la IP",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniClockColumn(
    title: String,
    timezoneId: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val clockStr = SessionHealthEvaluator.formatClockInZone(timezoneId)
    val offsetStr = SessionHealthEvaluator.formatUtcOffsetLabel(timezoneId)
    val shortTz = timezoneId.substringAfterLast('/').replace('_', ' ')

    Column(
        modifier = modifier.padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        AnalogClockBadge(timezoneId = timezoneId, accent = accent)
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = SlateTextMuted
        )
        Text(
            text = clockStr,
            style = MaterialTheme.typography.titleSmall.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            ),
            color = SlateTextPrimary
        )
        Text(
            text = "$shortTz · $offsetStr",
            style = MaterialTheme.typography.labelSmall,
            color = SlateTextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AnalogClockBadge(timezoneId: String, accent: Color) {
    val cal = Calendar.getInstance(TimeZone.getTimeZone(timezoneId))
    val hour = cal.get(Calendar.HOUR)
    val minute = cal.get(Calendar.MINUTE)
    Canvas(modifier = Modifier.size(44.dp)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = size.minDimension / 2f - 2.dp.toPx()
        drawCircle(color = ObsidianBg, radius = radius, center = center)
        drawCircle(
            color = HairlineBorder,
            radius = radius,
            center = center,
            style = Stroke(width = 1.5.dp.toPx())
        )
        for (i in 0 until 12) {
            val angle = (i * 30.0 - 90.0) * PI / 180.0
            val start = Offset(
                center.x + (radius * 0.78f * cos(angle)).toFloat(),
                center.y + (radius * 0.78f * sin(angle)).toFloat()
            )
            val end = Offset(
                center.x + (radius * 0.9f * cos(angle)).toFloat(),
                center.y + (radius * 0.9f * sin(angle)).toFloat()
            )
            drawLine(
                color = SlateTextMuted.copy(alpha = 0.7f),
                start = start,
                end = end,
                strokeWidth = 1.dp.toPx()
            )
        }
        val hourAngle = ((hour + minute / 60.0) * 30.0 - 90.0) * PI / 180.0
        val minAngle = (minute * 6.0 - 90.0) * PI / 180.0
        drawLine(
            color = SlateTextPrimary,
            start = center,
            end = Offset(
                center.x + (radius * 0.45f * cos(hourAngle)).toFloat(),
                center.y + (radius * 0.45f * sin(hourAngle)).toFloat()
            ),
            strokeWidth = 2.2.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawLine(
            color = accent,
            start = center,
            end = Offset(
                center.x + (radius * 0.68f * cos(minAngle)).toFloat(),
                center.y + (radius * 0.68f * sin(minAngle)).toFloat()
            ),
            strokeWidth = 1.8.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawCircle(color = accent, radius = 2.2.dp.toPx(), center = center)
    }
}

@Composable
private fun ChecksListCard(checks: List<SessionCheckItem>) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = ElevatedContainer,
        border = BorderStroke(1.dp, HairlineBorder.copy(alpha = 0.65f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(vertical = 6.dp)) {
            checks.forEachIndexed { idx, item ->
                CheckItemRow(item = item)
                if (idx < checks.lastIndex) {
                    HorizontalDivider(
                        color = HairlineBorder.copy(alpha = 0.4f),
                        modifier = Modifier.padding(horizontal = 14.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun CheckItemRow(item: SessionCheckItem) {
    val accent = when (item.status) {
        CheckStatus.GOOD -> CyberTeal
        CheckStatus.WARNING -> AmberProxy
        CheckStatus.BAD -> CoralAlert
        CheckStatus.UNKNOWN -> SlateTextSecondary
    }
    val leadingIcon: ImageVector = when (item.id) {
        "vpn_proxy" -> Icons.Rounded.Shield
        "dns_leak" -> Icons.Rounded.Dns
        "webrtc" -> Icons.Rounded.Security
        "blacklists" -> Icons.Rounded.GppBad
        "timezone" -> Icons.Rounded.Schedule
        "locale" -> Icons.Rounded.Language
        "fingerprint" -> Icons.Rounded.Fingerprint
        else -> Icons.Rounded.HelpOutline
    }
    val statusIcon: ImageVector = when (item.status) {
        CheckStatus.GOOD -> Icons.Rounded.CheckCircle
        CheckStatus.WARNING -> Icons.Rounded.WarningAmber
        CheckStatus.BAD -> Icons.Rounded.ErrorOutline
        CheckStatus.UNKNOWN -> Icons.Rounded.HelpOutline
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.13f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = SlateTextPrimary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.width(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = statusIcon,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = item.statusLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = accent,
                        maxLines = 1
                    )
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = item.detail,
                style = MaterialTheme.typography.labelSmall,
                color = SlateTextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun scoreAccentColor(score: Int): Color = when {
    score >= 75 -> CyberTeal
    score >= 55 -> AmberProxy
    else -> CoralAlert
}
