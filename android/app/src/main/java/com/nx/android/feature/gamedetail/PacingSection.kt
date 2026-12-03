package com.nx.android.feature.gamedetail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nx.android.R
import com.nx.android.core.ui.LocalAppLocale
import com.nx.android.core.ui.components.Hint
import com.nx.android.core.ui.components.PickRow
import com.nx.android.core.ui.components.QuietButton
import com.nx.android.domain.ConfigSelector
import com.nx.android.domain.PacingChoice

/**
 * Frame pacing y escalado por juego (Ítem 4 de rendimiento): la sección del
 * detalle que muestra la recomendación del selector y deja poner la escala
 * de render, la súper resolución y su nitidez para ESTE juego.
 *
 * Lo que se ve y lo que NO se puede elegir (dicho en la propia sección, no
 * escondido):
 * - La escala es la MÍNIMA: el host baja hasta ahí cuando el fotograma va
 *   justo; no es una resolución fija. En auto manda el nivel con nombre del
 *   perfil técnico (`DM_DYN_SCALE` low/medium/high).
 * - El límite de FPS es del perfil técnico (pestaña Ejecutar): aquí se
 *   muestra y se cambia por ese mismo camino (`onFpsLimitChange` llama a
 *   `onUpdateProfile` con el perfil copiado); esta sección no escribe
 *   `fps_target=` ni `fps_pin=`.
 * - La presentación siempre es FIFO: el host no tiene interruptor para
 *   Mailbox ni Inmediato, así que la recomendación del selector en ese
 *   punto se muestra como lo que es (una recomendación sin fila que la
 *   escriba) y no como una opción.
 * - La súper resolución es SGSR 1.0, la que ya trae el host: solo se nota
 *   con escala menor al 100% (la imagen tiene que crecer al ajustarse a la
 *   ventana). FSR no existe en el host y no se ofrece.
 *
 * La elección se guarda por juego ([onChoiceChange]) y se aplica al paquete
 * en ese momento y en cada arranque (`GameActivity.startGame`). Sin paquete
 * todavía (juego sin portar), la elección se guarda igual y se aplica en el
 * primer arranque.
 */
@Composable
fun PacingSection(
    choice: PacingChoice,
    recommendation: ConfigSelector.Decision,
    profileFpsLimit: Int?,
    onChoiceChange: (PacingChoice) -> Unit,
    onFpsLimitChange: (Int) -> Unit,
    onApplyRecommendation: (PacingChoice) -> Unit,
) {
    val locale = LocalAppLocale.current
    val recommended = PacingChoice.fromDecision(recommendation)
    val fpsText = if (recommendation.fpsLimit == 0) locale.str(R.string.selector_fps_unlimited)
    else recommendation.fpsLimit.toString()
    val isApplied = choice.renderScalePercent == recommendation.resolutionPercent &&
        choice.superResolution == (recommendation.resolutionPercent < 100) &&
        profileFpsLimit == recommendation.fpsLimit
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(locale.str(R.string.pacing_title),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Hint(locale.str(R.string.pacing_hint), size = 11.sp)
        Hint(locale.str(R.string.selector_resolution, recommendation.resolutionPercent.toString()),
            size = 11.sp)
        Hint(locale.str(R.string.selector_fps, fpsText), size = 11.sp)
        Hint(locale.str(R.string.pacing_fifo), size = 11.sp)
        PickRow(locale.str(R.string.pacing_scale),
            listOf(
                "auto" to locale.str(R.string.pacing_follow),
                "75" to "75%",
                "85" to "85%",
                "100" to "100%",
            ),
            choice.renderScalePercent?.toString() ?: "auto",
            onSelect = { v ->
                onChoiceChange(choice.copy(
                    renderScalePercent = if (v == "auto") null else v.toIntOrNull()))
            },
            fallback = locale.str(R.string.pacing_follow),
            hint = locale.str(R.string.pacing_scale_hint))
        PickRow(locale.str(R.string.pacing_fps),
            listOf("0" to locale.str(R.string.lib_fps_target_game), "60" to "60", "30" to "30"),
            (profileFpsLimit ?: 0).toString(),
            onSelect = { v -> onFpsLimitChange(v.toIntOrNull() ?: 0) },
            fallback = locale.str(R.string.lib_fps_target_game),
            hint = locale.str(R.string.lib_fps_target_hint))
        PickRow(locale.str(R.string.pacing_sr),
            listOf(
                "auto" to locale.str(R.string.pacing_follow),
                "1" to locale.str(R.string.common_on),
                "0" to locale.str(R.string.common_off),
            ),
            when (choice.superResolution) {
                true -> "1"
                false -> "0"
                null -> "auto"
            },
            onSelect = { v ->
                onChoiceChange(choice.copy(
                    superResolution = when (v) {
                        "1" -> true
                        "0" -> false
                        else -> null
                    }))
            },
            fallback = locale.str(R.string.pacing_follow),
            hint = locale.str(R.string.pacing_sr_hint))
        if (choice.superResolution == true) {
            PickRow(locale.str(R.string.pacing_sharpness),
                listOf("0" to "0%", "25" to "25%", "50" to "50%", "75" to "75%", "100" to "100%"),
                (choice.sharpness ?: 0).toString(),
                onSelect = { v -> onChoiceChange(choice.copy(sharpness = v.toIntOrNull() ?: 0)) },
                fallback = "0%",
                hint = locale.str(R.string.pacing_sharpness_hint))
        }
        if (isApplied) {
            Hint(locale.str(R.string.selector_applied), size = 11.sp)
        } else {
            QuietButton(locale.str(R.string.pacing_apply_recommended),
                onClick = { onApplyRecommendation(recommended) },
                modifier = Modifier.fillMaxWidth())
        }
    }
}
