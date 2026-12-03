package com.nx.android.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nx.android.R
import com.nx.android.core.ui.LocalAppLocale
import com.nx.android.core.ui.theme.NxPalette
import com.nx.android.domain.AppliedRecovery
import com.nx.android.domain.NoRecoveryReason
import com.nx.android.domain.RecoveryAction

/**
 * 闪退的那个游戏：标题 ID 与名字（从账本里读回的「上一次启动」是谁）。
 */
data class CrashReport(val titleId: String, val name: String)

/**
 * 游戏闪退后的弹框：三条路，从轻到重。
 *
 * 重新构建（重编运行库再进一次）→ 重新移植（回构建页）→ 反馈（去仓库的 issue）。
 * 弹框只负责把路摆出来，走哪条由玩家定。
 *
 * Fase 3: cuando el arranque falló y se aplicó una recuperación automática
 * (`recovery`), el diálogo dice qué se cambió (para que "Reintentar" no sea
 * un misterio) y ofrece deshacerla (`onUndoRecovery`). "Reintentar" usa el
 * perfil ya recuperado: el perfil se aplicó al paquete antes de mostrar el
 * diálogo. Sin recuperación, el diálogo es el de siempre.
 */@Composable
fun CrashDialog(
    crash: CrashReport,
    canRebuild: Boolean,
    onRebuild: () -> Unit,
    onPortAgain: () -> Unit,
    onReport: () -> Unit,
    onClose: () -> Unit,
    recovery: AppliedRecovery? = null,
    onUndoRecovery: (() -> Unit)? = null,
) {
    val locale = LocalAppLocale.current
    AlertDialog(
        onDismissRequest = onClose,
        // 小屏上平台默认的弹框宽度太窄：让它按可用宽度铺开、两侧留 16dp 边距；大屏上封顶 520dp
        modifier = Modifier.padding(horizontal = 16.dp).widthIn(max = 520.dp).fillMaxWidth(),
        title = {
            Text(locale.str(R.string.crash_title), fontWeight = FontWeight.Bold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(locale.str(R.string.crash_text, crash.name),
                     style = MaterialTheme.typography.bodyMedium)
                recovery?.let {
                    when {
                        it.actions.isNotEmpty() -> Text(
                            locale.str(R.string.safeboot_recovered,
                                it.actions.joinToString(", ") { action -> locale.str(action.stringRes) }),
                            style = MaterialTheme.typography.bodyMedium)
                        it.limitReached -> Text(locale.str(R.string.safeboot_limit),
                            style = MaterialTheme.typography.bodyMedium)
                        it.noRecoveryReason == NoRecoveryReason.DRIVER -> Text(
                            locale.str(R.string.safeboot_driver_note),
                            style = MaterialTheme.typography.bodyMedium)
                        it.noRecoveryReason == NoRecoveryReason.SHADER_BUNDLE -> Text(
                            locale.str(R.string.safeboot_bundle_note),
                            style = MaterialTheme.typography.bodyMedium)
                    }
                    if (it.applyFailed) Text(locale.str(R.string.safeboot_apply_failed),
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onRebuild, enabled = canRebuild) {
                    Text(locale.str(R.string.crash_rebuild), color = NxPalette.Building)
                }
                TextButton(onClick = onPortAgain) {
                    Text(locale.str(R.string.crash_port_again))
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (onUndoRecovery != null && recovery?.actions?.isNotEmpty() == true) {
                    TextButton(onClick = onUndoRecovery) {
                        Text(locale.str(R.string.safeboot_undo))
                    }
                }
                TextButton(onClick = onReport) {
                    Text(locale.str(R.string.crash_report))
                }
            }
        },
    )
}

/** El texto de cada cambio de recuperación (recursos `safeboot_action_*`). */
private val RecoveryAction.stringRes: Int
    get() = when (this) {
        RecoveryAction.RESTORED_LAST_WORKING -> R.string.safeboot_action_restored
        RecoveryAction.SAFE_PRESET -> R.string.safeboot_action_preset
        RecoveryAction.LOWERED_RESOLUTION -> R.string.safeboot_action_resolution
        RecoveryAction.FPS_30 -> R.string.safeboot_action_fps
        RecoveryAction.FIT_PRESENTATION -> R.string.safeboot_action_presentation
        RecoveryAction.ON_DEMAND_SHADERS -> R.string.safeboot_action_shaders
        RecoveryAction.DISABLED_ADVANCED -> R.string.safeboot_action_advanced
        RecoveryAction.CLEARED_PIPELINE_CACHE -> R.string.safeboot_action_cache
    }

/**
 * Fase 10: el juego que se pausó o se bloqueó y ya no está corriendo
 * (la sesión quedó sin reanudar ni cerrar). No es un fallo: por eso no
 * usa el diálogo de fallo, sino este ofrecimiento con sus mismos dos
 * caminos — reanudar (la misma puerta de la biblioteca) o reconstruir
 * el runtime (el mismo botón `crash_rebuild` del diálogo de fallo).
 */
data class AudioResumeOffer(val titleId: String, val name: String)

/**
 * Fase 10: el ofrecimiento de reanudar un juego que no volvió solo tras
 * pausar o bloquear la pantalla. Sin matar procesos ni reiniciar nada
 * solo: el jugador elige, o lo cierra y sigue en la biblioteca.
 */
@Composable
fun AudioResumeDialog(
    offer: AudioResumeOffer,
    canRebuild: Boolean,
    onResume: () -> Unit,
    onRebuild: () -> Unit,
    onClose: () -> Unit,
) {
    val locale = LocalAppLocale.current
    AlertDialog(
        onDismissRequest = onClose,
        // Igual que el diálogo de fallo: en pantallas pequeñas, ancho
        // completo con 16dp a cada lado; en grandes, 520dp como mucho.
        modifier = Modifier.padding(horizontal = 16.dp).widthIn(max = 520.dp).fillMaxWidth(),
        title = {
            Text(locale.str(R.string.audio_resume_offer_title), fontWeight = FontWeight.Bold)
        },
        text = {
            Text(locale.str(R.string.audio_resume_offer_text, offer.name),
                style = MaterialTheme.typography.bodyMedium)
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onResume) {
                    Text(locale.str(R.string.audio_resume_resume), color = NxPalette.Building)
                }
                TextButton(onClick = onRebuild, enabled = canRebuild) {
                    Text(locale.str(R.string.crash_rebuild))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onClose) { Text(locale.str(R.string.common_cancel)) }
        },
    )
}
