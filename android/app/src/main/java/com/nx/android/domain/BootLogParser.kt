package com.nx.android.domain

/**
 * Lo que dice el registro del último arranque de un juego (Fase 3): hasta
 * qué etapa llegó, por las líneas que el host escribe en `log.txt` (todo su
 * stderr, `GameLog`: el host renombra el registro anterior a `log.prev.txt`
 * en cada arranque, así que `log.txt` es siempre el último arranque).
 *
 * Las líneas que se buscan son las del host tal como están en el código
 * (rama `arm`, verificadas, no inventadas):
 *
 * - Arranque del host: `NX2A host on Android: files ..., RomFS ..., saves ...`
 *   (`nxnative/dm/android/front_android.c`, `dm_front_boot`: justo antes de
 *   lanzar el hilo del host).
 * - Dispositivo listo: `GPU ... (vendor ..., device ...), Vulkan ...`
 *   y la línea resumen `..., Vulkan ..., driver ...; timeline semaphores ...,
 *   BC ..., ASTC ...` (`gfx_vk_core.c`).
 * - Sombreadores: `shader bundle ...: version ..., ... shaders ...`
 *   (`gfx_vk_shader.c`) y `prewarm: ... pipelines`
 *   (`gfx_vk_exec_pipelines.inc`).
 * - Primera imagen: `swapchain ... format ..., ... images ...`
 *   (`gfx_vk_present.c`; la línea de fallo es otra:
 *   `[RED] swapchain creation failed`, que no trae `images`).
 * - Presentando: `replay up to present ...: draws ...` cada 600 presents
 *   (`gfx_vk_present.c`, incondicional).
 * - Salida elegante: `host returned ...` (`front_android.c`, `host_thread`).
 * - Fatal: `FATAL ...` (`die()`, `dm/host/dm.h`: escribe la línea y aborta),
 *   `[dm] CRASH sig=...` (el manejador de señales, `dm/host/crash.c`),
 *   `[RED] watchdog: no progress ...` (el watchdog, apagado por defecto).
 *
 * La primera imagen en sí NO tiene línea hoy: `surfaceCreated` no vale (la
 * superficie existe antes de presentar) y no hay llamada JNI del host a la
 * app. El camino marcado es una línea del host en el primer present
 * (`mtl_present`, `n == 1`): si algún día aparece como `first present`, el
 * parser ya la reconoce (ver [FIRST_PRESENT_MARKER]).
 *
 * Puro Kotlin, sin Android: las pruebas corren en la JVM con registros de
 * mentira. El parser nunca lanza: un registro vacío o basura da la etapa
 * [BootStage.REQUESTED] (no se sabe más) y [FatalKind.NONE].
 */
data class BootTrace(
    /** La última etapa alcanzada (nunca retrocede dentro de un registro). */
    val stage: BootStage,
    /** Qué clase de fallo fatal dice el registro (NONE si no dice ninguno). */
    val fatalKind: FatalKind,
    /** El dispositivo Vulkan quedó listo (línea `GPU ...` o resumen). */
    val deviceReady: Boolean,
    /** El paquete de sombreadores se abrió. */
    val shaderBundleSeen: Boolean,
    /** El precalentamiento de pipelines corrió (o se registró vacío). */
    val prewarmSeen: Boolean,
    /** La swapchain se creó (hay ventana que presentar). */
    val swapchainSeen: Boolean,
    /** Presents confirmados por la línea `replay up to present` (0 = ninguno). */
    val presents: Long,
    /** Presents de esa línea en los que no se dibujó nada (`never drawn`). */
    val neverDrawn: Long,
    /** La primera línea fatal, saneada (sin rutas) y cortada, o vacía. */
    val fatalLine: String,
    /** El paquete de sombreadores está roto o falta (líneas `[RED]`). */
    val bundleBad: Boolean,
    /** El hilo del host devolvió el control por las buenas. */
    val gracefulExit: Boolean,
    /** Segundos desde el inicio del proceso hasta cada etapa (si se vieron). */
    val stageSeconds: Map<BootStage, Double>,
) {
    companion object {
        fun empty() = BootTrace(
            stage = BootStage.REQUESTED,
            fatalKind = FatalKind.NONE,
            deviceReady = false,
            shaderBundleSeen = false,
            prewarmSeen = false,
            swapchainSeen = false,
            presents = 0L,
            neverDrawn = 0L,
            fatalLine = "",
            bundleBad = false,
            gracefulExit = false,
            stageSeconds = emptyMap(),
        )
    }
}

object BootLogParser {

    /** La línea que un host futuro escribiría en su primer present (hoy no existe). */
    const val FIRST_PRESENT_MARKER = "first present"

    /** Una línea fatal, saneada, no pasa de aquí (sin rutas, ver [sanitize]). */
    const val MAX_FATAL_LINE_CHARS = 200

    private val TIMESTAMP = Regex("^\\[dm\\]\\s+(\\d+(?:\\.\\d+)?)s\\s")

    private val PRESENTS = Regex("replay up to present (\\d+)")

    private val NEVER_DRAWN = Regex("never drawn (\\d+)")

