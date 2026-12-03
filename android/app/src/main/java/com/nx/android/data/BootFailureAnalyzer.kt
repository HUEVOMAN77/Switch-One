package com.nx.android.data

import com.nx.android.domain.AudioError
import com.nx.android.domain.AudioErrorScanner
import com.nx.android.domain.BootLogParser
import com.nx.android.domain.BootOutcome
import com.nx.android.domain.BootStage
import com.nx.android.domain.BootTimeouts
import com.nx.android.domain.BootTrace
import com.nx.android.domain.FatalKind
import java.io.File
import java.io.RandomAccessFile

/**
 * Lo que pasó en el último arranque de un juego, leído de lo que ya existe
 * (Fase 3): el registro del host (`log.txt` en el paquete, `GameLog`), el
 * archivo de eventos del juego (`Gamespec`) y el momento en que se pidió el
 * arranque (`PLAYER_LAST_START`).
 *
 * Solo lee: nunca escribe en el paquete (salvo [clearPipelineCache], que
 * borra un solo archivo, ver abajo) y nunca toca otros juegos. Se corre en
 * segundo plano al volver a la biblioteca (el registro puede pesar
 * megabytes): la detección del cierre anormal en sí sigue siendo la de
 * `MainActivity` (`ApplicationExitInfo`), esto solo dice en qué etapa se
 * quedó.
 *
 * Reglas honestas (ver NOTAS.md):
 * - Sin registro fresco (`log.txt` más viejo que el arranque: el host no
 *   llegó a arrancar, la preparación no terminó o falló) no se inventa una
 *   etapa: el arranque se quedó en [BootStage.RUNTIME] y solo se llama
 *   [BootOutcome.STALLED] si pasó el tiempo de preparación
 *   ([BootTimeouts.PREPARE_BUDGET_MS]: una reconstrucción del runtime puede
 *   tardar minutos). `log.prev.txt` NO se usa: es el arranque anterior.
 * - `presents` solo cuentan si algo se dibujó: la línea `replay up to
 *   present` trae `never drawn`; si todos los presents fueron sin dibujar,
 *   el juego no mostró imagen (pantalla negra) y no es un arranque bueno.
 * - La clase de fallo se afina con el resultado: un paquete de sombreadores
 *   roto (`bundleBad`) solo es la causa si el arranque no llegó a presentar;
 *   un fallo genérico en sombreadores con el paquete abierto es
 *   [FatalKind.SHADER_COMPILE].
 */
data class BootAnalysis(
    val stage: BootStage,
    val outcome: BootOutcome,
    val fatalKind: FatalKind,
    val fatalLine: String,
    val elapsedMs: Long,
    val presentsSeen: Boolean,
    val deviceReady: Boolean,
    val logFresh: Boolean,
    val launchFailed: Boolean,
    val graceful: Boolean,
    val stageSeconds: Map<BootStage, Double>,
    /** Los errores de audio del registro de este arranque (Fase 10 de
     *  "Fases 1 a 10"): vacíos cuando el registro no trae ninguno. */
    val audioErrors: List<AudioError> = emptyList(),
    /** Qué estaba sonando en la última línea de renderizado del registro,
     *  si la hubo (null = no se supo). */
    val audioSounding: Boolean? = null,
)

object BootFailureAnalyzer {

    /** El registro que se lee, como mucho: 4 MB (principio y final). */
    const val MAX_LOG_BYTES = 4 * 1024 * 1024L

    /** Del principio, para las líneas de arranque, dispositivo y sombreadores. */
    const val LOG_HEAD_BYTES = 1024 * 1024L

    /** La caché de pipelines de un juego: el único archivo que limpia la recuperación. */
    const val PIPELINE_CACHE_FILE = "vk_pipeline_cache.bin"

