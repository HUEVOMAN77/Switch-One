// Ruta en el repo: android/app/src/main/java/com/nx/android/domain/ConfigSelector.kt
package com.nx.android.domain

/**
 * El selector automático de configuración (Fase 3 de "Fases 1 a 10"): qué
 * preajuste conviene para ESTE juego en ESTE teléfono, con la razón.
 *
 * Combina lo que ya saben las fases anteriores, sin volver a leer nada:
 * - La GPU y la versión de Vulkan ([DeviceCapabilities]: la familia por
 *   `GL_RENDERER`, la versión por `PackageManager`, si hay un Turnip
 *   instalado o elegido para este juego).
 * - La memoria de ahora ([MemorySnapshot] de la Fase 2: RAM libre y total,
 *   si Android marca poca memoria, espacio libre). Sus umbrales se reusan
 *   ([MemoryCheck.advise]): esta fase no inventa otros.
 * - La resolución de la pantalla ([DeviceCapabilities]: ancho por alto en
 *   píxeles). Una pantalla de muchos píxeles le pide más a la GPU.
 * - El historial de arranques ([BootLedgerEntry] de la Fase 3 anterior):
 *   un juego que falló hace poco baja un paso hasta que arranque bien
 *   otra vez; uno que arrancó bien no baja por esto.
 * - El perfil técnico del juego ([GameTechnicalProfile] de la Fase 1): su
 *   última configuración que funcionó (`lastWorking`, la estable) es el
 *   techo — la recomendación nunca pasa de ahí. Un juego sin estable no
 *   tiene techo.
 *
 * La decisión es reproducible: mismas entradas, misma salida (pura función,
 * sin reloj ni azar, y las razones salen siempre en el mismo orden). No se
 * impone: la pantalla la muestra con sus razones y el jugador la aplica si
 * quiere (o cambia el preajuste a mano, como siempre).
 *
 * Lo que la decisión dice, por preajuste (la tabla es de esta fase; el PDF
 * del plan solo da el ejemplo de Compatibilidad):
 * - Compatibilidad: resolución 75%, 30 FPS, presentación FIFO (con
 *   sincronización vertical: sin tirones), sombreadores activados,
 *   funciones avanzadas desactivadas.
 * - Equilibrado: resolución 85%, 60 FPS, presentación Mailbox (triple
 *   búfer), sombreadores activados, funciones avanzadas desactivadas.
 * - Calidad: resolución 100%, FPS sin límite, presentación Inmediato (sin
 *   sincronización vertical), sombreadores activados, funciones avanzadas
 *   activadas.
 * El FPS y las avanzadas coinciden con lo que [GameTechnicalProfile.withPreset]
 * pone para cada preajuste. La resolución en % y la presentación son la
 * recomendación del selector: el perfil que se guarda al aplicar sigue
 * usando los niveles con nombre del host (`DM_DYN_SCALE`: low/medium/high)
 * y la presentación de aspecto (ajustada/llena, `stretch=`), porque el host
 * no tiene hoy una fila que la app escriba para un % numérico ni para el
 * modo de presentación de Vulkan (ver NOTAS.md). La decisión se muestra
 * tal cual, y aplicar pone el preajuste.
 *
 * Puro Kotlin, sin Android: las pruebas corren en la JVM.
 */
object ConfigSelector {

    /** Una pantalla con más píxeles que esto le pide un paso más a la GPU (clase 1440p). */
    const val BIG_SCREEN_PIXELS = 3_000_000L

    /**
     * La razón de la decisión: una sola cosa cada una, para que la pantalla
     * la explique en una línea. Solo salen las que de verdad bajaron el
     * preajuste (o lo frenaron en el techo estable).
     */
    enum class Reason {
        /** Vulkan 1.1 sin Turnip: sin los gráficos más nuevos. */
        VULKAN_11,
        /** No se pudo leer la versión de Vulkan: prudencia. */
        UNKNOWN_VULKAN,
        /** Poca memoria o poco espacio libre ahora mismo. */
        LOW_MEMORY,
        /** Pantalla de muchos píxeles. */
        BIG_SCREEN,
        /** Este juego falló al arrancar hace poco. */
        BOOT_FAILURES,
        /** No se pudo identificar la GPU: prudencia. */
        UNKNOWN_GPU,
        /** La última configuración que funcionó es el techo. */
        CAPPED_BY_STABLE,
    }

