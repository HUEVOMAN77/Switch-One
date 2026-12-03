package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Las pruebas del precalentamiento (ítem 2 de rendimiento): el estado que
 * se deriva del modo de sombreadores, de la caché de la Fase 1 y de los
 * datos que el host dejó en el paquete. Corre en la JVM, sin Android y
 * sin archivos.
 */
class ShaderPrecacheTest {

    /** Un juego recién porteado y armado, sin haber jugado todavía. */
    @Test
    fun preloadWithoutDataIsArmed() {
        assertEquals(
            ShaderPrecacheStatus.ARMED,
            precacheStatusFor(ShaderMode.PRELOAD, ShaderCacheStatus.MISSING, false),
        )
    }

    /** Seguir el perfil también es armar: sin fila, el host usa su tope (256). */
    @Test
    fun followWithoutDataIsArmed() {
        assertEquals(
            ShaderPrecacheStatus.ARMED,
            precacheStatusFor(ShaderMode.FOLLOW, null, false),
        )
    }

    /** Bajo demanda y sin nada: nada se precalienta por adelantado. */
    @Test
    fun onDemandWithoutDataIsOff() {
        assertEquals(
            ShaderPrecacheStatus.OFF,
            precacheStatusFor(ShaderMode.ON_DEMAND, ShaderCacheStatus.MISSING, false),
        )
    }

    /** Lo que el host ya dejó manda: con registros, está calentado aunque el modo sea bajo demanda. */
    @Test
    fun warmupFilesBeatOnDemand() {
        assertEquals(
            ShaderPrecacheStatus.WARMED,
            precacheStatusFor(ShaderMode.ON_DEMAND, ShaderCacheStatus.MISSING, true),
        )
    }

    /** Una caché al día es un juego calentado. */
    @Test
    fun okCacheIsWarmed() {
        assertEquals(
            ShaderPrecacheStatus.WARMED,
            precacheStatusFor(ShaderMode.PRELOAD, ShaderCacheStatus.OK, false),
        )
    }

    /** Una caché de otro perfil también: el host puede reusar parte de ella. */
    @Test
    fun staleProfileCacheIsWarmed() {
        assertEquals(
            ShaderPrecacheStatus.WARMED,
            precacheStatusFor(ShaderMode.FOLLOW, ShaderCacheStatus.STALE_PROFILE, false),
        )
    }

    /** Formato viejo también: el host lo revisa al arrancar. */
    @Test
    fun legacyCacheIsWarmed() {
        assertEquals(
            ShaderPrecacheStatus.WARMED,
            precacheStatusFor(ShaderMode.PRELOAD, ShaderCacheStatus.LEGACY, false),
        )
    }

    /** Una caché dañada no calienta nada: el archivo existe, pero no sirve. */
    @Test
    fun corruptCacheIsNotWarmed() {
        assertEquals(
            ShaderPrecacheStatus.ARMED,
            precacheStatusFor(ShaderMode.PRELOAD, ShaderCacheStatus.CORRUPT, false),
        )
    }

    /** Sin caché y sin archivos, bajo demanda sigue apagado aunque no se haya inspeccionado nunca. */
    @Test
    fun unknownCacheWithoutDataIsOff() {
        assertEquals(
            ShaderPrecacheStatus.OFF,
            precacheStatusFor(ShaderMode.ON_DEMAND, ShaderCacheStatus.UNKNOWN, false),
        )
    }
}