    /**
     * Lee el registro entero (o el trozo acotado que le pase el analizador) y
     * dice hasta dónde llegó el arranque. Solo subcadenas: las líneas del
     * host llevan delante `[dm] ...s ` y detrás sus datos, y el registro trae
     * además volcados y líneas de otros hilos que no son etapas.
     */
    fun parse(text: String): BootTrace {
        var stage = BootStage.REQUESTED
        var fatalKind = FatalKind.NONE
        var deviceReady = false
        var shaderBundleSeen = false
        var prewarmSeen = false
        var swapchainSeen = false
        var presents = 0L
        var neverDrawn = 0L
        var fatalLine = ""
        var bundleBad = false
        var gracefulExit = false
        val seconds = HashMap<BootStage, Double>()

        fun reach(next: BootStage, atSeconds: Double?) {
            if (next.ordinal > stage.ordinal) stage = next
            if (atSeconds != null) seconds.putIfAbsent(next, atSeconds)
        }

        fun noteFatal(kind: FatalKind, line: String) {
            if (fatalKind == FatalKind.NONE) fatalKind = kind
            if (fatalLine.isEmpty()) fatalLine = sanitize(line)
        }

        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val atSeconds = TIMESTAMP.find(line)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
            val message = TIMESTAMP.replace(line, "")

            when {
                // La salida elegante: el hilo del host devolvió el control.
                message.contains("host returned ") -> gracefulExit = true

                // El host arrancó: env.txt leído, registro abierto, hilo lanzado.
                message.contains("NX2A host on Android:") -> reach(BootStage.RUNTIME, atSeconds)

                // El dispositivo Vulkan quedó listo (o su resumen).
                (message.contains("GPU ") && message.contains("vendor")) ||
                    message.contains("timeline semaphores ") -> {
                    deviceReady = true
                    reach(BootStage.RUNTIME, atSeconds)
                }

                // El paquete de sombreadores se abrió.
                message.contains("shader bundle ") -> {
                    shaderBundleSeen = true
                    reach(BootStage.SHADERS, atSeconds)
                }

                // El precalentamiento corrió (también cuando no había nada).
                message.contains("prewarm:") -> {
                    prewarmSeen = true
                    reach(BootStage.SHADERS, atSeconds)
                }

                // La swapchain se creó: hay ventana y algo que presentar.
                message.contains("swapchain ") && message.contains(" images") -> {
                    swapchainSeen = true
                    reach(BootStage.FIRST_IMAGE, atSeconds)
                }

                // El juego lleva presentando (cada 600 presents). Solo es
                // READY si algo se dibujó: si todos los presents fueron sin
                // dibujar (`never drawn` = presents), el juego no mostró
                // imagen y la etapa se queda en FIRST_IMAGE.
                message.contains("replay up to present ") -> {
                    val n = PRESENTS.find(message)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                    val undrawn = NEVER_DRAWN.find(message)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                    if (n > presents) presents = n
                    if (undrawn > neverDrawn) neverDrawn = undrawn
                    if (n > 0L && undrawn < n) reach(BootStage.READY, atSeconds)
                }

                // El primer present, si un host futuro lo escribe (hoy no existe).
                message.contains(FIRST_PRESENT_MARKER) -> {
                    if (presents < 1L) presents = 1L
                    reach(BootStage.FIRST_IMAGE, atSeconds)
                }
            }

            // Lo fatal, se lea en la línea que se lea (el orden no importa:
            // la primera línea fatal es la que se guarda).
            when {
                message.contains("[RED] swapchain creation failed") ->
                    noteFatal(FatalKind.PRESENT, message)
                message.contains("watchdog: no progress") ->
                    noteFatal(FatalKind.WATCHDOG, message)
                message.contains("[dm] CRASH sig=") || message.contains("CRASH sig=") ->
                    noteFatal(FatalKind.CRASH_SIGNAL, message)
                message.contains("[RED] no shader bundle") ||
                    message.contains("is not a shader bundle") ||
                    message.contains("invalid shader index") -> {
                    bundleBad = true
                    // El juego sigue sin dibujar nada: esto solo es el fallo
                    // si el arranque no llegó a presentar (lo decide el
                    // analizador con el resultado; aquí solo se anota).
                }
                message.contains("FATAL ") -> {
                    val kind = when {
                        message.contains("neither dynamic rendering") ||
                            message.contains("no GPU") ||
                            message.contains("libvulkan") -> FatalKind.DEVICE
                        message.contains("no shader bundle") ||
                            message.contains("is not a shader bundle") ||
                            message.contains("invalid shader index") -> FatalKind.SHADER_BUNDLE
                        else -> FatalKind.GENERIC
                    }
                    noteFatal(kind, message)
                }
            }
        }

        return BootTrace(
            stage = stage,
            fatalKind = fatalKind,
            deviceReady = deviceReady,
            shaderBundleSeen = shaderBundleSeen,
            prewarmSeen = prewarmSeen,
            swapchainSeen = swapchainSeen,
            presents = presents,
            neverDrawn = neverDrawn,
            fatalLine = fatalLine,
            bundleBad = bundleBad,
            gracefulExit = gracefulExit,
            stageSeconds = seconds,
        )
    }

    /**
     * Una línea fatal sin nada privado: las rutas de archivos (`/storage/...`,
     * `/data/...`, cualquier `/algo`) se tapan, porque el informe de
     * diagnóstico se puede compartir y el registro del juego lleva rutas
     * completas (p. ej. `no shader bundle at /storage/.../shaders.dmsv`).
     * El mensaje queda legible: lo que falló, no dónde vive el archivo.
     */
    fun sanitize(line: String): String {
        val noPaths = line.replace(Regex("/\\S*"), "…")
        val noTimestamp = TIMESTAMP.replace(noPaths, "")
        return noTimestamp.trim().take(MAX_FATAL_LINE_CHARS)
    }
}
