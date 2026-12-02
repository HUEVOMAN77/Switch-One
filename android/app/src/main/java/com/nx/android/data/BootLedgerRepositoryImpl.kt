package com.nx.android.data

import com.nx.android.data.PrefsStore.Companion.LIB_BOOT_LEDGER
import com.nx.android.domain.BootLedgerEntry
import com.nx.android.domain.BootLedgerMap
import com.nx.android.domain.BootOutcome
import com.nx.android.domain.BootStage
import com.nx.android.domain.BootTimeouts
import com.nx.android.domain.FatalKind
import com.nx.android.domain.GameTechnicalProfile
import com.nx.android.domain.BootLedgerRepository
import com.nx.android.domain.RecoveryAction
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONObject

/**
 * El libro de arranques por juego, en las preferencias de la app (Fase 3).
 *
 * El mecanismo es el mismo que el de los perfiles técnicos (Fase 1,
 * `GameTechnicalProfileRepositoryImpl` con `lib.gameprofiles`): un solo
 * objeto JSON en [PrefsStore], con una entrada por Title ID. Se eligió este
 * y no un archivo por juego porque es el que la app ya usa para lo mismo
 * (un valor por juego, leído al abrir el detalle), no hay que añadir
 * dependencias, y el mapa entero vive en memoria: leer un renglón no toca
 * el disco.
 *
 * Solo el proceso principal escribe aquí (al lanzar, al volver de un juego
 * y al recuperar/deshacer): el proceso `:play` nunca toca las preferencias,
 * así que no hay dos procesos escribiendo lo mismo a la vez. Un JSON entero
 * que no se entiende se lee como vacío (ningún juego pierde su renglón por
 * un vecino roto); una entrada rota vuelve al renglón vacío de ese juego
 * (ver [BootLedgerMap]).
 */
@Singleton
class BootLedgerRepositoryImpl @Inject constructor(
    private val prefs: PrefsStore,
) : BootLedgerRepository {

    private val entries = BootLedgerMap()

    init {
        try {
            entries.load(prefs.json(LIB_BOOT_LEDGER).toString())
        } catch (_: Exception) { }
    }

    @Synchronized
    override fun entryFor(titleId: String): BootLedgerEntry =
        entries.get(titleId) ?: BootLedgerEntry(titleId = titleId)

    @Synchronized
    override fun save(entry: BootLedgerEntry) {
        entries.put(entry)
        persist()
    }

    @Synchronized
    override fun beginAttempt(titleId: String, startedAt: Long, safeMode: Boolean): BootLedgerEntry {
        val entry = entryFor(titleId).withAttempt(startedAt, safeMode)
        save(entry)
        return entry
    }

    @Synchronized
    override fun recordEnd(
        titleId: String,
        startedAt: Long,
        stage: BootStage,
        outcome: BootOutcome,
        endedAt: Long,
        elapsedMs: Long,
        fatalKind: FatalKind,
        fatalLine: String,
    ): BootLedgerEntry {
        val entry = entryFor(titleId).withEnd(startedAt, stage, outcome, endedAt, elapsedMs, fatalKind, fatalLine)
        save(entry)
        return entry
    }

    @Synchronized
    override fun recordRecovery(
        titleId: String,
        preRecoveryProfile: GameTechnicalProfile,
        actions: List<RecoveryAction>,
        at: Long,
    ): BootLedgerEntry {
        val entry = entryFor(titleId).withRecovery(preRecoveryProfile, actions, at)
        save(entry)
        return entry
    }

    @Synchronized
    override fun undoRecovery(titleId: String): GameTechnicalProfile? {
        val current = entries.get(titleId) ?: return null
        val preRecovery = current.preRecovery ?: return null
        save(current.withoutRecovery())
        return preRecovery
    }

    @Synchronized
    override fun armSafeMode(titleId: String, at: Long) {
        save(entryFor(titleId).copy(safeModeArmedAt = at))
    }

    @Synchronized
    override fun consumeSafeModeArmed(titleId: String, now: Long): Boolean {
        val current = entries.get(titleId) ?: return false
        val armedAt = current.safeModeArmedAt
        if (armedAt <= 0L) return false
        save(current.copy(safeModeArmedAt = 0L))
        return now - armedAt < BootTimeouts.SAFE_MODE_ARM_MS
    }

    private fun persist() {
        prefs.putJson(LIB_BOOT_LEDGER, JSONObject(entries.toJson()))
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class BootLedgerDataModule {

    @Binds
    @Singleton
    abstract fun bindBootLedgerRepository(
        impl: BootLedgerRepositoryImpl,
    ): BootLedgerRepository
}
