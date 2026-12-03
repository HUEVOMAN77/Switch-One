package com.nx.android.domain

import java.util.Locale

/**
 * Frame pacing y escalado por juego (Ítem 4 de rendimiento): la escala de
 * render y la súper resolución que se escriben en el paquete, por encima del
 * perfil técnico, sin tocar el motor gráfico.
 *
 * Qué ya existía y se reusa (no se duplica):
 * - El límite de FPS sigue siendo del perfil técnico ([GameTechnicalProfile]:
 *   `fps_target=` y `fps_pin=` en settings.txt, escritos por
 *   `GameTechnicalProfileApplier`). Esta elección NO escribe FPS: la sección
 *   muestra el límite del perfil y lo cambia por el camino que ya existe
 *   (`onUpdateProfile`).
 * - La presentación siempre es FIFO: el host crea el swapchain con
 *   `VK_PRESENT_MODE_FIFO_KHR` (`nxnative/dm/android/gfx_vk_present.c`) y no
 *   hay ninguna fila que la app escriba para cambiarla. La recomendación
 *   Mailbox/Inmediato de [ConfigSelector] se muestra como recomendación, no
 *   se escribe: no hay nada que escribir.
 * - La resolución dinámica del host (`DM_DYN_SCALE`, env.txt) ya la escribe
 *   el aplicador con los niveles con nombre (`0`/`low`/`medium`/`high`). Lo
 *   nuevo aquí es el NÚMERO: el host acepta un número como escala mínima
 *   (0.5..0.95, ver el comentario de `readDynScale` en el aplicador), así
 *   que el 75% / 85% del selector se escribe como `DM_DYN_SCALE=0.75` /
 *   `0.85`. Un número es un piso, no una resolución fija: el gobernador del
 *   host baja hasta ahí cuando el fotograma va justo, y puede quedarse por
 *   encima cuando sobra GPU.
 * - La súper resolución ya existe en el host: SGSR 1.0 (Snapdragon Game
 *   Super Resolution, `dm/android/shaders/sr.frag`, licencia BSD-3-Clause),
 *   prendida por `sr=` en settings.txt (el menú de pausa la prende y la
 *   apaga en ese mismo renglón) y afinada por `sharpness=` (0..100). Solo
 *   actúa cuando la imagen crece al menos un dieciseisavo al ajustarse a la
 *   ventana (`gfx_vk_present.c`: `dw * 16 >= cw * 17`); con escala 100% no
 *   hay nada que ampliar y el filtro no se nota. FSR no existe en el host:
 *   no hay ningún `FSR` en el código del present ni del front, y meter FSR1
 *   pediría un pase nuevo en el motor gráfico (C del host), fuera de este
 *   ítem. SGSR es el upscaler real que ya trae el runtime, no un sustituto
 *   inventado aquí.
 *
 * Precedencia en el arranque (la garantiza `GameActivity.startGame`, que
 * aplica esta elección DESPUÉS del contador de FPS y antes de
 * `Native.start`): un % explícito manda sobre el nivel con nombre del
 * perfil; en auto no se toca `DM_DYN_SCALE` y manda el perfil. Quien cambia
 * el perfil en el detalle vuelve a escribir el nivel con nombre (el
 * aplicador corre en IO); el próximo arranque vuelve a poner el % explícito
 * si lo hay. Nada de esto toca `ConfigSelector.kt` (ítem 3): solo se consume
 * su [ConfigSelector.Decision].
 *
 * Puro Kotlin, sin Android: las pruebas corren en la JVM.
 */
data class PacingChoice(
    /** Escala mínima de render en % (null = seguir el perfil del juego). */
    val renderScalePercent: Int? = null,
    /** Súper resolución SGSR (null = seguir el menú del juego). */
    val superResolution: Boolean? = null,
    /** Nitidez del SGSR, 0..100 (null = seguir el menú del juego). */
    val sharpness: Int? = null,
) {
    companion object {
        /** Sin nada explícito: manda el perfil del juego y su menú. */
        val AUTO = PacingChoice()

        /** La escala mínima que el host acepta como número (0.5). */
        const val MIN_SCALE_PERCENT = 50

        /** La escala máxima con número (0.95); 100% se escribe como `0` (apagada). */
        const val MAX_NUMERIC_SCALE_PERCENT = 95

        /**
         * La elección que corresponde a una decisión del selector (ítem 3):
         * su % como escala mínima y SGSR prendida mientras haya algo que
         * ampliar (escala menor al 100%). La presentación de la decisión no
         * se traduce a nada: el host siempre presenta con FIFO.
         */
        fun fromDecision(decision: ConfigSelector.Decision): PacingChoice = PacingChoice(
            renderScalePercent = decision.resolutionPercent,
            superResolution = decision.resolutionPercent < 100,
            sharpness = null,
        )

        /** De lo guardado (`PacingChoice.encode`); basura o vacío = [AUTO]. */
        fun decode(raw: String?): PacingChoice {
            if (raw.isNullOrBlank()) return AUTO
            val parts = raw.split('|')
            if (parts.size != 3) return AUTO
            val scale = parts[0].takeIf { it.isNotEmpty() }?.toIntOrNull()
            val sr = when (parts[1]) {
                "1" -> true
                "0" -> false
                else -> null
            }
            if (parts[1].isNotEmpty() && sr == null) return AUTO
            val sharp = parts[2].takeIf { it.isNotEmpty() }?.toIntOrNull()
            if ((parts[0].isNotEmpty() && scale == null) ||
                (parts[2].isNotEmpty() && sharp == null)
            ) return AUTO
            return PacingChoice(scale, sr, sharp).sanitized()
        }
    }

    /** Valores dentro de lo que el host acepta; fuera de rango se sujetan. */
    fun sanitized(): PacingChoice = copy(
        renderScalePercent = renderScalePercent?.coerceIn(MIN_SCALE_PERCENT, 100),
        sharpness = sharpness?.coerceIn(0, 100),
    )

    /**
     * El valor para `DM_DYN_SCALE` (null = no escribir, manda el perfil):
     * 100% es `0` (resolución completa, como `ResolutionScale.OFF`), el
     * resto es el número con dos decimales (`0.75`).
     */
    fun dynScaleValue(): String? {
        val pct = renderScalePercent ?: return null
        val safe = pct.coerceIn(MIN_SCALE_PERCENT, 100)
        if (safe >= 100) return "0"
        val text = "%.2f".format(Locale.US, safe / 100.0).trimEnd('0').trimEnd('.')
        return text
    }

    /** Para guardar (`PacingChoiceStore`): `75|1|50`, vacíos = seguir. */
    fun encode(): String =
        listOf(renderScalePercent?.toString() ?: "", superResolution?.let { if (it) "1" else "0" } ?: "",
            sharpness?.toString() ?: "").joinToString("|")
}