    /** El modo de presentación de Vulkan que recomienda el selector. */
    enum class Presentation {
        /** Con sincronización vertical: sin tirones, el más seguro. */
        FIFO,
        /** Triple búfer: sincronizado con menos espera que FIFO. */
        MAILBOX,
        /** Sin sincronización vertical: sin límite, puede romperse la imagen. */
        IMMEDIATE,
    }

    /**
     * Todo lo que el selector mira, ya leído por otras fases. Un 0 es "no se
     * pudo leer": ninguna presión se dispara con un dato desconocido, salvo
     * la versión de Vulkan y la GPU, que por prudencia sí bajan un paso
     * cuando no se saben. La excepción es la sonda: cuando la sonda Vulkan
     * corrió (`vulkanProbed`), la versión es la exacta que midió y un 0 ya
     * no es "no se pudo leer" sino "la sonda no dio versión": la bajada por
     * prudencia de [Reason.UNKNOWN_VULKAN] no dispara. La GPU sin
     * identificar sí sigue bajando un paso (la sonda Vulkan no identifica
     * la familia: eso lo hace el nombre GLES).
     *
     * @param gpuFamily la familia de la GPU (`GL_RENDERER`).
     * @param vulkanVersion la versión de Vulkan del sistema (0 = no se pudo
     *   leer; si no, la exacta de la sonda o 0x00401000 para 1.1 /
     *   0x00403000 para 1.3).
     * @param vulkanProbed la sonda Vulkan corrió y midió (entonces un
     *   `vulkanVersion` en 0 no dispara [Reason.UNKNOWN_VULKAN]).
     * @param turnipAvailable hay un Turnip instalado o elegido para este
     *   juego (vale como Vulkan 1.3 para este juego).
     * @param memory la memoria, el espacio y las cachés de ahora.
     * @param screenWidthPx el ancho de la pantalla en píxeles (0 = no se leyó).
     * @param screenHeightPx el alto de la pantalla en píxeles (0 = no se leyó).
     * @param boot el renglón de arranque de este juego (null = nunca se arrancó).
     * @param currentProfile el perfil técnico actual de este juego (null =
     *   todavía no hay perfil: sin estable no hay techo).
     */
    data class Input(
        val gpuFamily: GpuFamily = GpuFamily.UNKNOWN,
        val vulkanVersion: Int = 0,
        val vulkanProbed: Boolean = false,
        val turnipAvailable: Boolean = false,
        val memory: MemorySnapshot = MemorySnapshot(),
        val screenWidthPx: Int = 0,
        val screenHeightPx: Int = 0,
        val boot: BootLedgerEntry? = null,
        val currentProfile: GameTechnicalProfile? = null,
    )

    /**
     * La decisión del selector.
     *
     * @param preset el preajuste recomendado.
     * @param resolutionPercent la resolución recomendada, en % de la nativa.
     * @param fpsLimit el límite de FPS recomendado (0 = sin límite, la del juego).
     * @param presentation el modo de presentación recomendado.
     * @param shaderCache sombreadores activados (reusar la caché guardada).
     * @param advancedFeatures funciones avanzadas activadas.
     * @param reasons las razones que bajaron (o frenaron) el preajuste, en
     *   orden fijo: Vulkan, memoria, pantalla, arranques, GPU, techo
     *   estable. Vacía cuando nada frena al juego en este teléfono.
     */
    data class Decision(
        val preset: GameProfilePreset,
        val resolutionPercent: Int,
        val fpsLimit: Int,
        val presentation: Presentation,
        val shaderCache: Boolean,
        val advancedFeatures: Boolean,
        val reasons: List<Reason>,
    )

