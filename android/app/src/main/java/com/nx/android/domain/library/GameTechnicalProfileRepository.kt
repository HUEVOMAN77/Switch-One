package com.nx.android.domain.library

import com.nx.android.domain.GameTechnicalProfile

/**
 * Los perfiles técnicos por juego (Fase 1): un perfil por Title ID.
 *
 * El repositorio es la única vía por la que el detalle del juego lee y escribe
 * perfiles; la pantalla nunca toca las preferencias directamente. La interfaz
 * vive en `domain` para que el ViewModel se pruebe con un falso en la JVM.
 */
interface GameTechnicalProfileRepository {

    /** Este juego ya tiene un perfil guardado (no solo el recomendado). */
    fun has(titleId: String): Boolean

    /**
     * El perfil del juego: el guardado, o el recomendado cuando todavía no hay
     * ninguno (sin guardarlo: el recomendado solo se escribe al cambiar algo).
     * La versión del juego se actualiza en memoria cuando cambia.
     */
    fun profileFor(titleId: String, gameVersion: String = ""): GameTechnicalProfile

    /** Guarda el perfil (pone la fecha de modificación). */
    fun save(profile: GameTechnicalProfile)

    /**
     * Vuelve al perfil recomendado (el preajuste de Compatibilidad). La última
     * configuración funcional guardada, si la hay, se conserva.
     */
    fun restoreRecommended(titleId: String, gameVersion: String = ""): GameTechnicalProfile

    /**
     * Vuelve a la última configuración marcada como funcional, o null cuando
     * todavía no hay ninguna marcada.
     */
    fun restoreLastWorking(titleId: String): GameTechnicalProfile?

    /** Marca los ajustes actuales como la última configuración funcional. */
    fun markWorking(titleId: String)

    /**
     * Guarda los ajustes actuales como la configuración de Calidad de este
     * juego (Fase 3 de "Fases 1 a 10"): no toca los ajustes actuales, ni la
     * última que funcionó, ni la experimental.
     */
    fun saveQuality(titleId: String)

    /**
     * Guarda los ajustes actuales como la configuración experimental de este
     * juego (Fase 3 de "Fases 1 a 10"): no toca los ajustes actuales, ni la
     * última que funcionó, ni la de Calidad. Probar algo experimental nunca
     * sobrescribe la estable.
     */
    fun saveExperimental(titleId: String)

    /**
     * Vuelve a la configuración de Calidad guardada, o null cuando todavía
     * no hay ninguna guardada. Las guardadas (estable, calidad y
     * experimental) se conservan.
     */
    fun restoreQuality(titleId: String): GameTechnicalProfile?

    /**
     * Vuelve a la configuración experimental guardada, o null cuando todavía
     * no hay ninguna guardada. Las guardadas (estable, calidad y
     * experimental) se conservan.
     */
    fun restoreExperimental(titleId: String): GameTechnicalProfile?

    /** Borra la configuración de Calidad guardada (la actual no se toca). */
    fun discardQuality(titleId: String)

    /** Borra la configuración experimental guardada (la actual no se toca). */
    fun discardExperimental(titleId: String)
}
