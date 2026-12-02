package com.nx.android.domain

/**
 * Las etapas de arranque de un juego (Fase 3): hasta dónde llegó el último
 * arranque, en el orden en que ocurren de verdad.
 *
 * - [REQUESTED]: el jugador pidió iniciar el juego (la puerta lo dejó pasar:
 *   `MainActivity.launchStart`, `PLAYER_LAST_START`).
 * - [RUNTIME]: el runtime arrancó: la preparación (huella, reconstrucción) y
 *   el host (`Native.start` devolvió true: `dm_front_boot` leyó env.txt,
 *   abrió `log.txt` y lanzó el hilo del host; `front_android.c`).
 *   La creación del dispositivo Vulkan también cae aquí: no hay una etapa
 *   propia para ella porque el host no avisa cuando termina; el registro sí
 *   dice si el dispositivo quedó listo (`BootLogParser.deviceReady`).
 * - [SHADERS]: el host abrió el paquete de sombreadores (`shader bundle ...`,
 *   `gfx_vk_shader.c`) y precalentó los pipelines (`prewarm: ...`,
 *   `gfx_vk_exec_pipelines.inc`).
 * - [FIRST_IMAGE]: el host creó la swapchain (`swapchain ...`,
 *   `gfx_vk_present.c`): la ventana existe y hay algo que presentar.
 * - [READY]: el juego lleva presentando imágenes (`replay up to present ...`
 *   cada 600 presents, `gfx_vk_present.c`: esa línea es incondicional, no
 *   depende de `DM_LOG_FPS`, que solo abre las líneas de cachés que van
 *   detrás). 600 presents son ~10 s a 60 FPS, ~20 s a 30 FPS y 2 min a 5 FPS.
 *
 * Lo que NO se puede detectar desde la app (ver NOTAS.md): la primera imagen
 * en sí (no hay una línea de "primer present" en el registro ni una llamada
 * JNI del host a la app: la superficie existe antes de que se presente nada,
 * así que `surfaceCreated` no es la primera imagen) y "el juego está listo"
 * en el sentido de "llegó al menú" (el host reescribe y presenta; no sabe en
 * qué pantalla está el juego). [READY] es por eso "lleva presentando", no
 * "llegó al menú". El camino marcado para una señal exacta es una línea del
 * host en el primer present (`mtl_present`, `n == 1`): el parser ya reconoce
 * `first present` si algún día aparece (ver [BootLogParser]).
 */
enum class BootStage {
    REQUESTED,
    RUNTIME,
    SHADERS,
    FIRST_IMAGE,
    READY,
}

/**
 * Cómo terminó el último arranque de un juego.
 *
 * - [OK]: el juego llegó a presentar imágenes y salió sin cerrarse de forma
 *   inesperada (salida elegante o el jugador lo cerró tras jugar).
 * - [CRASHED]: el proceso `:play` terminó de forma anormal (el `Application-
 *   ExitInfo` que ya mira `MainActivity`, o una línea `FATAL` / `CRASH` en el
 *   registro).
 * - [STALLED]: el proceso terminó (o lo cerró el jugador) sin llegar a estar
 *   listo y habiendo superado el tiempo razonable de la etapa en la que se
 *   quedó: una carga normal, por lenta que sea, no llega a [STALLED] (ver
 *   [BootTimeouts]).
 * - [ABANDONED]: el proceso terminó antes de estar listo pero sin superar ese
 *   tiempo: no se puede decir que fallara (el jugador pudo simplemente
 *   salir). No es un fallo: no dispara recuperación ni cuenta como intento.
 * - [FAILED]: el juego no llegó ni a arrancar el host: la preparación falló
 *   (`PreparePhase.FAILED`, evento `launch_failed` en el archivo del juego)
 *   o `System.load` no pudo cargar el host.
 * - [UNKNOWN]: no hay datos del último arranque (nunca se arrancó, o el
 *   registro se perdió).
 */
enum class BootOutcome {
    UNKNOWN,
    OK,
    CRASHED,
    STALLED,
    ABANDONED,
    FAILED,
}

/**
 * Qué clase de fallo fatal dice el registro del juego (las líneas `FATAL`,
 * `[RED]` y `CRASH` de `log.txt`: el host escribe ahí todo su stderr,
 * `GameLog`). Solo lo que el registro dice: si no hay registro, es [NONE].
 *
 * - [DEVICE]: el dispositivo Vulkan no se pudo crear o no sirve para los
 *   pases (`no GPU`, `libvulkan`, `neither dynamic rendering nor imageless
 *   framebuffers`). Esto no lo arregla bajar ajustes: es el controlador o el
 *   teléfono (la recuperación no toca el perfil por esto).
 * - [SHADER_BUNDLE]: el paquete de sombreadores del port está roto o falta
 *   (`no shader bundle`, `is not a shader bundle`, `invalid shader index`).
 *   Tampoco lo arreglan los ajustes: hay que volver a portar el juego.
 * - [SHADER_COMPILE]: el fallo llegó mientras se compilaban o precalentaban
 *   sombreadores (el registro trae el paquete y el precalentamiento y ahí se
 *   corta). Aquí sí ayuda la recuperación: sombreadores bajo demanda y
 *   limpiar la caché de pipelines.
 * - [PRESENT]: falló crear la swapchain (`swapchain creation failed`).
 * - [CRASH_SIGNAL]: el manejador de señales del host escribió su volcado
 *   (`[dm] CRASH sig=`, `dm/host/crash.c`).
 * - [WATCHDOG]: el watchdog del host mató el proceso por falta de progreso
 *   (`watchdog: no progress`). Hoy solo sale si alguien puso `DM_WATCH` o
 *   `DM_WATCH_STALL` en el entorno: en Android va apagado por defecto (ver
 *   NOTAS.md: no se enciende en esta fase).
 * - [GENERIC]: una línea `FATAL` que no encaja en las anteriores.
 */
