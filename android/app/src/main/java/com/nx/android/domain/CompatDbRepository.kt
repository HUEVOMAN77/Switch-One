package com.nx.android.domain

/**
 * La base local de compatibilidad por juego (Fase 4 de "Fases 1 a 10"): el
 * último resultado registrado de cada juego (Title ID). La interfaz vive en
 * `domain` para que el ViewModel se pruebe con un falso en la JVM (como
 * `GameTechnicalProfileRepository` en la Fase 1 y `BootLedgerRepository`
 * en la Fase 3).
 *
 * Solo el proceso principal escribe aquí (al abrir el detalle y al anotar
 * incidencias): el proceso `:play` nunca toca las preferencias. La interfaz
 * es síncrona como las del perfil y el libro: el mapa entero vive en
 * memoria y leer un registro no toca el disco.
 */
interface CompatDbRepository {

    /** El registro de este juego, o null si nunca se registró un intento. */
    fun recordFor(titleId: String): CompatDbEntry?

    /** Todos los registros (para una futura lista de todos los juegos). */
    fun allRecords(): List<CompatDbEntry>

    /** Guarda (o actualiza) el registro de un juego. */
    fun save(record: CompatDbEntry)

    /** Olvida el registro de un juego (el jugador lo borró). */
    fun remove(titleId: String)
}
