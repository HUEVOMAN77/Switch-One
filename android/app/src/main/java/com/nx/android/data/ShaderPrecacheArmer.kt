package com.nx.android.data

import com.nx.android.appstate.porting.PortCompletionCoordinator
import com.nx.android.data.library.LibraryFileScanner
import com.nx.android.data.playback.GameTechnicalProfileApplier
import com.nx.android.domain.ShaderMode
import com.nx.android.domain.library.GameTechnicalProfileRepository
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Los archivos que dicen que el host ya dejó datos de
 * precalentamiento en un paquete (ítem 2 de rendimiento).
 *
 * - `vk_pipelines.bin`: los pipelines de gráficos que el juego necesitó,
 *   anotados mientras se jugaba; el próximo arranque los reconstruye en
 *   segundo plano (`prewarm_start`, `gfx_vk_exec_pipelines.inc`).
 * - `vk_compute_pipes.bin`: las claves de los shaders de cómputo que el
 *   juego despachó; el próximo arranque los construye por adelantado
 *   (`compute_warm`, `gfx_vk_exec_xfb.inc`).
 * - `vk_pipeline_cache.bin`: la caché de pipelines del controlador, que
 *   el host guarda mientras se juega (`gfx_vk_pipeline_cache.inc`; el
 *   nombre vive en [BootFailureAnalyzer.PIPELINE_CACHE_FILE]).
 *
 * Un archivo vacío no cuenta: es un resto o un guardado sin terminar, no
 * un dato. Nunca se escribe aquí: solo se mira si hay contenido.
 */
object ShaderPrecacheFiles {

    /** Los pipelines de gráficos anotados (`vk_pipelines.bin`). */
    const val PIPELINES_FILE = "vk_pipelines.bin"

    /** Los shaders de cómputo despachados (`vk_compute_pipes.bin`). */
    const val COMPUTE_PIPES_FILE = "vk_compute_pipes.bin"

    /** Si el paquete trae algún dato de precalentamiento con contenido. */
    fun hasWarmupData(pack: File?): Boolean {
        if (pack == null) return false
        return hasContent(File(pack, PIPELINES_FILE)) ||
            hasContent(File(pack, COMPUTE_PIPES_FILE)) ||
            hasContent(File(pack, BootFailureAnalyzer.PIPELINE_CACHE_FILE))
    }

    private fun hasContent(file: File): Boolean =
        runCatching { file.isFile && file.length() > 0L }.getOrDefault(false)
}

/**
 * El armado del precalentamiento tras un porteo (ítem 2 de rendimiento).
 *
 * Lo llama [PortCompletionCoordinator] cuando un porteo termina en DONE,
 * y solo entonces. No compila ningún pipeline —no se puede desde aquí
 * (ver NOTAS.md y [com.nx.android.domain.ShaderPrecacheStatus])—: deja
 * armado lo que el host calienta solo en el próximo arranque.
 *
 * Qué hace, por Title ID:
 * - Solo si el porteo dejó un paquete con manifiesto (`nx2a-data.json`
 *   con `title_id`): sin paquete no hay juego que armar. La lectura es
 *   la misma que usa la biblioteca
 *   ([LibraryFileScanner.portFromPack]); el Title ID se usa tal como
 *   viene en el manifiesto, igual que hace la biblioteca, sin
 *   normalizarlo.
 * - Solo si el juego todavía no tiene perfil técnico guardado: una
 *   elección del jugador (o un perfil sembrado a mano) nunca se toca.
 * - Solo si el perfil recomendado trae `ON_DEMAND`: en un teléfono
 *   fuerte el recomendado ya es `PRELOAD` o `FOLLOW` y no hay nada que
 *   cambiar. El armado pone `PRELOAD` —que escribe
 *   `DM_VK_COMPUTE_WARM_MAX=256`, el tope por defecto del host— y lo
 *   guarda en el perfil y en el paquete (vía
 *   [GameTechnicalProfileApplier], que ya escribe esa fila).
 *
 * Apagarlo: el interruptor global (`precache.enabled`, prendido por
 * defecto) se lee en el coordinador y se pasa como `enabled`; por juego,
 * el ajuste de Sombreadores del detalle ("Bajo demanda") manda siempre
 * —armar no quita esa elección, solo cambia el valor con el que nace un
 * juego sin perfil—. Si el paquete no se puede escribir, el perfil
 * guardado queda armado igual: sin fila, el host usa su tope por defecto
 * (256), así que el calentamiento no se pierde por eso.
 *
 * Nunca lanza: sin paquete, sin manifiesto o sin poder escribir, el
 * resultado es `Skipped`, nunca una excepción. No bloquea el arranque
 * del juego ni el porteo: es un cambio de perfil y una reescritura de
 * `env.txt`, y corre en el mismo hilo que el coordinador (como el resto
 * de `complete()`).
 */
@Singleton
class ShaderPrecacheArmer @Inject constructor(
    private val profiles: GameTechnicalProfileRepository,
) {

    /** El resultado del armado de un porteo. */
    sealed interface ArmResult {
        /** Armado: el juego quedó en PRELOAD, guardado y (si se pudo) aplicado al paquete. */
        data class Armed(
            val titleId: String,
            val shaderMode: ShaderMode,
            val appliedToPack: Boolean,
        ) : ArmResult

        /** No se armó: `reason` dice por qué (estable, para el registro). */
        data class Skipped(val titleId: String?, val reason: String) : ArmResult
    }

    /**
     * Arma el precalentamiento del juego que dejó este porteo.
     *
     * @param outPath el artefacto del porteo (el paquete; '' cuando no hay)
     * @param done true cuando el porteo terminó bien (DONE)
     * @param enabled el interruptor global (prendido por defecto)
     */
    fun arm(outPath: String, done: Boolean, enabled: Boolean = true): ArmResult {
        if (!done) return ArmResult.Skipped(null, "not-done")
        if (!enabled) return ArmResult.Skipped(null, "disabled")
        val ported = runCatching {
            LibraryFileScanner.portFromPack(File(outPath))
        }.getOrNull() ?: return ArmResult.Skipped(null, "no-pack")
        val titleId = ported.titleId
        val hasProfile = try {
            profiles.has(titleId)
        } catch (_: Exception) {
            return ArmResult.Skipped(titleId, "error")
        }
        if (hasProfile) {
            return ArmResult.Skipped(titleId, "already-configured")
        }
        val profile = runCatching {
            profiles.profileFor(titleId, ported.display)
        }.getOrNull() ?: return ArmResult.Skipped(titleId, "no-profile")
        if (profile.shaderMode != ShaderMode.ON_DEMAND) {
            return ArmResult.Skipped(titleId, "already-warming")
        }
        val armed = profile.copy(shaderMode = ShaderMode.PRELOAD)
        runCatching { profiles.save(armed) }.onFailure {
            return ArmResult.Skipped(titleId, "save-failed")
        }
        val applied = runCatching {
            GameTechnicalProfileApplier.apply(ported.pack, armed)
        }.getOrDefault(false)
        return ArmResult.Armed(titleId, ShaderMode.PRELOAD, applied)
    }
}
