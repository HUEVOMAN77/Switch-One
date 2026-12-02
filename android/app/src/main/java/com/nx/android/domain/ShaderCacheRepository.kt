package com.nx.android.domain

/**
 * El registro de la caché de sombreadores por juego (Fase 1 de "Fases 1 a
 * 10"): lo último que se inspeccionó de cada juego (clave, tamaño, fecha y
 * si la estructura estaba bien). Solo lo lee y lo escribe el proceso
 * principal; el proceso `:play` nunca toca las preferencias.
 *
 * La interfaz es síncrona como las de los perfiles técnicos (Fase 1) y el
 * libro de arranques (Fase 3): el mapa entero vive en memoria y leer un
 * registro no toca el disco. El ViewModel se prueba con un falso, igual
 * que con esos dos.
 */
interface ShaderCacheRepository {

    /** El registro de este juego, o null si nunca se inspeccionó su caché. */
    fun recordFor(titleId: String): ShaderCacheRecord?

    /**
     * Todos los registros (Fase 2 de "Fases 1 a 10": la memoria suma los
     * tamaños de las cachés de todos los juegos). Vacío cuando ningún juego
     * se inspeccionó todavía.
     */
    fun allRecords(): List<ShaderCacheRecord>

    /** Guarda (o actualiza) el registro de un juego. */
    fun save(record: ShaderCacheRecord)

    /** Olvida el registro de un juego (su caché ya no existe). */
    fun remove(titleId: String)
}
