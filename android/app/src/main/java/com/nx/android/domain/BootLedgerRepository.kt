package com.nx.android.domain

/**
 * El libro de arranques por juego (Fase 3): la única vía por la que la
 * actividad y el detalle del juego leen y escriben los renglones de arranque.
 * La interfaz vive en `domain` para que el ViewModel se pruebe con un falso
 * en la JVM (como `GameTechnicalProfileRepository` en la Fase 1).
 *
 * Solo el proceso principal escribe aquí (al lanzar, al volver de un juego
 * y al recuperar/deshacer): el proceso `:play` nunca toca las preferencias.
 */
interface BootLedgerRepository {

    /** El renglón de este juego (vacío si nunca se registró un arranque). */
    fun entryFor(titleId: String): BootLedgerEntry

    /** Guarda el renglón. */
    fun save(entry: BootLedgerEntry)

    /** Un arranque recién pedido: etapa solicitada, con su marca de seguro. */
    fun beginAttempt(titleId: String, startedAt: Long, safeMode: Boolean): BootLedgerEntry

    /**
     * El final de un arranque: solo vale para el arranque que dice
     * `startedAt` (un final viejo no pisa un arranque nuevo: el análisis en
     * segundo plano puede terminar después del próximo lanzamiento).
     */
    fun recordEnd(
        titleId: String,
        startedAt: Long,
        stage: BootStage,
        outcome: BootOutcome,
        endedAt: Long,
        elapsedMs: Long,
        fatalKind: FatalKind,
        fatalLine: String,
    ): BootLedgerEntry

    /** Una recuperación aplicada: guarda el perfil que había antes y qué se cambió. */
    fun recordRecovery(
        titleId: String,
        preRecoveryProfile: GameTechnicalProfile,
        actions: List<RecoveryAction>,
        at: Long,
    ): BootLedgerEntry

    /**
     * Deshace la última recuperación: devuelve el perfil que había antes (o
     * null si no hay nada que deshacer) y marca que no se vuelva a aplicar
     * sola hasta el próximo arranque bueno.
     */
    fun undoRecovery(titleId: String): GameTechnicalProfile?

    /** Arma el modo seguro para el próximo arranque (con su hora). */
    fun armSafeMode(titleId: String, at: Long)

    /**
     * Si el modo seguro sigue armado (armado hace menos de
     * [BootTimeouts.SAFE_MODE_ARM_MS]): lo consume (un solo arranque) y
     * devuelve true; si no, false.
     */
    fun consumeSafeModeArmed(titleId: String, now: Long): Boolean
}
