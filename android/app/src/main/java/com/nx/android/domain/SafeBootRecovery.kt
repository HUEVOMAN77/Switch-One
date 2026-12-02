package com.nx.android.domain

/**
 * La recuperación de un arranque que falló (Fase 3): qué cambiar del perfil
 * técnico del juego (Fase 1) para que el próximo arranque tenga más
 * posibilidades, sin tocar nada de otros juegos ni de los datos del jugador.
 *
 * El orden es el del plan: primero volver a la última configuración
 * funcional (si la hay y es distinta de la actual), y encima aplicar los
 * valores seguros: preajuste Compatibilidad, resolución baja, 30 FPS,
 * imagen ajustada, sombreadores bajo demanda y funciones avanzadas apagadas.
 * La caché de pipelines de ESE juego se limpia aparte (el archivo
 * `vk_pipeline_cache.bin` de su paquete, ver [BootFailureAnalyzer]): nunca
 * el paquete de sombreadores (`shaders.dmsv`, que es del juego: borrarlo
 * dejaría al juego sin dibujar nada), nunca las partidas guardadas (viven
 * en otro sitio) y nunca otros paquetes.
 *
 * FIFO: no hay nada que escribir. El host presenta en Android siempre con
 * `VK_PRESENT_MODE_FIFO_KHR` (vsync), puesto a mano en la creación de la
 * swapchain (`gfx_vk_present.c`); `DM_PRESENT_FIFO` es solo de Metal/iOS
 * (`settings.tsv`). La "presentación segura" aquí es la imagen ajustada
 * (`stretch=0`), que es lo que el perfil sí controla.
 *
 * La recuperación es automática solo hasta [MAX_AUTO_RECOVERIES] seguidas
 * sin un arranque bueno; después se le pide al jugador que elija (el
 * contador se guarda en el libro, [BootLedgerEntry], y se reinicia con un
 * arranque bueno). Si el jugador deshace una recuperación, no se vuelve a
 * aplicar sola hasta el próximo arranque bueno (`recoveryDeclined`).
 *
 * Puro Kotlin, sin Android: las pruebas corren en la JVM.
 */
enum class RecoveryAction {
    /** Se volvió a la última configuración marcada como funcional. */
    RESTORED_LAST_WORKING,
    /** El preajuste pasó a Compatibilidad. */
    SAFE_PRESET,
    /** La resolución dinámica bajó a Baja. */
    LOWERED_RESOLUTION,
    /** El límite de FPS bajó a 30. */
    FPS_30,
    /** La presentación pasó a ajustada (sin estirar). */
    FIT_PRESENTATION,
    /** Los sombreadores pasaron a bajo demanda (sin precalentar). */
    ON_DEMAND_SHADERS,
    /** Las funciones avanzadas se apagaron. */
    DISABLED_ADVANCED,
    /** Se limpió la caché de pipelines de este juego. */
    CLEARED_PIPELINE_CACHE,
}

/** Por qué no se aplicó ninguna recuperación (cuando no se aplicó). */
enum class NoRecoveryReason {
    /** Se aplicó (o no hacía falta ninguna, ver [RecoveryPlan.applies]). */
    NONE,
    /** El fallo está en el controlador o el dispositivo: bajar ajustes no lo arregla. */
    DRIVER,
    /** El paquete de sombreadores del port está roto o falta: hay que re-portar. */
    SHADER_BUNDLE,
    /** El perfil ya estaba en valores seguros: no había nada que cambiar. */
    NO_CHANGE,
    /** Ya se hicieron dos recuperaciones seguidas sin un arranque bueno. */
    LIMIT_REACHED,
    /** El jugador deshizo la última recuperación: no se aplica sola otra vez. */
    DECLINED,
}

/**
 * El plan de recuperación para un arranque que falló: el perfil que queda y
 * qué se cambió (para contárselo al jugador y para el informe).
 */
data class RecoveryPlan(
    val profile: GameTechnicalProfile,
    val actions: List<RecoveryAction>,
    val clearPipelineCache: Boolean,
    val reason: NoRecoveryReason,
) {
    /** Hay algo que aplicar (un perfil distinto o una caché que limpiar). */
    val applies: Boolean get() = reason == NoRecoveryReason.NONE &&
        (actions.isNotEmpty() || clearPipelineCache)
}

/**
 * Lo que se aplicó (o no) en una recuperación, para el diálogo de después
 * del fallo y para el informe. Lo guarda el libro; el diálogo lo lee.
 */
data class AppliedRecovery(
    val titleId: String,
    val actions: List<RecoveryAction>,
    val cacheCleared: Boolean,
    val applyFailed: Boolean,
    val consecutive: Int,
    val limitReached: Boolean,
    val noRecoveryReason: NoRecoveryReason,
)

object SafeBootRecovery {

    /** Recuperaciones automáticas seguidas sin un arranque bueno: dos. */
    const val MAX_AUTO_RECOVERIES = 2

    /**
     * El perfil mínimo para arrancar (modo seguro): el preajuste de
     * Compatibilidad de la Fase 1 (resolución Baja, 30 FPS, ajustada, bajo
     * demanda, sin funciones avanzadas). Es lo mismo que pulsar
     * "Compatibilidad" en el perfil, con la identidad y la última funcional
     * intactas (`withPreset` ya lo hace así).
     */
    fun safeProfile(current: GameTechnicalProfile): GameTechnicalProfile =
        current.withPreset(GameProfilePreset.COMPATIBILITY)

