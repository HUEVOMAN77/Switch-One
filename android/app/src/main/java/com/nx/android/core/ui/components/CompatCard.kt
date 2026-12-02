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
import com.nx.android.domain.DeviceCapabilityCheck
import com.nx.android.domain.GameProfilePreset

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

// ---- Fase 2: el diagnóstico de capacidades del teléfono ----

/**
 * El color del veredicto de la Fase 2: verde compatible, ámbar con limitaciones
 * o modo de compatibilidad (el texto distingue), rojo no compatible.
 */
@Composable
fun deviceCheckColor(verdict: DeviceCapabilityCheck.Verdict): Color = when (verdict) {
    DeviceCapabilityCheck.Verdict.COMPATIBLE -> NxPalette.Ready
    DeviceCapabilityCheck.Verdict.LIMITED -> NxPalette.Building
    DeviceCapabilityCheck.Verdict.COMPAT_MODE -> NxPalette.Building
    DeviceCapabilityCheck.Verdict.INCOMPATIBLE -> NxPalette.Danger
}

/** El título del veredicto de la Fase 2. */
@Composable
fun deviceCheckTitle(result: DeviceCapabilityCheck.Result): String = when (result.verdict) {
    DeviceCapabilityCheck.Verdict.COMPATIBLE -> stringResource(R.string.devcap_verdict_compatible)
    DeviceCapabilityCheck.Verdict.LIMITED -> stringResource(R.string.devcap_verdict_limited)
    DeviceCapabilityCheck.Verdict.COMPAT_MODE -> stringResource(R.string.devcap_verdict_compat_mode)
    DeviceCapabilityCheck.Verdict.INCOMPATIBLE -> stringResource(R.string.devcap_verdict_incompatible)
}

/** Una capacidad que falta, en una frase (el registro del diagnóstico). */
@Composable
fun deviceCheckMissingLine(missing: DeviceCapabilityCheck.MissingCapability): String = when (missing.id) {
    "vulkan13" -> stringResource(R.string.devcap_missing_vulkan13, missing.detail)
    "bc" -> stringResource(R.string.devcap_missing_bc)
    "dynamic_rendering" -> stringResource(R.string.devcap_missing_dynrender)
    "ram" -> stringResource(R.string.devcap_missing_ram, missing.detail)
    "space" -> stringResource(R.string.devcap_missing_space, missing.detail)
    "arm64" -> stringResource(R.string.devcap_missing_arm64)
    else -> missing.id
}

/** Una capacidad que no se pudo comprobar, en una frase. */
@Composable
fun deviceCheckUnverifiedLine(id: String): String = when (id) {
    "vulkan13" -> stringResource(R.string.devcap_unverified_vulkan13)
    "bc" -> stringResource(R.string.devcap_unverified_bc)
    "dynamic_rendering" -> stringResource(R.string.devcap_unverified_dynrender)
    "abi" -> stringResource(R.string.devcap_unverified_abi)
    "turnip_match" -> stringResource(R.string.devcap_unverified_turnip)
    "gpu" -> stringResource(R.string.devcap_unverified_gpu)
    else -> id
}

/** Una nota del diagnóstico, en una frase (el estado del perfil se reusa del chequeo viejo). */
@Composable
fun deviceCheckNoteLine(note: DeviceCapabilityCheck.Note): String = when (note) {
    DeviceCapabilityCheck.Note.NO_PROFILE -> stringResource(R.string.compat_reason_no_profile)
    DeviceCapabilityCheck.Note.WIP -> stringResource(R.string.compat_reason_wip)
    DeviceCapabilityCheck.Note.BOOTS -> stringResource(R.string.compat_reason_boots)
    DeviceCapabilityCheck.Note.EXPERIMENTAL -> stringResource(R.string.compat_reason_experimental)
    DeviceCapabilityCheck.Note.TURNIP_ONLY -> stringResource(R.string.devcap_note_turnip_only)
    DeviceCapabilityCheck.Note.TRY_VULKAN11 -> stringResource(R.string.devcap_note_try_vulkan11)
    DeviceCapabilityCheck.Note.TURNIP_NOT_FOR_GPU -> stringResource(R.string.devcap_note_turnip_not_for_gpu)
    DeviceCapabilityCheck.Note.MALI_RENDERING -> stringResource(R.string.devcap_note_mali)
    DeviceCapabilityCheck.Note.POWERVR_UNTESTED -> stringResource(R.string.devcap_note_powervr)
    DeviceCapabilityCheck.Note.XCLIPSE_UNTESTED -> stringResource(R.string.devcap_note_xclipse)
    DeviceCapabilityCheck.Note.UNKNOWN_GPU -> stringResource(R.string.devcap_note_unknown_gpu)
    DeviceCapabilityCheck.Note.ADRENO_6XX -> stringResource(R.string.devcap_note_adreno6xx)
    DeviceCapabilityCheck.Note.IMAGELESS_ONLY -> stringResource(R.string.devcap_note_imageless_only)
}

/** El nombre del preajuste recomendado (reusa los nombres de la Fase 1). */
@Composable
fun deviceCheckPresetName(preset: GameProfilePreset): String = when (preset) {
    GameProfilePreset.COMPATIBILITY -> stringResource(R.string.game_profile_preset_compatibility)
    GameProfilePreset.BALANCED -> stringResource(R.string.game_profile_preset_balanced)
    GameProfilePreset.QUALITY -> stringResource(R.string.game_profile_preset_quality)
}

/**
 * La tarjeta del diagnóstico de la Fase 2: el veredicto, lo que falta (el
 * registro de capacidades), lo que no se pudo comprobar, las notas y el
 * preajuste recomendado para este teléfono.
 *
 * Solo informa: ni esta tarjeta ni su veredicto impiden nunca iniciar un
 * juego (el botón de ejecutar no la lee); el preajuste recomendado solo
 * siembra el perfil nuevo y el jugador puede cambiarlo en la pestaña Ejecutar.
 */
@Composable
fun DeviceCheckCard(result: DeviceCapabilityCheck.Result, modifier: Modifier = Modifier) {
    val color = deviceCheckColor(result.verdict)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = color.copy(alpha = 0.12f),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(
                stringResource(R.string.devcap_title),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp,
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusDot(color, 8.dp)
                Text(deviceCheckTitle(result), fontSize = 14.sp, color = color, fontWeight = FontWeight.Bold)
            }
            if (result.missing.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.devcap_missing_title), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                result.missing.forEach { missing ->
                    Text("• " + deviceCheckMissingLine(missing), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface)
                }
            }
            if (result.unverified.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.devcap_unverified_title), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                result.unverified.forEach { id ->
                    Text("• " + deviceCheckUnverifiedLine(id), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface)
                }
            }
            result.notes.forEach { note ->
                Spacer(Modifier.height(4.dp))
                Text(deviceCheckNoteLine(note), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface)
            }
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.devcap_recommended_preset, deviceCheckPresetName(result.recommendedPreset)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.devcap_never_blocks), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
        }
    }
}
