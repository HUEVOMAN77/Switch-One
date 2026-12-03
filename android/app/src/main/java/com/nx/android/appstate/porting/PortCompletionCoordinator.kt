package com.nx.android.appstate.porting

import com.nx.android.appstate.LibraryState
import com.nx.android.appstate.PortState
import com.nx.android.data.PrefsStore
import com.nx.android.data.ShaderPrecacheArmer
import com.nx.android.domain.porting.PortCompletionLedger
import com.nx.android.domain.porting.PortPhase
import com.nx.android.domain.porting.PortCompletion
import com.nx.android.domain.porting.PortCompletionProcessor
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONObject

/** Applies a terminal build result exactly once, independent of whether any screen is observing it. */
@Singleton
class PortCompletionCoordinator @Inject constructor(
    private val library: LibraryState,
    private val prefs: PrefsStore,
    /** El armado del precalentamiento tras el porteo (ítem 2 de rendimiento). */
    private val precacheArmer: ShaderPrecacheArmer,
) {
    private val completed = run {
        val values = ArrayList<String>()
        val stored = prefs.json(PrefsStore.PORT_COMPLETED)
        for (key in stored.keys()) stored.optString(key).takeIf(String::isNotEmpty)?.let(values::add)
        PortCompletionLedger(values)
    }
    private val processor = PortCompletionProcessor(completed)

    @Synchronized
    fun complete(record: PortState.Record) {
        processor.complete(PortCompletion(record.game, record.phase, record.out, record.startedAt,
            record.id.takeUnless { record.legacy }.orEmpty())) {
            when (record.phase) {
                PortPhase.DONE -> library.noteDone(record.game, record.out)
                PortPhase.FAILED,
                PortPhase.CANCELLED,
                PortPhase.INTERRUPTED -> library.noteFailed(record.game)
                else -> Unit
            }
        }
        val json = JSONObject()
        completed.snapshot().forEachIndexed { index, value -> json.put(index.toString(), value) }
        prefs.putJson(PrefsStore.PORT_COMPLETED, json)
        // Ítem 2 de rendimiento: al terminar un porteo bien, armar el
        // precalentamiento de ese juego (lo deja en PRELOAD cuando todavía
        // no tiene perfil: el próximo arranque calienta en segundo plano
        // lo que la primera partida anote). Solo en DONE, una sola vez por
        // porteo en la práctica (el armado es idempotente: la segunda vez
        // el juego ya tiene perfil y se salta). Nunca rompe el cierre del
        // porteo: el armado nunca lanza y su fallo se ignora aquí.
        if (record.phase == PortPhase.DONE) {
            runCatching {
                precacheArmer.arm(
                    record.out,
                    done = true,
                    enabled = prefs.bool(PrefsStore.PRECACHE_ENABLED, true),
                )
            }
        }
    }
}
