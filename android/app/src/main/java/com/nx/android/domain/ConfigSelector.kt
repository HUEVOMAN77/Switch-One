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

    // ---- El auto-perfil de porteo (ítem 3 de rendimiento) -----------------
    //
    // Lo mismo que [select], pero para el momento del porteo: qué controlador
    // Vulkan se empaqueta (Turnip o el del dispositivo), qué `--alias-headroom`,
    // si va `--mt-replay` y si va `--low-mem`, además de la decisión de
    // ejecución ([Decision]) que ya daba [select] (preajuste y resolución).
    // La pantalla de porteo (Builds) lo calcula al abrir la tarjeta del juego
    // y lo aplica solo en el primer port (sin opciones guardadas ni foto del
    // reintento); después solo lo sugiere con el botón "Aplicar recomendación".
    //
    // Lo que decide cada cosa, y de dónde sale (verificado en código, no
    // inventado):
    // - Controlador: el perfil del juego (`requires vulkan13`, la marca que la
    //   app ya usa en el chequeo) o la sonda Vulkan P2 (cuando comprobó que
    //   el controlador del sistema no da el renderizado dinámico ni los
    //   imageless framebuffers que el host necesita) piden Turnip; el sistema
    //   mismo con Vulkan 1.3 no necesita Turnip. Sin Turnip instalado no se
    //   inventa uno: queda Auto y la razón lo dice (el porter avisa y usa el
    //   del sistema, `phone_port.py`:586). Turnip solo corre en Adreno
    //   ([GpuFamily.supportsTurnip]): en otra familia no se empaqueta.
    // - Alias: SIEMPRE Auto. El porter ya decide solo (`pipeline.py`:153, 8 GB
    //   para una versión que el perfil no probó, 0 para una probada; y nada
    //   cuando el juego no declara memoria virtual). La RAM del teléfono no
    //   mueve este número: es espacio virtual, "no usa memoria ni cambia la
    //   velocidad" (`builds_alias_hint`). Inventar un número desde la RAM
    //   sería forzar el ítem.
    // - Multihilo: HIPÓTESIS SIN MEDIR (se dice así en la razón y en NOTAS):
    //   prendido solo con 8 núcleos o más y 6 GB de RAM o más (hilo propio
    //   con sitio de sobra); apagado en el resto. No hay ninguna señal por
    //   juego en el repo que diga que un juego se beneficia (el perfil solo
    //   trae estado, gráficos, LAN y `requires`), así que el umbral es
    //   conservador y el interruptor queda a la vista. El valor del port es
    //   solo el predeterminado: en el detalle del juego se puede cambiar por
    //   lanzamiento sin volver a portar (`lib_mt_replay`).
    // - Poca memoria: se reusa [MemoryCheck.advise] como hace [select]: con
    //   poca RAM o poco espacio, `--low-mem` (la traducción de sombreadores
    //   con dos procesos como mucho).
    // - Transcodificación: la misma regla del detalle del juego
    //   ([TextureTranscodePolicy.decide]): prendida solo cuando la sonda
    //   midió que la GPU no tiene BC y hay destino (ASTC o ETC2). Con BC
    //   nativo, sin medir o sin destino queda apagada; el host vuelve a
    //   decidir al arrancar con el controlador activo.
    // - Resolución: es la [Decision] de [select] con los mismos datos (el
    //   Turnip elegido cuenta como Vulkan 1.3 para este juego): preajuste y
    //   % de resolución, con sus razones. El preajuste se guarda como perfil
    //   técnico del juego solo si todavía no hay uno; el applier que lo
    //   escribe en el paquete NO se toca (corre al lanzar, como hoy).
    //
    // Puro Kotlin, sin Android, como [select]: las pruebas corren en la JVM.
    // La decisión es reproducible: mismas entradas, misma salida. El primer
    // Turnip de la lista es el que se empaqueta: quien llama ordena la lista
    // (el integrado primero, luego por nombre).

    /** El controlador Vulkan que el port empaqueta. */
    enum class PortDriver {
        /** No se pasa `--vulkan-driver`: decide el perfil / el porter. */
        AUTO,
        /** `--vulkan-driver system`: el del dispositivo aunque el perfil pida Turnip. */
        SYSTEM,
        /** `--vulkan-driver <ruta .so>`: el Turnip instalado que se empaqueta. */
        TURNIP,
    }

    /**
     * La razón de la decisión de porteo: una sola cosa cada una, para que la
     * pantalla la explique en una línea.
     */
    enum class PortReason {
        /** El perfil pide Vulkan 1.3: se empaqueta Turnip. */
        REQUIRES_VULKAN13,
        /** Pide 1.3 pero no hay Turnip instalado: queda Auto. */
        NO_TURNIP_INSTALLED,
        /** Turnip solo corre en Adreno, y este teléfono tiene otra GPU. */
        NO_TURNIP_FOR_GPU,
        /** La sonda comprobó que el sistema no da lo que el host necesita. */
        PROBE_NO_DYNAMIC_RENDERING,
        /** El controlador del dispositivo ya es Vulkan 1.3: no hace falta Turnip. */
        VULKAN_13_SYSTEM,
        /** Multihilo prendido: núcleos y RAM de sobra para el hilo extra (sin medir). */
        MT_CORES,
        /** Multihilo apagado: ninguna señal dice que ayude a este juego en este teléfono. */
        MT_OFF_NO_SIGNAL,
        /** Poca memoria o poco espacio libre ahora mismo. */
        LOW_MEMORY,
        /** Alias en Auto: el porter ya pone 8 GB / 0 según la versión. */
        ALIAS_AUTO_PORTER,
        /** Transcode prendido solo: la GPU no tiene BC y hay destino medido. */
        TEX_AUTO_ON,
        /** Transcode apagado: la compresión BC no está medida todavía. */
        TEX_OFF_UNKNOWN,
        /** Transcode apagado: sin BC, pero tampoco ASTC ni ETC2 adonde ir. */
        TEX_OFF_NO_TARGET,
    }

    /** Un Turnip instalado, listo para empaquetar: etiqueta y ruta de su .so. */
    data class PortTurnipDriver(
        val label: String,
        val libraryPath: String,
    )

    /**
     * Todo lo que el auto-perfil mira. Un 0 es "no se pudo leer", como en
     * [Input]. `dynamicRendering` e `imagelessFramebuffer` son null cuando la
     * sonda no corrió o no los midió ("no comprobado", nunca "no lo tiene").
     *
     * @param turnipDrivers los Turnip instalados, el preferido primero.
     * @param cpuCores los núcleos del teléfono (0 = no se pudo leer).
     * @param profileRequiresVulkan13 el perfil del juego pide Vulkan 1.3
     *   (`requires` con `vulkan13`).
     * @param profileGraphics la gráfica del juego (`graphics` del perfil:
     *   vulkan / gl / nvn, "" = no se sabe). Hoy solo se guarda por si la
     *   pantalla la quiere mostrar: ninguna regla decide por ella.
     * @param bcCompression la GPU comprime BC de forma nativa (null = sin
     *   medir, nunca "no lo tiene"): la transcodificación solo se prende
     *   sola cuando se midió que NO la tiene.
     * @param astcCompression la GPU comprime ASTC (null = sin medir).
     * @param etc2Compression la GPU comprime ETC2 (null = sin medir).
     */
    data class PortInput(
        val gpuFamily: GpuFamily = GpuFamily.UNKNOWN,
        val vulkanVersion: Int = 0,
        val vulkanProbed: Boolean = false,
        val dynamicRendering: Boolean? = null,
        val imagelessFramebuffer: Boolean? = null,
        val turnipDrivers: List<PortTurnipDriver> = emptyList(),
        val memory: MemorySnapshot = MemorySnapshot(),
        val cpuCores: Int = 0,
        val screenWidthPx: Int = 0,
        val screenHeightPx: Int = 0,
        val boot: BootLedgerEntry? = null,
        val currentProfile: GameTechnicalProfile? = null,
        val profileRequiresVulkan13: Boolean = false,
        val profileGraphics: String = "",
        val bcCompression: Boolean? = null,
        val astcCompression: Boolean? = null,
        val etc2Compression: Boolean? = null,
    )

    /**
     * La decisión del auto-perfil para un port.
     *
     * @param driver el controlador que se empaqueta.
     * @param driverLibraryPath la .so del Turnip (solo [PortDriver.TURNIP]).
     * @param driverLabel la etiqueta del Turnip (solo [PortDriver.TURNIP]).
     * @param aliasHeadroom el espacio extra, siempre [ALIAS_AUTO]: el porter
     *   ya decide (8 GB versión no probada, 0 probada).
     * @param mtReplay multihilo prendido (hipótesis sin medir: 8 núcleos y
     *   6 GB o más).
     * @param lowMem modo de poca memoria (traducción con dos procesos).
     * @param textureTranscode transcodificar texturas BC en vez de
     *   decodificarlas por CPU: prendido solo cuando la sonda midió que la
     *   GPU no tiene BC y hay destino (ASTC o ETC2). Con BC nativo, sin
     *   medir o sin destino queda apagado; el host vuelve a decidir al
     *   arrancar con el controlador activo, así que en un Adreno no cambia
     *   nada.
     * @param runtime la decisión de ejecución ([select]): preajuste,
     *   resolución, FPS, presentación, con sus razones.
     * @param reasons las razones del porteo, en orden fijo: controlador,
     *   multihilo, memoria, alias, transcodificación.
     */
    data class PortDecision(
        val driver: PortDriver,
        val driverLibraryPath: String = "",
        val driverLabel: String = "",
        val aliasHeadroom: Int = ALIAS_AUTO,
        val mtReplay: Boolean,
        val lowMem: Boolean,
        val runtime: Decision,
        val reasons: List<PortReason>,
        val textureTranscode: Boolean = false,
    )

    /** Multihilo: núcleos mínimos para darle un hilo propio a la grabación. */
    const val MT_MIN_CORES = 8

    /** Multihilo: RAM total mínima para el hilo extra y sus búferes. */
    const val MT_MIN_RAM_BYTES = 6L * 1024 * 1024 * 1024

    /** La decisión del auto-perfil para este juego en este teléfono. */
    fun portProfile(input: PortInput): PortDecision {
        val reasons = mutableListOf<PortReason>()
        // 1. Controlador. El sistema mismo con 1.3 manda sobre el perfil: no
        // hace falta Turnip aunque el juego pida 1.3.
        val driver: PortDriver
        var driverLibraryPath = ""
        var driverLabel = ""
        if (input.vulkanVersion != 0 && input.vulkanVersion >= CompatibilityCheck.VULKAN_1_3) {
            driver = PortDriver.SYSTEM
            reasons += PortReason.VULKAN_13_SYSTEM
        } else if (input.profileRequiresVulkan13) {
            val first = input.turnipDrivers.firstOrNull()
            if (first != null &&
                (input.gpuFamily.supportsTurnip || input.gpuFamily == GpuFamily.UNKNOWN)
            ) {
                driver = PortDriver.TURNIP
                driverLibraryPath = first.libraryPath
                driverLabel = first.label
                reasons += PortReason.REQUIRES_VULKAN13
            } else {
                driver = PortDriver.AUTO
                reasons += if (input.gpuFamily != GpuFamily.UNKNOWN && !input.gpuFamily.supportsTurnip) {
                    PortReason.NO_TURNIP_FOR_GPU
                } else {
                    PortReason.NO_TURNIP_INSTALLED
                }
            }
        } else if (input.vulkanProbed && input.dynamicRendering == false &&
            input.imagelessFramebuffer == false
        ) {
            // La sonda comprobó que el controlador del sistema no da lo que
            // el host necesita (ni renderizado dinámico ni imageless
            // framebuffers): Turnip es la única ruta, solo en Adreno.
            val first = input.turnipDrivers.firstOrNull()
            if (first != null &&
                (input.gpuFamily.supportsTurnip || input.gpuFamily == GpuFamily.UNKNOWN)
            ) {
                driver = PortDriver.TURNIP
                driverLibraryPath = first.libraryPath
                driverLabel = first.label
            } else {
                driver = PortDriver.AUTO
            }
            reasons += PortReason.PROBE_NO_DYNAMIC_RENDERING
        } else {
            driver = PortDriver.AUTO
        }
        // 2. Multihilo: hipótesis sin medir (ver el comentario de arriba).
        val mtReplay = input.cpuCores >= MT_MIN_CORES &&
            input.memory.totalRamBytes >= MT_MIN_RAM_BYTES
        reasons += if (mtReplay) PortReason.MT_CORES else PortReason.MT_OFF_NO_SIGNAL
        // 3. Poca memoria: el mismo consejo que usa [select].
        val memoryAdvice = MemoryCheck.advise(input.memory, null)
        val lowMem = memoryAdvice.reasons.any {
            it == MemoryCheck.Reason.LOW_FREE_RAM || it == MemoryCheck.Reason.LOW_MEMORY_FLAG ||
                it == MemoryCheck.Reason.LOW_TOTAL_RAM || it == MemoryCheck.Reason.LOW_SPACE
        }
        if (lowMem) reasons += PortReason.LOW_MEMORY
        // 4. Alias: siempre Auto (el porter ya decide); la razón lo explica.
        reasons += PortReason.ALIAS_AUTO_PORTER
        // 5. Texturas BC: prendido solo cuando la sonda midió que la GPU no
        // tiene BC y hay destino (ASTC o ETC2). La misma regla que muestra el
        // detalle del juego ([TextureTranscodePolicy.decide]): con BC nativo
        // no hay nada que transcodificar, sin medir no se decide, sin
        // destino la CPU sigue. Un juego OpenGL queda apagado (el porter
        // ignora el pedido ahí) y el host vuelve a decidir al arrancar con
        // el controlador activo, así que en un Adreno no cambia nada.
        val texDecision = TextureTranscodePolicy.decide(
            input.bcCompression, input.astcCompression, input.etc2Compression,
            input.profileGraphics,
        )
        val textureTranscode = texDecision.target != TextureTranscodePolicy.Target.OFF
        when (texDecision.reason) {
            TextureTranscodePolicy.Reason.ASTC,
            TextureTranscodePolicy.Reason.ETC2,
            TextureTranscodePolicy.Reason.MIXED -> reasons += PortReason.TEX_AUTO_ON
            TextureTranscodePolicy.Reason.UNKNOWN -> reasons += PortReason.TEX_OFF_UNKNOWN
            TextureTranscodePolicy.Reason.NO_TARGET -> reasons += PortReason.TEX_OFF_NO_TARGET
            else -> { /* BC nativo, OpenGL u otra interfaz: apagado por defecto, sin razón */ }
        }
        // 6. Ejecución: el selector de siempre, con el Turnip elegido
        // contando como Vulkan 1.3 para este juego.
        val runtime = select(
            Input(
                gpuFamily = input.gpuFamily,
                vulkanVersion = input.vulkanVersion,
                vulkanProbed = input.vulkanProbed,
                turnipAvailable = input.turnipDrivers.isNotEmpty() || driver == PortDriver.TURNIP,
                memory = input.memory,
                screenWidthPx = input.screenWidthPx,
                screenHeightPx = input.screenHeightPx,
                boot = input.boot,
                currentProfile = input.currentProfile,
            )
        )
        return PortDecision(
            driver = driver,
            driverLibraryPath = driverLibraryPath,
            driverLabel = driverLabel,
            aliasHeadroom = ALIAS_AUTO,
            mtReplay = mtReplay,
            lowMem = lowMem,
            runtime = runtime,
            reasons = reasons,
            textureTranscode = textureTranscode,
        )
    }
}
