package com.nx.android.core.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nx.android.R
import com.nx.android.core.ui.theme.NxPalette
import com.nx.android.domain.CompatibilityCheck

/**
 * El veredicto del chequeo de compatibilidad, en claro: si este juego va a correr
 * en este teléfono, antes de portarlo y antes de ejecutarlo.
 *
 * Una tarjeta ([CompatCard]) en Compilaciones y en el detalle del juego, y una
 * sola línea ([CompatLine]) junto al botón Ejecutar de la biblioteca. El botón
 * de portar no se bloquea nunca: el aviso es lo que cambia.
 *
 * El color es el del veredicto (verde, ámbar, rojo, gris) y el texto es el mismo
 * en los tres sitios: el título dice el veredicto y el cuerpo dice el motivo.
 * El aviso de Vulkan 1.3 usa el texto que ya existe (`lib_needs_vulkan13`), no
 * uno inventado: es el mismo aviso que sale en la biblioteca y en Compilaciones.
 */
@Composable
fun compatColor(verdict: CompatibilityCheck.Verdict): Color = when (verdict) {
    CompatibilityCheck.Verdict.OK -> NxPalette.Ready
    CompatibilityCheck.Verdict.MAYBE -> NxPalette.Building
    CompatibilityCheck.Verdict.NO -> NxPalette.Danger
    CompatibilityCheck.Verdict.UNKNOWN -> NxPalette.Unbuilt
}

/** El título del veredicto: el aviso de Vulkan 1.3 usa el texto que ya existe. */
@Composable
fun compatTitle(result: CompatibilityCheck.Result): String = when {
    result.verdict == CompatibilityCheck.Verdict.NO &&
        result.reason == CompatibilityCheck.Reason.NO_VULKAN13 ->
        stringResource(R.string.lib_needs_vulkan13)
    result.verdict == CompatibilityCheck.Verdict.OK ->
        stringResource(R.string.compat_verdict_ok)
    result.verdict == CompatibilityCheck.Verdict.NO ->
        stringResource(R.string.compat_verdict_no)
    result.verdict == CompatibilityCheck.Verdict.UNKNOWN ->
        stringResource(R.string.compat_verdict_unknown)
    else -> stringResource(R.string.compat_verdict_maybe)
}

/** El cuerpo del veredicto: el motivo, en una frase. */
@Composable
fun compatBody(result: CompatibilityCheck.Result): String = when (result.reason) {
    CompatibilityCheck.Reason.PLAYABLE -> stringResource(R.string.compat_reason_playable)
    CompatibilityCheck.Reason.NO_VULKAN13 -> stringResource(R.string.compat_reason_no_vulkan13)
    CompatibilityCheck.Reason.TURNIP_ONLY -> stringResource(R.string.compat_reason_turnip_only)
    CompatibilityCheck.Reason.UNKNOWN_VULKAN -> stringResource(R.string.compat_reason_unknown_vulkan)
    CompatibilityCheck.Reason.NO_PROFILE -> stringResource(R.string.compat_reason_no_profile)
    CompatibilityCheck.Reason.WIP -> stringResource(R.string.compat_reason_wip)
    CompatibilityCheck.Reason.BOOTS -> stringResource(R.string.compat_reason_boots)
    CompatibilityCheck.Reason.EXPERIMENTAL -> stringResource(R.string.compat_reason_experimental)
    CompatibilityCheck.Reason.LOW_RAM -> stringResource(R.string.compat_reason_low_ram)
    CompatibilityCheck.Reason.LOW_SPACE -> stringResource(R.string.compat_reason_low_space)
    CompatibilityCheck.Reason.NO_SPACE -> stringResource(R.string.compat_reason_no_space)
}

/**
 * La tarjeta del veredicto: título en negrita con el punto de color, motivo
 * debajo, y la aclaración de que es una predicción, no una garantía.
 */
@Composable
fun CompatCard(result: CompatibilityCheck.Result, modifier: Modifier = Modifier) {
    val color = compatColor(result.verdict)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = color.copy(alpha = 0.12f),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(
                stringResource(R.string.compat_title),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp,
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusDot(color, 8.dp)
                Text(compatTitle(result), fontSize = 14.sp, color = color, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(4.dp))
            Text(compatBody(result), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.compat_note), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
        }
    }
}

/** El veredicto en una sola línea: el punto de color y el título, junto a Ejecutar. */
@Composable
fun CompatLine(result: CompatibilityCheck.Result, modifier: Modifier = Modifier) {
    val color = compatColor(result.verdict)
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatusDot(color, 8.dp)
        Text(compatTitle(result), style = MaterialTheme.typography.bodyMedium,
            color = color, fontWeight = FontWeight.Bold)
    }
}