    /** La recomendación para este juego en este teléfono. */
    fun select(input: Input): Decision {
        // Se empieza arriba (Calidad) y cada presión baja un paso; el suelo
        // es Compatibilidad. El orden de las razones es fijo: la decisión es
        // reproducible y la pantalla las lista siempre igual.
        var level = LEVEL_QUALITY
        val reasons = mutableListOf<Reason>()
        if (input.vulkanVersion != 0 && input.vulkanVersion < CompatibilityCheck.VULKAN_1_3 &&
            !input.turnipAvailable
        ) {
            // Una versión 1.2 exacta también cae aquí (no es 1.3).
            level--
            reasons += Reason.VULKAN_11
        } else if (input.vulkanVersion == 0 && !input.vulkanProbed) {
            // Sin versión y sin sonda: prudencia. Con sonda, un 0 es un dato
            // (la sonda no dio versión), no ignorancia: no baja por esto.
            level--
            reasons += Reason.UNKNOWN_VULKAN
        }
        val memoryAdvice = MemoryCheck.advise(input.memory, null)
        if (memoryAdvice.reasons.any {
                it == MemoryCheck.Reason.LOW_FREE_RAM || it == MemoryCheck.Reason.LOW_MEMORY_FLAG ||
                    it == MemoryCheck.Reason.LOW_TOTAL_RAM || it == MemoryCheck.Reason.LOW_SPACE
            }
        ) {
            level--
            reasons += Reason.LOW_MEMORY
        }
        if (input.screenWidthPx > 0 && input.screenHeightPx > 0 &&
            input.screenWidthPx.toLong() * input.screenHeightPx > BIG_SCREEN_PIXELS
        ) {
            level--
            reasons += Reason.BIG_SCREEN
        }
        val boot = input.boot
        if (boot != null && !boot.isEmpty &&
            (boot.consecutiveRecoveries >= 1 || boot.lastOutcome == BootOutcome.CRASHED ||
                boot.lastOutcome == BootOutcome.STALLED || boot.lastOutcome == BootOutcome.FAILED)
        ) {
            level--
            reasons += Reason.BOOT_FAILURES
        }
        if (input.gpuFamily == GpuFamily.UNKNOWN) {
            level--
            reasons += Reason.UNKNOWN_GPU
        }
        if (level < LEVEL_COMPATIBILITY) level = LEVEL_COMPATIBILITY
        // El techo estable: la última configuración que funcionó. Solo se
        // registra la razón cuando el techo baja de verdad la decisión.
        val stablePreset = input.currentProfile?.lastWorking?.preset
        if (stablePreset != null) {
            val stableLevel = levelOf(stablePreset)
            if (stableLevel < level) {
                level = stableLevel
                reasons += Reason.CAPPED_BY_STABLE
            }
        }
        return decisionFor(levelOfPreset(level), reasons)
    }

    private const val LEVEL_COMPATIBILITY = 0
    private const val LEVEL_BALANCED = 1
    private const val LEVEL_QUALITY = 2

    private fun levelOf(preset: GameProfilePreset): Int = when (preset) {
        GameProfilePreset.COMPATIBILITY -> LEVEL_COMPATIBILITY
        GameProfilePreset.BALANCED -> LEVEL_BALANCED
        GameProfilePreset.QUALITY -> LEVEL_QUALITY
    }

    private fun levelOfPreset(level: Int): GameProfilePreset = when (level) {
        LEVEL_COMPATIBILITY -> GameProfilePreset.COMPATIBILITY
        LEVEL_BALANCED -> GameProfilePreset.BALANCED
        else -> GameProfilePreset.QUALITY
    }

    /** La decisión completa para un preajuste (la tabla de esta fase). */
    private fun decisionFor(preset: GameProfilePreset, reasons: List<Reason>): Decision = when (preset) {
        GameProfilePreset.COMPATIBILITY -> Decision(
            preset = preset,
            resolutionPercent = 75,
            fpsLimit = 30,
            presentation = Presentation.FIFO,
            shaderCache = true,
            advancedFeatures = false,
            reasons = reasons,
        )
        GameProfilePreset.BALANCED -> Decision(
            preset = preset,
            resolutionPercent = 85,
            fpsLimit = 60,
            presentation = Presentation.MAILBOX,
            shaderCache = true,
            advancedFeatures = false,
            reasons = reasons,
        )
        GameProfilePreset.QUALITY -> Decision(
            preset = preset,
            resolutionPercent = 100,
            fpsLimit = 0,
            presentation = Presentation.IMMEDIATE,
            shaderCache = true,
            advancedFeatures = true,
            reasons = reasons,
        )
    }
}