enum class FatalKind {
    NONE,
    DEVICE,
    SHADER_BUNDLE,
    SHADER_COMPILE,
    PRESENT,
    CRASH_SIGNAL,
    WATCHDOG,
    GENERIC,
}

/**
 * Los tiempos razonables para cada etapa (Fase 3): cuánto se le deja a un
 * arranque en una etapa antes de decir que se quedó atascado. Son
 * generosos a propósito, porque una carga normal en un teléfono justo es
 * lenta: el precalentamiento de sombreadores de un juego grande en un
 * Adreno 6xx puede tardar minutos, y un juego a 5 FPS tarda 2 minutos en
 * llegar a los 600 presents que confirman que presenta.
 *
 * Son estimaciones elegidas, no medidas: no hay telemetría de duraciones
 * reales de arranque en este teléfono. Si un juego concreto tarda más de
 * forma habitual, se sube su tiempo aquí, no se toca la lógica.
 */
object BootTimeouts {

    /** Runtime (preparación + arranque del host + dispositivo): 2 minutos. */
    const val RUNTIME_BUDGET_MS = 120_000L

    /** Sombreadores (paquete + precalentamiento): 5 minutos. */
    const val SHADERS_BUDGET_MS = 300_000L

    /** Primera imagen (swapchain → 600 presents): 2 minutos. */
    const val FIRST_IMAGE_BUDGET_MS = 120_000L

    /** Una sesión elegante de al menos 60 s sin línea de presents también
     *  cuenta como arranque bueno (el jugador estuvo dentro del juego). */
    const val HEALTHY_SESSION_MS = 60_000L

    /**
     * Preparación sin host (el host no llegó a arrancar: la preparación no
     * terminó o falló sin dejar evento): 10 minutos. Una reconstrucción del
     * runtime puede tardar minutos; antes de ese tiempo, que el jugador
     * cerrara es salir, no un fallo.
     */
    const val PREPARE_BUDGET_MS = 600_000L

    /** Un "modo seguro" armado vale 60 s: si en ese tiempo no se lanzó el
     *  juego, el aviso caduca y el próximo arranque no se marca como seguro. */
    const val SAFE_MODE_ARM_MS = 60_000L

    /** El tiempo razonable de la etapa en la que se quedó el arranque. */
    fun budgetFor(stage: BootStage): Long = when (stage) {
        BootStage.REQUESTED, BootStage.RUNTIME -> RUNTIME_BUDGET_MS
        BootStage.SHADERS -> SHADERS_BUDGET_MS
        BootStage.FIRST_IMAGE -> FIRST_IMAGE_BUDGET_MS
        BootStage.READY -> 0L // listo no tiene tiempo: ya arrancó
    }

    /**
     * Cómo terminó un arranque, por lo que se sabe de él.
     *
     * - Con fallo de preparación (`launchFailed`), [BootOutcome.FAILED].
     * - Con cierre anormal (`crashed`), [BootOutcome.CRASHED].
     * - Llegando a presentar (`presentsSeen`), [BootOutcome.OK]: el juego
     *   arrancó, saliera como saliera después.
     * - Sin llegar a presentar: [BootOutcome.STALLED] si pasó el tiempo de su
     *   etapa, [BootOutcome.ABANDONED] si terminó antes (no se puede decir
     *   que fallara), salvo una sesión elegante larga, que es [BootOutcome.OK]
     *   aunque el registro no trajera la línea de presents.
     *
     * `elapsedMs` es el tiempo desde que se pidió el arranque hasta que el
     * proceso dejó de estar; `graceful` es si salió por las buenas (el host
     * devolvió el control, sin cierre anormal).
     */
    fun classify(
        stage: BootStage,
        elapsedMs: Long,
        crashed: Boolean,
        launchFailed: Boolean,
        presentsSeen: Boolean,
        graceful: Boolean,
    ): BootOutcome = when {
        launchFailed -> BootOutcome.FAILED
        crashed -> BootOutcome.CRASHED
        presentsSeen -> BootOutcome.OK
        graceful && elapsedMs >= HEALTHY_SESSION_MS -> BootOutcome.OK
        elapsedMs >= budgetFor(stage) -> BootOutcome.STALLED
        else -> BootOutcome.ABANDONED
    }
}
