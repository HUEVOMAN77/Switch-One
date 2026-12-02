package com.nx.android.domain

/**
 * La prueba automática de compatibilidad por juego (Fase 5 de "Fases 1 a
 * 10"): la sesión en marcha y los informes guardados (Title ID). La
 * interfaz vive en `domain` para que el ViewModel se pruebe con un falso
 * en la JVM (como `CompatDbRepository` en la Fase 4).
 *
 * Solo el proceso principal escribe aquí (al armar, observar y cerrar la
 * prueba): el proceso `:play` nunca toca las preferencias. La interfaz es
 * síncrona como las del perfil, el libro y la base de la Fase 4: los datos
 * viven en memoria y leerlos no toca el disco.
 *
 * Cada informe apunta a su arranque por [CompatTestReport.startedAt], la
 * misma clave que une el libro de la Fase 3 con el registro de la Fase 4:
 * el informe de una prueba es el informe de ESE arranque, no de otro.
 */
interface CompatTestRepository {

    /** La prueba en marcha de este juego, o null si no hay ninguna. */
    fun sessionFor(titleId: String): CompatTestSession?

    /** Guarda (o actualiza) la prueba en marcha de un juego. */
    fun saveSession(session: CompatTestSession)

    /** Olvida la prueba en marcha de un juego (cancelada o cerrada). */
    fun removeSession(titleId: String)

    /** Los informes guardados de este juego (los últimos primero). */
    fun reportsFor(titleId: String): List<CompatTestReport>

    /** El último informe de cada preajuste de este juego (para comparar). */
    fun latestPerPreset(titleId: String): Map<GameProfilePreset, CompatTestReport>

    /** Guarda un informe (se queda con los 3 últimos por preajuste). */
    fun saveReport(report: CompatTestReport)

    /** Olvida todos los informes de este juego (el jugador los borró). */
    fun clearReports(titleId: String)
}