    /**
     * Analiza el último arranque. `crashed` es si el proceso terminó de
     * forma anormal (el `ApplicationExitInfo` de `MainActivity`); `nxHome`
     * es null cuando no se puede leer el archivo de eventos del juego.
     * Nunca lanza: si no se puede leer nada, el resultado es "sin datos"
     * ([BootOutcome.ABANDONED] con etapa [BootStage.REQUESTED] si el tiempo
     * no da para más).
     */
    fun analyze(
        pack: File?,
        titleId: String,
        startedAt: Long,
        now: Long,
        crashed: Boolean,
        nxHome: File?,
    ): BootAnalysis {
        val elapsedMs = (now - startedAt).coerceAtLeast(0L)
        val launchFailed = nxHome != null && runCatching {
            Gamespec.events(nxHome, titleId).any { event ->
                event.optString("kind") == Gamespec.LAUNCH_FAILED &&
                    event.optLong("ts", 0L) >= startedAt
            }
        }.getOrDefault(false)

        val logFile = pack?.let { File(it, GameLog.FILE) }?.takeIf { it.isFile }
        val logFresh = logFile != null && logFile.lastModified() >= startedAt
        // El registro se lee una sola vez: el análisis de arranque y el
        // escáner de audio (Fase 10) leen el mismo texto acotado.
        val logText = if (logFresh && logFile != null) {
            runCatching { readBounded(logFile) }.getOrDefault("")
        } else {
            ""
        }
        val trace = if (logText.isNotBlank()) {
            runCatching { BootLogParser.parse(logText) }.getOrDefault(BootTrace.empty())
        } else {
            BootTrace.empty()
        }
        // Fase 10: los errores de audio que dejó el registro de este arranque.
        val audioScan = AudioErrorScanner.scan(logText, startedAt)

        // La clase de fallo, afinada con lo que pasó (ver la cabecera).
        var fatalKind = trace.fatalKind
        if (fatalKind == FatalKind.NONE && trace.bundleBad && trace.stage < BootStage.FIRST_IMAGE) {
            fatalKind = FatalKind.SHADER_BUNDLE
        }
        if (fatalKind == FatalKind.GENERIC && trace.stage == BootStage.SHADERS && trace.shaderBundleSeen) {
            fatalKind = FatalKind.SHADER_COMPILE
        }

        val presentsSeen = trace.presents > 0L && trace.neverDrawn < trace.presents
        val graceful = trace.gracefulExit && !crashed
        val outcome = if (!logFresh && !launchFailed) {
            // El host no llegó a arrancar: el tiempo es el de preparación.
            when {
                crashed -> BootOutcome.CRASHED
                elapsedMs >= BootTimeouts.PREPARE_BUDGET_MS -> BootOutcome.STALLED
                else -> BootOutcome.ABANDONED
            }
        } else {
            BootTimeouts.classify(trace.stage, elapsedMs, crashed, launchFailed, presentsSeen, graceful)
        }

        return BootAnalysis(
            stage = trace.stage,
            outcome = outcome,
            fatalKind = fatalKind,
            fatalLine = trace.fatalLine,
            elapsedMs = elapsedMs,
            presentsSeen = presentsSeen,
            deviceReady = trace.deviceReady,
            logFresh = logFresh,
            launchFailed = launchFailed,
            graceful = graceful,
            stageSeconds = trace.stageSeconds,
            audioErrors = audioScan.errors,
            audioSounding = audioScan.sounding,
        )
    }

    /** El resto del nombre del guardado sin terminar (`vk_pipeline_cache.bin.tmp`). */
    const val PIPELINE_CACHE_TMP_SUFFIX = ".tmp"

    /**
     * Limpia SOLO la caché de pipelines de este juego: borra
     * `<paquete>/vk_pipeline_cache.bin` (la caché de Vulkan que el host
     * guarda por juego y reconstruye solo, `gfx_vk_pipeline_cache.inc`) y
     * su `.tmp` si quedó un guardado sin terminar (la Fase 1 de "Fases 1 a
     * 10" lo añade: un `.tmp` nunca es una caché válida, es un guardado
     * interrumpido). Devuelve true si se borró. Nunca toca el paquete de
     * sombreadores (`shaders.dmsv`: es del juego, borrarlo lo dejaría sin
     * dibujar nada), ni el registro, ni las partidas guardadas (viven fuera
     * del paquete), ni ningún otro paquete. Sin paquete o sin archivo,
     * false sin lanzar.
     */
    fun clearPipelineCache(pack: File?): Boolean {
        if (pack == null) return false
        val cache = File(pack, PIPELINE_CACHE_FILE)
        val tmp = File(pack, PIPELINE_CACHE_FILE + PIPELINE_CACHE_TMP_SUFFIX)
        val deleted = runCatching { cache.isFile && cache.delete() }.getOrDefault(false)
        runCatching { if (tmp.isFile) tmp.delete() }
        return deleted
    }

    /**
     * El registro, acotado: entero si cabe en [MAX_LOG_BYTES]; si no, el
     * principio (arranque, dispositivo, sombreadores) y el final (presents,
     * fatal, salida). El medio son líneas de pipelines que el análisis no
     * necesita.
     */
    fun readBounded(file: File): String {
        val length = runCatching { file.length() }.getOrDefault(0L)
        if (length <= 0L) return ""
        if (length <= MAX_LOG_BYTES) return runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val head = ByteArray(LOG_HEAD_BYTES.toInt())
                raf.readFully(head)
                val tailSize = (MAX_LOG_BYTES - LOG_HEAD_BYTES).toInt()
                raf.seek(length - tailSize)
                val tail = ByteArray(tailSize)
                raf.readFully(tail)
                String(head, Charsets.UTF_8) + "\n…\n" + String(tail, Charsets.UTF_8)
            }
        }.getOrDefault("")
    }
}