    /** Dos perfiles con los mismos ajustes (sin mirar identidad ni fechas). */
    fun settingsEqual(a: GameTechnicalProfile, b: GameTechnicalProfile): Boolean =
        a.preset == b.preset &&
            a.resolutionScale == b.resolutionScale &&
            a.fpsLimit == b.fpsLimit &&
            a.presentationMode == b.presentationMode &&
            a.shaderMode == b.shaderMode &&
            a.shaderCache == b.shaderCache &&
            a.vulkan11Fallback == b.vulkan11Fallback &&
            a.advancedFeatures == b.advancedFeatures &&
            a.touchProfile == b.touchProfile

    /**
     * El plan para un arranque que falló en `stage` por `fatalKind`.
     *
     * No se toca el perfil cuando el fallo no es de ajustes:
     * - [FatalKind.DEVICE] en [BootStage.RUNTIME]: el dispositivo no se crea
     *   o no sirve para los pases; bajar la resolución no crea un Vulkan 1.3.
     * - [FatalKind.SHADER_BUNDLE]: el paquete de sombreadores del port está
     *   roto; hay que volver a portar.
     * - Límite de reintentos o rechazo del jugador: [NoRecoveryReason.LIMIT_REACHED]
     *   o [NoRecoveryReason.DECLINED].
     *
     * La caché de pipelines se limpia cuando el fallo fue en sombreadores, o
     * cuando ya es el segundo intento seguido (la primera recuperación sin
     * limpiar no bastó). En el resto de etapas no se toca: limpiar por limpiar
     * solo hace el próximo arranque más lento.
     */
    fun plan(
        current: GameTechnicalProfile,
        lastWorking: GameTechnicalProfile?,
        stage: BootStage,
        fatalKind: FatalKind,
        consecutiveRecoveries: Int,
        recoveryDeclined: Boolean,
    ): RecoveryPlan {
        if (recoveryDeclined) {
            return RecoveryPlan(current, emptyList(), false, NoRecoveryReason.DECLINED)
        }
        if (consecutiveRecoveries >= MAX_AUTO_RECOVERIES) {
            return RecoveryPlan(current, emptyList(), false, NoRecoveryReason.LIMIT_REACHED)
        }
        if (stage == BootStage.RUNTIME && fatalKind == FatalKind.DEVICE) {
            return RecoveryPlan(current, emptyList(), false, NoRecoveryReason.DRIVER)
        }
        if (fatalKind == FatalKind.SHADER_BUNDLE) {
            return RecoveryPlan(current, emptyList(), false, NoRecoveryReason.SHADER_BUNDLE)
        }

        val actions = ArrayList<RecoveryAction>()
        // La base: lo último que funcionó, si es distinto de lo actual. Lo
        // que sobrevive de esa base son los ajustes que lo seguro no toca
        // (táctil, caché, fallback Vulkan 1.1): el resto lo fijan los valores
        // seguros de abajo.
        var profile = current
        if (lastWorking != null && !settingsEqual(lastWorking, current)) {
            profile = lastWorking.copy(
                titleId = current.titleId,
                gameVersion = current.gameVersion,
                lastWorking = current.lastWorking,
            )
            actions += RecoveryAction.RESTORED_LAST_WORKING
        }

        val safe = safeProfile(profile)
        if (safe.preset != profile.preset) {
            profile = profile.copy(preset = safe.preset)
            actions += RecoveryAction.SAFE_PRESET
        }
        if (safe.resolutionScale != profile.resolutionScale) {
            profile = profile.copy(resolutionScale = safe.resolutionScale)
            actions += RecoveryAction.LOWERED_RESOLUTION
        }
        if (safe.fpsLimit != profile.fpsLimit) {
            profile = profile.copy(fpsLimit = safe.fpsLimit)
            actions += RecoveryAction.FPS_30
        }
        if (safe.presentationMode != profile.presentationMode) {
            profile = profile.copy(presentationMode = safe.presentationMode)
            actions += RecoveryAction.FIT_PRESENTATION
        }
        if (safe.shaderMode != profile.shaderMode) {
            profile = profile.copy(shaderMode = safe.shaderMode)
            actions += RecoveryAction.ON_DEMAND_SHADERS
        }
        if (safe.advancedFeatures != profile.advancedFeatures) {
            profile = profile.copy(advancedFeatures = safe.advancedFeatures)
            actions += RecoveryAction.DISABLED_ADVANCED
        }
        // `vulkan11Fallback` y `shaderCache` no se tocan: el primero es la
        // elección del jugador sobre el controlador, y el segundo es solo un
        // interruptor guardado (la caché real se limpia borrando el archivo).

        val clearCache = stage == BootStage.SHADERS || consecutiveRecoveries >= 1
        if (clearCache) actions += RecoveryAction.CLEARED_PIPELINE_CACHE

        if (actions.isEmpty() && !clearCache) {
            return RecoveryPlan(current, emptyList(), false, NoRecoveryReason.NO_CHANGE)
        }
        return RecoveryPlan(profile, actions, clearCache, NoRecoveryReason.NONE)
    }
}
